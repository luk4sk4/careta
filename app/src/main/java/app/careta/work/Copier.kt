package app.careta.work

import android.content.Context
import android.util.Log
import app.careta.core.Rotation
import app.careta.data.Copy
import app.careta.data.NOTHING
import app.careta.data.Problem
import app.careta.data.Store
import app.careta.media.Access
import app.careta.media.Library
import app.careta.media.NotSafe
import app.careta.media.Processor
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.time.Instant
import java.time.LocalDate

/** Makes copies for the Safe album and keeps the list of them honest. */
class Copier(context: Context) {
    private val store = Store.get(context)
    private val library = Library(context)
    private val processor = Processor(context)

    /** Handles up to [limit] new photos. Returns true if more are waiting. */
    suspend fun catchUp(limit: Int = 25): Boolean = lock.withLock {
        val s = store.now
        if (!s.ready || !s.settings.auto || library.access() != Access.ALL) return false
        val waiting = library.newSince(s.cursor, s.settings.folders)
        for ((id, watched) in waiting.take(limit)) {
            if (watched) copy(id)
            store.update { it.copy(cursor = maxOf(it.cursor, id)) }
        }
        return waiting.size > limit
    }

    suspend fun redo(sourceId: Long) = lock.withLock { copy(sourceId) }

    private fun copy(id: Long): Boolean {
        val s = store.now
        try {
            val uri = library.uri(id)
            val day = processor.facts(uri).taken?.toLocalDate() ?: LocalDate.now()
            val identity = s.identity(Rotation.slot(day, s.seed))
            val out = processor.make(uri, id, identity, s.settings.dates, s.seed, onlyCameraPhotos = true)
            val made = Copy(library.save(out), id, out.identity?.slot ?: NOTHING, out.name, Instant.now().toEpochMilli())
            val old = s.copies.filter { it.sourceId == id }
            old.forEach { library.deleteCopy(it.id) }
            store.update { it.copy(copies = listOf(made) + it.copies.filter { c -> c.sourceId != id }, problems = it.problems.filter { p -> p.sourceId != id }) }
            return true
        } catch (e: Exception) {
            Log.w("Careta", "No copy made", e)
            val reason = when (e) {
                is NotSafe -> e.message!!
                is IOException -> "The copy couldn’t be saved. Your phone may be out of space."
                else -> "Something unexpected went wrong with this photo."
            }
            store.update { it.copy(problems = listOf(Problem(id, reason)) + it.problems.filter { p -> p.sourceId != id }) }
            return false
        }
    }

    fun delete(copy: Copy) {
        library.deleteCopy(copy.id)
        store.update { it.copy(copies = it.copies.filter { c -> c.id != copy.id }) }
    }

    /** Removes old copies, and forgets ones the person deleted in their gallery. */
    suspend fun tidy(now: Long = System.currentTimeMillis()) = lock.withLock {
        val limit = now - store.now.settings.keepDays * 86_400_000L
        val (old, kept) = store.now.copies.partition { it.made < limit }
        old.forEach { library.deleteCopy(it.id) }
        val gone = (old + kept.filter { !library.exists(it.id) }).map { it.id }.toSet()
        store.update { it.copy(copies = it.copies.filter { c -> c.id !in gone }, problems = it.problems.filter { p -> library.exists(p.sourceId) }) }
        library.clearShared(now - 86_400_000L)
    }

    /** Watching starts from now; older photos are left alone. */
    fun startFromNow() = store.update { it.copy(cursor = maxOf(it.cursor, library.newestId())) }

    private companion object { val lock = Mutex() }
}
