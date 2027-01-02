package app.careta.media

import app.careta.core.language
import app.careta.core.spoken
import app.careta.core.tr
import androidx.exifinterface.media.ExifInterface
import app.careta.core.BrightMap
import app.careta.core.Clip
import app.careta.core.Hidden
import app.careta.core.Source
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

enum class LeakKind { PLACE, TIME, PHONE, THUMBNAIL, FILM, NAME, EDITS }
/** One thing a file says about somebody: [what] it is, in a word, and the [value] it has. */
data class Leak(val kind: LeakKind, val what: String, val value: String)

/** What the metadata of a photo or video says, in the form the screens show it. */
data class Facts(
    val phone: String?, val lat: Double?, val lon: Double?, val taken: LocalDateTime?, val lens: String?,
    val width: Int, val height: Int, val name: String, val thumbnail: Boolean, val leaks: List<Leak>,
    /** Only videos have a length. */
    val seconds: Double? = null,
)

object FactsReader {
    private val stamp = DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss", Locale.ROOT)
    private val shown get() = spoken("d MMM yyyy, H:mm")

    fun taken(e: ExifInterface): LocalDateTime? =
        (e.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL) ?: e.getAttribute(ExifInterface.TAG_DATETIME))
            ?.let { runCatching { LocalDateTime.parse(it.trim(), stamp) }.getOrNull() }

    fun coordinates(e: ExifInterface): Pair<Double, Double>? =
        e.latLong?.takeIf { it[0] != 0.0 || it[1] != 0.0 }?.let { it[0] to it[1] }

    fun source(e: ExifInterface, orientation: Int, width: Int, height: Int, key: Long, fallback: LocalDateTime): Source {
        val at = coordinates(e)
        return Source(
            width, height,
            orientation,
            taken(e) ?: fallback,
            !e.getAttribute(ExifInterface.TAG_MAKE).isNullOrBlank() || !e.getAttribute(ExifInterface.TAG_MODEL).isNullOrBlank(),
            at?.first, at?.second,
            e.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, 0.0).takeIf { it > 0 },
            e.getAttributeInt(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, 0).takeIf { it > 0 },
            key, e.getAttribute(ExifInterface.TAG_MODEL)?.trim(),
        )
    }

    /** [home] turns times in UTC into the person's. */
    fun read(e: ExifInterface, hidden: Hidden, width: Int, height: Int, name: String, home: ZoneId): Facts {
        fun text(tag: String) = e.getAttribute(tag)?.trim()?.takeIf { it.isNotEmpty() }
        val model = text(ExifInterface.TAG_MODEL)
        val phone = listOfNotNull(text(ExifInterface.TAG_MAKE)?.replaceFirstChar(Char::uppercase)?.takeIf { model?.startsWith(it, true) != true }, model)
            .joinToString(" ").ifEmpty { null }
        val at = coordinates(e)
        val taken = taken(e) ?: hidden.made?.let { LocalDateTime.ofInstant(it, home) }
        val f = e.getAttributeDouble(ExifInterface.TAG_F_NUMBER, 0.0)
        val mm = e.getAttributeInt(ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, 0)
        val lens = listOfNotNull(if (mm > 0) "$mm mm" else null, if (f > 0) "f/${"%.2f".format(Locale.ROOT, f).trimEnd('0').trimEnd('.')}" else null)
            .joinToString(", ").ifEmpty { null }

        val leaks = buildList {
            if (at != null) add(Leak(LeakKind.PLACE, tr("Place"), "%.4f, %.4f".format(Locale.ROOT, at.first, at.second)))
            else if (hidden.country != null) add(Leak(LeakKind.PLACE, tr("Country"), Locale("", hidden.country).getDisplayCountry(language)))
            if (taken != null) add(Leak(LeakKind.TIME, tr("Date"), taken.format(shown)))
            hidden.film?.let { v ->
                val long = "%.1f".format(Locale.ROOT, v.seconds)
                add(Leak(LeakKind.FILM, tr("Inside"), if (v.sound) tr("{0} s of video, with sound", long) else tr("{0} s of video", long)))
            }
            if (hidden.other) add(Leak(LeakKind.THUMBNAIL, tr("Inside"), tr("Another whole photo, maybe from before an edit")))
            if (phone != null) add(Leak(LeakKind.PHONE, tr("Phone"), listOfNotNull(phone, text(ExifInterface.TAG_SOFTWARE)).joinToString(", ")))
            val owner = listOfNotNull(text(ExifInterface.TAG_ARTIST), text(ExifInterface.TAG_COPYRIGHT), text(ExifInterface.TAG_CAMERA_OWNER_NAME)).distinct()
            if (owner.isNotEmpty()) add(Leak(LeakKind.NAME, tr("Author"), owner.joinToString(", ")))
            val serial = listOfNotNull(text(ExifInterface.TAG_BODY_SERIAL_NUMBER), text(ExifInterface.TAG_LENS_SERIAL_NUMBER), text(ExifInterface.TAG_IMAGE_UNIQUE_ID))
            if (serial.isNotEmpty()) add(Leak(LeakKind.PHONE, tr("Serial number"), serial.first()))
            if (e.hasThumbnail()) add(thumbnailLeak(e, width, height))
            if (hidden.notes || e.getAttributeBytes(ExifInterface.TAG_XMP)?.takeIf { it.isNotEmpty() && !BrightMap.harmless(String(it, Charsets.UTF_8)) } != null) add(Leak(LeakKind.EDITS, tr("Notes"), tr("From your camera or an editing app")))
        }
        return Facts(phone, at?.first, at?.second, taken, lens, width, height, name, e.hasThumbnail(), leaks)
    }

    /** For a video. [home] turns its time, which is in UTC, into the person's. */
    fun read(c: Clip, name: String, home: ZoneId): Facts {
        val made = c.made?.let { LocalDateTime.ofInstant(it, home) }
        val leaks = buildList {
            if (c.lat != null && c.lon != null) add(Leak(LeakKind.PLACE, tr("Place"), "%.4f, %.4f".format(Locale.ROOT, c.lat, c.lon)))
            if (made != null) add(Leak(LeakKind.TIME, tr("Date"), made.format(shown) + (c.notes.entries.firstOrNull { it.key.endsWith("utc_offset") }?.let { ", UTC${it.value}" } ?: "")))
            if (c.phone != null) add(Leak(LeakKind.PHONE, tr("Phone"), listOfNotNull(c.phone, c.software).joinToString(", ")))
            else if (c.software != null) add(Leak(LeakKind.PHONE, tr("Program"), c.software))
            if (c.owner != null && c.phone?.let { c.owner.endsWith(it) } != true) add(Leak(LeakKind.NAME, tr("Author"), c.owner))
            if (c.trimmed >= 0.1) add(Leak(LeakKind.THUMBNAIL, tr("Inside"), tr("{0} s you trimmed off", "%.1f".format(Locale.ROOT, c.trimmed))))
            if (c.tracks.isNotEmpty()) add(Leak(LeakKind.EDITS, tr("Inside"), if (c.tracks.size == 1) tr("1 hidden track, maybe your route") else tr("{0} hidden tracks, maybe your route", c.tracks.size)))
            val rest = c.notes.keys.filter { it !in PLAIN && !it.endsWith("utc_offset") }
            if (rest.isNotEmpty() || c.loose > 0) add(Leak(LeakKind.EDITS, tr("Notes"), tr("From your camera or an editing app")))
        }
        return Facts(c.phone, c.lat, c.lon, made, null, c.width, c.height, name, false, leaks, c.seconds)
    }

    /** Labels that are the same in every video. */
    private val PLAIN = setOf("SDLN", "smrd", "name", "com.android.capture.fps", "major_brand", "minor_version", "compatible_brands")

    private fun thumbnailLeak(e: ExifInterface, width: Int, height: Int): Leak {
        val small = runCatching { e.thumbnailBitmap }.getOrNull()
        fun ratio(w: Int, h: Int) = maxOf(w, h).toDouble() / minOf(w, h).coerceAtLeast(1)
        val differs = small != null && abs(ratio(small.width, small.height) - ratio(width, height)) > 0.08
        return if (differs) Leak(LeakKind.THUMBNAIL, tr("Inside"), tr("What you cropped out"))
        else Leak(LeakKind.THUMBNAIL, tr("Inside"), tr("A small copy, maybe from before an edit"))
    }

    fun megapixels(w: Int, h: Int) = (w.toLong() * h / 1_000_000.0).roundToInt()
}
