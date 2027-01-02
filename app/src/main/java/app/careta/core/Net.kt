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
        val x = a.v; val y = b.v; val z = o.v
        if (x.size == y.size) parallel(a.c) { c -> for (i in c * n until (c + 1) * n) z[i] = f(x[i], y[i]) }
        else { require(y.size == a.c); parallel(a.c) { c -> val v = y[c]; for (i in c * n until (c + 1) * n) z[i] = f(x[i], v) } }
        return o
    }

    private fun halve(a: Layers): Layers {
        val o = Layers(a.c, a.h / 2, a.w / 2); val from = a.v; val to = o.v
        parallel(a.c) { c ->
            for (y in 0 until o.h) {
                val i = (c * a.h + y * 2) * a.w; val j = i + a.w; val at = (c * o.h + y) * o.w
                for (x in 0 until o.w) to[at + x] = max(max(from[i + 2 * x], from[i + 2 * x + 1]), max(from[j + 2 * x], from[j + 2 * x + 1]))
            }
        }
        return o
    }

    private fun grow(a: Layers, times: Int): Layers {
        val o = Layers(a.c, a.h * times, a.w * times)
        val from = a.v; val to = o.v
        parallel(a.c) { c ->
            for (y in 0 until a.h) {
                val i = (c * a.h + y) * a.w; val j = (c * o.h + y * times) * o.w; var at = j
                for (x in 0 until a.w) { val v = from[i + x]; for (t in 0 until times) to[at++] = v }
                for (t in 1 until times) System.arraycopy(to, j, to, j + t * o.w, o.w)
            }
        }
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
        if (size == 3 && stride == 1 && pad == 1 && a.w > 2) { blur(a, o, k, bias, alone == 1); return o }
        parallel(channels) { c ->
            y.fill(bias[c], c * area, (c + 1) * area)
            val inputs = if (alone == 1) 1 else a.c
            for (i in 0 until inputs) {
                val source = if (alone == 1) c else i
                for (ky in 0 until size) for (kx in 0 until size) {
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

    /**
     * Three by three, one step at a time: the usual kernel. All nine numbers go together, and a few rows at a time, so what is
     * needed is still in fast memory for the next layer.
     */
    private fun blur(a: Layers, o: Layers, k: FloatArray, bias: FloatArray, alone: Boolean) {
        val w = a.w; val h = a.h; val x = a.v; val y = o.v; val inputs = if (alone) 1 else a.c; val end = w - 1; val none = FloatArray(w)
        parallel((h + ROWS - 1) / ROWS) { p ->
            for (c in 0 until o.c) for (row in p * ROWS until min(h, (p + 1) * ROWS)) {
                val to = (c * h + row) * w
                y.fill(bias[c], to, to + w)
                for (i in 0 until inputs) {
                    val m = (c * inputs + i) * 9; val from = ((if (alone) c else i) * h + row) * w
                    // Past the edge there is nothing.
                    val up = if (row > 0) x else none; val u = if (row > 0) from - w else 0; val down = if (row < h - 1) x else none; val d = if (row < h - 1) from + w else 0
                    val a0 = k[m]; val a1 = k[m + 1]; val a2 = k[m + 2]; val b0 = k[m + 3]; val b1 = k[m + 4]; val b2 = k[m + 5]; val c0 = k[m + 6]; val c1 = k[m + 7]; val c2 = k[m + 8]
                    y[to] += a1 * up[u] + a2 * up[u + 1] + b1 * x[from] + b2 * x[from + 1] + c1 * down[d] + c2 * down[d + 1]
                    // Android only works on several numbers at once when they all come from one array, so the rows in the middle have a line of their own.
                    if (row > 0 && row < h - 1) { val above = from - w; val below = from + w; for (t in 1 until end) y[to + t] += a0 * x[above + t - 1] + a1 * x[above + t] + a2 * x[above + t + 1] + b0 * x[from + t - 1] + b1 * x[from + t] + b2 * x[from + t + 1] + c0 * x[below + t - 1] + c1 * x[below + t] + c2 * x[below + t + 1] }
                    else for (t in 1 until end) y[to + t] += a0 * up[u + t - 1] + a1 * up[u + t] + a2 * up[u + t + 1] + b0 * x[from + t - 1] + b1 * x[from + t] + b2 * x[from + t + 1] + c0 * down[d + t - 1] + c1 * down[d + t] + c2 * down[d + t + 1]
                    y[to + end] += a0 * up[u + end - 1] + a1 * up[u + end] + b0 * x[from + end - 1] + b1 * x[from + end] + c0 * down[d + end - 1] + c1 * down[d + end]
                }
            }
        }
    }

    /** The commonest step: each layer of [o] is a blend of all the layers of [a]. In pieces that fit in fast memory, eight layers at a time. */
    private fun mix(a: Layers, o: Layers, k: FloatArray, bias: FloatArray) {
        val area = o.h * o.w; val x = a.v; val y = o.v
        parallel((area + PIECE - 1) / PIECE) { p ->
            val start = p * PIECE; val n = min(PIECE, area - start)
            for (c in 0 until o.c) {
                val to = c * area + start; val row = c * a.c
                y.fill(bias[c], to, to + n)
                var i = 0
                while (i + 7 < a.c) {
                    val m0 = k[row + i]; val m1 = k[row + i + 1]; val m2 = k[row + i + 2]; val m3 = k[row + i + 3]; val m4 = k[row + i + 4]; val m5 = k[row + i + 5]; val m6 = k[row + i + 6]; val m7 = k[row + i + 7]
                    val f0 = i * area + start; val f1 = f0 + area; val f2 = f1 + area; val f3 = f2 + area; val f4 = f3 + area; val f5 = f4 + area; val f6 = f5 + area; val f7 = f6 + area
                    for (t in 0 until n) y[to + t] += m0 * x[f0 + t] + m1 * x[f1 + t] + m2 * x[f2 + t] + m3 * x[f3 + t] + m4 * x[f4 + t] + m5 * x[f5 + t] + m6 * x[f6 + t] + m7 * x[f7 + t]
                    i += 8
                }
                while (i < a.c) { val m = k[row + i]; val f = i * area + start; for (t in 0 until n) y[to + t] += m * x[f + t]; i++ }
            }
        }
    }

    private inline fun parallel(n: Int, crossinline f: (Int) -> Unit) = IntStream.range(0, n).parallel().forEach { f(it) }

    companion object {
        /** Numbers of a layer, and rows, worked on at a time. Measured: larger ones fall out of fast memory and smaller ones cost more than they save. */
        private const val PIECE = 1024; private const val ROWS = 8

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
