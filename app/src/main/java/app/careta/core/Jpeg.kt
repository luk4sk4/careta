package app.careta.core

import java.io.ByteArrayOutputStream

/** Just enough JPEG to take metadata out, put ours in, and check nothing else is there. */
object Jpeg {
    class Segment(val marker: Int, val start: Int, val end: Int)

    /** Every segment of the picture that starts at [from], up to the end-of-image marker. Compressed picture data is part of the scan segment before it. */
    fun segments(b: ByteArray, from: Int = 0): List<Segment> {
        fun at(i: Int) = if (i < b.size) b[i].toInt() and 0xFF else throw IllegalArgumentException("The JPEG ends too early")
        require(at(from) == 0xFF && at(from + 1) == 0xD8) { "Not a JPEG" }
        val found = mutableListOf<Segment>()
        var i = from + 2
        while (true) {
            require(at(i) == 0xFF) { "Broken JPEG" }
            val marker = at(i + 1)
            if (marker == 0xFF) { i++; continue }
            if (marker == 0xD9) return found + Segment(marker, i, i + 2)
            var end = i + 2 + (at(i + 2) shl 8 or at(i + 3))
            if (marker == 0xDA) while (!(at(end) == 0xFF && at(end + 1) != 0 && at(end + 1) !in 0xD0..0xD7)) end++
            found += Segment(marker, i, end)
            i = end
        }
    }

    private fun isMetadata(marker: Int) = marker in 0xE0..0xEF || marker == 0xFE

    /** The short mark Google's phones put after the metadata. It only says that this is a JPEG, 1 by 1. */
    val JFIF = byteArrayOf(0xFF.toByte(), 0xE0.toByte(), 0, 16, 0x4A, 0x46, 0x49, 0x46, 0, 1, 2, 0, 0, 1, 0, 1, 0, 0)
    /** An empty block that newer Pixels leave. */
    val EMPTY = byteArrayOf(0xFF.toByte(), 0xEB.toByte(), 0, 4, 0, 0)
    /** Whether every metadata block but the first one is one of those marks or a known colour table, byte for byte. */
    fun onlyMarksAfterFirst(jpeg: ByteArray): Boolean {
        val known = listOf(JFIF, EMPTY) + Profiles.all.map(Profiles::block)
        return segments(jpeg).filter { isMetadata(it.marker) }.drop(1).all { s -> jpeg.copyOfRange(s.start, s.end).let { b -> known.any(b::contentEquals) } }
    }

    /** The picture alone, plus [exif] when given, then [marks], and [late] after the tables, right before the size of the picture. */
    fun rebuild(jpeg: ByteArray, exif: ByteArray?, marks: List<ByteArray> = emptyList(), late: ByteArray? = null): ByteArray {
        val out = ByteArrayOutputStream(jpeg.size + (exif?.size ?: 0) + 32)
        out.write(byteArrayOf(0xFF.toByte(), 0xD8.toByte()))
        if (exif != null) {
            val body = "Exif\u0000\u0000".toByteArray(Charsets.US_ASCII) + exif
            val length = body.size + 2
            require(length <= 0xFFFF) { "Metadata too large" }
            out.write(byteArrayOf(0xFF.toByte(), 0xE1.toByte(), (length shr 8).toByte(), length.toByte()))
            out.write(body)
        }
        marks.forEach(out::write)
        for (s in segments(jpeg)) if (!isMetadata(s.marker)) { if (late != null && s.marker == 0xC0) out.write(late); out.write(jpeg, s.start, s.end - s.start) }
        return out.toByteArray()
    }

    private fun isAdobe(b: ByteArray, s: Segment) = s.marker == 0xEE && s.end - s.start >= 16 && String(b, s.start + 4, 5, Charsets.US_ASCII) == "Adobe"

    /** For pictures inside documents: the picture alone, byte for byte, plus the Adobe mark that says how its colours are stored. */
    fun forDocument(jpeg: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(jpeg.size)
        out.write(byteArrayOf(0xFF.toByte(), 0xD8.toByte()))
        for (s in segments(jpeg)) if (!isMetadata(s.marker)) out.write(jpeg, s.start, s.end - s.start) else if (isAdobe(jpeg, s)) {
            out.write(byteArrayOf(0xFF.toByte(), 0xEE.toByte(), 0, 14)); out.write(jpeg, s.start + 4, 12)
        }
        return out.toByteArray()
    }

    /** How many colour channels: 1 is grey, 3 is colour, 4 is for print. */
    fun components(jpeg: ByteArray) = segments(jpeg).first { it.marker in 0xC0..0xCF && it.marker !in listOf(0xC4, 0xC8, 0xCC) }.let { jpeg[it.start + 9].toInt() }

    /** Which metadata blocks a file holds, and whether anything is hidden after the picture. */
    fun metadataMarkers(jpeg: ByteArray) = segments(jpeg).map { it.marker }.filter(::isMetadata)
    fun hasTrailingData(jpeg: ByteArray) = segments(jpeg).last().end != jpeg.size
}
