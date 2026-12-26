package app.careta.core

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.time.Instant
import java.util.Locale
import java.util.zip.CRC32
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** What a copy says about itself. Without a [phone] it says nothing at all. */
class Label(val made: Instant?, val lat: Double?, val lon: Double?, val phone: Phone?, val offset: String?)

/** What the person should know about a finished copy: how many seconds were lost at the start to take out a trimmed part. */
class VideoMade(val lost: Double)

/**
 * Turns a video into a copy. A new file is built and only the picture and the sound go into it, sample by sample, so the
 * quality stays exactly the same. Labels, extra tracks, trimmed parts and anything between the samples stay behind.
 */
object VideoCopy {
    /** Files made by phones count the film in these ticks. */
    private const val TICKS = 10_000
    private const val HEAD = 16
    /** Encoders put a few silent frames before the sound starts. Those aren't something the person trimmed. */
    private const val PRIMING = 3

    /** A track with the samples that go into the copy: those from [first] until [end], except [skip]. */
    private class Take(val t: Track, val codec: Codec, val pick: IntArray, val lead: Double, val from: Long) {
        val sizes = IntArray(pick.size)
        val offsets = ArrayList<Long>(); val chunks = ArrayList<Int>()
        val start = t.times[pick[0]]
        /** Dropping samples leaves gaps, so each lasts until the next one is decoded. */
        fun lasts(k: Int) = if (k + 1 < pick.size) t.times[pick[k + 1]] - t.times[pick[k]] else t.lasts(pick[k])
        val length = (0 until pick.size).sumOf(::lasts)
        val shown = minOf(pick.maxOf { t.shown[it] + t.lasts(it) }, t.until) - from
        val seconds get() = lead + shown.toDouble() / t.scale
    }

    /** Writes the copy of [from] to [to], which must be empty, and checks it. Throws [BadVideo] when there can't be a safe one. */
    fun make(from: FileChannel, to: FileChannel, label: Label, step: (Float) -> Unit = {}): VideoMade {
        val film = Mp4(from)
        val (takes, lost) = choose(film)
        val sum = write(film, to, takes, label) { step(it * 0.8f) }
        check(to, takes, label, sum) { step(0.8f + it * 0.2f) }
        return VideoMade(lost)
    }

    private fun choose(film: Mp4): Pair<List<Take>, Double> {
        val video = film.tracks.firstOrNull { it.kind == "vide" && it.count > 1 } ?: throw BadVideo(tr("There is no picture in this file."))
        val picture = Codec.of(video) ?: throw BadVideo(tr("Careta can’t copy this kind of video yet. It reads H.264 and H.265, which is what phones record."))
        val sounds = film.tracks.filter { it.kind == "soun" && it.count > 0 }
        val sound = sounds.firstNotNullOfOrNull { t -> Codec.of(t)?.let { t to it } }
        if (sounds.isNotEmpty() && sound == null) throw BadVideo(tr("Careta can’t copy the sound of this video."))
        for (t in listOfNotNull(video, sound?.first)) if (t.edits > 1) throw BadVideo(tr("This video was cut and joined in a way that keeps the parts you took out. Export it again from your editor first."))

        val (pick, from) = trim(video)
        val lost = max(0.0, (from - video.from).toDouble() / video.scale)
        return listOfNotNull(Take(video, picture, pick, video.lead, from), sound?.let { (t, codec) -> listen(t, codec, lost) }) to lost
    }

    /**
     * Trimming often only marks where to start, and the rest stays in the file for anyone to find. Those frames are left
     * out. A video can only start at a complete frame, so it may start a little later than it did.
     */
    private fun trim(t: Track): Pair<IntArray, Long> {
        val all = 0 until t.count
        val early = all.any { t.shown[it] + t.lasts(it) <= t.from }
        val first = if (!early) 0 else all.firstOrNull { (t.key == null || t.key[it]) && t.shown[it] >= t.from - t.lasts(it) / 2 && t.shown[it] < t.until }
            ?: throw BadVideo(tr("This video was trimmed, but the part you took out is still in the file and Careta can’t separate it. Export it again from your editor first."))
        // Later frames may need the ones before them, so everything from the first one past the end goes.
        val end = (first until t.count).firstOrNull { t.shown[it] >= t.until } ?: t.count
        val pick = (first until end).filter { !early || t.shown[it] >= t.shown[first] }.toIntArray()
        if (pick.isEmpty()) damaged()
        return pick to if (early) t.shown[first] else t.from
    }

    /** The sound that goes with the picture, which starts [later] than it used to. */
    private fun listen(t: Track, codec: Codec, later: Double): Take? {
        val from = t.from + (max(0.0, later - t.lead) * t.scale).roundToLong()
        val hidden = (0 until t.count).count { t.times[it + 1] <= from }
        val first = if (hidden <= PRIMING && later == 0.0) 0 else (0 until t.count).firstOrNull { t.times[it] >= from } ?: return null
        val end = (first until t.count).firstOrNull { t.times[it] >= t.until } ?: t.count
        if (first == end) return null
        val begin = if (first == 0) from else t.times[first]
        return Take(t, codec, (first until end).toList().toIntArray(), max(0.0, t.lead - later) + (begin - from).toDouble() / t.scale, begin)
    }

    private fun write(film: Mp4, to: FileChannel, takes: List<Take>, label: Label, step: (Float) -> Unit): Long {
        val sum = CRC32(); val buffer = ByteArrayOutputStream(); var at = 0L
        fun flush() { val b = buffer.toByteArray(); buffer.reset(); if (at >= 0) sum.update(b); put(to, b) }
        put(to, brand(label)); val data = to.position()
        // The length is filled in at the end, as phones do.
        put(to, ByteArray(HEAD)); at = to.position()

        val next = IntArray(takes.size); val total = takes.sumOf { it.pick.size }
        var sample = ByteArray(1 shl 16)
        while (true) {
            // Half a second of one track, then of the other, so players can read straight on.
            val w = takes.indices.filter { next[it] < takes[it].pick.size }.minByOrNull { val k = takes[it]; (k.t.times[k.pick[next[it]]] - k.start).toDouble() / k.t.scale } ?: break
            val take = takes[w]; val t = take.t; val begin = t.times[take.pick[next[w]]]; var n = 0
            take.offsets += at
            while (next[w] < take.pick.size && (n == 0 || t.times[take.pick[next[w]]] - begin < t.scale / 2)) {
                val i = take.pick[next[w]]; val size = t.sizes[i]
                if (size > SAMPLE_LIMIT) damaged()
                if (sample.size < size) sample = ByteArray(size)
                film.read(t.offsets[i], sample, size)
                val before = buffer.size()
                take.codec.clean(sample, size, buffer)
                val made = buffer.size() - before
                take.sizes[next[w]++] = made; at += made; n++
                if (buffer.size() > 1 shl 20) flush()
            }
            take.chunks += n
            step(next.sum().toFloat() / total)
        }
        flush()
        put(to, moov(takes, label))
        to.position(data); put(to, Bytes().u32(1).text("mdat").u64(at - data).done())
        return sum.value
    }

    private fun put(to: FileChannel, b: ByteArray) { val x = ByteBuffer.wrap(b); while (x.hasRemaining()) to.write(x) }

    private fun brand(label: Label) = Bytes.box("ftyp") {
        if (label.phone?.names == NameStyle.PIXEL) text("isom").u32(0x200).text("isomiso2mp41") else text("mp42").u32(0).text("isommp42")
    }

    private fun moov(takes: List<Take>, label: Label): ByteArray {
        val now = label.made?.let { it.epochSecond + Mp4.EPOCH } ?: 0
        fun ticks(seconds: Double) = (seconds * TICKS).roundToLong()
        val head = Bytes.box("mvhd") {
            u32(0); u32(now); u32(now); u32(TICKS); u32(ticks(takes.maxOf { it.seconds }))
            u32(0x10000); u16(0x100); zeros(10); matrix(listOf(1, 0, 0, 1)); zeros(24); u32(takes.size + 1)
        }
        val fps = takes[0].let { v -> v.pick.size * v.t.scale.toDouble() / v.length.coerceAtLeast(1) }.let { real -> RATES.minBy { abs(it - real) } }
        return Bytes.box("moov", head, places(label), keys(label, fps), *takes.mapIndexed { i, k -> trak(k, i + 1, now, ::ticks) }.toTypedArray())
    }

    private fun Bytes.matrix(turn: List<Int>) { u32(turn[0] shl 16); u32(turn[1] shl 16); u32(0); u32(turn[2] shl 16); u32(turn[3] shl 16); zeros(12); u32(0x40000000) }

    /** The place, as Android writes it, and what Samsung adds to every video. */
    private fun places(label: Label): ByteArray {
        val samsung = label.phone?.takeIf { it.names == NameStyle.SAMSUNG }
        val at = if (label.lat != null && label.lon != null) Bytes.box("\u00A9xyz") { u16(18); u16(0x15C7); text("%+08.4f%+09.4f/".format(Locale.ROOT, label.lat, label.lon)) } else ByteArray(0)
        val own = if (samsung == null) emptyList() else listOf(
            Bytes.box("SDLN") { text("SEQ_PLAY") }, Bytes.box("smrd") { text("TRUEBLUE") },
            Bytes.box("auth") { u32(0); u16(0x15C7); text("Samsung ${samsung.model}"); u8(0) },
            Bytes.box("smta", ByteArray(4), Bytes.box("saut", ByteArray(6)), Bytes.box("mdln") { text(samsung.model) }),
        )
        return if (at.isEmpty() && own.isEmpty()) at else Bytes.box("udta", at, *own.toTypedArray())
    }

    private fun keys(label: Label, fps: Float): ByteArray {
        val phone = label.phone ?: return ByteArray(0)
        val rate = "com.android.capture.fps" to fps; val version = "com.android.version" to "${phone.android(label.made?.atOffset(java.time.ZoneOffset.UTC)?.toLocalDate())}"
        val maker = "com.android.manufacturer" to phone.make; val model = "com.android.model" to phone.model
        val all = when (phone.names) {
            NameStyle.SAMSUNG -> listOfNotNull(version, rate, label.offset?.let { "com.samsung.android.utc_offset" to it })
            NameStyle.PIXEL -> listOf(rate, model, maker)
            NameStyle.XIAOMI, NameStyle.ONEPLUS -> listOf(version, maker, model, rate)
        }
        return Bytes.box(
            "meta", handler("mdta", null),
            Bytes.box("keys") { u32(0); u32(all.size); for ((k, _) in all) { u32(k.length + 8); text("mdta$k") } },
            Bytes.box("ilst") {
                all.forEachIndexed { i, (_, v) ->
                    val data = Bytes.box("data") { if (v is Float) { u32(23); u32(0); u32(v.toRawBits()) } else { u32(1); u32(0); text("$v") } }
                    u32(data.size + 8); u32(i + 1); add(data)
                }
            },
        )
    }

    private fun handler(type: String, name: String?) = Bytes.box("hdlr") { zeros(8); text(type); zeros(12); if (name != null) text(name); u8(0) }

    private fun trak(k: Take, id: Int, now: Long, ticks: (Double) -> Long): ByteArray {
        val t = k.t; val video = k.codec is Video; val skip = k.from - k.start
        val turn = if (video) t.matrix.let { listOf(it[0], it[1], it[3], it[4]) } else listOf(1 shl 16, 0, 0, 1 shl 16)
        // Quarter turns and mirrors. Nothing a phone records is at another angle.
        if (turn.any { it != 0 && abs(it) != 1 shl 16 }) throw BadVideo(tr("This video is resized or tilted in a way Careta can’t copy."))
        val head = Bytes.box("tkhd") {
            u32(7); u32(now); u32(now); u32(id); u32(0); u32(ticks(k.seconds)); zeros(12); u16(if (video) 0 else 0x100); u16(0)
            matrix(turn.map { it shr 16 }); u16(if (video) t.width else 0); u16(0); u16(if (video) t.height else 0); u16(0)
        }
        val lead = ticks(k.lead)
        val edit = if (lead == 0L && skip == 0L) ByteArray(0) else Bytes.box("edts", Bytes.box("elst") {
            u32(0); u32(if (lead > 0) 2 else 1)
            if (lead > 0) { u32(lead); u32(-1); u32(0x10000) }
            u32(ticks(k.shown.toDouble() / t.scale)); u32(skip); u32(0x10000)
        })
        val all = k.pick.indices
        val shift = all.map { t.shown[k.pick[it]] - t.times[k.pick[it]] }
        val table = Bytes.box(
            "stbl", Bytes.box("stsd") { u32(0); u32(1); add(k.codec.entry) },
            runs("stts", 0, all.map(k::lasts)),
            if (shift.all { it == 0L }) ByteArray(0) else runs("ctts", if (shift.any { it < 0 }) 1 else 0, shift),
            if (t.key == null || !video) ByteArray(0) else Bytes.box("stss") { val keys = all.filter { t.key[k.pick[it]] }; u32(0); u32(keys.size); keys.forEach { u32(it + 1) } },
            Bytes.box("stsz") { u32(0); u32(0); u32(k.sizes.size); k.sizes.forEach(::u32) },
            Bytes.box("stsc") { val rows = k.chunks.indices.filter { it == 0 || k.chunks[it] != k.chunks[it - 1] }; u32(0); u32(rows.size); rows.forEach { u32(it + 1); u32(k.chunks[it]); u32(1) } },
            Bytes.box("co64") { u32(0); u32(k.offsets.size); k.offsets.forEach(::u64) },
        )
        return Bytes.box(
            "trak", head, edit,
            Bytes.box(
                "mdia", Bytes.box("mdhd") {
                    // Fine-grained clocks outgrow the short form within minutes.
                    if (k.length > 0xFFFFFFFFL) { u32(1 shl 24); u64(now); u64(now); u32(t.scale); u64(k.length) } else { u32(0); u32(now); u32(now); u32(t.scale); u32(k.length) }
                    u32(0)
                },
                handler(t.kind, if (video) "VideoHandle" else "SoundHandle"),
                Bytes.box(
                    "minf", if (video) Bytes.box("vmhd") { u32(1); zeros(8) } else Bytes.box("smhd", ByteArray(8)),
                    Bytes.box("dinf", Bytes.box("dref", Bytes().u32(0).u32(1).done(), Bytes.box("url ") { u32(1) })), table,
                ),
            ),
        )
    }

    /** A table that says how many samples in a row share a value. */
    private fun runs(type: String, version: Int, values: List<Long>) = Bytes.box(type) {
        val rows = ArrayList<LongArray>()
        for (v in values) if (rows.isNotEmpty() && rows.last()[1] == v) rows.last()[0]++ else rows += longArrayOf(1, v)
        u32(version shl 24); u32(rows.size); for ((n, v) in rows) { u32(n); u32(v) }
    }

    /** Opens the copy as a stranger would. It must hold the same samples, our label, and not one byte more. */
    private fun check(file: FileChannel, takes: List<Take>, label: Label, sum: Long, step: (Float) -> Unit) {
        fun sure(ok: Boolean) { if (!ok) throw BadVideo(tr("The copy didn’t pass its check, so it was thrown away.")) }
        val film = Mp4(file)
        sure(film.parts.map { it.type } == listOf("ftyp", "mdat", "moov"))
        sure(film.load(film.parts[0]).bytes().contentEquals(brand(label).copyOfRange(8, brand(label).size)))
        // The index is built from nothing but our own numbers, so it has to come out the same again.
        val index = moov(takes, label)
        sure(film.parts[2].end - film.parts[2].start == index.size.toLong() && film.moov.bytes().contentEquals(index.copyOfRange(8, index.size)))
        sure(film.tracks.map { it.kind } == takes.map { it.t.kind } && film.tracks.zip(takes).all { (a, b) -> a.sizes.contentEquals(b.sizes) })
        sure(film.tracks.sumOf { t -> t.sizes.sumOf { it.toLong() } } == film.parts[1].end - film.parts[1].start - HEAD)

        val clip = Clip.read(film)
        sure(clip.made == label.made?.let { Instant.ofEpochSecond(it.epochSecond) } && clip.loose == 0L && clip.trimmed == 0.0 && clip.tracks.isEmpty())
        sure(if (label.lat == null || label.lon == null) clip.lat == null else clip.lat != null && Geo.metres(label.lat, label.lon, clip.lat, clip.lon!!) < 20)
        sure(if (label.phone == null) clip.phone == null && clip.owner == null && clip.software == null && clip.notes.isEmpty() else clip.phone!!.endsWith(label.phone.model))

        val again = CRC32(); val b = ByteArray(1 shl 20); var at = film.parts[1].start + HEAD; val end = film.parts[1].end; val begin = at
        while (at < end) { val n = minOf(b.size.toLong(), end - at).toInt(); film.read(at, b, n); again.update(b, 0, n); at += n; step((at - begin).toFloat() / (end - begin)) }
        sure(again.value == sum)
    }

    private val RATES = listOf(24f, 25f, 30f, 50f, 60f, 120f, 240f)
    private const val SAMPLE_LIMIT = 64_000_000
}
