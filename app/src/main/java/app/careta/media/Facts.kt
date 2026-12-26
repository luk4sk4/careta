package app.careta.media

import androidx.exifinterface.media.ExifInterface
import app.careta.core.Source
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

enum class LeakKind { PLACE, TIME, PHONE, THUMBNAIL, NAME, EDITS }
data class Leak(val kind: LeakKind, val title: String, val detail: String)

/** What a photo's metadata says, in the form the screens show it. */
data class Facts(
    val phone: String?, val lat: Double?, val lon: Double?, val taken: LocalDateTime?, val lens: String?,
    val width: Int, val height: Int, val name: String, val thumbnail: Boolean, val leaks: List<Leak>,
)

object FactsReader {
    private val stamp = DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss", Locale.ROOT)
    private val shown = DateTimeFormatter.ofPattern("d MMMM yyyy, HH:mm:ss", Locale.ENGLISH)

    fun taken(e: ExifInterface): LocalDateTime? =
        (e.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL) ?: e.getAttribute(ExifInterface.TAG_DATETIME))
            ?.let { runCatching { LocalDateTime.parse(it.trim(), stamp) }.getOrNull() }

    fun coordinates(e: ExifInterface): Pair<Double, Double>? =
        e.latLong?.takeIf { it[0] != 0.0 || it[1] != 0.0 }?.let { it[0] to it[1] }

    fun source(e: ExifInterface, width: Int, height: Int, key: Long, fallback: LocalDateTime): Source {
        val at = coordinates(e)
        return Source(
            width, height,
            e.getAttributeInt(ExifInterface.TAG_ORIENTATION, 1).takeIf { it in 1..8 } ?: 1,
            taken(e) ?: fallback,
            !e.getAttribute(ExifInterface.TAG_MAKE).isNullOrBlank() || !e.getAttribute(ExifInterface.TAG_MODEL).isNullOrBlank(),
            at?.first, at?.second,
            e.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, 0.0).takeIf { it > 0 },
            e.getAttributeInt(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, 0).takeIf { it > 0 },
            key,
        )
    }

    fun read(e: ExifInterface, width: Int, height: Int, name: String): Facts {
        fun text(tag: String) = e.getAttribute(tag)?.trim()?.takeIf { it.isNotEmpty() }
        val model = text(ExifInterface.TAG_MODEL)
        val phone = listOfNotNull(text(ExifInterface.TAG_MAKE)?.replaceFirstChar(Char::uppercase)?.takeIf { model?.startsWith(it, true) != true }, model)
            .joinToString(" ").ifEmpty { null }
        val at = coordinates(e)
        val taken = taken(e)
        val f = e.getAttributeDouble(ExifInterface.TAG_F_NUMBER, 0.0)
        val mm = e.getAttributeInt(ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, 0)
        val lens = listOfNotNull(if (mm > 0) "$mm mm" else null, if (f > 0) "f/${"%.2f".format(Locale.ROOT, f).trimEnd('0').trimEnd('.')}" else null)
            .joinToString(", ").ifEmpty { null }

        val leaks = buildList {
            if (at != null) add(Leak(LeakKind.PLACE, "Where you were", "%.5f, %.5f. That’s usually exact to a few metres.".format(Locale.ROOT, at.first, at.second)))
            if (taken != null) add(Leak(LeakKind.TIME, "When you were there", taken.format(shown)))
            if (phone != null) add(Leak(LeakKind.PHONE, "Which phone you own", phone + (text(ExifInterface.TAG_SOFTWARE)?.let { ", with software $it" } ?: "")))
            val owner = listOfNotNull(text(ExifInterface.TAG_ARTIST), text(ExifInterface.TAG_COPYRIGHT), text(ExifInterface.TAG_CAMERA_OWNER_NAME)).distinct()
            if (owner.isNotEmpty()) add(Leak(LeakKind.NAME, "Who took it", owner.joinToString(", ")))
            val serial = listOfNotNull(text(ExifInterface.TAG_BODY_SERIAL_NUMBER), text(ExifInterface.TAG_LENS_SERIAL_NUMBER), text(ExifInterface.TAG_IMAGE_UNIQUE_ID))
            if (serial.isNotEmpty()) add(Leak(LeakKind.PHONE, "A number that links your photos", serial.first()))
            if (e.hasThumbnail()) add(thumbnailLeak(e, width, height))
            if (e.getAttributeBytes(ExifInterface.TAG_XMP)?.isNotEmpty() == true) add(Leak(LeakKind.EDITS, "How it was edited", "It holds extra notes written by your camera or an editing app"))
        }
        return Facts(phone, at?.first, at?.second, taken, lens, width, height, name, e.hasThumbnail(), leaks)
    }

    private fun thumbnailLeak(e: ExifInterface, width: Int, height: Int): Leak {
        val small = runCatching { e.thumbnailBitmap }.getOrNull()
        fun ratio(w: Int, h: Int) = maxOf(w, h).toDouble() / minOf(w, h).coerceAtLeast(1)
        val differs = small != null && abs(ratio(small.width, small.height) - ratio(width, height)) > 0.08
        return if (differs) Leak(LeakKind.THUMBNAIL, "What you cropped out", "The hidden thumbnail has a different shape, so it may show the whole photo")
        else Leak(LeakKind.THUMBNAIL, "A hidden small copy", "Some apps leave the old picture here after you edit a photo")
    }

    fun megapixels(w: Int, h: Int) = (w.toLong() * h / 1_000_000.0).roundToInt()
}
