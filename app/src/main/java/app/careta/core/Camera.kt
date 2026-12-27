package app.careta.core

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.roundToLong
import kotlin.random.Random

/** Everything about one made-up photo that ends up in its metadata. [wall] is local time; [dated] says whether to write it. */
class Shot(
    val width: Int, val height: Int, val orientation: Int, val wall: LocalDateTime, val moment: ZonedDateTime, val dated: Boolean,
    val lat: Double, val lon: Double, val altitude: Double, val reading: Reading,
    /** The Android the phone had that day. */
    val android: Int,
    /** The file as the camera wrote it, not saved again by an app. */
    val whole: Boolean,
    /** An app that changed the photo afterwards, which signs in place of the camera. */
    val editor: String?, val author: String, val random: Random,
)

/**
 * Writes metadata the way each maker does: which fields, in which units, and rounded how. Learned from thousands of freely
 * licensed photos (tools/delator.py compares copies with them). A field that is right but written another way gives a
 * copy away as surely as a wrong one.
 */
object Camera {
    /** From October 2023 Google's camera leaves the size out, says which version the place is written in, and adds a map for HDR screens. */
    /** From this version of the camera on, the colour table comes before those of the picture. */
    private val PIXEL_COLOURS = LocalDate.of(2023, 7, 8)
    internal val PIXEL_CHANGE = LocalDate.of(2023, 10, 20)
    private val qualcomm = listOf(
        0x9000, 0x9202, 0xA301, 0x9204, 0x8822, 0xA001, 0x9205, 0xA003, 0x9203, 0x9003, 0xA000, 0x9291, 0xA403, 0xA005, 0xA402, 0x829A, 0x9010,
        0x9209, 0x9290, 0x829D, 0xA002, 0x8827, 0x9101, 0xA405, 0x9292, 0x9004, 0x9201, 0x9207, 0x920A, 0x9011, 0xA406, 0x9208, 0xA217,
    )
    private val places = listOf(2, 6, 1, 13, 5, 27, 12, 3, 7, 4, 29, 17, 16)
    private val onePlus = Frame(listOf(0x11B, 0x11A, 0x100, 0x110, 0x101, 0x10F, 0x213, 0x8769, 0x112, 0x128, 0x132, 0x8825), qualcomm, places, emptyList())
    private val xiaomi = Frame(
        listOf(0x101, 0x10F, 0x112, 0x132, 0x8825, 0x11B, 0x11A, 0x100, 0x110, 0x213, 0x8769, 0x128), qualcomm, places,
        listOf(0x11B, 0x103, 0x201, 0x202, 0x11A, 0x110, 0x10F, 0x128, 0x132),
    )

    private fun log2(v: Double) = ln(v) / ln(2.0)
    private fun hundredths(v: Double) = (v * 100).roundToLong()

    fun exif(phone: Phone, s: Shot, thumbnail: ByteArray?): ByteArray {
        val samsung = phone.names == NameStyle.SAMSUNG; val pixel = phone.names == NameStyle.PIXEL
        val mi = phone.names == NameStyle.XIAOMI; val other = !samsung && !pixel
        val old = pixel && phone.lens && s.dated && s.wall.toLocalDate() < PIXEL_CHANGE
        val fresh = samsung && phone.fresh(if (s.dated) s.wall.toLocalDate() else null)
        val (tw, th) = small(phone, s.width, s.height)
        val stamp = s.wall.format(DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss", Locale.ROOT))
        val milli = "%03d".format(Locale.ROOT, s.wall.nano / 1_000_000)
        val offset = s.moment.offset.id.let { if (it == "Z") "+00:00" else it }
        val software = s.editor ?: phone.software(if (s.dated) s.wall.toLocalDate() else null)

        val main = buildList {
            if (old) { add(Tag.short(0x0100, s.width)); add(Tag.short(0x0101, s.height)) } else if (!pixel) { add(Tag.long(0x0100, s.width)); add(Tag.long(0x0101, s.height)) }
            add(Tag.ascii(0x010F, phone.make)); add(Tag.ascii(0x0110, phone.written))
            add(Tag.short(0x0112, s.orientation))
            add(Tag.rational(0x011A, 72L to 1L)); add(Tag.rational(0x011B, 72L to 1L)); add(Tag.short(0x0128, 2))
            if (software != null) add(Tag.ascii(0x0131, software))
            if (s.dated) add(Tag.ascii(0x0132, stamp))
            if (s.author.isNotEmpty()) add(Tag.ascii(0x013B, s.author))
            add(Tag.short(0x0213, 1))
        }

        val apex = phone.apex.toLong() to 100L
        val time = s.reading.time; val seconds = s.reading.seconds

        val exif = buildList {
            add(Tag.rational(0x829A, time))
            add(Tag.decimal(0x829D, phone.fNumber))
            add(Tag.short(0x8822, 2)); add(Tag.short(0x8827, s.reading.iso))
            add(if (other) Tag(0x9000, 2, 4, "0220".toByteArray()) else Tag.undefined(0x9000, (if (pixel && phone.lens) "0232" else "0220").toByteArray()))
            if (s.dated) {
                add(Tag.ascii(0x9003, stamp)); add(Tag.ascii(0x9004, stamp))
                if (phone.lens || !pixel) { add(Tag.ascii(0x9010, offset)); add(Tag.ascii(0x9011, offset)); if (pixel) add(Tag.ascii(0x9012, offset)) }
                val part = if (pixel && !phone.lens || other && !mi) milli + "%03d".format(Locale.ROOT, s.random.nextInt(1000)) else milli
                // Samsungs didn't note parts of a second before Android 13.
                if (!samsung || s.android >= 13) { add(Tag.ascii(0x9290, part)); add(Tag.ascii(0x9291, part)); add(Tag.ascii(0x9292, part)) }
            }
            add(when {
                // Every maker but Samsung writes the logarithm here. With Android 12, Samsung did too.
                samsung && s.android == 12 -> Tag.signed(0x9201, hundredths(-log2(seconds)), 100)
                samsung -> if (fresh) Tag(0x9201, 10, 1, Tag.rational(0x9201, time).data) else Tag.rational(0x9201, time)
                pixel -> Tag.signed(0x9201, hundredths(-log2(seconds)), 100)
                else -> Tag.signed(0x9201, (-log2(seconds) * 1000).roundToLong(), 1000)
            })
            add(Tag.rational(0x9202, apex)); if (s.reading.bright != null) add(Tag.signed(0x9203, s.reading.bright, 100))
            add(Tag.signed(0x9204, 0, if (samsung) 100 else 6)); add(Tag.rational(0x9205, apex))
            add(Tag.short(0x9207, if (other && !mi) 1 else 2)); add(Tag.short(0x9209, if (samsung) 0 else 16))
            add(Tag.decimal(0x920A, phone.focal, if (samsung) 100 else 1000))
            add(Tag.short(0xA001, if (s.whole && phone.vivid != null) 0xFFFF else 1))
            if (pixel) { add(Tag.short(0xA002, s.width)); add(Tag.short(0xA003, s.height)) } else { add(Tag.long(0xA002, s.width)); add(Tag.long(0xA003, s.height)) }
            add(Tag.short(0xA402, 0)); add(Tag.short(0xA403, 0))
            add(Tag.short(0xA405, phone.focal35)); add(Tag.short(0xA406, 0))
            if (samsung) {
                add(Tag.rational(0xA404, 100L to 100L))
                if (fresh) add(Tag.undefined(0xA000, "0100".toByteArray()))
                if (phone.unique != null) add(Tag.ascii(0xA420, phone.unique)) else if (phone.key == "a54" && !fresh) add(Tag.undefined(0xA420, ByteArray(0)))
            } else {
                add(Tag.undefined(0x9101, byteArrayOf(1, 2, 3, 0))); add(Tag.undefined(0xA000, "0100".toByteArray()))
                add(Tag.short(0xA217, if (pixel) 2 else 1)); add(if (other) Tag.bytes(0xA301, 1) else Tag.undefined(0xA301, byteArrayOf(1)))
            }
            if (pixel) s.reading.far?.let { far ->
                add(Tag.rational(0x9206, far)); add(Tag.short(0xA40C, if (far.first < 1000) 1 else if (far.first < 3000) 2 else 3))
            }
            if (pixel) {
                add(Tag.short(0xA401, 1)); add(Tag.rational(0xA404, 0L to 1L))
                add(Tag.short(0xA408, 0)); add(Tag.short(0xA409, 0)); add(Tag.short(0xA40A, 0))
                if (phone.lens) {
                    add(Tag.ascii(0xA433, phone.make)); add(Tag.ascii(0xA434, "${phone.written} back camera ${phone.focal}mm f/${phone.fNumber}"))
                    add(Tag.short(0xA460, 3))
                }
            }
            if (!samsung && !pixel) add(Tag.short(0x9208, 21))
        }

        val utc = s.moment.withZoneSameInstant(ZoneOffset.UTC)
        val gps = buildList {
            add(Tag.ascii(1, if (s.lat >= 0) "N" else "S")); add(Tag.ascii(3, if (s.lon >= 0) "E" else "W"))
            val scale = when { samsung -> 1_000_000L; pixel -> 100L; mi -> 10_000_000L; else -> 10_000L }
            add(Tag.degrees(2, s.lat, scale)); add(Tag.degrees(4, s.lon, scale))
            if (samsung) { add(Tag.short(5, 0)); add(Tag.rational(6, floor(s.altitude).toLong() to 1L)) } else {
                if (pixel && !old) add(Tag.bytes(0, 2, 2, 0, 0))
                add(Tag.bytes(5, 0)); add(Tag.decimal(6, s.altitude, if (mi) 10_000 else if (other) 1000 else 100))
                if (mi) { add(Tag.ascii(12, "K")); add(Tag.rational(13, 0L to 10_000L)); add(Tag.ascii(27, "network")) }
                else if (other) { add(Tag.undefined(27, "ASCII\u0000\u0000\u0000GPS\u0000".toByteArray())); add(Tag.ascii(16, "M")); add(Tag.rational(17, s.random.nextLong(36000) to 100L)) }
                if (pixel && phone.lens) { add(Tag.ascii(16, "M")); add(Tag.rational(17, s.random.nextLong(360) to 1L)) }
                if (s.dated) {
                    add(Tag.rational(7, utc.hour.toLong() to 1L, utc.minute.toLong() to 1L, utc.second.toLong() to 1L))
                    add(Tag.ascii(0x1D, utc.format(DateTimeFormatter.ofPattern("yyyy:MM:dd", Locale.ROOT))))
                }
            }
        }
        val interop = if (samsung) emptyList() else if (other && !mi) listOf(Tag.ascii(1, "R98")) else listOf(Tag.ascii(1, "R98"), Tag.undefined(2, "0100".toByteArray()))
        val about = buildList {
            if (phone.key == "s23" || fresh) { add(Tag.short(0x0100, tw)); add(Tag.short(0x0101, th)) } else if (samsung) { add(Tag.long(0x0100, tw)); add(Tag.long(0x0101, th)) } else if (mi) {
                add(Tag.ascii(0x010F, phone.make)); add(Tag.ascii(0x0110, phone.written)); if (s.dated) add(Tag.ascii(0x0132, stamp))
            } else {
                if (old) { add(Tag.short(0x0100, tw)); add(Tag.short(0x0101, th)) }
                add(Tag.short(0x0112, s.orientation))
            }
        }
        // OnePlus puts no small picture inside.
        return ExifWriter.tiff(main, exif, gps, thumbnail.takeIf { !other || mi }, interop, about, if (mi) xiaomi else if (other) onePlus else null)
    }

    /** The size of the small picture inside the metadata. */
    fun small(phone: Phone, w: Int, h: Int): Pair<Int, Int> {
        if (phone.names == NameStyle.PIXEL && maxOf(w, h) > 1024) return w / 8 to h / 8
        val long = maxOf(w, h).toDouble()
        return (w * 512 / long).toInt().coerceAtLeast(1) to (h * 512 / long).toInt().coerceAtLeast(1)
    }

    /** What the camera app of every Pixel signed with, from the first day it was seen. */
    internal val PIXEL_APPS = listOf(
        "2017-10-01" to 220943774, "2021-10-10" to 362396382, "2021-12-19" to 414775603, "2022-03-15" to 429168141, "2022-05-02" to 440402506, "2022-08-03" to 450594208, "2022-10-17" to 479933560,
        "2022-12-30" to 494820669, "2023-03-30" to 514217843, "2023-04-15" to 520435816, "2023-05-29" to 529852275, "2023-06-17" to 538010570, "2023-07-08" to 540104767, "2023-10-25" to 573103962,
        "2023-10-29" to 575362751, "2023-12-07" to 586536434, "2024-04-09" to 611900660, "2024-04-15" to 621982163, "2024-06-18" to 641377693, "2024-12-03" to 695519190, "2024-12-30" to 702121622,
        "2025-01-31" to 710329745, "2025-03-18" to 734407124, "2025-04-18" to 748116481, "2025-06-14" to 767010598, "2025-07-01" to 773153310, "2025-11-05" to 821848803, "2026-01-21" to 839895461,
        "2026-02-15" to 854411184, "2026-04-05" to 883995162, "2026-05-03" to 888945374, "2026-08-23" to 936816820,
    ).map { (day, n) -> day to "HDR+ 1.0.${n}zd" }

    /** What comes between the metadata and the picture, and how the picture is written. */
    class Look(
        val style: JpegStyle, val marks: List<ByteArray>, val late: ByteArray? = null, val vivid: Boolean = false,
        /** The same for the small picture inside the metadata. The first way that takes less than [room] bytes is used. */
        val small: List<JpegStyle>, val smallMarks: List<ByteArray>, val room: Int = 64_000,
    )

    /** The mark that opens the small picture of Galaxys without wide colours. */
    private val GALAXY_MARK = byteArrayOf(-1, 0xE0.toByte(), 0, 16) + "JFIF\u0000".toByteArray() + byteArrayOf(1, 1, 2, 0, 59, 0, 59, 0, 0)

    /** Android's own encoder, for a photo some app saved again. */
    fun resaved(phone: Phone) = if (phone.names == NameStyle.PIXEL) listOf(Jpeg.JFIF) else emptyList()

    /** For a photo as it left the camera on [day]. */
    fun look(phone: Phone, day: LocalDate?): Look {
        // Until Android 12, Samsungs split pictures in four equal parts. Later the first three got one square more.
        val even = phone.names == NameStyle.SAMSUNG && (phone.update(day)?.android ?: phone.android) < 13
        fun JpegStyle.split() = if (even && restart == JpegStyle.QUARTER) copy(restart = JpegStyle.EVEN) else this
        val style = Layout.camera(phone, day).split()
        val small = listOf(Layout.small(phone), JpegStyle.quality(70), JpegStyle.quality(30)); val saved = resaved(phone)
        if (phone.names == NameStyle.SAMSUNG) {
            val colours = phone.vivid?.invoke()?.let(Profiles::block); val marks = listOfNotNull(colours)
            // One that doesn't fit is left out: some real photos have none, and none has one written in another way.
            if (!phone.fresh(day)) return Look(style, marks, vivid = colours != null, small = small.take(1).map { it.split() }, smallMarks = saved)
            // One UI 6.1 lowers the quality of the small picture until it fits. The largest one seen took 59 KB.
            return Look(style, marks, vivid = colours != null, small = Layout.smaller, smallMarks = listOf(colours ?: GALAXY_MARK), room = 60_000)
        }
        fun look(marks: List<ByteArray>, late: ByteArray? = null) = Look(style, marks, late, small = small, smallMarks = saved)
        if (phone.names != NameStyle.PIXEL) return look(emptyList())
        if (!phone.lens) return look(listOf(Jpeg.JFIF))
        val colours = Profiles.block(Profiles.PIXEL)
        return when {
            day != null && day < PIXEL_COLOURS -> look(listOf(Jpeg.JFIF), Profiles.block(Profiles.PIXEL_2022))
            phone.fresh(day) -> look(listOf(colours, Jpeg.EMPTY))
            else -> look(listOf(Jpeg.JFIF, colours))
        }
    }

    /** How each maker lays out its JPEG files. Tables in zigzag order. */
    object Layout {
        private fun list(s: String) = s.split(' ').map(String::toInt)
        private val s23 = JpegStyle(
            list("2 2 2 2 2 2 2 2 2 2 2 2 2 2 2 2 2 2 2 2 2 2 2 2 2 2 2 2 2 2 2 2 2 2 2 2 2 2 3 3 3 2 2 3 3 3 3 3 3 3 4 5 4 3 5 6 6 5 8 9 8 11 11 14"),
            list("3 3 3 3 3 3 3 3 3 3 3 3 3 3 3 3 3 3 3 3 3 3 3 3 3 3 3 3 4 4 4 4 4 4 4 4 4 4 5 5 5 4 4 5 5 6 6 5 5 6 7 8 7 6 8 10 10 8 12 13 12 16 16 21"),
            order = "FqhR", restart = JpegStyle.QUARTER,
        )
        /** Samsung's other phones share the table for colour. The one for brightness changes a little from photo to photo; these come from real ones. */
        private fun samsung(brightness: String) = JpegStyle(list(brightness), list("4 5 5 4 4 4 4 4 4 4 4 4 4 4 4 4 4 4 4 4 4 5 4 4 5 4 4 5 6 5 5 5 5 5 5 6 6 6 6 7 6 6 6 7 7 8 8 7 7 8 10 11 10 8 11 13 13 11 16 17 16 21 21 28"), order = "FqhR", restart = JpegStyle.QUARTER)
        private val a54 = samsung("3 3 3 3 3 3 3 3 3 3 3 3 3 3 3 3 3 3 3 3 3 4 3 3 4 3 3 4 4 3 4 4 4 4 4 5 5 4 4 4 3 3 3 4 4 5 5 4 4 5 6 7 6 5 7 9 9 7 11 12 11 14 14 19")
        private val s22 = samsung("3 3 3 3 3 3 3 3 3 3 3 3 3 3 3 3 3 3 3 3 3 3 3 3 4 3 3 4 3 4 4 4 4 3 3 3 3 3 3 4 4 4 3 4 4 5 5 4 4 5 6 7 6 5 7 9 9 7 11 12 11 14 14 19")
        private val s21 = samsung("3 3 3 3 3 3 3 3 3 3 3 3 3 3 3 3 3 3 3 3 3 3 3 3 4 3 3 3 3 3 3 3 3 3 3 3 3 3 3 4 3 3 3 4 4 5 5 4 4 5 6 7 6 5 7 9 9 7 11 12 11 14 14 19")
        private val a34 = samsung("3 2 3 2 2 2 2 2 2 2 2 2 2 2 2 2 2 2 2 2 2 3 2 2 3 2 2 3 3 3 3 3 3 3 3 3 3 3 3 4 3 3 3 4 4 5 5 4 4 5 6 7 6 5 7 9 9 7 11 12 11 14 14 19")
        /** Since One UI 6.1 every Samsung writes its tables one by one and puts a mark after each line of squares. */
        private fun samsungNow(brightness: String) = JpegStyle(list(brightness), list("4 5 5 4 4 4 4 4 4 4 6 4 4 4 6 6 6 6 6 6 6 6 6 6 6 6 6 6 6 6 6 6 6 6 6 6 6 6 6 7 6 6 6 7 7 8 8 7 7 8 10 11 10 8 11 13 13 11 16 17 16 21 21 28"), order = "QQFHHHHR", restart = JpegStyle.ROW)
        private val s24 = samsungNow("3 3 3 3 3 3 3 3 3 3 3 3 3 3 3 3 3 3 3 3 3 4 3 3 3 3 3 3 4 4 3 3 3 3 4 4 6 5 4 4 5 4 3 4 5 7 5 5 6 6 6 7 6 5 7 9 9 7 11 12 11 14 14 19")
        private val s23Now = samsungNow("3 3 3 3 3 3 3 3 3 3 2 2 2 2 2 2 2 2 2 2 2 3 2 2 3 2 3 3 4 4 3 3 3 3 4 4 6 5 4 4 5 4 3 4 5 7 5 5 6 6 6 7 6 5 7 9 9 7 11 12 11 14 14 19")
        private val a34Now = samsungNow("3 3 3 3 3 3 3 3 3 3 3 3 3 3 3 3 3 3 3 3 3 4 3 3 3 3 3 4 5 4 3 3 3 3 4 4 6 5 4 4 5 4 3 4 5 7 5 5 6 6 6 7 6 5 7 9 9 7 11 12 11 14 14 19")
        private val steps = (1..15).flatMap { n -> List(if (n <= 8) n else 16 - n) { n } }.let { d -> List(64) { d[it] } }
        /** Samsung's small pictures are rounded harder the further from the average, in even steps. */
        private val samsungSmall = JpegStyle(steps.map { it.coerceAtLeast(1) }, listOf(1) + steps.drop(1).map { it * 2 - if (it == 2) 1 else 0 }, order = "FqhR", restart = JpegStyle.QUARTER)
        private val google = JpegStyle(
            list("3 3 4 2 5 1 1 4 4 1 1 4 4 4 1 3 4 4 4 3 3 6 6 5 5 5 6 7 8 8 7 7 7 7 7 8 7 8 9 8 8 9 10 10 9 9 11 9 7 8 11 11 11 10 12 12 12 9 10 12 11 11 11 10"),
            list("3 3 3 5 4 5 7 6 6 7 11 8 8 8 11 11 11 11 11 11 11 11 11 11 11 11 11 11 12 12 11 11 11 11 12 12 12 12 12 11 11 12 12 12 12 12 12 12 12 12 12 12 12 12 12 12 12 12 12 12 12 12 12 12"),
        )
        private val googleSmall = JpegStyle(
            list("13 16 20 10 28 5 3 23 24 4 4 19 23 19 6 14 18 23 23 18 17 34 31 24 25 26 30 35 44 40 37 37 35 36 39 39 38 42 45 44 42 46 51 53 50 48 56 47 38 40 56 57 56 55 60 64 60 46 52 64 55 56 55 55"),
            list("14 14 14 29 22 24 38 29 31 39 56 45 40 44 59 56 57 57 56 56 58 58 58 57 56 57 58 59 62 60 59 58 59 60 60 60 63 61 60 59 60 61 62 62 61 61 62 62 62 62 62 61 62 62 62 62 62 63 62 62 62 63 62 62"),
        )

        fun camera(p: Phone, day: LocalDate?): JpegStyle = when (p.names) {
            NameStyle.SAMSUNG -> if (p.fresh(day)) when (p.key) { "s23" -> s23Now; "a34" -> a34Now; else -> s24 } else when (p.key) { "a54" -> a54; "a34" -> a34; "s22" -> s22; "s21" -> s21; else -> s23 }
            NameStyle.PIXEL -> if (!p.lens) JpegStyle.quality(95) else if (p.fresh(day)) google.copy(order = "gqF") else google
            NameStyle.XIAOMI -> JpegStyle.quality(96, order = "qFh")
            NameStyle.ONEPLUS -> JpegStyle.quality(90, order = "qFh")
        }
        val smaller = (90 downTo 30 step 5).map { JpegStyle.quality(it).copy(order = "QQFHHHHR", restart = 4) }
        fun small(p: Phone): JpegStyle = when (p.names) {
            NameStyle.SAMSUNG -> samsungSmall
            NameStyle.PIXEL -> if (p.lens) googleSmall else JpegStyle.quality(80)
            NameStyle.XIAOMI, NameStyle.ONEPLUS -> JpegStyle.quality(80, order = "qFh")
        }
    }
}
