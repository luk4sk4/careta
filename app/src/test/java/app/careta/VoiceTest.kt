package app.careta

import app.careta.core.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.sin
import kotlin.random.Random

class VoiceTest {
    private val rate = Voice.RATE

    /** A throat that beats [pitch] times a second, its tune going up and down, through a mouth with these resonances. Silence at both ends. */
    private fun vowel(pitch: Float, mouth: List<Float>, seconds: Float = 2f): FloatArray {
        val n = (seconds * rate).toInt(); val x = FloatArray(n + rate / 2); var phase = 0.0; var noise = Random(1)
        for (i in 0 until n) { phase += pitch * (1 + 0.08 * sin(2 * PI * i / rate * 1.5)) / rate; if (phase >= 1) { phase -= 1; x[i + rate / 4] = 1f }; x[i + rate / 4] += (noise.nextFloat() - 0.5f) * 0.01f }
        for ((k, f) in mouth.withIndex()) { val r = exp(-PI * (70 + 30 * k) / rate); val a = (2 * r * cos(2 * PI * f / rate)).toFloat(); val b = (-r * r).toFloat(); var p = 0f; var q = 0f; for (i in x.indices) { val v = x[i] + a * p + b * q; q = p; p = v; x[i] = v } }
        val top = x.maxOf { abs(it) }; return FloatArray(x.size) { x[it] / top * 0.5f }
    }

    /** How strong a frequency is, in decibels. */
    private fun at(x: FloatArray, hz: Float): Double { var a = 0.0; var b = 0.0; val from = x.size / 3; for (i in 0 until 8000) { val w = 0.5 - 0.5 * cos(2 * PI * i / 8000); a += x[from + i] * w * cos(2 * PI * hz * i / rate); b += x[from + i] * w * sin(2 * PI * hz * i / rate) }; return 10 * log10(a * a + b * b + 1e-12) }
    /** The strongest place between two frequencies, from the strongest harmonic every 50 Hz. */
    private fun top(x: FloatArray, from: Int, to: Int) = (from..to step 10).maxByOrNull { at(x, it.toFloat()) }!!

    @Test fun `it finds the pitch of low and high voices, and none where nobody speaks`() {
        for (p in listOf(80f, 110f, 160f, 220f, 310f)) assertEquals(p, Voice.middle(Voice.pitches(vowel(p, listOf(600f, 1200f, 2500f)))), p * 0.03f)
        val noise = Random(2).let { r -> FloatArray(rate) { r.nextFloat() - 0.5f } }
        assertTrue(Voice.pitches(noise).count { it > 0 } < 20); assertEquals(0f, Voice.middle(Voice.pitches(FloatArray(rate))))
    }

    @Test fun `the new voice has its own pitch, tune, mouth and pace`() {
        for (p in listOf(95f, 138f, 210f)) for (seed in 0..5) {
            val x = vowel(p, listOf(600f, 1200f, 2500f)); val new = Voice.other(x, Random(seed)); val y = Voice.change(x, new)
            assertTrue(abs(12 * kotlin.math.log2(new.pitch / p)) > Voice.APART - 0.6)
            assertEquals("$p $new", new.pitch, Voice.middle(Voice.pitches(y)), new.pitch * 0.05f)
            assertEquals(x.size / new.pace, y.size.toFloat(), 200f); assertTrue(y.all { it.isFinite() && abs(it) <= 1f }); assertTrue(y.any { abs(it) > 0.1f })
        }
    }

    @Test fun `every voice ends up far from its own pitch`() {
        for (p in listOf(75f, 98f, 120f, 138f, 160f, 200f, 260f, 320f)) { val x = vowel(p, listOf(600f, 1200f, 2500f)); for (seed in 0 until 30) { val new = Voice.other(x, Random(seed)); assertTrue("$p $new", abs(12 * kotlin.math.log2(new.pitch / p)) > Voice.APART - 0.6) } }
    }

    @Test fun `the resonances move with the mouth`() {
        val x = vowel(100f, listOf(700f, 1900f)); val still = NewVoice(150f, 0.3f, 1f, List(4) { 1f }, List(6) { 0f }, 1f)
        val same = top(Voice.change(x, still), 1500, 2500); val longer = top(Voice.change(x, still.copy(mouth = 0.85f)), 1300, 2500); val shorter = top(Voice.change(x, still.copy(mouth = 1.18f)), 1500, 2700)
        assertEquals(1900f, same.toFloat(), 120f); assertEquals(1615f, longer.toFloat(), 130f); assertEquals(2242f, shorter.toFloat(), 140f)
    }

    @Test fun `two people end up with the same pitch and loudness, and one person never twice with the same`() {
        val low = vowel(90f, listOf(500f, 1400f, 2400f)); val high = FloatArray(low.size).also { vowel(230f, listOf(650f, 1700f, 2900f)).copyInto(it) }.map { it * 0.1f }.toFloatArray()
        val to = NewVoice(150f, 2f, 1f, List(4) { 1f }, List(6) { 0f }, 1f); val a = Voice.change(low, to); val b = Voice.change(high, to)
        assertEquals(Voice.middle(Voice.pitches(a)), Voice.middle(Voice.pitches(b)), 6f)
        fun power(x: FloatArray) = 10 * log10(x.sumOf { (it * it).toDouble() } / x.size)
        assertEquals(power(a), power(b), 2.0)
        assertEquals(50, (0 until 50).map { Voice.other(low, Random(it)) }.toSet().size)
    }

    @Test fun `silence, noise, clicks and very short notes are fine, and a long one is quick`() {
        val to = Voice.other(FloatArray(0), Random(1)); val r = Random(3)
        for (x in listOf(FloatArray(0), FloatArray(100), FloatArray(rate), FloatArray(rate) { r.nextFloat() * 2 - 1 }, FloatArray(rate).also { it[5000] = 1f }, FloatArray(rate) { if (it / 40 % 2 == 0) 1f else -1f })) assertTrue(Voice.change(x, to).all { it.isFinite() && abs(it) <= 1f })
        val long = vowel(120f, listOf(600f, 1200f, 2500f), 60f); val start = System.nanoTime(); Voice.change(long, to); val ms = (System.nanoTime() - start) / 1_000_000; println("60 s: $ms ms"); assertTrue("$ms ms", ms < 20_000)
    }

    @Test fun `another rate keeps the tone and drops what doesn't fit`() {
        fun tone(hz: Double, r: Int) = FloatArray(r) { (0.5 * sin(2 * PI * hz * it / r)).toFloat() }
        for (from in listOf(8_000, 22_050, 44_100, 48_000)) { val y = Voice.resample(tone(1000.0, from), from, rate); assertEquals(rate.toFloat(), y.size.toFloat(), 2f); for (i in 2000..4000) assertEquals("$from", 0.5 * sin(2 * PI * 1000 * i / rate), y[i].toDouble(), 0.01) }
        assertTrue(Voice.resample(tone(12_000.0, 48_000), 48_000, rate).drop(100).dropLast(100).all { abs(it) < 0.01f })
    }

    @Test fun `a recording read in pieces is the same as read whole`() {
        for ((rate, seconds) in listOf(48_000 to 23.7, 44_100 to 10.0, 11_025 to 31.3, 16_000 to 12.5, 8_000 to 0.4)) {
            val r = Random(rate); var v = 0f; val x = FloatArray((rate * seconds).toInt()) { v += (r.nextFloat() - 0.5f - v) * 0.3f; v }
            val whole = Voice.resample(x, rate, Voice.RATE); val pieces = Voice.Pieces(rate).apply { x.forEach(::add) }.end()
            assertEquals("$rate", whole.size.toFloat(), pieces.size.toFloat(), 1f)
            for (i in 0 until minOf(whole.size, pieces.size)) assertEquals("$rate at $i", whole[i], pieces[i], 1e-4f)
        }
    }

    @Test fun `the bars are as loud as the recording`() {
        val x = FloatArray(9_000) { if (it < 3_000) .2f else if (it < 6_000) -.4f else 0f }
        assertEquals(listOf(.5f, 1f, 0f), Voice.levels(x, 3).map { kotlin.math.round(it * 100) / 100 }); assertEquals(List(27) { 0f }, Voice.levels(FloatArray(0), 27)); assertEquals(27, Voice.levels(FloatArray(10) { 1f }, 27).size)
    }
}
