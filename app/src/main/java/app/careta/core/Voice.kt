package app.careta.core

import java.util.stream.IntStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * The voice a note comes out with. [pitch] is how high it is, in hertz, and [swing] how much it goes up and down, in semitones: both are set, not
 * moved, so they say nothing of the real ones. [mouth] stretches the resonances of the throat and mouth, each a little differently because of
 * [bends], and [tone] makes some parts of the sound stronger. [pace] is the speed.
 */
data class NewVoice(val pitch: Float, val swing: Float, val mouth: Float, val bends: List<Float>, val tone: List<Float>, val pace: Float)

/**
 * Changes who a recording sounds like, and not what it says. A voice is taken as two things, a buzz from the throat and a mouth that shapes it
 * (linear prediction), and each is changed on its own. Stretching the resonances by chance is the idea of the McAdams coefficient, the simple
 * method the VoicePrivacy challenges compare others with (Patino and others, "Speaker anonymisation using the McAdams coefficient", 2021).
 *
 * People who know you won't recognise it at once. A program made to compare voices, by someone who knows how this works, still may.
 */
object Voice {
    const val RATE = 16_000
    private const val HOP = 80 // 5 ms
    private const val WINDOW = 480
    private const val ORDER = 18
    private const val BINS = 256
    /** How far the new pitch is from the real one, in semitones. */
    const val APART = 8f
    private const val LOW = 65f; private const val HIGH = 400f

    /** A voice that is clearly not the one in [x], and different every time. */
    fun other(x: FloatArray, random: Random): NewVoice {
        val now = middle(pitches(if (x.size > RATE * 60) x.copyOf(RATE * 60) else x))
        fun between(a: Float, b: Float) = a + random.nextFloat() * (b - a)
        // Four semitones away, people were still recognised. The two ends are nineteen apart, so there is always room on one side.
        var pitch: Float; do pitch = between(80f, 240f) while (now > 0 && abs(semitones(pitch, now)) < APART)
        val up = if (now > 0) pitch > now else random.nextBoolean()
        return NewVoice(pitch, between(1.6f, 2.6f), if (up) between(1.10f, 1.20f) else between(0.83f, 0.91f), List(4) { between(0.96f, 1.04f) }, List(6) { between(-3f, 3f) }, between(0.94f, 1.07f))
    }

    private fun semitones(a: Float, b: Float) = 12 * ln(a / b) / ln(2f)
    /** The usual pitch, or 0 when nobody speaks. */
    fun middle(p: FloatArray): Float {
        val all = p.filter { it > 0 }.sorted(); if (all.size < 5) return 0f
        // The average of what is near the centre: a few mistakes don't count, and a voice that swings a lot doesn't make it jump.
        val centre = all[all.size / 2]; return centre * 2f.pow(all.map { semitones(it, centre) }.filter { abs(it) < 7 }.average().toFloat() / 12)
    }

    /** [x] at [RATE], from -1 to 1. */
    fun change(x: FloatArray, to: NewVoice, step: (Float) -> Unit = {}): FloatArray {
        if (x.size < WINDOW * 2) return FloatArray(x.size)
        val sound = clean(x); val frames = sound.size / HOP + 1; val pitch = pitches(sound); step(0.3f)
        val old = Array(frames) { FloatArray(ORDER) }; val new = Array(frames) { FloatArray(ORDER) }
        // A while at a time, so that it can be stopped and says how far it is.
        for (from in 0 until frames step SOME * 32) {
            step(0.3f + 0.4f * from / frames)
            together(from, min(frames, from + SOME * 32)) { some -> val warp = Warp(to); for (f in some) { predict(near(sound, f * HOP), old[f], null); warp.bend(old[f], new[f]) } }
        }
        val buzz = residual(sound, old); step(0.75f)
        return loud(speak(beats(buzz, pitch, to), new, to.pace)).also { step(1f) }
    }

    /** Gives pieces of what goes [from] one number [to] another to all the cores. None of them may need what another one finds out. */
    private fun together(from: Int, to: Int, act: (IntRange) -> Unit) =
        IntStream.range(0, (to - from + SOME - 1) / SOME).parallel().forEach { p -> act(from + p * SOME until min(to, from + (p + 1) * SOME)) }
    private const val SOME = 256

    /** Without the hum below the voice, and with the high part lifted so that it counts as much. */
    private fun clean(x: FloatArray): FloatArray {
        val out = FloatArray(x.size); var low = 0f; var last = 0f
        for (i in x.indices) { low += (x[i] - low) * 0.025f; val v = x[i] - low; out[i] = v - 0.95f * last; last = v }
        return out
    }

    /** The pitch every 5 ms, and 0 where there is none: between words, and in sounds such as an s. */
    fun pitches(x: FloatArray): FloatArray {
        // Half the rate is plenty for this, and four times quicker.
        val s = FloatArray(x.size / 2); var low = 0f; for (i in s.indices) { low += ((x[2 * i] + x[2 * i + 1]) / 2 - low) * 0.6f; s[i] = low }
        val rate = RATE / 2f; val first = (rate / HIGH).toInt(); val last = (rate / LOW).toInt(); val n = 240; val count = x.size / HOP + 1; val out = FloatArray(count)
        val strong = sqrt(s.fold(0.0) { a, v -> a + v * v } / max(1, s.size)).toFloat() * 0.15f
        together(0, count) { some -> val fit = FloatArray(last + 2); for (f in some) {
            val at = f * HOP / 2 - n / 2; if (at < 0 || at + n + last + 1 >= s.size) continue
            var own = 1e-9f; for (i in at until at + n) own += s[i] * s[i]
            if (sqrt(own / n) < strong) continue
            var other = 1e-9f; for (i in at + first - 1 until at + first - 1 + n) other += s[i] * s[i]
            var best = 0f
            for (lag in first - 1..last + 1) {
                var sum = 0f; for (i in at until at + n) sum += s[i] * s[i + lag]
                fit[lag] = sum / sqrt(own * other); if (lag in first..last) best = max(best, fit[lag])
                other += s[at + lag + n].let { it * it } - s[at + lag].let { it * it }; other = max(other, 1e-9f)
            }
            if (best < 0.6f) continue
            // The first good one: twice the time between beats fits as well, but is an octave lower.
            val lag = (first..last).first { fit[it] >= best * 0.9f && fit[it] >= fit[it - 1] && fit[it] >= fit[it + 1] || fit[it] == best }
            val a = fit[lag - 1]; val b = fit[lag]; val c = fit[lag + 1]; val bend = a - 2 * b + c
            out[f] = rate / (lag + if (bend < -1e-6f) ((a - c) / (2 * bend)).coerceIn(-0.5f, 0.5f) else 0f)
        } }
        // One odd value among its neighbours is a mistake.
        return FloatArray(count) { f -> val around = (f - 2..f + 2).map { out.getOrElse(it) { 0f } }.filter { it > 0 }.sorted(); if (around.size < 3) 0f else around[around.size / 2] }
    }

    private val hann = FloatArray(WINDOW) { (0.5 - 0.5 * cos(2 * PI * (it + 0.5) / WINDOW)).toFloat() }
    /** Keeps the prediction from following a single harmonic. */
    private val soft = DoubleArray(ORDER + 1) { exp(-0.5 * (2 * PI * 40 * it / RATE).let { w -> w * w }) * if (it == 0) 1.0001 else 1.0 }

    /** How alike the sound around [at] is to itself a few samples later. */
    private fun near(x: FloatArray, at: Int): DoubleArray {
        val w = FloatArray(WINDOW) { i -> val k = at - WINDOW / 2 + i; if (k in x.indices) x[k] * hann[i] else 0f }
        return DoubleArray(ORDER + 1) { lag -> var s = 0.0; for (i in lag until WINDOW) s += w[i] * w[i - lag]; s * soft[lag] + if (lag == 0) 1e-7 else 0.0 }
    }

    /** Levinson and Durbin: the filter into [a], the same as steps that can be blended without ever becoming unstable into [k]. */
    private fun predict(r: DoubleArray, a: FloatArray?, k: FloatArray?) {
        val c = DoubleArray(ORDER + 1); val t = DoubleArray(ORDER + 1); var left = r[0]
        for (i in 1..ORDER) {
            var sum = r[i]; for (j in 1 until i) sum += c[j] * r[i - j]
            val q = (-sum / left).coerceIn(-0.995, 0.995); k?.set(i - 1, q.toFloat())
            for (j in 1 until i) t[j] = c[j] + q * c[i - j]
            for (j in 1 until i) c[j] = t[j]
            c[i] = q; left *= 1 - q * q
        }
        if (a != null) for (i in 1..ORDER) a[i - 1] = c[i].toFloat()
    }

    /** What is left without the mouth: the buzz of the throat and the noise of the breath. */
    private fun residual(x: FloatArray, a: Array<FloatArray>) = FloatArray(x.size).also { out ->
        together(0, x.size / HOP + 1) { some ->
            for (n in some.first * HOP until min(x.size, (some.last + 1) * HOP)) {
                val at = n.toFloat() / HOP; val f = at.toInt(); val g = at - f; val p = a[f]; val q = a[min(f + 1, a.lastIndex)]
                var s = x[n]; for (i in 0 until ORDER) if (n > i) s += (p[i] * (1 - g) + q[i] * g) * x[n - 1 - i]; out[n] = s
            }
        }
    }

    /** Moves the resonances of a mouth to those of another one. */
    private class Warp(to: NewVoice) {
        private val re = DoubleArray(BINS * 2); private val im = DoubleArray(BINS * 2)
        private val from = FloatArray(BINS + 1); private val gain = DoubleArray(BINS + 1)
        init {
            val old = floatArrayOf(0f, 700f, 1500f, 2600f, 3800f, 8000f)
            val new = FloatArray(6) { i -> when (i) { 0 -> 0f; 5 -> 8000f; else -> old[i] * to.mouth * to.bends[i - 1] } }
            for (b in 0..BINS) {
                val hz = b * 8000f / BINS; val i = (1..5).first { hz <= new[it] }
                from[b] = (old[i - 1] + (hz - new[i - 1]) / (new[i] - new[i - 1]) * (old[i] - old[i - 1])) * BINS / 8000f
                val t = b * (to.tone.size - 1f) / BINS; val j = min(t.toInt(), to.tone.size - 2); val db = to.tone[j] + (to.tone[j + 1] - to.tone[j]) * (t - j)
                // The last bit is hiss, and says more about the microphone than about the words.
                gain[b] = 10.0.pow((db - max(0f, hz - 7000f) / 50) / 10.0)
            }
        }

        fun bend(a: FloatArray, k: FloatArray) {
            re.fill(0.0); im.fill(0.0); re[0] = 1.0; for (i in 0 until ORDER) re[i + 1] = a[i].toDouble()
            fft(re, im)
            val power = DoubleArray(BINS + 1) { 1 / (re[it] * re[it] + im[it] * im[it] + 1e-9) }
            for (b in 0..BINS) { val at = from[b]; val i = min(at.toInt(), BINS - 1); val g = at - i; re[b] = exp(ln(power[i]) * (1 - g) + ln(power[i + 1]) * g) * gain[b]; im[b] = 0.0 }
            for (b in 1 until BINS) { re[2 * BINS - b] = re[b]; im[2 * BINS - b] = 0.0 }
            fft(re, im)
            predict(DoubleArray(ORDER + 1) { re[it] * if (it == 0) 1.0001 else 1.0 }, null, k)
        }
    }

    /** The buzz with another pitch: each beat of the throat is taken whole and placed where the new voice has one. */
    private fun beats(buzz: FloatArray, pitch: FloatArray, to: NewVoice): FloatArray {
        val now = middle(pitch).let { if (it > 0) it else to.pitch }; val all = pitch.filter { it > 0 }.map { semitones(it, now) }
        val moves = if (all.size < 5) 1f else sqrt(all.fold(0f) { s, v -> s + v * v } / all.size).coerceAtLeast(0.3f)
        // The tune of a sentence is smoothed too: its little shakes belong to a person.
        val tune = FloatArray(pitch.size) { f -> var s = 0f; var n = 0; for (i in max(0, f - 6)..min(pitch.lastIndex, f + 6)) if (pitch[i] > 0) { s += semitones(pitch[i], now); n++ }; if (pitch[f] > 0) s / n else Float.NaN }
        val heart = FloatArray(buzz.size); var run = 0f; for (i in buzz.indices) { run += (buzz[i] * buzz[i] - run) * 0.12f; heart[i] = run }
        // Where the beats are. Without a pitch, every 5 ms.
        val marks = ArrayList<Int>(); val voiced = ArrayList<Float>(); var at = HOP
        while (at < buzz.size - HOP) {
            val p = pitch[min(at / HOP, pitch.lastIndex)]
            if (p <= 0) { marks += at; voiced += 0f; at += HOP; continue }
            val t = RATE / p; val free = voiced.isEmpty() || voiced.last() == 0f; val a = if (free) at else (marks.last() + t * 0.75f).toInt(); val b = (if (free) at + t else marks.last() + t * 1.25f).toInt().coerceAtMost(buzz.size - 1)
            if (a >= b) break
            var best = a; for (i in a..b) if (heart[i] > heart[best]) best = i
            marks += best; voiced += t; at = best + (t * 0.75f).toInt()
        }
        val out = FloatArray((buzz.size / to.pace).toInt() + HOP); var t = HOP.toFloat(); var m = 0; val random = Random(buzz.size)
        while (t < out.size - HOP && marks.isNotEmpty()) {
            val s = t * to.pace; while (m < marks.lastIndex && abs(marks[m + 1] - s) <= abs(marks[m] - s)) m++
            val old = voiced[m]; val tuneNow = tune[min((s / HOP).toInt(), tune.lastIndex)].let { if (it.isNaN()) 0f else it }
            val next = if (old == 0f) HOP.toFloat() else RATE / (to.pitch * 2f.pow((tuneNow * to.swing / moves).coerceIn(-7f, 7f) / 12))
            // Without a pitch, pieces are taken from around, or the same one twice would buzz.
            val from = if (old == 0f) marks[m] + random.nextInt(-HOP / 3, HOP / 3) else marks[m]
            val half = if (old == 0f) HOP else min(old, next).toInt(); val level = if (old == 0f) 1f else sqrt(next / old).coerceIn(0.7f, 1.4f)
            for (i in -half..half) { val a = from + i; val b = t.toInt() + i; if (a in buzz.indices && b in out.indices) out[b] += buzz[a] * level * (0.5f + 0.5f * cos(PI.toFloat() * i / half)) }
            t += next
        }
        return out
    }

    /** The buzz through the new mouth, as a chain of tubes, and the high part back to its place. */
    private fun speak(buzz: FloatArray, k: Array<FloatArray>, pace: Float): FloatArray {
        val b = FloatArray(ORDER + 1); val out = FloatArray(buzz.size); var last = 0f
        for (n in buzz.indices) {
            val at = min(n * pace / HOP, k.lastIndex.toFloat()); val f = at.toInt(); val g = at - f; val p = k[f]; val q = k[min(f + 1, k.lastIndex)]
            var s = buzz[n]
            for (i in ORDER downTo 1) { val r = p[i - 1] * (1 - g) + q[i - 1] * g; s -= r * b[i - 1]; b[i] = b[i - 1] + r * s }
            b[0] = s; last = s + 0.95f * last; out[n] = last
        }
        return out
    }

    /** Everybody equally loud, and nothing beyond what fits. */
    private fun loud(x: FloatArray): FloatArray {
        val parts = (x.indices step HOP * 4).map { from -> var sum = 0.0; val to = min(x.size, from + HOP * 4); for (i in from until to) sum += x[i] * x[i]; sum / (to - from) }.sorted(); val voice = sqrt(parts.drop(parts.size * 6 / 10).ifEmpty { listOf(0.0) }.average())
        if (voice < 1e-6) return x
        val g = (0.12 / voice).toFloat().coerceAtMost(30f)
        return FloatArray(x.size) { i -> (x[i] * g).let { v -> if (abs(v) < 0.8f) v else (if (v < 0) -1 else 1) * (0.8f + 0.2f * (1 - exp(-(abs(v) - 0.8f) / 0.2f))) } }
    }

    /** Plain and in place, for 512 values. */
    private fun fft(re: DoubleArray, im: DoubleArray) {
        val n = re.size; var j = 0
        for (i in 1 until n) { var bit = n shr 1; while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }; j = j xor bit; if (i < j) { re[i] = re[j].also { re[j] = re[i] }; im[i] = im[j].also { im[j] = im[i] } } }
        var len = 2
        while (len <= n) {
            val half = len / 2; val jump = n / len
            for (i in 0 until n step len) for (k in 0 until half) {
                val c = COS[k * jump]; val s = SIN[k * jump]; val a = i + k; val b = a + half
                val x = re[b] * c - im[b] * s; val y = re[b] * s + im[b] * c; re[b] = re[a] - x; im[b] = im[a] - y; re[a] += x; im[a] += y
            }
            len *= 2
        }
    }
    private val COS = DoubleArray(BINS) { cos(-PI * it / BINS) }
    private val SIN = DoubleArray(BINS) { sin(-PI * it / BINS) }

    /** The same as [resample] but ten seconds at a time, so that a long recording never has to fit whole at the rate it came with. */
    class Pieces(private val from: Int) {
        // A second more on each side, or the joins would be heard.
        private val now = FloatArray(from * 12); private var n = from; private val done = ArrayList<FloatArray>(); private var size = 0

        fun add(v: Float) { now[n++] = v; if (n == now.size) { keep(now, RATE * 10); now.copyInto(now, 0, from * 10, n); n = from * 2 } }
        private fun keep(x: FloatArray, count: Int) { done += resample(x, from, RATE).copyOfRange(RATE, RATE + count); size += count }
        fun end(): FloatArray {
            val left = ((n - from).toLong() * RATE / from).toInt(); now.fill(0f, n); if (left > 0) keep(now, left)
            val all = FloatArray(size); var at = 0; while (done.isNotEmpty()) { val p = done.removeAt(0); p.copyInto(all, at); at += p.size }; return all
        }
    }

    /** [x] at another rate, such as the 48,000 a phone records with. */
    fun resample(x: FloatArray, from: Int, to: Int): FloatArray {
        if (from == to) return x
        val ratio = from.toDouble() / to; val wide = max(1.0, ratio); val reach = (12 * wide).toInt()
        // Only what the new rate can hold goes through. The fractions repeat, so their weights are worked out once.
        fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)
        val turns = to / gcd(from, to); val tables = arrayOfNulls<FloatArray>(turns)
        return FloatArray((x.size / ratio).toInt()) { n ->
            val at = n.toLong() * from; val whole = (at / to).toInt(); val part = (at % to).toDouble() / to
            val t = tables[n % turns] ?: FloatArray(2 * reach) { i -> val d = i - reach + 1 - part; val u = d / wide; (if (abs(d) >= reach) 0.0 else (if (abs(u) < 1e-9) 1.0 else sin(PI * u * 0.94) / (PI * u * 0.94)) * (0.5 + 0.5 * cos(PI * d / reach))).toFloat() }.also { w -> val sum = w.sum(); for (i in w.indices) w[i] /= sum; tables[n % turns] = w }
            var s = 0f; for (i in t.indices) { val k = whole + i - reach + 1; if (k in x.indices) s += x[k] * t[i] }; s
        }
    }

    /** How loud each of [n] equal pieces of [x] is, next to the loudest: what draws it as bars. */
    fun levels(x: FloatArray, n: Int): List<Float> {
        val loud = List(n) { i ->
            val from = (i.toLong() * x.size / n).toInt(); val to = ((i + 1L) * x.size / n).toInt(); var sum = 0.0
            for (k in from until to) sum += x[k] * x[k]
            if (to > from) kotlin.math.sqrt(sum / (to - from)).toFloat() else 0f
        }
        val top = loud.max(); return loud.map { if (top > 0f) it / top else 0f }
    }
}
