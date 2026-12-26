package app.careta.media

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
import java.io.File
import java.io.IOException
import java.util.UUID

enum class Access { ALL, SOME, NONE }

/** Reads and writes the phone's photo collection. */
class Library(private val context: Context) {
    private val resolver = context.contentResolver
    private val images: Uri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI

    fun uri(id: Long): Uri = ContentUris.withAppendedId(images, id)

    fun newestId(): Long = resolver.query(images, arrayOf(MediaStore.MediaColumns._ID), null, null, "${MediaStore.MediaColumns._ID} DESC")
        ?.use { if (it.moveToFirst()) it.getLong(0) else 0 } ?: 0

    /** Photos newer than [cursor], oldest first, each with whether it is in a watched folder. */
    fun newSince(cursor: Long, folders: Set<Folder>): List<Pair<Long, Boolean>> = resolver.query(
        images, arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.RELATIVE_PATH),
        "${MediaStore.MediaColumns._ID} > ?", arrayOf("$cursor"), "${MediaStore.MediaColumns._ID} ASC",
    )?.use { c -> buildList { while (c.moveToNext()) add(c.getLong(0) to (folderOf(c.getString(1) ?: "") in folders)) } } ?: emptyList()

    fun recent(limit: Int): List<Long> = resolver.query(
        images, arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.RELATIVE_PATH), null, null, "${MediaStore.MediaColumns.DATE_ADDED} DESC",
    )?.use { c -> buildList { while (size < limit && c.moveToNext()) if (c.getString(1) != ALBUM) add(c.getLong(0)) } } ?: emptyList()

    fun exists(id: Long) = resolver.query(uri(id), arrayOf(MediaStore.MediaColumns._ID), null, null, null)?.use { it.moveToFirst() } ?: false

    fun save(o: Output): Long {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, o.name)
            put(MediaStore.MediaColumns.MIME_TYPE, o.mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, ALBUM)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(images, values) ?: throw IOException("Can't create the copy")
        try {
            (resolver.openOutputStream(uri) ?: throw IOException("Can't write the copy")).use { it.write(o.bytes) }
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
        return ContentUris.parseId(uri)
    }

    /** Only ever called with ids of copies Careta made. */
    fun deleteCopy(id: Long) = runCatching { resolver.delete(uri(id), null, null) }.isSuccess

    /**
     * Shares go through our own file, not the photo collection: Android blanks the location of collection photos
     * for most apps, which would remove the fake place.
     */
    fun shareable(o: Output): Uri {
        val dir = File(context.cacheDir, "share/${UUID.randomUUID()}").apply { mkdirs() }
        val file = File(dir, o.name).apply { writeBytes(o.bytes) }
        return FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    }

    fun shareable(made: File): Uri {
        val dir = File(context.cacheDir, "share/${UUID.randomUUID()}").apply { mkdirs() }
        return FileProvider.getUriForFile(context, "${context.packageName}.files", made.copyTo(File(dir, made.name)))
    }

    /** Puts a finished document in Download/Safe, where it stays until the person deletes it. Returns where it is and the name it got. */
    fun keep(made: File, mime: String): Pair<Uri, String> {
        val downloads = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        val uri = resolver.insert(downloads, ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, made.name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, DOCUMENTS)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }) ?: throw IOException("Can’t save in Download")
        try {
            (resolver.openOutputStream(uri) ?: throw IOException("Can’t save in Download")).use { o -> made.inputStream().use { it.copyTo(o) } }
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

    companion object {
        const val ALBUM = "Pictures/Safe/"
        const val DOCUMENTS = "Download/Safe/"

        fun folderOf(path: String): Folder? = when {
            path == ALBUM -> null
            path.contains("screenshot", ignoreCase = true) -> Folder.SCREENSHOTS
            path.startsWith("DCIM/") -> Folder.CAMERA
            path.startsWith("Download/") -> Folder.DOWNLOADS
            else -> null
        }

        val permissions: Array<String> = buildList {
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.READ_MEDIA_IMAGES) else add(Manifest.permission.READ_EXTERNAL_STORAGE)
            add(Manifest.permission.ACCESS_MEDIA_LOCATION)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }.toTypedArray()
    }
}
