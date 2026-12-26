package app.careta.core

import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ln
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
)

data class Fake(
    val width: Int, val height: Int, val name: String, val lat: Double, val lon: Double,
    val taken: Instant?, val exif: (thumbnail: ByteArray?) -> ByteArray,
)

object Faker {
    private const val MAX_SHIFT = 40 * 60
    private const val DAY = 86_400L

    /**
     * Moves the time earlier by 5 to 40 minutes. Every photo of a day moves together and none crosses midnight,
     * so the order stays right. Always earlier, because a photo from the future gives the game away.
     */
    fun shift(real: LocalDateTime, seed: Long): LocalDateTime {
        val day = real.toLocalDate()
        val by = 5 * 60 + Math.floorMod(mix(seed, day.toEpochDay(), 7), MAX_SHIFT - 5 * 60)
        val second = real.toLocalTime().toSecondOfDay().toLong()
        val room = min(1.0, second / 7200.0)
        return day.atStartOfDay().plusSeconds((second - (by * room).roundToLong()).coerceIn(0, DAY - 1))
    }

    /** The size this phone would have saved: exact for a full camera frame, never larger than the original. */
    fun size(width: Int, height: Int, phone: Phone): Pair<Int, Int> {
        val long = max(width, height); val short = min(width, height)
        val ratio = long.toDouble() / short
        val full = when {
            long * 1.25 < phone.width -> null // a small picture; enlarging it would look odd
            abs(ratio - 4 / 3.0) < 0.03 -> phone.width to phone.height
            abs(ratio - 16 / 9.0) < 0.03 -> phone.width to phone.width * 9 / 16 / 2 * 2
            else -> null
        }
        val (l, s) = full ?: min(long, phone.width).let { it to max(1, (it / ratio).roundToInt()) }
        return if (width >= height) l to s else s to l
    }

    fun plan(source: Source, id: Identity, dates: DateMode, seed: Long, now: Instant): Fake {
        val phone = id.phone
        val random = Random(mix(seed, source.key, id.slot.toLong()))
        val (w, h) = size(source.width, source.height, phone)
        val zone = ZoneId.of(id.city.zone)

        var wall = if (dates == DateMode.SHIFT) shift(source.taken, seed) else source.taken
        val latest = LocalDateTime.ofInstant(now, zone)
        if (wall.isAfter(latest)) wall = latest
        wall = wall.withNano(random.nextInt(1000) * 1_000_000)
        val moment = wall.atZone(zone)

        // Photos taken in one real spot share a fake spot, so the story stays consistent.
        val spot = if (source.lat != null && source.lon != null) mix(seed, (source.lat * 200).roundToLong(), (source.lon * 200).roundToLong())
        else mix(seed, wall.toLocalDate().toEpochDay(), wall.hour / 3L)
        val place = id.places[Math.floorMod(spot, id.places.size)]
        val (lat, lon) = Geo.near(place.lat, place.lon, 45.0, random)
        val dated = dates != DateMode.REMOVE

        return Fake(w, h, name(phone.names, wall, moment.toInstant(), dated, random), lat, lon, if (dated) moment.toInstant() else null) { thumbnail ->
            val stamp = wall.format(DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss", Locale.ROOT))
            val offset = moment.offset.id.let { if (it == "Z") "+00:00" else it }
            val milli = "%03d".format(Locale.ROOT, wall.nano / 1_000_000)
            val exposure = (source.exposure ?: if (wall.hour in 8..18) 1 / 120.0 else 1 / 30.0).coerceIn(1 / 16000.0, 30.0)
            val iso = source.iso ?: if (wall.hour in 8..18) 50 else 800
            val apex = 2 * ln(phone.fNumber) / ln(2.0)

            val samsung = phone.names == NameStyle.SAMSUNG

            val main = buildList {
                if (samsung) { add(Tag.long(0x0100, w)); add(Tag.long(0x0101, h)) } // Samsung repeats the size here; others don't
                add(Tag.ascii(0x010F, phone.make)); add(Tag.ascii(0x0110, phone.model))
                add(Tag.short(0x0112, source.orientation))
                add(Tag.rational(0x011A, 72L to 1L)); add(Tag.rational(0x011B, 72L to 1L)); add(Tag.short(0x0128, 2))
                id.editor.software?.let { add(Tag.ascii(0x0131, it)) }
                if (dated) add(Tag.ascii(0x0132, stamp))
                if (id.author.isNotBlank()) add(Tag.ascii(0x013B, plain(id.author)))
                add(Tag.short(0x0213, 1))
            }
            val exif = buildList {
                add(if (exposure < 1) Tag.rational(0x829A, 1L to (1 / exposure).roundToLong()) else Tag.decimal(0x829A, exposure, 10))
                add(Tag.decimal(0x829D, phone.fNumber))
                add(Tag.short(0x8822, 2)); add(Tag.short(0x8827, iso.coerceIn(1, 65535)))
                add(Tag.undefined(0x9000, (if (samsung) "0220" else "0232").toByteArray()))
                if (dated) {
                    add(Tag.ascii(0x9003, stamp)); add(Tag.ascii(0x9004, stamp))
                    add(Tag.ascii(0x9010, offset)); add(Tag.ascii(0x9011, offset)); add(Tag.ascii(0x9012, offset))
                    add(Tag.ascii(0x9290, milli)); add(Tag.ascii(0x9291, milli)); add(Tag.ascii(0x9292, milli))
                }
                add(Tag.undefined(0x9101, byteArrayOf(1, 2, 3, 0)))
                add(Tag.signed(0x9201, (-ln(exposure) / ln(2.0) * 100).roundToLong(), 100))
                add(Tag.decimal(0x9202, apex)); add(Tag.decimal(0x9205, apex))
                add(Tag.short(0x9207, 2)); add(Tag.short(0x9209, 0))
                add(Tag.decimal(0x920A, phone.focal))
                add(Tag.undefined(0xA000, "0100".toByteArray())); add(Tag.short(0xA001, 1))
                add(Tag.long(0xA002, w)); add(Tag.long(0xA003, h))
                add(Tag.short(0xA402, 0)); add(Tag.short(0xA403, 0))
                add(Tag.short(0xA405, phone.focal35)); add(Tag.short(0xA406, 0))
            }
            val utc = moment.withZoneSameInstant(ZoneOffset.UTC)
            val gps = buildList {
                add(Tag.bytes(0, 2, 2, 0, 0))
                add(Tag.ascii(1, if (lat >= 0) "N" else "S")); add(Tag.degrees(2, lat))
                add(Tag.ascii(3, if (lon >= 0) "E" else "W")); add(Tag.degrees(4, lon))
                add(Tag.bytes(5, 0)); add(Tag.decimal(6, id.city.altitude + Random(source.key).nextDouble() * 12))
                if (dated) {
                    add(Tag.rational(7, utc.hour.toLong() to 1L, utc.minute.toLong() to 1L, utc.second.toLong() to 1L))
                    add(Tag.ascii(0x1D, utc.format(DateTimeFormatter.ofPattern("yyyy:MM:dd", Locale.ROOT))))
                }
            }
            ExifWriter.tiff(main, exif, gps, thumbnail)
        }
    }

    /** Old software reads this field as plain ASCII, so accents are dropped rather than garbled. */
    fun plain(text: String) = java.text.Normalizer.normalize(text.trim(), java.text.Normalizer.Form.NFD)
        .filter { it.code in 32..126 }.trim().take(60)

    private fun name(style: NameStyle, wall: LocalDateTime, utc: Instant, dated: Boolean, random: Random): String {
        if (!dated) return "IMG_%04d.jpg".format(Locale.ROOT, random.nextInt(1, 10_000))
        fun f(pattern: String, t: LocalDateTime) = t.format(DateTimeFormatter.ofPattern(pattern, Locale.ROOT))
        return when (style) {
            NameStyle.SAMSUNG -> f("yyyyMMdd_HHmmss", wall)
            NameStyle.PIXEL -> "PXL_" + f("yyyyMMdd_HHmmssSSS", LocalDateTime.ofInstant(utc, ZoneOffset.UTC))
            NameStyle.XIAOMI -> "IMG_" + f("yyyyMMdd_HHmmss", wall)
            NameStyle.ONEPLUS -> "IMG" + f("yyyyMMddHHmmss", wall)
        } + ".jpg"
    }
}
