package app.careta.core

import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.math.roundToLong

/** One metadata field, already in the bytes TIFF wants (little-endian). */
class Tag(val id: Int, val type: Int, val count: Int, val data: ByteArray) {
    companion object {
        fun ascii(id: Int, text: String) = (text.toByteArray(Charsets.US_ASCII) + 0).let { Tag(id, 2, it.size, it) }
        fun bytes(id: Int, vararg v: Int) = Tag(id, 1, v.size, ByteArray(v.size) { v[it].toByte() })
        fun undefined(id: Int, data: ByteArray) = Tag(id, 7, data.size, data)
        fun short(id: Int, v: Int) = Tag(id, 3, 1, le(v.toLong(), 2))
        fun long(id: Int, v: Int) = Tag(id, 4, 1, le(v.toLong(), 4))
        fun rational(id: Int, vararg v: Pair<Long, Long>) =
            Tag(id, 5, v.size, v.fold(ByteArray(0)) { a, (n, d) -> a + le(n, 4) + le(d, 4) })
        fun signed(id: Int, n: Long, d: Long) = Tag(id, 10, 1, le(n, 4) + le(d, 4))
        fun decimal(id: Int, v: Double, scale: Long = 100) = rational(id, (v * scale).roundToLong() to scale)

        /** Whole degrees and minutes, and seconds in parts of [scale]. */
        fun degrees(id: Int, value: Double, scale: Long): Tag {
            val total = (abs(value) * 3600 * scale).roundToLong()
            val perMinute = 60L * scale
            return rational(id, total / (perMinute * 60) to 1L, total / perMinute % 60 to 1L, total % perMinute to scale)
        }

        internal fun le(v: Long, size: Int) = ByteArray(size) { (v ushr (8 * it)).toByte() }
    }
}

/** Builds the whole metadata block from nothing, so no field from the original can survive in it. */
object ExifWriter {
    private const val EXIF_POINTER = 0x8769
    private const val GPS_POINTER = 0x8825
    private const val INTEROP_POINTER = 0xA005

    /** [interop] says which rules the file follows, for phones that write it, and [about] adds to what is said of the [thumbnail]. */
    fun tiff(main: List<Tag>, exif: List<Tag>, gps: List<Tag>, thumbnail: ByteArray?, interop: List<Tag> = emptyList(), about: List<Tag> = emptyList()): ByteArray {
        fun size(tags: List<Tag>) = 2 + tags.size * 12 + 4 + tags.sumOf { if (it.data.size > 4) even(it.data.size) else 0 }
        val pointers = listOf(Tag.long(EXIF_POINTER, 0)) + if (gps.isEmpty()) emptyList() else listOf(Tag.long(GPS_POINTER, 0))
        val exifAt = 8 + size(main + pointers)
        val interopAt = exifAt + size(exif) + if (interop.isEmpty()) 0 else 12
        val inner = if (interop.isEmpty()) exif else exif + Tag.long(INTEROP_POINTER, interopAt)
        val gpsAt = interopAt + if (interop.isEmpty()) 0 else size(interop)
        val thumbIfdAt = gpsAt + if (gps.isEmpty()) 0 else size(gps)
        val first = main + pointers.map { Tag.long(it.id, if (it.id == EXIF_POINTER) exifAt else gpsAt) }

        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0x49, 0x49, 0x2A, 0, 8, 0, 0, 0))
        ifd(out, first, 8, if (thumbnail == null) 0 else thumbIfdAt)
        ifd(out, inner, exifAt, 0)
        if (interop.isNotEmpty()) ifd(out, interop, interopAt, 0)
        if (gps.isNotEmpty()) ifd(out, gps, gpsAt, 0)
        if (thumbnail != null) {
            fun tags(at: Int) = listOf(
                Tag.short(0x0103, 6), Tag.rational(0x011A, 72L to 1L), Tag.rational(0x011B, 72L to 1L),
                Tag.short(0x0128, 2), Tag.long(0x0201, at), Tag.long(0x0202, thumbnail.size),
            ) + about
            ifd(out, tags(thumbIfdAt + size(tags(0))), thumbIfdAt, 0)
            out.write(thumbnail)
        }
        return out.toByteArray()
    }

    private fun ifd(out: ByteArrayOutputStream, unsorted: List<Tag>, at: Int, next: Int) {
        check(out.size() == at)
        val tags = unsorted.sortedBy { it.id }
        var dataAt = at + 2 + tags.size * 12 + 4
        val data = ByteArrayOutputStream()
        out.write(Tag.le(tags.size.toLong(), 2))
        for (t in tags) {
            out.write(Tag.le(t.id.toLong(), 2)); out.write(Tag.le(t.type.toLong(), 2)); out.write(Tag.le(t.count.toLong(), 4))
            if (t.data.size <= 4) out.write(t.data.copyOf(4)) else {
                out.write(Tag.le(dataAt.toLong(), 4))
                data.write(t.data.copyOf(even(t.data.size)))
                dataAt += even(t.data.size)
            }
        }
        out.write(Tag.le(next.toLong(), 4))
        out.write(data.toByteArray())
    }

    private fun even(n: Int) = n + n % 2
}
