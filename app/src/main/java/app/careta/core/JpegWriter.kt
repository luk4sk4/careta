package app.careta.core

import java.util.stream.IntStream
import kotlin.math.max
import kotlin.math.min

/** Groups of blocks at the start of a JPEG, in the order a phone writes them. */
data class JpegStyle(
    /** How strongly each frequency is rounded, in zigzag order: 64 for brightness, then 64 for colour. */
    val luma: List<Int>, val chroma: List<Int>,
    /** Colour kept at half height too (4:2:0), or only at half width (4:2:2). */
    val halfHeight: Boolean = true,
    /** Such as "QQFHHHH", with a capital letter per block. "qFh" puts all tables of a kind in one block, and "g" does so in another order. */
    val order: String = "QQFHHHH",
    /** With an R in [order]: how many squares of the picture go between marks from which a decoder can pick up again, or [QUARTER], [EVEN] or [ROW]. */
    val restart: Int = 0,
    /** Without colour, so with one table of each kind. */
    val grey: Boolean = false,
) {
    init { require(restart != 0 == ('R' in order)); require(luma.size == 64 && chroma.size == 64 && (luma + chroma).all { it in 1..255 }) }

    companion object {
        /** Marks that split the picture in four, for phones that compress it with four cores. */
        const val QUARTER = -4
        /** The same without the extra square that [QUARTER] gives to each part. */
        const val EVEN = -5
        /** A mark at the end of every line of squares. */
        const val ROW = -1

        // The example tables of the JPEG standard (Annex K), which most encoders scale. Zigzag order.
        private val LUMA = listOf(
            16, 11, 12, 14, 12, 10, 16, 14, 13, 14, 18, 17, 16, 19, 24, 40, 26, 24, 22, 22, 24, 49, 35, 37, 29, 40, 58, 51, 61, 60, 57, 51,
            56, 55, 64, 72, 92, 78, 64, 68, 87, 69, 55, 56, 80, 109, 81, 87, 95, 98, 103, 104, 103, 62, 77, 113, 121, 112, 100, 120, 92, 101, 103, 99,
        )
        private val CHROMA = listOf(17, 18, 18, 24, 21, 24, 47, 26, 26, 47, 99, 66, 56, 66) + List(50) { 99 }

        /** The usual scaling from 1 to 100 that libjpeg made common. */
        fun quality(q: Int, halfHeight: Boolean = true, order: String = "QQFHHHH"): JpegStyle {
            val scale = if (q < 50) 5000 / q else 200 - q * 2
            fun of(base: List<Int>) = base.map { ((it * scale + 50) / 100).coerceIn(1, 255) }
            return JpegStyle(of(LUMA), of(CHROMA), halfHeight, order)
        }
    }
}

/**
 * Writes a JPEG the way a given phone does. Android's own encoder can't: it always uses the same tables and works out new
 * Huffman codes for each picture, and both show that an app and not a camera made the file.
 */
object JpegWriter {
    /** [rows] fills an array with [w] pixels per row, as 0xAARRGGBB, for `count` rows starting at `y`. */
    fun write(style: JpegStyle, w: Int, h: Int, rows: (y: Int, count: Int, into: IntArray) -> Unit): ByteArray {
        require(w in 1..65535 && h in 1..65535)
        val unit = if (style.halfHeight && !style.grey) 16 else 8
        val across = if (style.grey) (w + 7) / 8 else (w + 15) / 16; val down = (h + unit - 1) / unit
        val perUnit = if (style.grey) 1 else if (style.halfHeight) 6 else 4
        val q = arrayOf(natural(style.luma), natural(style.chroma))

        val every = when (style.restart) { JpegStyle.QUARTER -> across * down / 4 + 1; JpegStyle.EVEN -> (across * down + 3) / 4; JpegStyle.ROW -> across; else -> style.restart }

        val out = Bits(max(1 shl 16, w * h / 3))
        head(out, style, w, h, every)
        // Several strips at a time: the arithmetic runs on every core and only the last step has to go in order.
        val batch = min(down, 16)
        val pixels = IntArray(w * unit * batch)
        val coefficients = ShortArray(across * perUnit * 64 * batch)
        val last = IntArray(3)
        var strip = 0; var done = 0
        while (strip < down) {
            val n = min(batch, down - strip)
            val y = strip * unit; val count = min(h - y, n * unit)
            rows(y, count, pixels)
            IntStream.range(0, n).parallel().forEach { i ->
                val start = i * across * perUnit * 64
                if (style.grey) grey(pixels, i * unit, count, w, across, q[0], coefficients, start) else transform(pixels, i * unit, count, w, across, style.halfHeight, q, coefficients, start)
            }
            for (block in 0 until n * across * perUnit) {
                if (every > 0 && block % perUnit == 0) { if (done > 0 && done % every == 0) { out.mark(done / every - 1); last.fill(0) }; done++ }
                val part = if (style.grey) 0 else (block % perUnit - (perUnit - 3)).coerceAtLeast(0)
                last[part] = code(out, coefficients, block * 64, last[part], part > 0)
            }
            strip += n
        }
        out.finish()
        return out.toByteArray()
    }

    private fun head(out: Bits, s: JpegStyle, w: Int, h: Int, every: Int) {
        out.raw(0xFF, 0xD8)
        var quant = 0; var huff = 0
        fun block(marker: Int, body: ByteArray) { out.raw(0xFF, marker, body.size + 2 shr 8, body.size + 2 and 0xFF); body.forEach { out.raw(it.toInt()) } }
        fun table(i: Int) = byteArrayOf(i.toByte()) + (if (i == 0) s.luma else s.chroma).map(Int::toByte)
        fun codes(i: Int): ByteArray { val c = CODES[i]; return byteArrayOf(c.id.toByte()) + c.lengths.map(Int::toByte) + c.values.map(Int::toByte) }
        for (c in s.order) when (c) {
            'Q' -> block(0xDB, table(quant++))
            'q' -> { block(0xDB, table(0) + table(1)); quant = 2 }
            'H' -> block(0xC4, codes(huff++))
            'h' -> { block(0xC4, (0..3).map(::codes).reduce(ByteArray::plus)); huff = 4 }
            'g' -> { block(0xC4, listOf(0, 2, 1, 3).map(::codes).reduce(ByteArray::plus)); huff = 4 }
            'F' -> block(0xC0, byteArrayOf(8, (h shr 8).toByte(), h.toByte(), (w shr 8).toByte(), w.toByte()) + if (s.grey) byteArrayOf(1, 1, 0x11, 0) else byteArrayOf(3, 1, if (s.halfHeight) 0x22 else 0x21, 0, 2, 0x11, 1, 3, 0x11, 1))
            'R' -> block(0xDD, byteArrayOf((every shr 8).toByte(), every.toByte()))
            else -> throw IllegalArgumentException("Unknown block $c")
        }
        check(if (s.grey) quant == 1 && huff == 2 else quant == 2 && huff == 4) { "Missing tables" }
        block(0xDA, if (s.grey) byteArrayOf(1, 1, 0, 0, 63, 0) else byteArrayOf(3, 1, 0, 2, 0x11, 3, 0x11, 0, 63, 0))
    }

    /** One strip of the picture into rounded frequencies. Pixels past the edge repeat the last one. */
    private fun transform(px: IntArray, top: Int, rows: Int, w: Int, across: Int, tall: Boolean, q: Array<IntArray>, out: ShortArray, start: Int) {
        val unit = if (tall) 16 else 8
        val ys = IntArray(16 * unit); val bs = IntArray(16 * unit); val rs = IntArray(16 * unit); val d = IntArray(64)
        var at = start
        for (mx in 0 until across) {
            for (y in 0 until unit) {
                val line = min(top + y, rows - 1) * w
                for (x in 0 until 16) {
                    val p = px[line + min(mx * 16 + x, w - 1)]
                    val r = p shr 16 and 0xFF; val g = p shr 8 and 0xFF; val b = p and 0xFF; val i = y * 16 + x
                    ys[i] = (19595 * r + 38470 * g + 7471 * b + 32768 shr 16) - 128
                    bs[i] = (-11059 * r - 21709 * g + 32768 * b + 8421375 shr 16) - 128
                    rs[i] = (32768 * r - 27439 * g - 5329 * b + 8421375 shr 16) - 128
                }
            }
            for (by in 0 until unit step 8) for (bx in 0 until 16 step 8) {
                for (y in 0 until 8) for (x in 0 until 8) d[y * 8 + x] = ys[(by + y) * 16 + bx + x]
                quantize(d, q[0], out, at); at += 64
            }
            for (c in arrayOf(bs, rs)) {
                for (y in 0 until 8) for (x in 0 until 8) {
                    // Rounding up and down in turns, so colours don't drift.
                    d[y * 8 + x] = if (tall) { val i = y * 32 + x * 2; c[i] + c[i + 1] + c[i + 16] + c[i + 17] + 1 + (x and 1) shr 2 }
                    else { val i = y * 16 + x * 2; c[i] + c[i + 1] + (x and 1) shr 1 }
                }
                quantize(d, q[1], out, at); at += 64
            }
        }
    }

    /** The same for a grey picture, which only needs one of the three equal colours. */
    private fun grey(px: IntArray, top: Int, rows: Int, w: Int, across: Int, q: IntArray, out: ShortArray, start: Int) {
        val d = IntArray(64)
        for (bx in 0 until across) {
            for (y in 0 until 8) for (x in 0 until 8) d[y * 8 + x] = (px[min(top + y, rows - 1) * w + min(bx * 8 + x, w - 1)] and 0xFF) - 128
            quantize(d, q, out, start + bx * 64)
        }
    }

    private fun quantize(d: IntArray, q: IntArray, out: ShortArray, at: Int) {
        for (i in 0 until 8) turn(d, i * 8, 1, first = true)
        for (i in 0 until 8) turn(d, i, 8, first = false)
        for (i in 0 until 64) {
            val v = d[ZIGZAG[i]]; val by = q[ZIGZAG[i]] * 8
            out[at + i] = (if (v < 0) -((-v + by / 2) / by) else (v + by / 2) / by).toShort()
        }
    }

    /** The accurate integer cosine transform (Loeffler, Ligtenberg and Moschytz) on one line of eight. The result is 8 times too large. */
    private fun turn(d: IntArray, o: Int, s: Int, first: Boolean) {
        val shift = if (first) 11 else 15; val half = 1 shl shift - 1
        var t0 = d[o] + d[o + 7 * s]; var t7 = d[o] - d[o + 7 * s]; val t1 = d[o + s] + d[o + 6 * s]; var t6 = d[o + s] - d[o + 6 * s]
        val t2 = d[o + 2 * s] + d[o + 5 * s]; var t5 = d[o + 2 * s] - d[o + 5 * s]; val t3 = d[o + 3 * s] + d[o + 4 * s]; var t4 = d[o + 3 * s] - d[o + 4 * s]
        val a = t0 + t3; val e = t0 - t3; val b = t1 + t2; val c = t1 - t2
        if (first) { d[o] = a + b shl 2; d[o + 4 * s] = a - b shl 2 } else { d[o] = a + b + 2 shr 2; d[o + 4 * s] = a - b + 2 shr 2 }
        t0 = (c + e) * 4433
        d[o + 2 * s] = t0 + e * 6270 + half shr shift; d[o + 6 * s] = t0 - c * 15137 + half shr shift
        val z5 = (t4 + t6 + t5 + t7) * 9633
        val z1 = (t4 + t7) * -7373; val z2 = (t5 + t6) * -20995; val z3 = (t4 + t6) * -16069 + z5; val z4 = (t5 + t7) * -3196 + z5
        t4 *= 2446; t5 *= 16819; t6 *= 25172; t7 *= 12299
        d[o + 7 * s] = t4 + z1 + z3 + half shr shift; d[o + 5 * s] = t5 + z2 + z4 + half shr shift
        d[o + 3 * s] = t6 + z2 + z3 + half shr shift; d[o + s] = t7 + z1 + z4 + half shr shift
    }

    /** Writes one block and returns its average, which the next block of the same kind is compared with. */
    private fun code(out: Bits, c: ShortArray, at: Int, last: Int, colour: Boolean): Int {
        val dc = CODES[if (colour) 2 else 0]; val ac = CODES[if (colour) 3 else 1]
        val now = c[at].toInt()
        out.value(dc, 0, now - last)
        var zeros = 0
        for (i in at + 1 until at + 64) {
            val v = c[i].toInt()
            if (v == 0) { zeros++; continue }
            while (zeros > 15) { out.bits(ac.code[0xF0], ac.size[0xF0]); zeros -= 16 }
            out.value(ac, zeros, v); zeros = 0
        }
        if (zeros > 0) out.bits(ac.code[0], ac.size[0])
        return now
    }

    private fun natural(zigzag: List<Int>) = IntArray(64).also { for (i in 0 until 64) it[ZIGZAG[i]] = zigzag[i] }

    /** The example Huffman codes of the standard, the ones cameras use because they don't have time to work out better ones. */
    private class Codes(val id: Int, val lengths: List<Int>, val values: List<Int>) {
        val code = IntArray(256); val size = IntArray(256)
        init {
            var next = 0; var i = 0
            for ((n, many) in lengths.withIndex()) { repeat(many) { code[values[i]] = next++; size[values[i]] = n + 1; i++ }; next = next shl 1 }
            check(i == values.size)
        }
    }

    private class Bits(size: Int) {
        private var b = ByteArray(size); private var n = 0
        private var held = 0L; private var many = 0

        private fun put(v: Int) { if (n == b.size) b = b.copyOf(n * 2); b[n++] = v.toByte() }
        fun raw(vararg v: Int) = v.forEach(::put)
        fun bits(v: Int, size: Int) {
            held = held shl size or v.toLong(); many += size
            while (many >= 8) { many -= 8; val byte = (held shr many).toInt() and 0xFF; put(byte); if (byte == 0xFF) put(0) }
            held = held and ((1L shl many) - 1)
        }
        fun value(c: Codes, zeros: Int, v: Int) {
            val size = 32 - Integer.numberOfLeadingZeros(if (v < 0) -v else v)
            val symbol = zeros shl 4 or size
            bits(c.code[symbol], c.size[symbol])
            if (size > 0) bits(if (v < 0) v + (1 shl size) - 1 else v, size)
        }
        private fun fill() { if (many > 0) bits((1 shl 8 - many) - 1, 8 - many) }
        fun mark(n: Int) { fill(); raw(0xFF, 0xD0 + n % 8) }
        fun finish() { fill(); raw(0xFF, 0xD9) }
        fun toByteArray(): ByteArray = b.copyOf(n)
    }

    private val ZIGZAG = intArrayOf(
        0, 1, 8, 16, 9, 2, 3, 10, 17, 24, 32, 25, 18, 11, 4, 5, 12, 19, 26, 33, 40, 48, 41, 34, 27, 20, 13, 6, 7, 14, 21, 28,
        35, 42, 49, 56, 57, 50, 43, 36, 29, 22, 15, 23, 30, 37, 44, 51, 58, 59, 52, 45, 38, 31, 39, 46, 53, 60, 61, 54, 47, 55, 62, 63,
    )

    private fun hex(s: String) = s.chunked(2).map { it.toInt(16) }
    private val CODES = listOf(
        Codes(0x00, listOf(0, 1, 5, 1, 1, 1, 1, 1, 1, 0, 0, 0, 0, 0, 0, 0), (0..11).toList()),
        Codes(0x10, listOf(0, 2, 1, 3, 3, 2, 4, 3, 5, 5, 4, 4, 0, 0, 1, 0x7D), hex(
            "0102030004110512213141061351610722711432 8191A1082342B1C11552D1F02433627282090A161718191A25262728292A3435363738393A434445464748494A535455565758595A636465666768696A737475767778797A838485868788898A92939495969798999AA2A3A4A5A6A7A8A9AAB2B3B4B5B6B7B8B9BAC2C3C4C5C6C7C8C9CAD2D3D4D5D6D7D8D9DAE1E2E3E4E5E6E7E8E9EAF1F2F3F4F5F6F7F8F9FA".replace(" ", ""))),
        Codes(0x01, listOf(0, 3, 1, 1, 1, 1, 1, 1, 1, 1, 1, 0, 0, 0, 0, 0), (0..11).toList()),
        Codes(0x11, listOf(0, 2, 1, 2, 4, 4, 3, 4, 7, 5, 4, 4, 0, 1, 2, 0x77), hex(
            "0001020311040521310612415107617113223281081442 91A1B1C109233352F0156272D10A162434E125F11718191A262728292A35363738393A434445464748494A535455565758595A636465666768696A737475767778797A82838485868788898A92939495969798999AA2A3A4A5A6A7A8A9AAB2B3B4B5B6B7B8B9BAC2C3C4C5C6C7C8C9CAD2D3D4D5D6D7D8D9DAE2E3E4E5E6E7E8E9EAF2F3F4F5F6F7F8F9FA".replace(" ", ""))),
    )
}
