package app.careta.media

import app.careta.core.tr
import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.FileProvider
import app.careta.data.Folder
import app.careta.data.Settings
import java.io.File
import java.io.IOException
import java.util.UUID

enum class Access { ALL, SOME, NONE }

/** Something new in the collection, there since [added] in seconds. [watched] when it is in a folder the person chose. */
class Arrival(val id: Long, val watched: Boolean, val video: Boolean, val added: Long)

/** Reads and writes the phone's collection of photos and videos. */
class Library(private val context: Context) {
    private val resolver = context.contentResolver
    private val images: Uri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
    private val videos: Uri = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
    /** Photos and videos are numbered together. */
    private val both: Uri = MediaStore.Files.getContentUri("external")
    private val kind = MediaStore.Files.FileColumns.MEDIA_TYPE
    private val either = "$kind IN (${MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE}, ${MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO})"

    fun uri(id: Long, video: Boolean = false): Uri = ContentUris.withAppendedId(if (video) videos else images, id)

    fun newestId(): Long = resolver.query(both, arrayOf(MediaStore.MediaColumns._ID), either, null, "${MediaStore.MediaColumns._ID} DESC")
        ?.use { if (it.moveToFirst()) it.getLong(0) else 0 } ?: 0

    /** Photos and videos newer than [cursor], oldest first. */
    fun newSince(cursor: Long, wanted: Settings): List<Arrival> = resolver.query(
        both, arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.RELATIVE_PATH, kind, MediaStore.MediaColumns.DATE_ADDED),
        "${MediaStore.MediaColumns._ID} > ? AND $either", arrayOf("$cursor"), "${MediaStore.MediaColumns._ID} ASC",
    )?.use { c -> buildList { while (c.moveToNext()) add(Arrival(c.getLong(0), watched(c.getString(1) ?: "", wanted), c.getInt(2) == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO, c.getLong(3))) } } ?: emptyList()

    /** The folders with photos or videos in them and how many each has, the fullest first. */
    fun folders(): List<Pair<String, Int>> = (resolver.query(both, arrayOf(MediaStore.MediaColumns.RELATIVE_PATH), either, null, null)
        ?.use { c -> buildList { while (c.moveToNext()) c.getString(0)?.takeIf { it.length > 1 && it != ALBUM && it != FILMS }?.let(::add) } } ?: emptyList())
        .groupingBy { it }.eachCount().toList().sortedByDescending { it.second }

    fun recent(limit: Int): List<Long> = resolver.query(
        images, arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.RELATIVE_PATH), null, null, "${MediaStore.MediaColumns.DATE_ADDED} DESC",
    )?.use { c -> buildList { while (size < limit && c.moveToNext()) if (c.getString(1) != ALBUM) add(c.getLong(0)) } } ?: emptyList()

    fun exists(id: Long, video: Boolean = false) = resolver.query(uri(id, video), arrayOf(MediaStore.MediaColumns._ID), null, null, null)?.use { it.moveToFirst() } ?: false

    /** Those of [all] that aren't on the phone any more. Asking about each one takes long when there are many, so only what isn't in the whole list is looked for by itself: Android leaves out some that are there, such as those in the bin. */
    fun <T> gone(all: List<T>, id: (T) -> Long, video: (T) -> Boolean): List<T> = all.groupBy(video).flatMap { (films, some) ->
        val here = HashSet<Long>()
        if (some.size > 1) resolver.query(if (films) videos else images, arrayOf(MediaStore.MediaColumns._ID), null, null, null)?.use { while (it.moveToNext()) here += it.getLong(0) }
        some.filter { id(it) !in here && !exists(id(it), films) }
    }

    /** How long a video is, in seconds. */
    fun seconds(id: Long): Int? = runCatching { resolver.query(uri(id, true), arrayOf(MediaStore.MediaColumns.DURATION), null, null, null)?.use { if (it.moveToFirst() && !it.isNull(0)) ((it.getLong(0) + 500) / 1000).toInt() else null } }.getOrNull()

    fun save(o: Output): Long {
        val video = o is VideoOutput
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, o.name)
            put(MediaStore.MediaColumns.MIME_TYPE, o.mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, if (video) FILMS else ALBUM)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(if (video) videos else images, values) ?: throw IOException("Can't create the copy")
        try {
            (resolver.openOutputStream(uri) ?: throw IOException("Can't write the copy")).use(o::write)
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
        return ContentUris.parseId(uri)
    }

    /** Only ever called with ids of copies Careta made. */
    fun rename(id: Long, name: String, video: Boolean) =
        runCatching { resolver.update(uri(id, video), ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, name) }, null, null) }.isSuccess

    fun deleteCopy(id: Long, video: Boolean = false) = runCatching { resolver.delete(uri(id, video), null, null) }.isSuccess

    /**
     * Shares go through our own file, not the photo collection: Android blanks the location of collection photos
     * for most apps, which would remove the fake place.
     */
    fun shareable(o: Output): Uri = address(if (o is VideoOutput) o.file else place(o.name).apply { outputStream().use(o::write) })

    /** A copy that is already in the Safe album, to share as it is. */
    fun again(id: Long, video: Boolean, name: String): Uri = address(place(name).apply { (resolver.openInputStream(uri(id, video)) ?: throw IOException("Can't open the copy")).use { i -> outputStream().use(i::copyTo) } })

    fun shareable(made: File): Uri = address(made.copyTo(place(made.name)))

    private fun address(file: File) = FileProvider.getUriForFile(context, "${context.packageName}.files", file)

    /** Where to write a file called [name] that can be shared later. It is deleted after a day. */
    fun place(name: String) = File(File(context.cacheDir, "share/${UUID.randomUUID()}").apply { mkdirs() }, name)

    /** Puts a finished document in Download/Safe, where it stays until the person deletes it. Returns where it is and the name it got. */
    fun keep(made: File, mime: String): Pair<Uri, String> {
        val downloads = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        val uri = resolver.insert(downloads, ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, made.name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, DOCUMENTS)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }) ?: throw IOException(tr("Can’t save in Download"))
        try {
            (resolver.openOutputStream(uri) ?: throw IOException(tr("Can’t save in Download"))).use { o -> made.inputStream().use { it.copyTo(o) } }
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
        // Android adds a number when the name is taken.
        val name = resolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
        return uri to (name ?: made.name)
    }

    fun clearShared(olderThan: Long) {
        File(context.cacheDir, "share").listFiles()?.filter { it.lastModified() < olderThan }?.forEach { it.deleteRecursively() }
    }

    fun access(): Access {
        fun has(p: String) = context.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
        return when {
            Build.VERSION.SDK_INT < 33 -> if (has(Manifest.permission.READ_EXTERNAL_STORAGE)) Access.ALL else Access.NONE
            has(Manifest.permission.READ_MEDIA_IMAGES) -> Access.ALL
            Build.VERSION.SDK_INT >= 34 && has(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) -> Access.SOME
            else -> Access.NONE
        }
    }

    /** Whether Careta can notice new videos. Sharing or scanning one doesn't need this. */
    fun seesVideos() = context.checkSelfPermission(if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_VIDEO else Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    companion object {
        const val ALBUM = "Pictures/Safe/"
        /** The folder where every version of Android lets apps put videos. */
        const val FILMS = "Movies/Safe/"
        const val DOCUMENTS = "Download/Safe/"

        fun folderOf(path: String): Folder? = when {
            path == ALBUM || path == FILMS -> null
            path.contains("screenshot", ignoreCase = true) -> Folder.SCREENSHOTS
            // Some cameras, such as the one that comes with plain Android, save straight into Pictures and Movies.
            path.startsWith("DCIM/") || path == "Pictures/" || path == "Movies/" || path.contains("/camera/", ignoreCase = true) -> Folder.CAMERA
            path.startsWith("Download/") -> Folder.DOWNLOADS
            else -> null
        }

        /** Whether new things in [path] get a copy. Never those in Careta's own folders, or each copy would get another one. */
        fun watched(path: String, s: Settings) = !path.startsWith(ALBUM) && !path.startsWith(FILMS) && (folderOf(path) in s.folders || s.own.any { path.startsWith(it, ignoreCase = true) })

        val permissions: Array<String> = buildList {
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.READ_MEDIA_IMAGES) else add(Manifest.permission.READ_EXTERNAL_STORAGE)
            add(Manifest.permission.ACCESS_MEDIA_LOCATION)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }.toTypedArray()
    }
}
