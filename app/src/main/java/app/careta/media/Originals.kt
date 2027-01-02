package app.careta.media

import app.careta.core.Kind
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import android.provider.OpenableColumns
import app.careta.core.Format
import app.careta.core.mix
import java.io.IOException
import java.time.Instant

/** What Careta asks Android about a file someone chose, whether it is a photo or a video. */
class Originals(context: Context) {
    private val resolver = context.contentResolver

    /** Opens the unredacted original where Android allows it, otherwise whatever we may read. */
    fun <T : Any> first(uri: Uri, open: (Uri) -> T?): T? {
        if (uri.authority == MediaStore.AUTHORITY) {
            try {
                open(MediaStore.setRequireOriginal(uri))?.let { return it }
            } catch (_: SecurityException) {
            } catch (_: UnsupportedOperationException) {
            } catch (_: IOException) {
            }
        }
        return open(uri)
    }

    fun isVideo(uri: Uri) = kind(uri) == Kind.VIDEO

    /** Some apps don't say what a file is, so then its start is read. */
    fun kind(uri: Uri): Kind? = runCatching {
        Kind.of(resolver.getType(uri)) { resolver.openInputStream(uri)!!.use { i -> ByteArray(Kind.HEAD).let { b -> var n = 0; while (n < b.size) { val r = i.read(b, n, b.size - n); if (r < 0) break; n += r }; b.copyOf(n) } } }
    }.getOrNull()

    /**
     * Whether its preview may be shown. Android draws those of its own photo collection outside Careta, but a photo that another app
     * shares is drawn in here, so it has to be of a kind Careta opens.
     */
    fun showable(uri: Uri): Boolean = uri.authority == MediaStore.AUTHORITY || isVideo(uri) || resolver.openInputStream(uri)?.use(Format::of) != null

    fun name(uri: Uri): String =
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } ?: ""

    fun added(uri: Uri): Instant? = runCatching {
        resolver.query(uri, arrayOf(MediaStore.MediaColumns.DATE_ADDED), null, null, null)?.use {
            if (it.moveToFirst()) it.getLong(0).takeIf { s -> s > 0 }?.let(Instant::ofEpochSecond) else null
        }
    }.getOrNull()

    /** For names that say nothing. */
    fun number(seed: Long, key: Long) = 1 + Math.floorMod(mix(seed, key, 99), 999_999)

    companion object {
        /** The number of a file in the phone's collection, or null when it comes from somewhere else: other apps number their files too. */
        fun id(uri: Uri): Long? = if (uri.authority in listOf(MediaStore.AUTHORITY, "com.android.providers.media.documents") && "picker" !in uri.pathSegments) digits(uri) else null

        private fun digits(uri: Uri) = uri.lastPathSegment?.substringAfterLast(':')?.toLongOrNull()

        /** The number the photo collection gives a file, so it tells the same story wherever it goes and however it was chosen. */
        fun key(uri: Uri): Long = digits(uri) ?: uri.toString().hashCode().toLong()
    }
}
