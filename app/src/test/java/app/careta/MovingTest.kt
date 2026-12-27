package app.careta

import app.careta.core.*
import org.junit.Assert.*
import org.junit.Test

/** The samples come from tools/make_moving.py. */
class MovingTest {
    private fun file(name: String) = javaClass.getResourceAsStream("/moving/$name")!!.readBytes()
    private fun String.inside(b: ByteArray) = String(b, Charsets.ISO_8859_1).contains(this)

    @Test fun `the copy keeps every frame and no notes`() {
        for ((name, frame, secrets) in listOf(
            Triple("dot.gif", "\u0021\u00F9\u0004", listOf("Lucia Real", "xmp-edit-history", "motion-video-secret", "XMP DataXMP")), Triple("dot.webp", "ANMF", listOf("Lucia Real", "Pixel 7", "EXIF", "XMP ", "ICCP")),
            Triple("dot.png", "fcTL", listOf("Lucia Real", "Pixel 7", "eXIf", "iCCP", "tEXt", "iTXt", "tIME")),
        )) {
            val b = file(name); for (s in secrets) assertTrue("$name has $s", s.inside(b))
            val m = Moving.read(b)!!; assertTrue(m.notes); assertEquals(name.substringAfter('.'), m.ending)
            for (s in secrets) assertFalse("$name: $s", s.inside(m.bytes))
            fun frames(x: ByteArray) = String(x, Charsets.ISO_8859_1).split(frame).size - 1
            assertEquals(6, frames(b)); assertEquals(6, frames(m.bytes))
            // Nothing is left to take out of a copy.
            val again = Moving.read(m.bytes)!!; assertFalse(again.notes); assertArrayEquals(m.bytes, again.bytes)
        }
        assertTrue("It keeps starting again", "NETSCAPE2.0".inside(Moving.read(file("dot.gif"))!!.bytes))
        // The first part of a WebP says what else there is: only that it moves and can be seen through.
        assertEquals(0x12, Moving.read(file("dot.webp"))!!.bytes[20].toInt())
    }

    @Test fun `pictures that stand still are not for this`() {
        for (k in listOf("still.gif", "still.webp", "still.png")) assertNull(k, Moving.read(file(k)))
        for (b in listOf(ByteArray(0), ByteArray(40), "GIF89a".toByteArray(), byteArrayOf(-1, 0xD8.toByte()) + ByteArray(50))) assertNull(Moving.read(b))
    }

    @Test fun `a damaged file never slips through as it is`() {
        for (k in listOf("dot.gif", "dot.webp", "dot.png")) {
            val b = file(k); val random = java.util.Random(7)
            for (n in 0 until b.size step 37) runCatching { Moving.read(b.copyOf(n)) }.getOrNull()?.let { assertEquals(k, false, "Lucia Real".inside(it.bytes)) }
            repeat(400) { val c = b.copyOf(); repeat(3) { c[random.nextInt(c.size)] = random.nextInt().toByte() }
                runCatching { Moving.read(c) }.onFailure { e -> assertTrue("$e", e is IllegalArgumentException || e is IndexOutOfBoundsException) }.getOrNull()?.let { m -> assertTrue(m.bytes.size <= c.size + 1) } }
        }
        assertEquals("What a GIF cut short still has", "\u003B", String(Moving.read(file("dot.gif").let { it.copyOf(it.size - 60) })!!.bytes.takeLast(1).toByteArray(), Charsets.ISO_8859_1))
    }

    @Test fun `the scan mentions the notes`() {
        for (k in listOf("dot.gif", "dot.webp", "dot.png")) { assertTrue(k, Hidden.read(file(k)).notes); assertFalse(k, Hidden.read(Moving.read(file(k))!!.bytes).notes) }
        assertFalse(Hidden.read(file("still.gif")).notes)
    }
}
