package app.careta.core

import java.io.ByteArrayOutputStream

/**
 * What a player needs to know to decode a track, written again from its parts, and a way to take notes out of the
 * compressed data. The picture and the sound themselves pass through untouched.
 */
internal sealed class Codec {
    /** The description for the copy, as a finished box. */
    abstract val entry: ByteArray
    /** Writes the [n] bytes of [sample] to [out] without anything a player doesn't need. */
    abstract fun clean(sample: ByteArray, n: Int, out: ByteArrayOutputStream)

    companion object {
        fun of(t: Track): Codec? = when (t.entry.type) {
            "avc1", "hvc1", "hev1" -> Video(t.entry)
            "mp4a" -> Aac.read(t.entry, t.scale)
            else -> null
        }
    }
}

/** H.264 and H.265. Their data is a row of units, each with a type; cameras and editors hide notes in some of them. */
internal class Video(from: Box) : Codec() {
    private val hevc = from.type != "avc1"
    private var lengthSize = 4
    val width = from.u16(24); val height = from.u16(26)
    override val entry: ByteArray

    init {
        val more = from.boxes(78)
        fun find(type: String) = more.firstOrNull { it.type == type }
        find("clap")?.let { if (it.s32(0) / it.s32(4).coerceAtLeast(1) != width || it.s32(8) / it.s32(12).coerceAtLeast(1) != height) throw BadVideo(tr("The edges of this video were cropped but are still in the file. Export it again from your editor first.")) }
        val config = (find(if (hevc) "hvcC" else "avcC") ?: damaged()).let { if (hevc) hevcConfig(it) else avcConfig(it) }
        entry = Bytes.box(
            from.type,
            // The compressor's name goes here in some files; phones leave it blank.
            Bytes().zeros(6).u16(1).zeros(16).u16(width).u16(height).u32(0x480000).u32(0x480000).u32(0).u16(1).u8(0).text(" ".repeat(31)).u16(0x18).u16(0xFFFF).done(),
            config,
            find("pasp")?.let { p -> Bytes.box("pasp") { u32(p.s32(0)); u32(p.s32(4)) } } ?: ByteArray(0),
            // The colours as plain numbers. A whole colour profile can name the screen it was made for, so that stays behind.
            find("colr")?.takeIf { it.name(0) == "nclx" || it.name(0) == "nclc" }?.let { c ->
                Bytes.box("colr") { text("nclx"); u16(c.u16(4)); u16(c.u16(6)); u16(c.u16(8)); u8(if (c.name(0) == "nclx") c.u8(10) and 0x80 else 0) }
            } ?: ByteArray(0),
            // Brightness limits of HDR video, plain numbers.
            find("mdcv")?.let { Bytes.box("mdcv", it.bytes(0, 24)) } ?: ByteArray(0),
            find("clli")?.let { Bytes.box("clli", it.bytes(0, 4)) } ?: ByteArray(0),
        )
    }

    private fun type(b: ByteArray, i: Int) = if (hevc) b[i].toInt() shr 1 and 0x3F else b[i].toInt() and 0x1F

    private fun avcConfig(c: Box): ByteArray {
        lengthSize = (c.u8(4) and 3) + 1
        var i = 6
        fun sets(n: Int, type: Int) = List(n) { val size = c.u16(i); c.bytes(i + 2, size).also { i += 2 + size } }.filter { it.isNotEmpty() && type(it, 0) == type }
        val sps = sets(c.u8(5) and 0x1F, 7)
        val pps = sets(c.u8(i++), 8)
        if (sps.isEmpty() || pps.isEmpty()) damaged()
        return Bytes.box("avcC") {
            add(c.bytes(0, 5)); u8(0xE0 or sps.size); sps.forEach { u16(it.size).add(it) }
            u8(pps.size); pps.forEach { u16(it.size).add(it) }
            if (c.u8(1) in listOf(100, 110, 122, 144) && c.size >= i + 4) { add(c.bytes(i, 3)); u8(0) }
        }
    }

    private fun hevcConfig(c: Box): ByteArray {
        lengthSize = (c.u8(21) and 3) + 1
        val kept = mutableListOf<Pair<Int, List<ByteArray>>>()
        var i = 23
        repeat(c.u8(22)) {
            val head = c.u8(i); val n = c.u16(i + 1); i += 3
            val units = List(n) { val size = c.u16(i); c.bytes(i + 2, size).also { i += 2 + size } }.mapNotNull { unit(it, 0, it.size) }
            if (head and 0x3F in listOf(32, 33, 34, 39) && units.isNotEmpty()) kept += head to units
        }
        return Bytes.box("hvcC") {
            add(c.bytes(0, 22)); u8(kept.size)
            for ((head, units) in kept) { u8(head and 0xBF).u16(units.size); units.forEach { u16(it.size).add(it) } }
        }
    }

    /** The unit to keep, or null. Only types that draw the picture stay; those left for private use are dropped. */
    private fun unit(b: ByteArray, at: Int, n: Int): ByteArray? {
        val head = if (hevc) 2 else 1
        if (n < head) return null
        val t = type(b, at)
        // Layers above the first hold a second eye or Dolby's extras. The first one is a whole video by itself.
        if (hevc && (b[at].toInt() and 1 shl 5 or (b[at + 1].toInt() and 0xFF shr 3)) != 0) return null
        if (t == (if (hevc) 39 else 6)) return notes(b.copyOfRange(at, at + n), head)
        return if (t in if (hevc) HEVC else AVC) b.copyOfRange(at, at + n) else null
    }

    /** Units with side notes. A few are needed to show the picture right and hold only small numbers; the rest can say anything. */
    private fun notes(b: ByteArray, head: Int): ByteArray? {
        val plain = ByteArrayOutputStream()
        var zeros = 0
        for (i in head until b.size) {
            if (zeros >= 2 && b[i].toInt() == 3) { zeros = 0; continue }
            zeros = if (b[i].toInt() == 0) zeros + 1 else 0
            plain.write(b[i].toInt())
        }
        val p = plain.toByteArray(); val kept = Bytes(); var any = false
        var i = 0
        fun number(): Int { var v = 0; while (i < p.size && p[i] == 0xFF.toByte()) { v += 255; i++ }; return if (i < p.size) v + (p[i++].toInt() and 0xFF) else -1 }
        while (i + 2 < p.size) {
            val type = number(); val size = number()
            if (size < 0 || size > p.size - i) break
            if (size <= (NOTES[type] ?: -1)) { any = true; kept.u8(type).u8(size).add(p.copyOfRange(i, i + size)) }
            i += size
        }
        if (!any) return null
        val out = Bytes().add(b.copyOf(head))
        zeros = 0
        for (x in kept.u8(0x80).done()) {
            if (zeros >= 2 && x in 0..3) { out.u8(3); zeros = 0 }
            zeros = if (x.toInt() == 0) zeros + 1 else 0
            out.u8(x.toInt())
        }
        return out.done()
    }

    override fun clean(sample: ByteArray, n: Int, out: ByteArrayOutputStream) {
        var i = 0; val before = out.size()
        while (i < n) {
            if (n - i < lengthSize) damaged()
            var size = 0L
            repeat(lengthSize) { size = size shl 8 or (sample[i++].toLong() and 0xFF) }
            if (size > n - i) damaged()
            unit(sample, i, size.toInt())?.let { u -> for (k in lengthSize - 1 downTo 0) out.write(u.size ushr (8 * k)); out.write(u) }
            i += size.toInt()
        }
        if (out.size() == before) damaged()
    }

    private companion object {
        val AVC = setOf(1, 2, 3, 4, 5, 7, 8, 9, 10, 11)
        val HEVC = (0..9) + (16..21) + (32..37)
        /** Where decoding can start, HDR brightness and the HDR curve, with the most bytes each can have. */
        val NOTES = mapOf(6 to 8, 137 to 24, 144 to 4, 147 to 1)
    }
}

/** AAC sound, the only kind phones record in their videos. */
internal class Aac private constructor(private val rate: Int, private val channels: Int, private val kind: Int, bitrates: ByteArray, setup: ByteArray) : Codec() {
    override val entry = Bytes.box(
        "mp4a", Bytes().zeros(6).u16(1).zeros(8).u16(channels).u16(16).u32(0).u32(rate.toLong() shl 16).done(),
        Bytes.box("esds") {
            u32(0); u8(3).u8(23 + setup.size).u16(0).u8(0)
            u8(4).u8(15 + setup.size).u8(0x40).u8(0x15).u8(0).u16(0x300).add(bitrates)
            u8(5).u8(setup.size).add(setup); u8(6).u8(1).u8(2)
        },
    )

    /** Encoders sign their work in filler at the start of a frame. The filler stays, blank, so nothing else moves. */
    override fun clean(sample: ByteArray, n: Int, out: ByteArrayOutputStream) {
        if (n == 0) damaged()
        val b = sample.copyOf(n)
        var at = 0
        fun bits(k: Int): Int { var v = 0; repeat(k) { v = v shl 1 or (b[at shr 3].toInt() shr (7 - (at and 7)) and 1); at++ }; return v }
        while (kind in PLAIN && n * 8 - at > 24) {
            var size = when (bits(3)) {
                6 -> bits(4).let { if (it == 15) 14 + bits(8) else it }
                4 -> { bits(4); val align = bits(1) == 1; val s = bits(8).let { if (it == 255) 255 + bits(8) else it }; if (align) at = at + 7 and 7.inv(); s }
                else -> break
            } * 8
            if (size > n * 8 - at) break
            while (size-- > 0) { b[at shr 3] = (b[at shr 3].toInt() and (0x80 shr (at and 7)).inv()).toByte(); at++ }
        }
        out.write(b)
    }

    companion object {
        /** AAC-LC, and the same with high-efficiency extras: the kinds whose frames start in a way we can read. */
        private val PLAIN = setOf(2, 5, 29)

        fun read(e: Box, scale: Int): Aac? {
            // QuickTime puts more numbers before the boxes, depending on the version.
            val version = e.u16(8)
            val inside = e.boxes(when (version) { 1 -> 44; 2 -> 64; else -> 28 })
            val d = inside.firstOrNull { it.type == "esds" } ?: inside.firstOrNull { it.type == "wave" }?.boxes()?.firstOrNull { it.type == "esds" } ?: return null
            var i = 4
            fun open(tag: Int): Int { if (d.u8(i++) != tag) damaged(); var n = 0; do { val b = d.u8(i++); n = n shl 7 or (b and 0x7F) } while (b and 0x80 != 0); return n }
            open(3); val flags = d.u8(i + 2); i += 3
            if (flags and 0x80 != 0) i += 2
            if (flags and 0x40 != 0) i += 1 + d.u8(i)
            if (flags and 0x20 != 0) i += 2
            open(4)
            if (d.u8(i) != 0x40) return null
            val bitrates = d.bytes(i + 5, 8); i += 13
            // The setup needs a few bytes; anything longer isn't setup.
            val setup = open(5).let { d.bytes(i, minOf(it, 8)) }
            if (setup.size < 2) damaged()
            val channels = setup[1].toInt() shr 3 and 0xF
            if (channels !in 1..7) return null
            val rate = if (version == 2 || e.u16(24) == 0) scale else e.u16(24)
            return Aac(rate, if (channels == 7) 8 else channels, setup[0].toInt() and 0xFF shr 3, bitrates, setup)
        }
    }
}
