package app.careta.core

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.time.Instant

/** Why a video has no copy, in words for the person. */
class BadVideo(message: String) : IOException(message)

internal fun damaged(): Nothing = throw BadVideo(tr("This video is damaged or incomplete."))

/** Everything in an MP4 is a box: a length, a four-letter type, and contents that are often more boxes. */
internal class Box(private val b: ByteArray, val type: String, private val start: Int, private val end: Int) {
    val size get() = end - start

    private fun at(i: Int, n: Int): Int = if (i >= 0 && n >= 0 && i.toLong() + n <= size) start + i else damaged()
    fun u8(i: Int) = b[at(i, 1)].toInt() and 0xFF
    fun u16(i: Int) = u8(i) shl 8 or u8(i + 1)
    fun s32(i: Int) = u16(i) shl 16 or u16(i + 2)
    fun u32(i: Int) = s32(i).toLong() and 0xFFFFFFFFL
    fun s64(i: Int) = s32(i).toLong() shl 32 or u32(i + 4)
    fun bytes(i: Int = 0, n: Int = size - i): ByteArray = at(i, n).let { b.copyOfRange(it, it + n) }
    fun text(i: Int, n: Int = size - i) = String(bytes(i, n), Charsets.UTF_8).trimEnd('\u0000')
    fun name(i: Int) = String(bytes(i, 4), Charsets.ISO_8859_1)

    /** The boxes inside, after [skip] bytes. QuickTime may end a list with a few zeros. */
    fun boxes(skip: Int = 0): List<Box> {
        val found = ArrayList<Box>()
        var i = skip
        while (i + 8 <= size) {
            val long = u32(i) == 1L
            val n = when { long -> s64(i + 8); u32(i) == 0L -> (size - i).toLong(); else -> u32(i) }
            val head = if (long) 16 else 8
            if (n < head || n > size - i) damaged()
            found += Box(b, name(i + 4), start + i + head, start + i + n.toInt())
            i += n.toInt()
        }
        return found
    }

    fun find(vararg path: String): Box? = path.fold(this as Box?) { box, type -> box?.boxes()?.firstOrNull { it.type == type } }
    fun need(vararg path: String): Box = find(*path) ?: damaged()

    /** How many rows a table has, checked against the room there is for them. */
    fun rows(at: Int, width: Int): Int = u32(at).let { if (it * width > size - at - 4) damaged() else it.toInt() }
}

/** A box in the file itself, read only when it is needed. */
internal class Part(val type: String, val start: Long, val end: Long)

/**
 * One picture or sound track: where each sample is, when it is decoded ([times], with the end of the last one added)
 * and when it is shown ([shown]), all counted in [scale] ticks a second.
 */
internal class Track(
    val kind: String, val entry: Box, val scale: Int, val matrix: List<Int>, val width: Int, val height: Int,
    val sizes: IntArray, val offsets: LongArray, val times: LongArray, val shown: LongArray, val key: BooleanArray?,
    /** The edit: [lead] seconds of nothing, and then the samples shown [from] until [until]. */
    val lead: Double, val from: Long, val until: Long, val edits: Int,
) {
    val count get() = sizes.size
    fun lasts(i: Int) = times[i + 1] - times[i]
}

/** An MP4 or QuickTime file, opened for reading. Only its index is kept in memory. */
internal class Mp4(private val file: FileChannel) {
    val size: Long = file.size()
    val parts: List<Part> = parts()
    val moov: Box = parts.firstOrNull { it.type == "moov" }?.let(::load) ?: throw BadVideo(tr("This isn’t a video Careta can read, or it’s incomplete."))
    val tracks: List<Track> by lazy {
        if (moov.find("mvex") != null) throw BadVideo(tr("This video is stored in pieces, as streaming apps do. Careta can’t copy that."))
        moov.boxes().filter { it.type == "trak" }.map(::track)
    }

    /** When the file says it was made. Phones write this when the recording ends. */
    val made: Instant? = moov.need("mvhd").let { if (it.u8(0) == 1) it.s64(4) else it.u32(4) }.takeIf { it > 0 }
        ?.let { runCatching { Instant.ofEpochSecond(it - EPOCH) }.getOrNull() }?.takeIf { it.isAfter(Instant.EPOCH) }
    private val movieScale = moov.need("mvhd").let { it.u32(if (it.u8(0) == 1) 20 else 12) }.also { if (it == 0L) damaged() }
    val seconds: Double = moov.need("mvhd").let { if (it.u8(0) == 1) it.s64(24) else it.u32(16) }.let { if (it == 0xFFFFFFFFL || it < 0) 0.0 else it.toDouble() / movieScale }

    fun read(at: Long, into: ByteArray, n: Int) {
        val b = ByteBuffer.wrap(into, 0, n)
        while (b.hasRemaining()) if (file.read(b, at + b.position()) < 0) damaged()
    }

    /** The box list of the file. Anything after it that isn't a box is called "tail". */
    private fun parts(): List<Part> {
        val found = ArrayList<Part>()
        val head = ByteArray(16)
        var i = 0L
        while (i < size) {
            val some = minOf(16, size - i).toInt().also { read(i, head, it) }
            val b = Box(head, "", 0, some)
            val n = if (some < 8) -1L else when (b.u32(0)) { 0L -> size - i; 1L -> if (some == 16) b.s64(8) else -1L; else -> b.u32(0) }
            val known = n >= 8 && n <= size - i && b.bytes(4, 4).all { it in 32..126 || it == 0xA9.toByte() }
            if (!known) { found += Part("tail", i, size); break }
            found += Part(b.name(4), i, i + n); i += n
        }
        return found
    }

    fun load(p: Part): Box {
        if (p.end - p.start > INDEX_LIMIT) throw BadVideo(tr("This video is too long for Careta."))
        val b = ByteArray((p.end - p.start).toInt()).also { read(p.start, it, it.size) }
        return Box(b, "", 0, b.size).boxes().first()
    }

    private fun track(trak: Box): Track {
        val head = trak.need("tkhd"); val at = if (head.u8(0) == 1) 52 else 40
        val media = trak.need("mdia"); val mdhd = media.need("mdhd")
        val scale = mdhd.u32(if (mdhd.u8(0) == 1) 20 else 12).also { if (it !in 1..Int.MAX_VALUE) damaged() }.toInt()
        val refs = media.find("minf", "dinf", "dref")
        if (refs != null && refs.boxes(8).any { it.u8(3) and 1 == 0 }) throw BadVideo(tr("Part of this video is in another file."))
        val table = media.need("minf", "stbl"); val entries = table.need("stsd").boxes(8)
        if (entries.size != 1) throw BadVideo(tr("This video changes format halfway, which Careta can’t copy."))

        val stsz = table.need("stsz"); val same = stsz.s32(4)
        val count = if (same != 0) stsz.s32(8) else stsz.rows(8, 4)
        if (count !in 0..SAMPLE_LIMIT || same < 0) damaged()
        val sizes = IntArray(count) { if (same != 0) same else stsz.s32(12 + it * 4).also { n -> if (n < 0) damaged() } }
        val times = LongArray(count + 1)
        var n = 0
        table.need("stts").let { t -> repeat(t.rows(4, 8)) { r -> repeat(t.times(8 + r * 8, count - n)) { times[n + 1] = times[n] + t.u32(12 + r * 8); n++ } } }
        if (n != count) damaged()
        val shown = times.copyOf(count)
        n = 0
        table.find("ctts")?.let { t -> repeat(t.rows(4, 8)) { r -> repeat(t.times(8 + r * 8, count - n)) { shown[n++] += t.s32(12 + r * 8).toLong() } } }
        val key = table.find("stss")?.let { t -> BooleanArray(count).also { k -> repeat(t.rows(4, 4)) { r -> (t.u32(8 + r * 4) - 1).let { if (it in 0 until count) k[it.toInt()] = true else damaged() } } } }

        val (lead, from, until, edits) = edit(trak.find("edts", "elst"), scale)
        return Track(
            media.need("hdlr").name(8), entries[0], scale, (0 until 9).map { head.s32(at + it * 4) }, head.u16(at + 36), head.u16(at + 40),
            sizes, offsets(table, sizes), times, shown, key, lead, from, until, edits,
        )
    }

    private fun Box.times(at: Int, room: Int) = u32(at).let { if (it > room) damaged() else it.toInt() }

    private fun offsets(table: Box, sizes: IntArray): LongArray {
        val wide = table.find("co64"); val chunks = wide ?: table.need("stco")
        val runs = table.need("stsc"); val total = chunks.rows(4, if (wide != null) 8 else 4); val rows = runs.rows(4, 12)
        val out = LongArray(sizes.size); val data = parts.filter { it.type == "mdat" }
        var i = 0; var r = -1
        for (c in 0 until total) {
            while (r + 1 < rows && runs.u32(8 + (r + 1) * 12) <= c + 1) r++
            if (r < 0) damaged()
            var at = if (wide != null) chunks.s64(8 + c * 8) else chunks.u32(8 + c * 4)
            var left = runs.u32(12 + r * 12)
            while (left-- > 0 && i < sizes.size) {
                // Never outside the frames' own box, or a broken index could pass a label off as sound.
                if (data.none { at >= it.start && at + sizes[i] <= it.end }) damaged()
                out[i] = at; at += sizes[i++]
            }
        }
        if (i != sizes.size) damaged()
        return out
    }

    private data class Edit(val lead: Double, val from: Long, val until: Long, val edits: Int)

    private fun edit(list: Box?, scale: Int): Edit {
        val rows = list?.let { l -> val v1 = l.u8(0) == 1; val w = if (v1) 20 else 12
            (0 until l.rows(4, w)).map { val at = 8 + it * w; if (v1) l.s64(at) to l.s64(at + 8) else l.u32(at) to l.s32(at + 4).toLong() } }.orEmpty()
        val lead = rows.takeWhile { it.second < 0 }.sumOf { it.first.toDouble() / movieScale }
        val real = rows.dropWhile { it.second < 0 }
        val (length, from) = real.firstOrNull() ?: return Edit(lead, 0, Long.MAX_VALUE, 0)
        val until = if (length <= 0) Long.MAX_VALUE else from + Math.ceil(length.toDouble() * scale / movieScale).toLong()
        return Edit(lead, from, until, real.size)
    }

    companion object {
        /** MP4 counts seconds from 1904. */
        const val EPOCH = 2_082_844_800L
        private const val INDEX_LIMIT = 64_000_000L
        private const val SAMPLE_LIMIT = 4_000_000
    }
}

/** Puts bytes together, big-endian as MP4 wants them. */
internal class Bytes {
    private val out = ByteArrayOutputStream()
    fun u8(v: Int) = apply { out.write(v) }
    fun u16(v: Int) = u8(v ushr 8).u8(v)
    fun u32(v: Long) = u16((v ushr 16).toInt()).u16(v.toInt())
    fun u32(v: Int) = u32(v.toLong())
    fun u64(v: Long) = u32(v ushr 32).u32(v)
    fun zeros(n: Int) = apply { repeat(n) { out.write(0) } }
    fun text(s: String) = add(s.toByteArray(Charsets.ISO_8859_1))
    fun add(b: ByteArray) = apply { out.write(b) }
    fun done(): ByteArray = out.toByteArray()

    companion object {
        fun box(type: String, vararg inside: ByteArray): ByteArray {
            val b = Bytes().u32(8 + inside.sumOf { it.size }).text(type)
            inside.forEach(b::add)
            return b.done()
        }
        fun box(type: String, fill: Bytes.() -> Unit) = box(type, Bytes().apply(fill).done())
    }
}
