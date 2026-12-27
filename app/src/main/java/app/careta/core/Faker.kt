package app.careta.core

import kotlinx.serialization.Serializable
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.random.Random

@Serializable
enum class DateMode { KEEP, SHIFT, REMOVE }

/** The few things a fake needs to know about the real photo. Nothing here is copied except exposure and rotation. */
data class Source(
    val width: Int, val height: Int, val orientation: Int, val taken: LocalDateTime,
    val fromCamera: Boolean, val lat: Double?, val lon: Double?,
    val exposure: Double?, val iso: Int?, val key: Long,
    /** Only so the phone of an older photo isn't by chance the real one. */
    val model: String? = null,
)

data class Fake(
    val phone: Phone, val width: Int, val height: Int,
    /** Turn the picture the right way up before saving it. */
    val upright: Boolean,
    /** Then lay it on its side, as phones that only note the turn keep a photo taken upright. */
    val lying: Boolean,
    /** Save it as the camera does, not as an app would. */
    val whole: Boolean,
    /** Whether this phone would have noted how much brighter an HDR screen may show it. */
    val bright: Boolean,
    val name: String, val lat: Double, val lon: Double,
    val taken: Instant?,
    /** How the file is laid out when it is [whole]. */
    val look: Camera.Look,
    val exif: (thumbnail: ByteArray?) -> ByteArray,
) {
    /**
     * The whole file, put together as this phone does. [picture] draws the photo in the style asked for, or in Android's own when that is
     * null, and [small] draws the small one inside the metadata. The lab (lab/LABORATORIO.md) makes its copies here too, so it attacks what the app writes.
     */
    fun file(map: BrightMap?, small: ((JpegStyle) -> ByteArray)?, picture: (JpegStyle?) -> ByteArray): ByteArray {
        val saved = Camera.resaved(phone)
        // The metadata block can't hold more than 64 KB. Few small pictures come near.
        val thumbnail = small?.let { draw -> look.small.asSequence().map { Jpeg.rebuild(draw(it), null, if (look.vivid && !whole) saved else look.smallMarks) }.firstOrNull { it.size < look.room } }
        val plain = if (whole) Jpeg.rebuild(picture(look.style), exif(thumbnail), look.marks, look.late) else Jpeg.rebuild(picture(null), exif(thumbnail), saved)
        return map?.let { BrightMap.join(plain, it, samsung = phone.names == NameStyle.SAMSUNG) } ?: plain
    }
}

/** What a video's copy will be called and say. */
class FakeFilm(val name: String, val made: Instant?, val label: Label)

object Faker {
    /** How far copies move in time unless the person chooses something else, in minutes: 3 days, 1 hour and 27 minutes earlier. */
    const val USUAL = -(3 * 1440 + 60 + 27)
    /** So that chance picks the light on its own, apart from the place and the time. */
    private const val LIGHT = 1L

    /**
     * When a copy says it was made. [by] is how many minutes to move it, earlier when negative. Everything moves by the same amount,
     * so the order stays right. A photo from the future gives the game away, so one that would end up there moves by the [USUAL]
     * amount instead: stopping at [latest] would tell the real time of every new photo.
     */
    fun moved(real: LocalDateTime, dates: DateMode, by: Int, latest: LocalDateTime): LocalDateTime =
        if (dates != DateMode.SHIFT) real else real.plusMinutes(by.toLong()).takeIf { !it.isAfter(latest) } ?: real.plusMinutes(USUAL.toLong())

    /** The size this phone would have saved: exact for a full camera frame, never larger than the original. */
    fun size(width: Int, height: Int, phone: Phone): Pair<Int, Int> {
        val long = max(width, height); val short = min(width, height)
        val ratio = long.toDouble() / short
        val full = when {
            long * 1.25 < phone.width -> null // a small picture; enlarging it would look odd
            abs(ratio - 4 / 3.0) < 0.03 -> phone.width to phone.height
            abs(ratio - 16 / 9.0) < 0.03 -> phone.wide
            else -> null
        }
        // Any other shape was cut from a whole photo, so it has to fit inside one.
        val scale = min(1.0, min(phone.width / long.toDouble(), phone.height / short.toDouble()))
        val (l, s) = full ?: (max(1, (long * scale).roundToInt()) to max(1, (short * scale).roundToInt()))
        return if (width >= height) l to s else s to l
    }

    private data class Story(val wall: LocalDateTime, val moment: ZonedDateTime, val lat: Double, val lon: Double, val random: Random)

    /** When and where the fake happens. Photos and videos share this, so a day tells one story. */
    private fun story(key: Long, taken: LocalDateTime, realLat: Double?, realLon: Double?, id: Identity, dates: DateMode, by: Int, seed: Long, now: Instant): Story {
        val random = Random(mix(seed, key, id.slot.toLong()))
        val zone = ZoneId.of(id.city.zone)

        val latest = LocalDateTime.ofInstant(now, zone)
        var wall = moved(taken, dates, by, latest)
        if (wall.isAfter(latest)) wall = latest
        wall = wall.withNano(random.nextInt(1000) * 1_000_000)

        // Photos taken in one real spot share a fake spot, so the story stays consistent.
        val spot = if (realLat != null && realLon != null) mix(seed, (realLat * 200).roundToLong(), (realLon * 200).roundToLong())
        else mix(seed, wall.toLocalDate().toEpochDay(), wall.hour / 3L)
        val place = id.places[Math.floorMod(spot, id.places.size)]
        val (lat, lon) = Geo.near(place.lat, place.lon, 45.0, random)
        return Story(wall, wall.atZone(zone), lat, lon, random)
    }

    /**
     * The fake for a video. [home] is the time zone the person was in, because videos store the time in UTC; [fallback] is
     * used when the file doesn't say when it was made. The picture keeps its size: all these phones record the same ones.
     */
    fun film(clip: Clip, key: Long, home: ZoneId, fallback: LocalDateTime, id: Identity, dates: DateMode, seed: Long, now: Instant, by: Int = USUAL): FakeFilm {
        // Phones name a video when it starts and date it when it ends, a moment after the last frame.
        val length = Duration.ofMillis((clip.seconds * 1000).roundToLong()).plusSeconds(2)
        val ended = clip.made?.let { LocalDateTime.ofInstant(it, home) } ?: fallback
        val (wall, moment, lat, lon, random) = story(key, ended.minus(length), clip.lat, clip.lon, id, dates, by, seed, now.minus(length))
        val (phone, dated) = tellable(id, wall, dates, null)
        val made = if (dated) moment.toInstant().plus(length) else null
        val offset = if (dated) moment.offset.id.let { if (it == "Z") "+0000" else it.replace(":", "") } else null
        return FakeFilm(name(phone.names, wall, moment.toInstant(), dated, random, video = true), made, Label(made, lat, lon, phone, offset))
    }

    /** The phone that took this and whether its date can be told. Nobody has a photo that is older than the camera. */
    private fun tellable(id: Identity, wall: LocalDateTime, dates: DateMode, real: String?): Pair<Phone, Boolean> {
        val day = wall.toLocalDate().toString()
        if (dates == DateMode.REMOVE || day >= id.phone.since) return id.phone to (dates != DateMode.REMOVE)
        return if (day >= Catalog.before.since && real != Catalog.before.model) Catalog.before to true else id.phone to false
    }

    fun plan(source: Source, id: Identity, dates: DateMode, seed: Long, now: Instant, by: Int = USUAL): Fake {
        val (wall, moment, lat, lon, random) = story(source.key, source.taken, source.lat, source.lon, id, dates, by, seed, now)
        val (phone, dated) = tellable(id, wall, dates, source.model)
        // No phone saves mirrored photos or notes a turn for one that already stands, and most turn the picture themselves.
        val upright = phone.turns || source.orientation in listOf(2, 4, 5, 7) || source.orientation != 1 && source.height > source.width
        val swap = upright && source.orientation >= 5
        val (width, height) = size(if (swap) source.height else source.width, if (swap) source.width else source.height, phone)
        // Only a whole photo straight from the camera has the camera's own layout. A smaller one was saved again by some app.
        val long = max(width, height) to min(width, height)
        val whole = id.editor.software == null && (long == phone.width to phone.height || long == phone.wide)
        val lying = !phone.turns && whole && height > width; val (w, h) = if (lying) height to width else width to height
        val day = if (dated) wall.toLocalDate() else null
        val android = phone.update(day)?.android ?: phone.android
        val reading = Meter.read(
            phone, (source.exposure ?: if (wall.hour in 8..18) 1 / 120.0 else 1 / 30.0).coerceIn(1 / 16000.0, 30.0), (source.iso ?: if (wall.hour in 8..18) 50 else 800).coerceIn(1, 65535),
            android, phone.fresh(day), Random(mix(seed, source.key, id.slot.toLong(), LIGHT)),
        )
        val shot = Shot(
            w, h, if (lying) 6 else if (upright) 1 else source.orientation, wall, moment, dated, lat, lon, id.city.altitude + Random(source.key).nextDouble() * 12,
            reading, android, whole, id.editor.software, plain(id.author), random,
        )
        val name = name(phone.names, wall, moment.toInstant(), dated, random, video = false)
        val bright = whole && phone.bright?.let { !dated || wall.toLocalDate().toString() >= it } == true
        return Fake(phone, w, h, upright, lying, whole, bright, name, lat, lon, if (dated) moment.toInstant() else null, Camera.look(phone, day)) { Camera.exif(phone, shot, it) }
    }

    /** Old software reads this field as plain ASCII, so accents are dropped rather than garbled. */
    fun plain(text: String) = java.text.Normalizer.normalize(text.trim(), java.text.Normalizer.Form.NFD)
        .filter { it.code in 32..126 }.trim().take(60)

    private fun name(style: NameStyle, wall: LocalDateTime, utc: Instant, dated: Boolean, random: Random, video: Boolean): String {
        val kind = if (video) "VID" else "IMG"; val ending = if (video) ".mp4" else ".jpg"
        if (!dated) return "${kind}_%04d".format(Locale.ROOT, random.nextInt(1, 10_000)) + ending
        fun f(pattern: String, t: LocalDateTime) = t.format(DateTimeFormatter.ofPattern(pattern, Locale.ROOT))
        return when (style) {
            NameStyle.SAMSUNG -> f("yyyyMMdd_HHmmss", wall)
            NameStyle.PIXEL -> "PXL_" + f("yyyyMMdd_HHmmssSSS", LocalDateTime.ofInstant(utc, ZoneOffset.UTC))
            NameStyle.XIAOMI -> "${kind}_" + f("yyyyMMdd_HHmmss", wall)
            NameStyle.ONEPLUS -> kind + f("yyyyMMddHHmmss", wall)
        } + ending
    }
}
