package app.careta.docs

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import app.careta.core.Jpeg
import app.careta.docs.office.Xml
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt

/** Takes the metadata out of pictures inside documents without redrawing them, so they lose no quality. */
object Pictures {
    enum class Kind { JPEG, PNG, GIF, BMP, SVG, EMF, WMF, OTHER }

    fun kind(b: ByteArray): Kind = when {
        b.size > 3 && b[0].toInt() == -1 && b[1] == 0xD8.toByte() -> Kind.JPEG
        b.size > 8 && b[0] == 0x89.toByte() && b[1] == 'P'.code.toByte() -> Kind.PNG
        b.size > 6 && String(b, 0, 3, Charsets.ISO_8859_1) == "GIF" -> Kind.GIF
        b.size > 88 && int(b, 0) == 1 && int(b, 40) == 0x464D4520 -> Kind.EMF
        b.size > 26 && b[0] == 'B'.code.toByte() && b[1] == 'M'.code.toByte() -> Kind.BMP
        b.size > 40 && (int(b, 0) == 0x9AC6CDD7.toInt() || int(b, 0) == 0x00090001) -> Kind.WMF
        String(b, 0, minOf(b.size, 1000), Charsets.ISO_8859_1).contains("<svg") -> Kind.SVG
        else -> Kind.OTHER
    }

    /** Null when this kind of picture can't be cleaned. */
    fun clean(b: ByteArray): ByteArray? = when (kind(b)) {
        Kind.JPEG -> Jpeg.forDocument(b)
        Kind.PNG -> png(b)
        Kind.GIF -> gif(b)
        Kind.SVG -> Xml.write(Xml.parse(b).also { r ->
            r.remove { it.ns != "http://www.w3.org/2000/svg" || it.local in listOf("metadata", "title", "desc", "script") }
            r.walk { e -> e.attrs.keys.removeAll { k -> if (k.startsWith("xmlns:")) e.attrs[k] !in SVG_NS else ':' in k && e.attrNs(k) !in SVG_NS } }
        })
        Kind.EMF -> b.copyOf().also { c ->
            // The header can name the program and the document.
            val length = int(b, 60); val at = int(b, 64)
            if (length in 1..5000 && at >= 88 && at + length * 2 <= b.size) c.fill(0, at, at + length * 2)
            // So can remarks between the drawing instructions. Those marked EMF+ are drawing instructions too.
            var i = 0
            while (i + 16 <= b.size) { val n = int(b, i + 4); if (n < 8 || i.toLong() + n > b.size) break; if (int(b, i) == 70 && int(b, i + 12) != 0x2B464D45) c.fill(0, i + 12, i + n); i += n }
        }
        Kind.WMF -> b.copyOf().also { c ->
            var i = if (int(b, 0) == 0x00090001) 18 else 40
            while (i + 10 <= b.size) { val n = int(b, i).toLong() * 2; if (n < 6 || i + n > b.size) break; if (int(b, i + 4) and 0xFFFF == 0x0626 && int(b, i + 6) and 0xFFFF == 15) c.fill(0, i + 10, i + n.toInt()); i += n.toInt() }
        }
        Kind.BMP -> b.copyOf(int(b, 2).coerceIn(26, b.size))
        Kind.OTHER -> null
    }

    private val SVG_NS = setOf("http://www.w3.org/2000/svg", "http://www.w3.org/1999/xlink", "http://www.w3.org/XML/1998/namespace")
    private fun int(b: ByteArray, i: Int) = (3 downTo 0).fold(0) { v, k -> v shl 8 or (b[i + k].toInt() and 255) }

    private val CHUNKS = setOf("IHDR", "PLTE", "IDAT", "IEND", "tRNS", "gAMA", "cHRM", "sRGB", "pHYs", "sBIT", "bKGD", "acTL", "fcTL", "fdAT", "iCCP")
    private fun png(b: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(b.size); out.write(b, 0, 8)
        var i = 8
        while (i + 12 <= b.size) {
            val n = (0..3).fold(0) { v, k -> v shl 8 or (b[i + k].toInt() and 255) }
            require(n >= 0 && i + 12L + n <= b.size) { "Broken picture" }
            val name = String(b, i + 4, 4, Charsets.ISO_8859_1)
            if (name in CHUNKS) out.write(b, i, n + 12)
            i += n + 12
            if (name == "IEND") return out.toByteArray()
        }
        throw IllegalArgumentException("Broken picture")
    }

    private fun gif(b: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(b.size)
        fun u(i: Int) = b[i].toInt() and 255
        var i = 13 + if (u(10) and 0x80 != 0) 3 shl ((u(10) and 7) + 1) else 0
        out.write(b, 0, i)
        fun blocks(from: Int): Int { var p = from; while (u(p) != 0) p += u(p) + 1; return p + 1 }
        while (true) when (u(i)) {
            0x3B -> { out.write(0x3B); return out.toByteArray() }
            0x21 -> { val e = blocks(i + 2); if (u(i + 1) == 0xF9 || (u(i + 1) == 0xFF && String(b, i + 3, 8, Charsets.ISO_8859_1) == "NETSCAPE")) out.write(b, i, e - i); i = e }
            0x2C -> { val e = blocks(i + 10 + (if (u(i + 9) and 0x80 != 0) 3 shl ((u(i + 9) and 7) + 1) else 0) + 1); out.write(b, i, e - i); i = e }
            else -> throw IllegalArgumentException("Broken picture")
        }
    }

    /** Only the part people see. The numbers are how much is cut from each side, 0 to 1. Null when the picture can't be cut. */
    fun crop(b: ByteArray, left: Float, top: Float, right: Float, bottom: Float): ByteArray? {
        val kind = kind(b); if (kind != Kind.JPEG && kind != Kind.PNG) return null
        if (kind == Kind.JPEG && Jpeg.components(b) == 4) return null
        val all = BitmapFactory.decodeByteArray(b, 0, b.size, BitmapFactory.Options().apply { inScaled = false }) ?: return null
        val x = (all.width * left).roundToInt().coerceIn(0, all.width - 1); val y = (all.height * top).roundToInt().coerceIn(0, all.height - 1)
        val w = (all.width * (1 - right)).roundToInt().coerceIn(x + 1, all.width) - x; val h = (all.height * (1 - bottom)).roundToInt().coerceIn(y + 1, all.height) - y
        val part = Bitmap.createBitmap(all, x, y, w, h)
        val out = ByteArrayOutputStream()
        part.compress(if (kind == Kind.JPEG) Bitmap.CompressFormat.JPEG else Bitmap.CompressFormat.PNG, 94, out)
        if (part !== all) part.recycle(); all.recycle()
        return clean(out.toByteArray())
    }
}
