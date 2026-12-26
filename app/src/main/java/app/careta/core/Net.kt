package app.careta.core

import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.stream.IntStream
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/** A stack of [c] pictures of [w] by [h] numbers. */
class Layers(val c: Int, val h: Int, val w: Int, val v: FloatArray = FloatArray(c * h * w))

/**
 * Runs a small vision model from tools/make_nets.py. It knows the twelve operations those models need and nothing else.
 * Written here instead of using a library because the usual ones weigh more than the whole app or come with Google's services.
 */
class Net(file: InputStream) {
    private class Step(val op: Int, val from: IntArray, val n: IntArray, val weights: Array<FloatArray>)
    private val steps: List<Step>
    private val results: IntArray
    /** The last step that needs each result, so memory is given back early. */
    private val lastUse: IntArray

    init {
        val b = ByteBuffer.wrap(file.use { it.readBytes() }).order(ByteOrder.LITTLE_ENDIAN)
        require(b.int == 0x3154454E) { "Not a model" }
        fun short() = b.short.toInt() and 0xFFFF
        fun byte() = b.get().toInt() and 0xFF
        val count = short()
        results = IntArray(short()).also { r -> for (i in r.indices) r[i] = short() }
        steps = List(count) {
            val op = byte(); val from = IntArray(byte()); val n = IntArray(byte()); val weights = byte()
            for (i in from.indices) from[i] = short()
            for (i in n.indices) n[i] = short()
            Step(op, from, n, Array(weights) { FloatArray(b.int) { half(short()) } })
        }
        lastUse = IntArray(count + 1) { -1 }
        steps.forEachIndexed { i, s -> s.from.forEach { lastUse[it] = i } }
        results.forEach { lastUse[it] = Int.MAX_VALUE }
    }

    /** [check] is called between steps and can stop the work by throwing. */
    fun run(input: Layers, check: () -> Unit = {}): List<Layers> {
        val made = arrayOfNulls<Layers>(steps.size + 1)
        made[0] = input
        steps.forEachIndexed { i, s ->
            check()
            val a = made[s.from[0]]!!
            // Work in the same memory when nobody needs the old numbers. Never in the caller's picture.
            val last = lastUse[s.from[0]] == i && s.from[0] != 0
            made[i + 1] = when (s.op) {
                0 -> convolve(a, s)
                1 -> each(a, last) { x -> if (x > 0) x else 0f }
                2 -> each(a, last) { x -> x * min(6f, max(0f, x + 3)) / 6 }
                3 -> { val (p, q) = s.weights[0].let { it[0] to it[1] }; each(a, last) { x -> min(1f, max(0f, p * x + q)) } }
                4 -> each(a, last) { x -> 1 / (1 + exp(-x)) }
                5 -> halve(a)
                6 -> Layers(a.c, 1, 1).also { o -> val n = a.h * a.w; for (c in 0 until a.c) { var t = 0f; for (k in c * n until (c + 1) * n) t += a.v[k]; o.v[c] = t / n } }
                7 -> both(a, made[s.from[1]]!!) { x, y -> x + y }
                8 -> both(a, made[s.from[1]]!!) { x, y -> x * y }
                9 -> grow(a, s.n[0])
                10 -> { val all = s.from.map { made[it]!! }; Layers(all.sumOf { it.c }, a.h, a.w).also { o -> var at = 0; for (l in all) { l.v.copyInto(o.v, at); at += l.v.size } } }
                11 -> double(a, s)
                else -> throw IllegalArgumentException("Unknown step ${s.op}")
            }
            for (f in s.from) if (lastUse[f] == i) made[f] = null
        }
        return results.map { made[it]!! }
    }

    private inline fun each(a: Layers, here: Boolean, crossinline f: (Float) -> Float): Layers {
        val o = if (here) a else Layers(a.c, a.h, a.w); val x = a.v; val y = o.v; val n = a.h * a.w
        parallel(a.c) { c -> for (i in c * n until (c + 1) * n) y[i] = f(x[i]) }
        return o
    }

    /** Either the same shape, or one of the two with a single number per layer. */
    private inline fun both(a: Layers, b: Layers, crossinline f: (Float, Float) -> Float): Layers {
        if (b.v.size > a.v.size) return both2(b, a) { x, y -> f(y, x) }
        return both2(a, b, f)
    }
    private inline fun both2(a: Layers, b: Layers, crossinline f: (Float, Float) -> Float): Layers {
        val o = Layers(a.c, a.h, a.w); val n = a.h * a.w
        if (a.v.size == b.v.size) for (i in o.v.indices) o.v[i] = f(a.v[i], b.v[i])
        else { require(b.v.size == a.c); for (c in 0 until a.c) { val y = b.v[c]; for (i in c * n until (c + 1) * n) o.v[i] = f(a.v[i], y) } }
        return o
    }

    private fun halve(a: Layers): Layers {
        val o = Layers(a.c, a.h / 2, a.w / 2); var at = 0
        for (c in 0 until a.c) for (y in 0 until o.h) {
            val i = (c * a.h + y * 2) * a.w; val j = i + a.w
            for (x in 0 until o.w) o.v[at++] = max(max(a.v[i + 2 * x], a.v[i + 2 * x + 1]), max(a.v[j + 2 * x], a.v[j + 2 * x + 1]))
        }
        return o
    }

    private fun grow(a: Layers, times: Int): Layers {
        val o = Layers(a.c, a.h * times, a.w * times)
        for (c in 0 until a.c) for (y in 0 until o.h) { val i = (c * a.h + y / times) * a.w; val j = (c * o.h + y) * o.w; for (x in 0 until o.w) o.v[j + x] = a.v[i + x / times] }
        return o
    }

    /** Twice the size, each number spreading over four. */
    private fun double(a: Layers, s: Step): Layers {
        val o = Layers(s.n[0], a.h * 2, a.w * 2); val k = s.weights[0]; val bias = s.weights[1]
        parallel(o.c) { c ->
            o.v.fill(bias[c], c * o.h * o.w, (c + 1) * o.h * o.w)
            for (i in 0 until a.c) for (part in 0 until 4) {
                val m = k[(i * o.c + c) * 4 + part]
                for (y in 0 until a.h) { val from = (i * a.h + y) * a.w; var to = (c * o.h + y * 2 + part / 2) * o.w + part % 2; for (x in 0 until a.w) { o.v[to] += m * a.v[from + x]; to += 2 } }
            }
        }
        return o
    }

    private fun convolve(a: Layers, s: Step): Layers {
        val (channels, size, stride, pad, alone) = s.n
        val k = s.weights[0]; val bias = s.weights[1]
        val o = Layers(channels, (a.h + 2 * pad - size) / stride + 1, (a.w + 2 * pad - size) / stride + 1)
        val area = o.h * o.w; val x = a.v; val y = o.v
        if (size == 1) { mix(a, o, k, bias); return o }
        parallel(channels) { c ->
            y.fill(bias[c], c * area, (c + 1) * area)
            val inputs = if (alone == 1) 1 else a.c
            for (i in 0 until inputs) {
                val source = if (alone == 1) c else i
                // Three wide and one step at a time is the usual kernel, so its three columns go together.
                val quick = size == 3 && stride == 1 && pad == 1 && a.w > 2
                if (quick) for (ky in 0 until 3) {
                    val at = ((c * inputs + i) * 3 + ky) * 3; val m0 = k[at]; val m1 = k[at + 1]; val m2 = k[at + 2]
                    for (row in 0 until o.h) {
                        val sy = row + ky - 1
                        if (sy < 0 || sy >= a.h) continue
                        val from = (source * a.h + sy) * a.w; val to = (c * o.h + row) * o.w; val end = a.w - 1
                        y[to] += m1 * x[from] + m2 * x[from + 1]
                        for (t in 1 until end) y[to + t] += m0 * x[from + t - 1] + m1 * x[from + t] + m2 * x[from + t + 1]
                        y[to + end] += m0 * x[from + end - 1] + m1 * x[from + end]
                    }
                } else for (ky in 0 until size) for (kx in 0 until size) {
                    val m = k[((c * inputs + i) * size + ky) * size + kx]
                    if (m == 0f) continue
                    // The part of the row where the kernel is inside the picture.
                    val first = max(0, (pad - kx + stride - 1) / stride); val last = min(o.w - 1, Math.floorDiv(a.w - 1 + pad - kx, stride))
                    for (row in 0 until o.h) {
                        val sy = row * stride + ky - pad
                        if (sy < 0 || sy >= a.h) continue
                        val from = (source * a.h + sy) * a.w + kx - pad; val to = (c * o.h + row) * o.w
                        if (stride == 1) for (t in first..last) y[to + t] += m * x[from + t] else for (t in first..last) y[to + t] += m * x[from + t * stride]
                    }
                }
            }
        }
        return o
    }

    /** The commonest step: each layer of [o] is a blend of all the layers of [a]. In pieces that fit in fast memory, four layers at a time. */
    private fun mix(a: Layers, o: Layers, k: FloatArray, bias: FloatArray) {
        val area = o.h * o.w; val x = a.v; val y = o.v; val piece = 4096
        parallel((area + piece - 1) / piece) { p ->
            val start = p * piece; val n = min(piece, area - start)
            for (c in 0 until o.c) {
                val to = c * area + start; val row = c * a.c
                y.fill(bias[c], to, to + n)
                var i = 0
                while (i + 3 < a.c) {
                    val m0 = k[row + i]; val m1 = k[row + i + 1]; val m2 = k[row + i + 2]; val m3 = k[row + i + 3]
                    val f0 = i * area + start; val f1 = f0 + area; val f2 = f1 + area; val f3 = f2 + area
                    for (t in 0 until n) y[to + t] += m0 * x[f0 + t] + m1 * x[f1 + t] + m2 * x[f2 + t] + m3 * x[f3 + t]
                    i += 4
                }
                while (i < a.c) { val m = k[row + i]; val f = i * area + start; for (t in 0 until n) y[to + t] += m * x[f + t]; i++ }
            }
        }
    }

    private inline fun parallel(n: Int, crossinline f: (Int) -> Unit) = IntStream.range(0, n).parallel().forEach { f(it) }

    companion object {
        /** A 16-bit float. */
        internal fun half(h: Int): Float {
            val sign = h shr 15 shl 31; val e = h shr 10 and 31; val m = h and 1023
            return when (e) {
                0 -> m / 16777216f * (if (sign == 0) 1 else -1)
                else -> Float.fromBits(sign or (e + 112 shl 23) or (m shl 13))
            }
        }
    }
}
