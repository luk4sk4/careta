package app.careta.work

import app.careta.core.tr
import android.content.Context
import android.net.Uri
import android.util.Log
import app.careta.core.Rotation
import app.careta.data.Copy
import app.careta.data.Drafts
import app.careta.data.NOTHING
import app.careta.data.Problem
import app.careta.data.Store
import app.careta.data.Swaps
import app.careta.data.UNKNOWN
import app.careta.media.Audios
import app.careta.media.Access
import app.careta.media.Library
import app.careta.media.NotSafe
import app.careta.media.Originals
import app.careta.media.Output
import app.careta.media.Processor
import app.careta.media.VideoOutput
import app.careta.media.Videos
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.time.Instant
import java.time.LocalDate

/** Makes copies for the Safe album and keeps the list of them honest. */
class Copier(private val context: Context) {
    private val store = Store.get(context)
    private val drafts = Drafts(context); private val swaps = Swaps(context)
    private val library = Library(context)
    private val processor = Processor(context)
    private val videos = Videos(context)

    /** Handles up to [limit] new photos and videos. Returns true if more are waiting. */
    suspend fun catchUp(limit: Int = 25): Boolean = lock.withLock {
        val s = store.now
        if (!s.ready || !s.settings.auto || library.access() != Access.ALL) return false
        val after = library.newSince(s.cursor, s.settings)
        val waiting = after.filter { it.id !in s.seen }
        for (new in waiting.take(limit)) {
            if (new.watched && (!new.video || s.settings.videos)) copy(new.id, new.video)
            store.update { it.copy(seen = it.seen + new.id) }
        }
        // By now nothing can appear before the oldest ones, so they needn't be remembered one by one.
        val old = System.currentTimeMillis() / 1000 - SETTLED
        after.takeWhile { it.id in store.now.seen }.lastOrNull { it.added < old }?.let { last ->
            store.update { it.copy(cursor = maxOf(it.cursor, last.id), seen = it.seen.filterTo(HashSet()) { id -> id > last.id }) }
        }
        return waiting.size > limit
    }

    suspend fun redo(sourceId: Long, video: Boolean = false) = lock.withLock { copy(sourceId, video) }

    private suspend fun copy(id: Long, video: Boolean): Boolean {
        // One the person saved may have something covered. An automatic one next to it would show it again.
        fun kept() = store.now.copies.any { it.kept && it.sourceId == id && it.video == video }
        if (kept()) return true
        val here = currentCoroutineContext()
        val s = store.now
        try {
            val uri = library.uri(id, video)
            val day = (if (video) videos.facts(uri) else processor.facts(uri)).taken?.toLocalDate() ?: LocalDate.now()
            val identity = s.identity(Rotation.slot(day, s.seed))
            // A long video can outlast the time Android gives us. Stopping leaves it for the next run.
            val out = if (video) videos.make(uri, id, identity, s.settings.dates, s.seed, onlyCamera = true, by = s.settings.shift) { here.ensureActive() }
            else processor.make(uri, id, identity, s.settings.dates, s.seed, onlyCameraPhotos = true, by = s.settings.shift)
            val saved = try { library.save(out) } finally { (out as? VideoOutput)?.discard() }
            if (kept()) { library.deleteCopy(saved, video); return true }
            val made = Copy(saved, id, out.identity?.slot ?: NOTHING, out.name, Instant.now().toEpochMilli(), video)
            val old = s.copies.filter { it.sourceId == id }
            old.forEach { library.deleteCopy(it.id, it.video) }
            // While the old copy was there, Android named the new one "… (1)", which no camera does.
            if (old.isNotEmpty()) library.rename(saved, out.name, video)
            store.update { it.copy(copies = listOf(made) + it.copies.filter { c -> c.sourceId != id }, problems = it.problems.filter { p -> p.sourceId != id }) }
            return true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("Careta", tr("No copy made"), e)
            val reason = when (e) {
                is NotSafe -> e.message!!
                is IOException -> tr("The copy couldn’t be saved. Your phone may be out of space.")
                else -> tr("Something unexpected went wrong with this {0}.", if (video) "video" else "photo")
            }
            store.update { it.copy(problems = listOf(Problem(id, reason, video)) + it.problems.filter { p -> p.sourceId != id }) }
            return false
        }
    }

    /**
     * Saves copies the person asked for in the Safe album, where they stay. [make] makes the one of each original. It's all or
     * nothing: if one fails, those already saved go again.
     */
    suspend fun keep(originals: List<Uri>, make: suspend (Int) -> Output) {
        val done = mutableListOf<Copy>()
        try {
            originals.forEachIndexed { i, uri ->
                val out = make(i)
                val id = try { library.save(out) } finally { (out as? VideoOutput)?.discard() }
                done += Copy(id, Originals.id(uri) ?: UNKNOWN, out.identity?.slot ?: NOTHING, out.name, Instant.now().toEpochMilli(), out is VideoOutput, kept = true)
            }
        } catch (e: Throwable) {
            done.forEach { library.deleteCopy(it.id, it.video) }
            throw e
        }
        // These take the place of the automatic copies. Both have the same name, and Android would call the second one "… (1)".
        for (c in done) {
            val old = store.now.copies.filter { !it.kept && it.sourceId == c.sourceId && it.video == c.video }
            old.forEach { library.deleteCopy(it.id, it.video) }
            if (old.isNotEmpty()) library.rename(c.id, c.name, c.video)
            store.update { s -> s.copy(copies = listOf(c) + (s.copies - old.toSet()), problems = s.problems.filter { it.sourceId != c.sourceId }) }
        }
    }

    fun delete(copies: Collection<Copy>) {
        copies.forEach { library.deleteCopy(it.id, it.video) }
        val gone = copies.map { it.id }.toSet()
        store.update { it.copy(copies = it.copies.filter { c -> c.id !in gone }) }
    }

    /** Removes old copies unless the person asked for them, and forgets ones the person deleted in their gallery. */
    suspend fun tidy(now: Long = System.currentTimeMillis()) = lock.withLock {
        val limit = now - store.now.settings.keepDays * 86_400_000L
        val (old, kept) = store.now.copies.partition { it.made < limit && !it.kept }
        old.forEach { library.deleteCopy(it.id, it.video) }
        val gone = (old + library.gone(kept, { it.id }, { it.video })).map { it.id }.toSet()
        val over = library.gone(store.now.problems, { it.sourceId }, { it.video }).toSet()
        store.update { it.copy(copies = it.copies.filter { c -> c.id !in gone }, problems = it.problems - over) }
        library.clearShared(now - 86_400_000L); Audios.clean(context, now)
        // Reading them deletes what is too old.
        store.now.settings.keepDays.let { drafts.read(it); swaps.all(it) }
    }

    /** Watching starts from now; older photos are left alone. */
    fun startFromNow() = store.update { it.copy(cursor = maxOf(it.cursor, library.newestId()), seen = emptySet()) }

    private companion object {
        val lock = Mutex()
        /** Longer than any camera needs to save what it shot, in seconds. */
        const val SETTLED = 3600
    }
}
