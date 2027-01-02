package app.careta

import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.os.ParcelFileDescriptor
import app.careta.core.ExifWriter
import app.careta.core.Jpeg
import app.careta.core.Tag
import java.io.ByteArrayOutputStream
import java.io.File

/** Strings that would identify the real owner. None may appear anywhere in a copy. */
val SECRETS = listOf("Pixel 7", "Google", "SERIAL-9931", "Lucia Real", "MAKERNOTE-SECRET", "xmp-edit-history", "comment-secret", "motion-video-secret", "HDR+ 1.0.5", "2026:12:24 14:32:07", "PXL_")
const val REAL_LAT = 39.4621
const val REAL_LON = -0.3744

fun scene(w: Int, h: Int, shade: Int = 0): Bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also {
    val c = Canvas(it); val p = Paint(Paint.ANTI_ALIAS_FLAG)
    fun box(color: Long, l: Float, t: Float, r: Float, b: Float) { p.color = color.toInt(); c.drawRect(l * w, t * h, r * w, b * h, p) }
    c.drawColor(if (shade % 2 == 0) 0xFFA9D3F2.toInt() else 0xFFC98A5B.toInt())
    if (shade % 2 == 0) {
        box(0xFFF2654A, .04f, .22f, .32f, 1f); box(0xFFF7C02D, .32f, .36f, .58f, 1f); box(0xFFF5A3BE, .58f, .14f, .94f, 1f)
        for (x in listOf(.10f, .20f, .38f, .47f, .65f, .80f)) for (y in listOf(.45f, .62f)) box(0xFF14213A, x, y, x + .06f, y + .1f)
    } else { p.color = Color.WHITE; c.drawCircle(w / 2f, h / 2f, h * .34f, p); p.color = 0xFF6B3E26.toInt(); c.drawCircle(w / 2f, h / 2f, h * .23f, p) }
}

fun Bitmap.jpeg(q: Int = 90) = ByteArrayOutputStream().also { compress(Bitmap.CompressFormat.JPEG, q, it) }.toByteArray()

/** A photo as a phone would leave it, with every kind of hidden data we know about. */
fun nastyPhoto(w: Int = 4080, h: Int = 3072, orientation: Int = 6, stamp: String = "2026:12:24 14:32:07"): ByteArray {
    val thumb = scene(400, 400).jpeg(60)
    val tiff = ExifWriter.tiff(
        listOf(Tag.ascii(0x010F, "Google"), Tag.ascii(0x0110, "Pixel 7"), Tag.short(0x0112, orientation), Tag.ascii(0x0131, "HDR+ 1.0.5"), Tag.ascii(0x0132, stamp), Tag.ascii(0x013B, "Lucia Real")),
        listOf(
            Tag.rational(0x829A, 1L to 250L), Tag.short(0x8827, 64), Tag.ascii(0x9003, stamp), Tag.undefined(0x927C, "MAKERNOTE-SECRET".toByteArray()),
            Tag.ascii(0xA431, "SERIAL-9931"), Tag.decimal(0x829D, 1.85), Tag.short(0xA405, 25),
        ),
        listOf(Tag.ascii(1, "N"), Tag.degrees(2, REAL_LAT, 10_000), Tag.ascii(3, "W"), Tag.degrees(4, -REAL_LON, 10_000)), thumb,
    )
    fun segment(marker: Int, body: ByteArray) = byteArrayOf(-1, marker.toByte(), ((body.size + 2) shr 8).toByte(), (body.size + 2).toByte()) + body
    val withExif = Jpeg.rebuild(scene(w, h).jpeg(), tiff)
    val xmp = segment(0xE1, "http://ns.adobe.com/xap/1.0/\u0000<x:xmpmeta xmlns:x='adobe:ns:meta/'>xmp-edit-history</x:xmpmeta>".toByteArray())
    val comment = segment(0xFE, "comment-secret".toByteArray())
    val firstEnd = Jpeg.segments(withExif).first().end
    return withExif.copyOf(firstEnd) + xmp + comment + withExif.copyOfRange(firstEnd, withExif.size) + "motion-video-secret".toByteArray()
}

/** Seconds, as Android counts when something arrived. */
private const val LONG_AGO = 1_780_000_000L

/** Stands in for Android's collection of photos and videos. Like the real one, it only finds a video under the address of videos. */
class FakeMedia : ContentProvider() {
    class Row(val id: Long, var name: String, var path: String, val mime: String, val file: File, var pending: Boolean = false, val added: Long = LONG_AGO, val millis: Long? = null)

    val rows = sortedMapOf<Long, Row>()
    private var next = 100L

    fun add(name: String, path: String, bytes: ByteArray, mime: String = "image/jpeg", added: Long = LONG_AGO, millis: Long? = null): Long {
        val id = next++
        rows[id] = Row(id, name, path, mime, File.createTempFile("media", null).apply { writeBytes(bytes) }, added = added, millis = millis)
        return id
    }

    private fun id(uri: Uri) = uri.lastPathSegment?.toLongOrNull()
    override fun onCreate() = true
    private fun Row.isIn(uri: Uri) = "video" !in uri.pathSegments && "images" !in uri.pathSegments || mime.startsWith("video/") == ("video" in uri.pathSegments)
    private fun row(uri: Uri) = rows[id(uri)]?.takeIf { it.isIn(uri) }
    override fun getType(uri: Uri) = row(uri)?.mime

    /** What the person threw away in their gallery. Android only tells about it when asked for it by its number. */
    val bin = mutableSetOf<Long>()
    /** How many times somebody looked in the collection. */
    var asked = 0

    override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, sort: String?): Cursor {
        asked++; val cols = projection!!
        val from = if (args != null) args[0].toLong() else Long.MIN_VALUE
        var found = rows.values.filter { !it.pending && it.id > from && it.isIn(uri) && (if (id(uri) == null) it.id !in bin else id(uri) == it.id) }
        if (sort?.endsWith("DESC") == true) found = found.reversed()
        return MatrixCursor(cols).apply {
            for (r in found) addRow(cols.map { when (it) { "_id" -> r.id; "relative_path" -> r.path; "_display_name" -> r.name; "date_added" -> r.added; "duration" -> r.millis; "media_type" -> if (r.mime.startsWith("video/")) 3 else 1; else -> null } })
        }
    }

    override fun insert(uri: Uri, v: ContentValues?): Uri {
        val wanted = v!!.getAsString("_display_name"); val path = v.getAsString("relative_path")
        // Like Android, it never lets two files share a name.
        val name = if (rows.values.none { it.name == wanted && it.path == path }) wanted else wanted.substringBeforeLast('.') + " (1)." + wanted.substringAfterLast('.')
        val id = add(name, path, ByteArray(0), v.getAsString("mime_type"), System.currentTimeMillis() / 1000)
        rows[id]!!.pending = true
        return ContentUris.withAppendedId(uri, id)
    }

    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<String>?): Int {
        val r = row(uri)!!; v!!.getAsString("_display_name")?.let { r.name = it }; if (v.containsKey("is_pending")) r.pending = false; return 1
    }
    override fun delete(uri: Uri, s: String?, a: Array<String>?): Int = if (row(uri) != null) { rows.remove(id(uri)); 1 } else 0
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor =
        ParcelFileDescriptor.open((row(uri) ?: throw java.io.FileNotFoundException()).file, ParcelFileDescriptor.parseMode(mode))
}
