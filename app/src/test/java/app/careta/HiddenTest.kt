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

    @Test fun `only the kinds of picture Careta knows are opened, whatever the name says`() {
        fun moving(name: String) = javaClass.getResourceAsStream("/moving/$name")!!.readBytes()
        assertEquals(Format.JPEG, Format.of(picture(8, 8)))
        assertEquals(Format.HEIF, Format.of(sample("turned1")))
        for ((ending, format) in listOf("gif" to Format.GIF, "webp" to Format.WEBP, "png" to Format.PNG)) for (k in listOf("dot", "still")) assertEquals(format, Format.of(moving("$k.$ending")))
        assertEquals(Format.BMP, Format.of("BM".toByteArray() + ByteArray(60)))
        // A camera's RAW photo is a TIFF, in either byte order. Those of Canon come in boxes, like a video.
        for (raw in listOf("II*\u0000", "MM\u0000*", "\u0000\u0000\u0000\u0018ftypcrx \u0000\u0000\u0000\u0001crx isom")) assertNull(raw, Format.of(raw.toByteArray(Charsets.ISO_8859_1) + ByteArray(60)))
        assertNull("a format only Samsungs open", Format.of("QMG".toByteArray() + ByteArray(60)))
        assertNull(Format.of(video("phone.mp4"))); assertNull(Format.of(ByteArray(0))); assertNull(Format.of(byteArrayOf(-1, 0xD8.toByte())))
        // The first bytes are enough, however slowly they come.
        val slow = object : java.io.FilterInputStream(sample("turned1").inputStream()) { override fun read(b: ByteArray, off: Int, len: Int) = super.read(b, off, minOf(len, 7)) }
        assertEquals(Format.HEIF, Format.of(slow))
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

/** The brightness map of HDR photos. */
class BrightMapTest {
    private val exif = ExifWriter.tiff(listOf(Tag.ascii(0x010F, "Google")), emptyList(), emptyList(), null)
    private fun plain(samsung: Boolean) = Jpeg.rebuild(JpegWriter.write(JpegStyle.quality(90), 64, 48) { _, _, into -> into.fill(0xFF446688.toInt()) }, exif, if (samsung) emptyList() else listOf(Jpeg.JFIF))
    private fun map() = BrightMap(125, 94, ByteArray(125 * 94) { (it % 125 * 2).toByte() }, 1.5)

    @Test fun `a map can be put on and taken off again`() {
        for (samsung in listOf(false, true)) {
            val whole = BrightMap.join(plain(samsung), map(), samsung)
            assertArrayEquals(plain(samsung), BrightMap.split(whole)); assertNull(BrightMap.split(plain(samsung)))
            // The place of the second picture, counted from the index on, as other apps look for it.
            val text = String(whole, Charsets.ISO_8859_1); val at = text.indexOf("MPF\u0000") + 4
            fun int(i: Int) = (3 downTo 0).fold(0) { v, k -> v shl 8 or (whole[i + k].toInt() and 0xFF) }
            val second = at + int(at + 74); val size = int(at + 70)
            assertEquals(whole.size, second + size); assertEquals(second, int(at + 54)); assertEquals(0xFFD8, (whole[second].toInt() and 0xFF shl 8) or (whole[second + 1].toInt() and 0xFF))
            assertTrue(text.contains("Item:Length=\"$size\""))
            val hidden = Hidden.read(whole); assertFalse(hidden.other); assertNull(hidden.film)
        }
    }

    @Test fun `anything else around the map is refused`() {
        val whole = BrightMap.join(plain(false), map(), false)
        assertThrows(IllegalArgumentException::class.java) { BrightMap.split(whole + 1) }
        val at = String(whole, Charsets.ISO_8859_1).indexOf("Item:Semantic=\"Primary\"")
        assertThrows(IllegalArgumentException::class.java) { BrightMap.split(whole.copyOf().also { it[at] = 'X'.code.toByte() }) }
        assertThrows(IllegalArgumentException::class.java) { BrightMap.split(plain(false) + plain(false)) }
    }

    @Test fun `another scale means the same brightness`() {
        val grey = byteArrayOf(0, 128.toByte(), 255.toByte()); BrightMap.rescaled(grey, 0.0, 1.15, 1.0, 2.3)
        assertArrayEquals(byteArrayOf(0, 64, 128.toByte()), grey)
    }

    @Test fun `only the notes of HDR itself are harmless`() {
        val whole = String(BrightMap.join(plain(false), map(), false), Charsets.UTF_8)
        val notes = whole.substring(whole.indexOf("<x:xmpmeta"), whole.indexOf("</x:xmpmeta>"))
        assertTrue(BrightMap.harmless(notes)); assertFalse(BrightMap.harmless(notes.replace("<rdf:Description", "<rdf:Description xmlns:x2=\"http://ns.adobe.com/photoshop/1.0/\"")))
        assertFalse(BrightMap.harmless("<x:xmpmeta xmlns:x='adobe:ns:meta/'>history</x:xmpmeta>"))
    }
}
