package app.careta.core

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sqrt
import kotlin.random.Random

/** The numbers a camera notes about one photo, as it writes them. */
class Reading(
    /** Seconds that the sensor took light, as a fraction. */
    val time: Pair<Long, Long>, val iso: Int,
    /** How bright it found the scene, in hundredths. Null when the phone says nothing. */
    val bright: Long?,
    /** How many metres away it focused, as a fraction. Only Pixels say. */
    val far: Pair<Long, Long>? = null,
) {
    val seconds get() = time.first.toDouble() / time.second
}

/**
 * How the camera of each phone splits the light of a scene between time and ISO, and what it notes about it. By day every phone keeps to its
 * lowest ISO and the time changes; with less light the time jumps between a few that don't flicker with electric lamps, and the ISO rises. A
 * copy only takes from the original how much light there was, and picks the rest as its phone does: the numbers of another phone give it away,
 * and those of the original would lead back to it. Learned from thousands of freely licensed photos (lab/LABORATORIO.md).
 */
sealed class Meter {
    /** [light] is seconds times ISO: the less, the brighter the scene. [fresh] says whether the phone had One UI 6.1. */
    abstract fun read(phone: Phone, light: Double, android: Int, fresh: Boolean, random: Random): Reading

    /** Which times a Samsung can write: any part of a second, those of nine binary digits, whole microseconds, or whatever the sensor says. */
    private enum class Clock { WHOLE, NINE_BITS, MICROS, FREE }

    /**
     * [slow] has times, as parts of a second, and up to which ISO each is used. [least] is the lowest ISO it admits to, [off] how far its
     * idea of the brightness is from what time and ISO say, and [tenths] whether it only knows that in tenths.
     */
    private class Galaxy(
        val base: Int, slow: String, val clock: Clock = Clock.WHOLE, val least: Int = base, val tenths: Boolean = false, val off: (random: Random, fresh: Boolean) -> Double,
    ) : Meter() {
        private val slow = pairs(slow)

        override fun read(phone: Phone, light: Double, android: Int, fresh: Boolean, random: Random): Reading {
            // Lamps flicker with the mains: fifty times a second in Europe, though phones that see no lamp often take the times for sixty.
            val sixty = random.nextInt(3) == 0
            val steps = slow.map { (n, most) -> (if (sixty && n < 180) (n * 1.2).roundToInt() else n) to most }
            val free = base / light; val step = steps.firstOrNull { (n, most) -> light * n <= most }
            val seconds = if (free >= steps[0].first) 1.0 / whole(free) else step?.let { 1.0 / it.first } ?: (light / steps.last().second)
            val iso = LADDER.minBy { abs(ln(it * seconds / light)) }.coerceIn(base, steps.last().second)
            val time = when {
                android >= 15 -> nanos(when (clock) {
                    Clock.MICROS -> floor(seconds * 1e6 + 1e-4).toLong() * 1000 - if (free < steps[0].first) 3000 else 0
                    Clock.FREE -> if (free >= steps[0].first) (light / base * 1e9).roundToLong() else (seconds * 1e9).toLong() - random.nextLong(3000, 35000)
                    else -> floor(seconds * 1e9 + 1e-4).toLong()
                })
                seconds <= 0.3 -> 1L to (1 / seconds).roundToLong()
                else -> (seconds * 10).roundToLong() to 10L
            }
            var bright = phone.apex / 100.0 - log2(time.first.toDouble() / time.second) - log2(iso / 3.125) + off(random, fresh)
            // The S21 counted in parts of 256 and wrote them as hundredths until Android 12 mended it.
            if (android < 12) bright *= 2.56
            val noted = if (!tenths) (bright * 100).roundToLong() else (bright * 10).roundToLong().let { if (it % 5 == 0L) it * 10 else it * 10 - 1 }
            return Reading(time, iso.coerceAtLeast(least), noted.takeIf { it >= 0 })
        }

        private fun whole(n: Double): Long {
            val step = if (clock == Clock.NINE_BITS) (n.toLong().takeHighestOneBit() / 256).coerceAtLeast(1) else 1
            return ((n / step).roundToLong() * step).coerceAtLeast(1)
        }
    }

    /**
     * [base] has the ISOs of daylight, [knee] the longest time, as parts of a second, before [slow] ones come in, those in microseconds and
     * up to which ISO. The sensor reads [line] by line, so times are whole numbers of lines. The lens moves in steps: [lens] has where it
     * starts and how much each step adds, in dioptres. [day] and [dim] have how many metres away things were, and how many in a hundred were too far to say.
     */
    private class Pixel(base: String, val knee: Int, slow: String, val line: Double, val lens: List<Double>, val day: Pair<Int, String>, val dim: Pair<Int, String>) : Meter() {
        private val base = numbers(base); private val slow = pairs(slow)

        override fun read(phone: Phone, light: Double, android: Int, fresh: Boolean, random: Random): Reading {
            val lowest = among(base, random).roundToInt(); val free = light / lowest * 1e6
            val micros = if (free <= 1e6 / knee) ((free / line).roundToLong().coerceAtLeast(1) * line).roundToLong()
                else slow.filter { (t, most) -> light * 1e6 / t in lowest.toDouble()..most.toDouble() }.ifEmpty { listOf(slow.last()) }.random(random).first.toLong()
            val iso = if (free <= 1e6 / knee) lowest else (light * 1e6 / micros).roundToInt().coerceIn(lowest, 12_000)
            val bright = 2 * log2(phone.fNumber) - log2(micros / 1e6) - log2(iso / 3.125)
            val (far, metres) = if (light < 0.25) day else dim
            return Reading(micros to 1_000_000L, iso, (bright * 100).roundToLong(), if (random.nextInt(100) < far) FAR else focus(among(numbers(metres), random)))
        }

        private fun focus(metres: Double): Pair<Long, Long> {
            val (first, step, less) = lens; var k = 0.0
            repeat(4) { k = (1 / metres - first) / (step + less * k) }
            k = k.roundToLong().coerceAtLeast(0).toDouble()
            return (1000 / (first + step * k + less * k * k)).roundToLong() to 1000L
        }
    }

    companion object {
        /** The largest number there is, which means very far. */
        val FAR = 4294967295L to 1L
        /** The ISOs that Samsungs use. */
        private val LADDER = listOf(20, 25, 32, 40, 50, 64, 80, 100, 125, 160, 200, 250, 320, 400, 500, 640, 800, 1000, 1250, 1600, 2000, 2500, 3200, 4000, 5000, 6400)
        /** Which part of the photos stay below each number of a list for [among]. */
        private val PARTS = listOf(0.02, 0.1, 0.25, 0.5, 0.75, 0.9, 0.98)

        private fun log2(v: Double) = ln(v) / ln(2.0)
        private fun numbers(s: String) = s.split(' ').map(String::toDouble)
        private fun pairs(s: String) = s.split(' ').map { p -> p.split(':').let { (a, b) -> a.toInt() to b.toInt() } }
        /** Around [middle]: two in three are closer than [spread]. */
        private fun near(middle: Double, spread: Double, random: Random) = middle + spread * sqrt(-2 * ln(1 - random.nextDouble())) * cos(2 * Math.PI * random.nextDouble())
        /** Any number, as often as in real photos: [list] has those that leave [PARTS] of them below. */
        private fun among(list: List<Double>, random: Random): Double {
            val at = random.nextDouble().coerceIn(PARTS.first(), PARTS.last()); val i = PARTS.indexOfLast { it <= at }.coerceAtMost(PARTS.size - 2); val part = (at - PARTS[i]) / (PARTS[i + 1] - PARTS[i])
            return list[i].pow(1 - part) * list[i + 1].pow(part)
        }
        private fun nanos(n: Long): Pair<Long, Long> { var a = n; var b = 1_000_000_000L; while (b != 0L) { val r = a % b; a = b; b = r }; return n / a to 1_000_000_000L / a }

        private val all = mapOf(
            "s24" to Galaxy(25, "180:80 100:400 50:1250 25:3200 10:6400", Clock.NINE_BITS) { r, _ -> near(-0.02, 0.07, r) },
            "s23" to Galaxy(25, "180:80 100:400 33:1000 25:3200 10:6400", Clock.FREE) { r, _ -> near(0.02, 0.1, r) },
            // The European one says 50 even when it used less, and the brightness gives that away.
            "s22" to Galaxy(20, "180:100 100:250 50:800 25:3200 10:6400", Clock.NINE_BITS, least = 50) { r, _ -> near(0.08, 0.05, r) },
            "s21" to Galaxy(50, "100:200 50:320 33:1600 20:3200 10:6400", Clock.NINE_BITS) { r, _ -> near(-0.05, 0.06, r) },
            "a54" to Galaxy(40, "100:64 50:250 25:400 20:1600 10:3200") { r, fresh -> near(if (fresh && r.nextBoolean()) 0.22 else -0.34, 0.06, r) },
            "a35" to Galaxy(32, "100:160 50:320 25:640 20:1600 10:2000 5:3200") { r, _ -> if (r.nextInt(3) == 0) near(-0.57, 0.05, r) else r.nextDouble(-1.95, -0.55) },
            "a34" to Galaxy(50, "100:80 50:200 33:400 25:1600 10:3200", Clock.MICROS, tenths = true) { r, _ -> near(1.95, 0.33, r) },
            "p9" to Pixel("18 20 20 22 22.5 24 27", 75, "8332:450 10001:900 16665:700 20002:900 41668:400 50000:12000", 6.2985, listOf(0.038558, 0.0436448, -0.0000132), 43 to "0.65 0.92 1.6 3.9 8 13 25.9", 16 to "0.15 0.17 0.24 0.6 3.3 5.9 12.2"),
            "p9a" to Pixel("23 25.5 27 29 30.5 35 39", 100, "9998:450 20003:700 30001:400 39999:1700 50000:12000", 7.121, listOf(0.03142, 0.058483, -0.00001526), 15 to "0.7 1.04 1.8 3.09 4.84 15 31.8", 4 to "0.32 0.45 0.72 1.18 2.62 4.52 22.3"),
            "p8" to Pixel("17 18 19 20 21 22 24", 90, "10000:500 16665:450 24998:1100 33335:900 42001:850 50000:12000", 6.298, listOf(0.018183, 0.037841, -0.00001036), 70 to "1.4 2.5 3.5 6 14 40 55", 32 to "0.33 0.47 1.06 1.6 2.53 8.31 45"),
            "p7" to Pixel("38 41 43 46 48.5 53 60", 120, "8330:450 10006:950 16670:950 20000:2500 30000:4000 41670:1000 50000:12000", 8.834, listOf(0.012058, 0.035932, -0.00000873), 45 to "0.99 1.9 3.17 6.42 11.92 30 82.9", 27 to "0.23 0.33 1.31 3.34 8.35 17.27 40.7"),
            "p7a" to Pixel("36 39.5 43 45 47 51 58", 100, "10005:90 19996:155 30002:600 40007:1500 60003:12000", 14.0725, listOf(0.011854, 0.038694, -0.00000806), 32 to "0.14 0.31 2.1 3.12 6.01 19.79 84.4", 6 to "0.13 0.21 0.45 1.68 4.1 7.28 41.7"),
            "p6a" to Pixel("41 44 49 54 60 66 70", 120, "8338:380 10006:750 20011:900 30017:2500 40022:900 59991:2500 69996:12000", 42.76, listOf(0.129703, 0.040959, -0.00000759), 0 to "0.5 1.01 1.35 1.73 2.01 2.46 7.71", 0 to "0.26 0.41 0.9 1.51 2.19 2.36 2.6"),
        )

        /** What [phone] would have noted in front of a scene that the real one took in [seconds] at [iso]. */
        fun read(phone: Phone, seconds: Double, iso: Int, android: Int, fresh: Boolean, random: Random): Reading {
            // No two phones find the same light. This also keeps the copy from leading back to the original.
            all[phone.key]?.let { return it.read(phone, seconds * iso * 2.0.pow(near(0.0, 0.3, random)), android, fresh, random) }
            val pixel = phone.names == NameStyle.PIXEL
            val time = if (pixel) (seconds * 1_000_000).roundToLong() to 1_000_000L else nanos((seconds * 1e9).roundToLong())
            val bright = ((phone.apex / 100.0 - log2(seconds) - log2(iso / 3.125)) * 100).roundToLong()
            return Reading(time, iso, bright, if (!pixel) null else if (random.nextInt(3) == 0) FAR else random.nextLong(900, 9000) to 1000L)
        }
    }
}
