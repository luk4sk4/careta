package app.careta

import app.careta.core.*
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.time.Instant

/** What a photo file holds next to its picture. The HEIC samples come from tools/make_heic.py. */
class HiddenTest {
    private fun sample(name: String) = javaClass.getResourceAsStream("/heic/$name.heic")!!.readBytes()
    private fun video(name: String) = javaClass.getResourceAsStream("/videos/$name")!!.readBytes()

    private fun picture(w: Int, h: Int, metadata: ByteArray? = null) = Jpeg.rebuild(JpegWriter.write(JpegStyle.quality(80), w, h) { _, _, into -> into.fill(0xFF446688.toInt()) }, metadata)

    /** A list of blocks as Samsung ends its photos with. */
    private fun samsung(vararg blocks: Pair<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        fun int(v: Int) = out.write(byteArrayOf(v.toByte(), (v shr 8).toByte(), (v shr 16).toByte(), (v shr 24).toByte()))
        val sizes = blocks.map { (name, body) -> val from = out.size(); int(0x0A010000); int(name.length); out.write(name.toByteArray()); out.write(body); out.size() - from }
        out.write("SEFH".toByteArray()); int(107); int(blocks.size)
        sizes.forEachIndexed { i, n -> int(0x0A010000); int(sizes.drop(i).sum()); int(n) }
        int(12 + 12 * blocks.size); out.write("SEFT".toByteArray())
        return out.toByteArray()
    }

    @Test fun `a HEIC says how it was held in every way there is`() {
        for (n in 1..8) assertEquals(n, Hidden.read(sample("turned$n")).orientation)
    }

    @Test fun `metadata in a HEIC is found with and without the word before it`() {
        for (name in listOf("turned1", "wordless")) {
            val found = Hidden.read(sample(name)).exif!!
            assertTrue(name, String(found, 0, 4, Charsets.ISO_8859_1) in listOf("II*\u0000", "MM\u0000*")); assertTrue(String(found, Charsets.ISO_8859_1).contains("SM-S911B"))
        }
    }

    @Test fun `a video behind the picture is found`() {
        for (tail in listOf(video("phone.mp4"), "some filling".toByteArray() + video("phone.mp4"), samsung("MotionPhoto_Data" to video("phone.mp4"), "MCC_Data" to "214".toByteArray()))) {
            val film = Hidden.read(picture(64, 48) + tail).film!!
            assertTrue(film.sound); assertTrue(film.seconds > 0.5)
        }
        assertFalse(Hidden.read(picture(64, 48) + video("silent.mp4")).film!!.sound)
        val box = video("phone.mp4").let { v -> val n = v.size + 8; byteArrayOf((n shr 24).toByte(), (n shr 16).toByte(), (n shr 8).toByte(), n.toByte()) + "mpvd".toByteArray() + v }
        assertTrue(Hidden.read(sample("turned6") + box).film!!.sound)
        assertNull(Hidden.read(sample("turned6")).film)
    }

    @Test fun `what Samsung adds at the end is read`() {
        val h = Hidden.read(picture(64, 48) + samsung("Image_UTC_Data" to "1680286863585".toByteArray(), "MCC_Data" to "232".toByteArray(), "DualShot_1" to picture(640, 480)))
        assertEquals("AT", h.country); assertEquals(Instant.ofEpochMilli(1680286863585), h.made); assertTrue(h.other); assertNull(h.film)
        assertEquals("ES", Hidden.read(sample("turned1") + samsung("MCC_Data" to "214".toByteArray())).country)
        assertNull(Hidden.read(picture(64, 48) + samsung("MCC_Data" to "999".toByteArray())).country)
    }

    @Test fun `a second picture counts, unless it is small or a brightness map`() {
        assertTrue(Hidden.read(picture(640, 480) + picture(640, 480)).other)
        assertFalse(Hidden.read(picture(640, 480) + picture(160, 120)).other)
        val map = "http://ns.adobe.com/xap/1.0/\u0000<hdrgm:Version>".toByteArray()
        val marked = picture(640, 480).let { p -> p.copyOf(2) + byteArrayOf(-1, 0xE1.toByte(), 0, (map.size + 2).toByte()) + map + p.copyOfRange(2, p.size) }
        assertFalse(Hidden.read(picture(640, 480) + marked).other)
    }

    @Test fun `damaged files never stop anything`() {
        val whole = listOf(sample("turned6"), picture(64, 48) + samsung("MCC_Data" to "214".toByteArray()), picture(64, 48) + video("phone.mp4"))
        for (b in whole) for (cut in 0 until b.size step maxOf(1, b.size / 300)) { Hidden.read(b.copyOf(cut)); Hidden.read(b.copyOf().also { it[cut] = (it[cut].toInt() xor 0xFF).toByte() }) }
        assertNull(Hidden.read(ByteArray(0)).film)
    }

    @Test fun `networks lead to countries`() {
        assertEquals("ES", Networks.country(214)); assertEquals("FR", Networks.country(208)); assertEquals("US", Networks.country(311)); assertNull(Networks.country(1))
    }
}
