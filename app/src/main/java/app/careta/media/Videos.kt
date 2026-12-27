package app.careta.media

import app.careta.core.tr
import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import app.careta.core.BadVideo
import app.careta.core.Clip
import app.careta.core.DateMode
import app.careta.core.Faker
import app.careta.core.Identity
import app.careta.core.Label
import app.careta.core.VideoCopy
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale

/** A finished video, too big for memory, in a folder of its own. [lost] is how many seconds later it starts, when a trimmed part had to go. */
class VideoOutput(val file: File, identity: Identity?, taken: Instant?, val lost: Double) : Output(file.name, "video/mp4", identity, taken) {
    override fun write(to: OutputStream) { file.inputStream().use { it.copyTo(to, 1 shl 16) } }
    fun discard() { file.parentFile?.deleteRecursively() }
}

/** Does for videos what [Processor] does for photos. The work itself is in [VideoCopy]. */
class Videos(private val context: Context) {
    private val originals = Originals(context)

    fun facts(uri: Uri): Facts = guard { open(uri) { FactsReader.read(Clip.read(it), originals.name(uri), ZoneId.systemDefault()) } }

    /** [identity] null means remove everything. With [onlyCamera], videos that weren't recorded by a camera are cleaned instead of disguised. */
    fun make(uri: Uri, key: Long, identity: Identity?, dates: DateMode, seed: Long, onlyCamera: Boolean = false, now: Instant = Instant.now(), by: Int = Faker.USUAL, step: (Float) -> Unit = {}): VideoOutput = guard {
        open(uri) { from ->
            // A copy takes as much room as the video. Leave some, because a full phone misbehaves.
            if (context.cacheDir.usableSpace < from.size() + SPARE) throw NotSafe(tr("There isn’t enough free space on your phone for a copy of this video."))
            val home = ZoneId.systemDefault()
            val clip = Clip.read(from)
            val who = identity?.takeIf { !onlyCamera || clip.fromCamera }
            val fake = who?.let { Faker.film(clip, key, home, LocalDateTime.ofInstant(originals.added(uri) ?: now, home), it, dates, seed, now, by) }
            val name = fake?.name ?: "video_%06d.mp4".format(Locale.ROOT, originals.number(seed, key))
            val file = Library(context).place(name)
            try {
                val made = FileChannel.open(file.toPath(), StandardOpenOption.CREATE_NEW, StandardOpenOption.READ, StandardOpenOption.WRITE)
                    .use { VideoCopy.make(from, it, fake?.label ?: Label(null, null, null, null, null), step) }
                VideoOutput(file, who, fake?.made, made.lost)
            } catch (e: Throwable) {
                file.parentFile?.deleteRecursively()
                throw e
            }
        }
    }

    private fun <T> guard(act: () -> T): T = try {
        act()
    } catch (e: NotSafe) {
        throw e
    } catch (e: BadVideo) {
        throw NotSafe(e.message!!, e)
    } catch (e: OutOfMemoryError) {
        throw NotSafe(tr("This video is too long for your phone’s free memory."), e)
    } catch (e: SecurityException) {
        throw NotSafe(tr("Careta isn’t allowed to open this video."), e)
    } catch (e: IOException) {
        throw NotSafe(tr("The video couldn’t be read, or your phone ran out of space."), e)
    }

    /** Videos are read here and there, not from start to end. Apps that only hand over a stream get it saved first. */
    private fun <T> open(uri: Uri, act: (FileChannel) -> T): T = descriptor(uri).use { d ->
        if (d.statSize >= 0) FileInputStream(d.fileDescriptor).channel.use(act) else {
            val file = Library(context).place("original")
            try {
                FileInputStream(d.fileDescriptor).use { i -> file.outputStream().use { i.copyTo(it, 1 shl 16) } }
                FileInputStream(file).channel.use(act)
            } finally { file.parentFile?.deleteRecursively() }
        }
    }

    private fun descriptor(uri: Uri): ParcelFileDescriptor = originals.first(uri) { context.contentResolver.openFileDescriptor(it, "r") } ?: throw IOException("Can't open the video")

    private companion object { const val SPARE = 200_000_000L }
}
