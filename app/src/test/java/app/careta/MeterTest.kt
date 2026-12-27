package app.careta

import app.careta.core.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs
import kotlin.math.ln
import kotlin.random.Random

/** The numbers below come from real photos: see lab/LABORATORIO.md. */
class MeterTest {
    private fun phone(key: String) = Catalog.phones.first { it.key == key }
    private fun log2(v: Double) = ln(v) / ln(2.0)
    /** Scenes from a beach at noon to a street at night. */
    private fun many(key: String, android: Int, fresh: Boolean = false, scenes: ClosedFloatingPointRange<Double> = -7.0..7.0) = Random(7).let { r ->
        List(600) { Meter.read(phone(key), Math.pow(2.0, -r.nextDouble(scenes.start, scenes.endInclusive)) / 100, 100, android, fresh, r) }
    }

    @Test fun byDayEachPhoneKeepsToItsLowestIso() {
        for ((key, iso) in listOf("s24" to 25, "s23" to 25, "s22" to 50, "s21" to 50, "a54" to 40, "a35" to 32, "a34" to 50))
            assertEquals(key, setOf(iso), many(key, 14, scenes = 4.0..7.0).map { it.iso }.toSet())
        for ((key, isos) in listOf("p9" to 18..27, "p9a" to 23..39, "p8" to 17..24, "p7" to 38..60, "p7a" to 36..58, "p6a" to 41..70))
            many(key, 14, scenes = 4.0..7.0).map { it.iso }.let { found -> assertTrue("$key ${found.toSet()}", found.all { it in isos }); assertTrue(key, found.toSet().size > 5) }
    }

    @Test fun samsungsWriteTimeAsTheirAndroidDid() {
        for (key in listOf("s24", "s22", "a54", "a34")) assertTrue(key, many(key, 14).all { it.time.first == 1L || it.time.second == 10L })
        // Since One UI 7, in nanoseconds: 1/832 of a second is 1201923 of them.
        val now = many("s24", 15, scenes = 4.0..7.0).map { it.time.first * (1_000_000_000 / it.time.second) }
        assertTrue(now.all { n -> val part = Math.round(1e9 / n); 1_000_000_000 / part == n && part % (java.lang.Long.highestOneBit(part) / 256).coerceAtLeast(1) == 0L })
        assertTrue(many("a34", 15).all { 1_000_000 % it.time.second == 0L }) // only whole microseconds
    }

    @Test fun pixelsCountInLinesOfTheirSensor() {
        for ((key, line) in listOf("p9" to 6.2985, "p9a" to 7.121, "p8" to 6.298, "p7" to 8.834, "p7a" to 14.0725, "p6a" to 42.76))
            for (r in many(key, 14, scenes = 3.0..7.0)) { val n = r.time.first / line; assertTrue("$key ${r.time}", abs(n - Math.round(n)) * line <= 0.51) }
    }

    @Test fun pixelsFocusWhereTheirLensCan() {
        // The distances that hundreds of real photos of a Pixel 7a and a Pixel 6a repeat, in millimetres.
        val seen = mapOf("p7a" to listOf(84361, 19786, 11210, 7821, 6006, 4875, 4103, 3542, 3116, 2782, 2513, 2291), "p6a" to listOf(7710, 4726, 3408, 2991, 2665, 2404, 2189, 2009, 1857, 1726, 1613, 1513, 1425, 1347))
        for ((key, real) in seen) {
            val made = (many(key, 14) + many(key, 14, scenes = 2.0..7.0)).map { it.far!! }.filter { it != Meter.FAR }.map { it.first.toInt() }.filter { it >= real.last() }.toSet()
            // A few steps in between are possible, though none of those photos has them.
            assertTrue("$key $made", real.all { r -> made.any { abs(it - r) <= 2 + r / 20000 } } && made.size <= real.size + 4)
        }
        assertTrue(many("p6a", 14).none { it.far == Meter.FAR }); assertTrue(many("p8", 14).any { it.far == Meter.FAR })
    }

    @Test fun brightnessFollowsFromTheRestAsEachPhoneCountsIt() {
        fun off(key: String, r: Reading, iso: Int = r.iso) = r.bright!! / 100.0 - (phone(key).apex / 100.0 - log2(r.seconds) - log2(iso / 3.125))
        for (r in many("p7", 14)) assertTrue(abs(r.bright!! / 100.0 - (2 * log2(1.85) - log2(r.seconds) - log2(r.iso / 3.125))) < 0.0051)
        assertTrue(many("a34", 14).mapNotNull { it.bright }.all { it % 100 in listOf(0L, 50L) || it % 10 == 9L })
        assertTrue(many("s22", 14, scenes = 4.0..7.0).all { off("s22", it, 20) in -0.3..0.4 }) // says 50, used 20
        val before = many("s21", 11, scenes = 4.0..7.0).map { it.bright!! }.average(); val after = many("s21", 12, scenes = 4.0..7.0).map { it.bright!! }.average(); assertEquals(2.56, before / after, 0.05)
        // Samsungs say nothing rather than a number below zero.
        many("a35", 14, scenes = -7.0..-4.0).let { dark -> assertTrue(dark.any { it.bright == null }); assertTrue(dark.all { (it.bright ?: 0) >= 0 }) }
    }

    @Test fun theOriginalCantBeFoundByItsNumbers() {
        val id = Identity(0, Catalog.cities[0].key, "s24", emptyList()); val r = Random(3)
        val same = (1..300).count { n ->
            val s = Source(4000, 3000, 1, java.time.LocalDateTime.of(2025, 5, 5, 12, 0), true, null, null, 1.0 / r.nextInt(200, 3000), 25, n.toLong())
            val made = Meter.read(phone("s24"), s.exposure!!, s.iso!!, 14, true, Random(mix(9, s.key, id.slot.toLong(), 1))); abs(log2(made.seconds / s.exposure!!)) < 0.01
        }
        assertTrue("$same of 300", same < 30)
    }
}
