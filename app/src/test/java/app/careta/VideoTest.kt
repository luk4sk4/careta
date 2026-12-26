package app.careta

import app.careta.core.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption.*
import java.time.*

/** The samples come from tools/make_video_samples.py. Everything hidden in them is a word starting with SECRET. */
class VideoTest {
    @get:Rule val folder = TemporaryFolder()
    private val now = Instant.parse("2026-12-26T11:00:00Z")
    private val home = ZoneId.of("Europe/Madrid")
    private val nothing = Label(null, null, null, null, null)

    private fun sample(name: String) = File(javaClass.getResource("/videos/$name")!!.toURI())
    private fun clip(f: File) = FileChannel.open(f.toPath(), READ).use(Clip::read)
    private fun fake(f: File, who: Identity, dates: DateMode = DateMode.SHIFT, key: Long = 5) =
        Faker.film(clip(f), key, home, LocalDateTime.of(2026, 12, 20, 12, 0), who, dates, 77, now)

    private var lost = 0.0
    private fun copy(f: File, label: Label): File = folder.newFile().also { out ->
        FileChannel.open(f.toPath(), READ).use { i -> FileChannel.open(out.toPath(), READ, WRITE).use { o -> lost = VideoCopy.make(i, o, label).lost } }
    }
    private fun text(f: File) = String(f.readBytes(), Charsets.ISO_8859_1)
    private fun refused(name: String) = assertThrows(BadVideo::class.java) { copy(sample(name), nothing) }.message!!

    private val good = listOf("phone.mp4", "hevc.mp4", "iphone.mov", "silent.mp4", "trimmed.mp4")

    @Test fun `the scan finds what is hidden`() {
        val c = clip(sample("phone.mp4"))
        assertEquals(Instant.parse("2026-12-24T13:32:07Z"), c.made)
        assertEquals(39.4621, c.lat!!, 1e-6); assertEquals(-0.3744, c.lon!!, 1e-6)
        assertEquals("SM-SECRETmodel", c.phone); assertEquals("Android 15", c.software); assertEquals("SECRETowner", c.owner)
        assertTrue(c.notes.values.any { it.contains("SECRETkey") }); assertTrue(c.notes.keys.contains("XMP"))
        assertEquals(listOf("tx3g"), c.tracks); assertTrue(c.loose > 30)
        val apple = clip(sample("iphone.mov"))
        assertEquals("Apple iPhone SECRET", apple.phone); assertEquals(39.4621, apple.lat!!, 1e-6); assertEquals("SECRETsoftware", apple.software)
        assertEquals(1.5, clip(sample("trimmed.mp4")).trimmed, 0.05)
    }

    @Test fun `every identity turns every video into a consistent fake`() {
        for (who in Generator.year(77)) for (name in good) {
            val fake = fake(sample(name), who); val out = copy(sample(name), fake.label)
            val t = text(out); val c = clip(out)
            for (s in listOf("SECRET", "Lavc", "Lavf", "x264", "x265", "Apple", "iPhone", "+39.46", "VideoHandler", "xmpmeta")) assertFalse("$s in $name", t.contains(s))
            assertTrue(c.phone!!.endsWith(who.phone.model)); assertTrue(Geo.metres(c.lat!!, c.lon!!, who.city.lat, who.city.lon) < 1000)
            assertEquals(fake.made!!.epochSecond, c.made!!.epochSecond); assertTrue(fake.name.endsWith(".mp4"))
            assertTrue(c.tracks.isEmpty()); assertEquals(0L, c.loose); assertEquals(0.0, c.trimmed, 0.0)
        }
    }

    @Test fun `removing leaves nothing`() {
        for (name in good) {
            val out = copy(sample(name), nothing); val c = clip(out)
            assertFalse(text(out).contains("SECRET")); assertFalse(text(out).contains("android"))
            assertNull(c.made); assertNull(c.lat); assertNull(c.phone); assertTrue(c.notes.isEmpty())
        }
    }

    /** Phones name a video when it starts and date it when it ends; this is what gives a careless fake away. */
    @Test fun `the name, the date inside and the time zone agree`() {
        val summer = Clip(Instant.parse("2026-07-10T10:00:00Z"), 60.0, 1920, 1080, null, null, null, null, null, emptyMap(), emptyList(), 0.0, 0)
        for (seed in 0L..40L) for (who in Generator.year(seed)) {
            val f = Faker.film(summer, seed, home, LocalDateTime.MIN, who, DateMode.SHIFT, seed, now)
            val digits = f.name.filter { it.isDigit() }.drop(0).take(14)
            val zone = if (who.phone.names == NameStyle.PIXEL) ZoneOffset.UTC else ZoneId.of(who.city.zone)
            val start = LocalDateTime.parse(digits, java.time.format.DateTimeFormatter.ofPattern("yyyyMMddHHmmss")).atZone(zone).toInstant()
            assertEquals(f.name, 62, f.made!!.epochSecond - start.epochSecond)
            assertEquals("+0200", f.label.offset)
            assertTrue(f.made!! < summer.made); assertTrue(f.made!! > summer.made!!.minusSeconds(41 * 60))
        }
    }

    @Test fun `a video is never from the future, and photos and videos of one place share a fake place`() {
        val who = Generator.year(3)[0]
        val c = Clip(now.plusSeconds(9999), 600.0, 1920, 1080, 39.4621, -0.3744, null, null, null, emptyMap(), emptyList(), 0.0, 0)
        val film = Faker.film(c, 1, home, LocalDateTime.MIN, who, DateMode.KEEP, 3, now)
        assertFalse(film.made!!.isAfter(now.plusSeconds(1)))
        val photo = Faker.plan(Source(4000, 3000, 1, LocalDateTime.of(2026, 12, 1, 12, 0), true, 39.4621, -0.3744, null, null, 2), who, DateMode.KEEP, 3, now)
        assertTrue(Geo.metres(film.label.lat!!, film.label.lon!!, photo.lat, photo.lon) <= 90)
    }

    @Test fun `dates can be removed completely`() {
        val f = fake(sample("phone.mp4"), Generator.year(3)[0], DateMode.REMOVE)
        assertNull(clip(copy(sample("phone.mp4"), f.label)).made); assertTrue(f.name, f.name.matches(Regex("VID_\\d{4}\\.mp4")))
    }

    @Test fun `trimmed parts are really gone`() {
        val out = copy(sample("trimmed.mp4"), nothing)
        // Frames are complete every two seconds, and the cut was at one and a half.
        assertEquals(0.5, lost, 0.05); assertEquals(3.0, clip(out).seconds, 0.1)
        assertTrue(refused("stuck.mp4").contains("trimmed"))
        copy(sample("hevc.mp4"), nothing); assertEquals(0.0, lost, 0.0)
    }

    @Test fun `what can't be copied safely is refused with a reason`() {
        assertTrue(refused("joined.mp4").contains("cut and joined")); assertTrue(refused("pieces.mp4").contains("pieces"))
        assertTrue(refused("old.mp4").contains("H.264")); assertTrue(refused("sound.mp4").contains("no picture"))
        assertTrue(refused("cut.mp4").contains("damaged"))
    }

    /** Whatever happens to a file, there is either a clean copy or a reason. */
    @Test fun `broken files never crash or leak`() {
        // Not the ones among the frames: a broken index can call any of those bytes sound, and then they are.
        val labels = Regex("SECRET(handler|encoder|title|owner|model|camera|xmp|key|free|uuid|tail)")
        val whole = sample("phone.mp4").readBytes(); val random = kotlin.random.Random(1); var refused = 0
        val index = String(whole, Charsets.ISO_8859_1).indexOf("moov")
        repeat(600) {
            val b = whole.copyOf(if (it % 5 == 0) random.nextInt(whole.size) else whole.size)
            repeat(1 + it % 4) { val at = random.nextInt(index, whole.size); if (at < b.size) b[at] = random.nextInt().toByte() }
            val f = folder.newFile().apply { writeBytes(b) }
            try { clip(f); assertFalse("round $it", labels.containsMatchIn(text(copy(f, nothing)))) } catch (e: BadVideo) { refused++ }
        }
        assertTrue("$refused", refused in 60..590)
    }

    /** Needs ffmpeg. Every frame and every sound must decode to exactly the same as in the original. */
    @Test fun `picture and sound are untouched`() {
        assumeTrue(runCatching { ProcessBuilder("ffmpeg", "-version").redirectErrorStream(true).start().run { inputStream.readBytes(); waitFor() } == 0 }.getOrDefault(false))
        fun decode(f: File, stream: String) = ProcessBuilder("ffmpeg", "-v", "error", "-i", f.path, "-map", "0:$stream:0", "-f", "framemd5", "-").redirectError(folder.newFile()).start()
            .run { inputStream.bufferedReader().readLines().also { waitFor() } }.filter { !it.startsWith("#") }.map { it.split(",").map(String::trim).let { c -> c[2] to c.last() } }
        for (name in good - "trimmed.mp4") {
            val out = copy(sample(name), fake(sample(name), Generator.year(77)[1]).label)
            for (s in if (name == "silent.mp4") listOf("v") else listOf("v", "a")) { val a = decode(sample(name), s); assertTrue(a.isNotEmpty()); assertEquals("$name $s", a, decode(out, s)) }
        }
        val before = decode(sample("trimmed.mp4"), "v").map { it.second }; val after = decode(copy(sample("trimmed.mp4"), nothing), "v").map { it.second }
        assertEquals(before.takeLast(after.size), after); assertEquals(90, after.size)
    }

    @Test fun `a very fine clock keeps its length`() {
        val b = sample("silent.mp4").readBytes(); val t = String(b, Charsets.ISO_8859_1)
        fun put(type: String, at: Int, v: Int) { ByteBuffer.wrap(b).putInt(t.indexOf(type) + 4 + at, v) }
        // Thirty frames of half a second, counted in two thousand million ticks a second.
        put("mdhd", 12, 2_000_000_000); put("stts", 12, 1_000_000_000); put("elst", 8, 0)
        val out = copy(folder.newFile().apply { writeBytes(b) }, nothing)
        assertEquals(15.0, clip(out).seconds, 0.01)
        val head = FileChannel.open(out.toPath(), READ).use { Mp4(it).moov.need("trak", "mdia", "mdhd") }
        assertEquals(30_000_000_000L, head.s64(24))
    }

    @Test fun `long files are addressed past four gigabytes`() {
        // The film's data moved five gigabytes along, in a file that is empty in between.
        val b = sample("silent.mp4").readBytes(); val f = File(folder.root, "long.mp4"); val by = 5_000_000_000L
        val m = FileChannel.open(sample("silent.mp4").toPath(), READ).use { Mp4(it).let { m -> m.parts.map { p -> Triple(p.type, p.start, p.end) } to m.tracks[0].offsets.toList() } }
        val data = m.first.first { it.first == "mdat" }; val moov = m.first.first { it.first == "moov" }
        val table = String(b, Charsets.ISO_8859_1).indexOf("stco") + 8
        val chunks = ByteBuffer.wrap(b).getInt(table)
        assumeTrue(chunks == 1)
        // One chunk: turn stco into co64 by hand and grow the boxes around it by four bytes.
        val index = java.io.ByteArrayOutputStream()
        fun grow(from: Int, to: Int) {
            var i = from
            while (i < to) {
                val n = ByteBuffer.wrap(b).getInt(i); val type = String(b, i + 4, 4, Charsets.ISO_8859_1)
                if (type == "stco") index.write(Bytes.box("co64") { u32(0); u32(1); u64(ByteBuffer.wrap(b).getInt(table + 4) + by) })
                else if (type in listOf("moov", "trak", "mdia", "minf", "stbl")) { index.write(Bytes().u32(n + 4).text(type).done()); grow(i + 8, i + n) } else index.write(b, i, n)
                i += n
            }
        }
        grow(moov.second.toInt(), moov.third.toInt())
        // Sparse, so the empty part takes no room on the disk.
        FileChannel.open(f.toPath(), CREATE_NEW, WRITE, SPARSE).use { r ->
            r.write(ByteBuffer.wrap(b, 0, data.second.toInt())); r.write(ByteBuffer.wrap(Bytes().u32(1).text("mdat").u64(by + data.third - data.second).done()))
            r.position(by + data.second + 8); r.write(ByteBuffer.wrap(b, data.second.toInt() + 8, (data.third - data.second).toInt() - 8)); r.write(ByteBuffer.wrap(index.toByteArray()))
        }
        val small = copy(sample("silent.mp4"), nothing)
        assertArrayEquals(small.readBytes(), copy(f, nothing).readBytes())
    }
}
