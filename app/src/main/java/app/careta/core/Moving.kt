package app.careta.core

import java.io.ByteArrayOutputStream

/**
 * Pictures that move: GIF, and WebP and PNG with more than one frame. Drawing them again would lose colours in every frame, so
 * the copy gets the frames as they are and nothing else: no comments, notes, colour profiles or anything after the end.
 * Only parts known to be needed are copied. What isn't recognised stays behind.
 *
 * [mime] and [ending] say what kind it is, [bytes] is the copy and [notes] whether the notes of an app were left out. The usual
 * metadata and colours are left out too, but others report those.
 */
class Moving private constructor(val mime: String, val ending: String, val bytes: ByteArray, val notes: Boolean) {
    companion object {
        /** Null for a picture that stands still. Throws when one that moves is damaged. */
        fun read(b: ByteArray): Moving? = when {
            b.size > 13 && b.text(0, 4) == "GIF8" -> gif(b)
            b.size > 30 && b.text(0, 4) == "RIFF" && b.text(8, 8) == "WEBPVP8X" && b.u(20) and MOVES != 0 -> webp(b)
            b.size > 33 && b.u(0) == 0x89 && b.text(1, 3) == "PNG" -> png(b)
            else -> null
        }

        private fun ByteArray.u(i: Int) = this[i].toInt() and 255
        private fun ByteArray.text(i: Int, n: Int) = String(this, i, n, Charsets.ISO_8859_1)
        private fun damaged(): Nothing = throw IllegalArgumentException("Broken picture")

        /** https://www.w3.org/Graphics/GIF/spec-gif89a.txt */
        private fun gif(b: ByteArray): Moving? {
            val out = ByteArrayOutputStream(b.size)
            fun colours(flags: Int) = if (flags and 0x80 != 0) 3 shl ((flags and 7) + 1) else 0
            fun end(from: Int): Int { var p = from; while (b.u(p) != 0) p += b.u(p) + 1; return p + 1 }
            var i = 13 + colours(b.u(10)); var frames = 0; var notes = false
            // The byte after the background colour is the shape of the pixels, which nobody uses.
            out.write("GIF89a".toByteArray()); out.write(b, 6, 6); out.write(0); out.write(b, 13, i - 13)
            // The way each frame is shown belongs to the picture that comes next, not to a text that is left out.
            var control: ByteArray? = null
            try {
                while (true) when (b.u(i)) {
                    0x3B -> { out.write(0x3B); notes = notes || i + 1 < b.size; break }
                    0x21 -> {
                        val e = end(i + 2)
                        when {
                            b.u(i + 1) == 0xF9 && b.u(i + 2) == 4 && e == i + 8 -> control = b.copyOfRange(i, e)
                            // How often it starts again. The same block could hold other things after that.
                            b.u(i + 1) == 0xFF && b.u(i + 2) == 11 && b.text(i + 3, 11) in LOOPS && b.u(i + 14) == 3 && b.u(i + 15) == 1 -> { out.write(b, i, 18); out.write(0); notes = notes || e != i + 19 }
                            b.u(i + 1) == 0x01 -> control = null
                            else -> notes = true
                        }
                        i = e
                    }
                    0x2C -> { val e = end(i + 10 + colours(b.u(i + 9)) + 1); control?.let(out::write); control = null; out.write(b, i, e - i); i = e; frames++ }
                    else -> damaged()
                }
            } catch (_: IndexOutOfBoundsException) { // cut short: what is complete still plays
                if (frames == 0) damaged(); out.write(0x3B)
            }
            return if (frames > 1) Moving("image/gif", "gif", out.toByteArray(), notes) else null
        }

        /** https://developers.google.com/speed/webp/docs/riff_container */
        private fun webp(b: ByteArray): Moving? {
            val out = ByteArrayOutputStream(b.size); var frames = 0; var notes = false
            fun size(i: Int) = (3 downTo 0).fold(0) { v, k -> v shl 8 or b.u(i + 4 + k) }
            /** Goes over the parts between two places and says whether nothing was cut short. */
            fun parts(from: Int, to: Int, each: (String, Int, Int) -> Unit) {
                var i = from
                while (i + 8 <= to) { val n = size(i); if (n < 0 || i + 8L + n > to) damaged(); each(b.text(i, 4), i + 8, n); i += 8 + n + (n and 1) }
            }
            fun part(name: String, body: ByteArray, to: ByteArrayOutputStream) {
                to.write(name.toByteArray()); for (k in 0..3) to.write(body.size ushr 8 * k); to.write(body); if (body.size % 2 == 1) to.write(0)
            }
            parts(12, minOf(b.size.toLong(), 8L + size(0) and 0xFFFFFFFFL).toInt()) { name, at, n ->
                when (name) {
                    // Only whether it moves and can be seen through. The rest announces what is left out.
                    "VP8X" -> { if (n != 10) damaged(); part(name, b.copyOfRange(at, at + n).also { it[0] = (it[0].toInt() and (MOVES or CLEAR)).toByte(); it.fill(0, 1, 4) }, out) }
                    "ANIM" -> { if (n < 6) damaged(); part(name, b.copyOfRange(at, at + 6), out) }
                    "ANMF" -> {
                        if (n < 16) damaged()
                        val frame = ByteArrayOutputStream(n); frame.write(b, at, 16)
                        parts(at + 16, at + n) { inner, from, m -> if (inner in FRAME) part(inner, b.copyOfRange(from, from + m), frame) else notes = true }
                        part(name, frame.toByteArray(), out); frames++
                    }
                    "EXIF", "ICCP" -> Unit
                    else -> notes = true
                }
            }
            val whole = ByteArrayOutputStream(out.size() + 12); whole.write("RIFF".toByteArray()); for (k in 0..3) whole.write(out.size() + 4 ushr 8 * k); whole.write("WEBP".toByteArray()); out.writeTo(whole)
            return if (frames > 1) Moving("image/webp", "webp", whole.toByteArray(), notes || 8L + size(0) < b.size) else null
        }

        /** https://www.w3.org/TR/png-3 */
        private fun png(b: ByteArray): Moving? {
            val out = ByteArrayOutputStream(b.size); out.write(b, 0, 8)
            var i = 8; var frames = 0; var moves = false; var notes = false
            while (i + 12 <= b.size) {
                val n = (0..3).fold(0) { v, k -> v shl 8 or b.u(i + k) }; if (n < 0 || i + 12L + n > b.size) damaged()
                val name = b.text(i + 4, 4)
                if (name == "acTL") moves = true
                // Without that part before the picture it stands still, and then it is drawn again like any other.
                if (name == "IDAT" && !moves) return null
                if (name == "fcTL") frames++
                if (name in CHUNKS) out.write(b, i, n + 12) else if (name !in PLAIN) notes = true
                i += n + 12
                if (name == "IEND") return if (frames > 1) Moving("image/png", "png", out.toByteArray(), notes || i < b.size) else null
            }
            damaged()
        }

        private const val MOVES = 0x02
        private const val CLEAR = 0x10
        private val LOOPS = setOf("NETSCAPE2.0", "ANIMEXTS1.0")
        private val FRAME = setOf("ALPH", "VP8 ", "VP8L")
        private val CHUNKS = setOf("IHDR", "PLTE", "tRNS", "sRGB", "acTL", "fcTL", "IDAT", "fdAT", "IEND")
        private val PLAIN = setOf("eXIf", "iCCP", "gAMA", "cHRM", "sBIT", "bKGD", "pHYs", "hIST")
    }
}
