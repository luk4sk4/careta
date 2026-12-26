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

enum class LeakKind { PLACE, TIME, PHONE, THUMBNAIL, FILM, NAME, EDITS, SEEN }
data class Leak(val kind: LeakKind, val title: String, val detail: String)

/** What the metadata of a photo or video says, in the form the screens show it. */
data class Facts(
    val phone: String?, val lat: Double?, val lon: Double?, val taken: LocalDateTime?, val lens: String?,
    val width: Int, val height: Int, val name: String, val thumbnail: Boolean, val leaks: List<Leak>,
    /** Only videos have a length. */
    val seconds: Double? = null,
)

object FactsReader {
    private val stamp = DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss", Locale.ROOT)
    private val shown get() = spoken("d MMMM yyyy, HH:mm:ss")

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
            if (at != null) add(Leak(LeakKind.PLACE, tr("Where you were"), tr("%.5f, %.5f. That’s usually exact to a few metres.").format(Locale.ROOT, at.first, at.second)))
            else if (hidden.country != null) add(Leak(LeakKind.PLACE, tr("Which country you were in"), tr("The phone noted the country of your mobile network: {0}. It does that even with location turned off.", Locale("", hidden.country).getDisplayCountry(language))))
            if (taken != null) add(Leak(LeakKind.TIME, tr("When you were there"), taken.format(shown)))
            hidden.film?.let { v ->
                val long = "%.1f".format(Locale.ROOT, v.seconds)
                add(Leak(LeakKind.FILM, tr("A hidden video"), if (v.sound) tr("{0} seconds of video with sound are inside, from around the moment you took it. What people said may be in there.", long) else tr("{0} seconds of video are inside, from around the moment you took it.", long)))
            }
            if (hidden.other) add(Leak(LeakKind.THUMBNAIL, tr("Another whole photo"), tr("There’s a second picture inside, usually the one from before the background was blurred or the photo was edited")))
            if (phone != null) add(Leak(LeakKind.PHONE, tr("Which phone you own"), phone + (text(ExifInterface.TAG_SOFTWARE)?.let { tr(", with software {0}", it) } ?: "")))
            val owner = listOfNotNull(text(ExifInterface.TAG_ARTIST), text(ExifInterface.TAG_COPYRIGHT), text(ExifInterface.TAG_CAMERA_OWNER_NAME)).distinct()
            if (owner.isNotEmpty()) add(Leak(LeakKind.NAME, tr("Who took it"), owner.joinToString(", ")))
            val serial = listOfNotNull(text(ExifInterface.TAG_BODY_SERIAL_NUMBER), text(ExifInterface.TAG_LENS_SERIAL_NUMBER), text(ExifInterface.TAG_IMAGE_UNIQUE_ID))
            if (serial.isNotEmpty()) add(Leak(LeakKind.PHONE, tr("A number that links your photos"), serial.first()))
            if (e.hasThumbnail()) add(thumbnailLeak(e, width, height))
            if (hidden.notes || e.getAttributeBytes(ExifInterface.TAG_XMP)?.takeIf { it.isNotEmpty() && !BrightMap.harmless(String(it, Charsets.UTF_8)) } != null) add(Leak(LeakKind.EDITS, tr("How it was edited"), tr("It holds extra notes written by your camera or an editing app")))
        }
        return Facts(phone, at?.first, at?.second, taken, lens, width, height, name, e.hasThumbnail(), leaks)
    }

    /** For a video. [home] turns its time, which is in UTC, into the person's. */
    fun read(c: Clip, name: String, home: ZoneId): Facts {
        val made = c.made?.let { LocalDateTime.ofInstant(it, home) }
        val leaks = buildList {
            if (c.lat != null && c.lon != null) add(Leak(LeakKind.PLACE, tr("Where you were"), tr("%.4f, %.4f. That’s usually exact to a few metres.").format(Locale.ROOT, c.lat, c.lon)))
            if (made != null) add(Leak(LeakKind.TIME, tr("When you were there"), made.format(shown) + (c.notes.entries.firstOrNull { it.key.endsWith("utc_offset") }?.let { tr(", time zone UTC{0}", it.value) } ?: "")))
            if (c.phone != null) add(Leak(LeakKind.PHONE, tr("Which phone you own"), c.phone + (c.software?.let { tr(", with {0}", it) } ?: "")))
            else if (c.software != null) add(Leak(LeakKind.PHONE, tr("What made it"), c.software))
            if (c.owner != null && c.phone?.let { c.owner.endsWith(it) } != true) add(Leak(LeakKind.NAME, tr("Who made it"), c.owner))
            if (c.trimmed >= 0.1) add(Leak(LeakKind.THUMBNAIL, tr("What you trimmed off"), tr("%.1f seconds you cut are still in the file").format(Locale.ROOT, c.trimmed)))
            if (c.tracks.isNotEmpty()) add(Leak(LeakKind.EDITS, tr("Hidden tracks"), if (c.tracks.size == 1) tr("Next to picture and sound there is 1 more track. Phones and action cameras record movement or a route there.") else tr("Next to picture and sound there are {0} more tracks. Phones and action cameras record movement or a route there.", c.tracks.size)))
            val rest = c.notes.keys.filter { it !in PLAIN && !it.endsWith("utc_offset") }
            if (rest.isNotEmpty() || c.loose > 0) add(Leak(LeakKind.EDITS, tr("Notes left by apps"), tr("It holds extra notes written by your camera or an editing app")))
        }
        return Facts(c.phone, c.lat, c.lon, made, null, c.width, c.height, name, false, leaks, c.seconds)
    }

    /** Labels that are the same in every video. */
    private val PLAIN = setOf("SDLN", "smrd", "name", "com.android.capture.fps", "major_brand", "minor_version", "compatible_brands")

    private fun thumbnailLeak(e: ExifInterface, width: Int, height: Int): Leak {
        val small = runCatching { e.thumbnailBitmap }.getOrNull()
        fun ratio(w: Int, h: Int) = maxOf(w, h).toDouble() / minOf(w, h).coerceAtLeast(1)
        val differs = small != null && abs(ratio(small.width, small.height) - ratio(width, height)) > 0.08
        return if (differs) Leak(LeakKind.THUMBNAIL, tr("What you cropped out"), tr("The hidden thumbnail has a different shape, so it may show the whole photo"))
        else Leak(LeakKind.THUMBNAIL, tr("A hidden small copy"), tr("Some apps leave the old picture here after you edit a photo"))
    }

    fun megapixels(w: Int, h: Int) = (w.toLong() * h / 1_000_000.0).roundToInt()
}
