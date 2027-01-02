package app.careta

import app.careta.core.Kind
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** The + button takes any file, so Careta has to know what it got. */
class KindTest {
    private fun bytes(vararg b: Int) = ByteArray(b.size) { b[it].toByte() }
    private fun box(brand: String) = bytes(0, 0, 0, 24) + "ftyp$brand".toByteArray() + ByteArray(16)
    private fun vague(head: ByteArray) = Kind.of("application/octet-stream") { head }

    @Test fun `the type is enough when it says something`() {
        fun of(type: String) = Kind.of(type) { error("It shouldn't be read") }
        assertEquals(Kind.PHOTO, of("image/heic")); assertEquals(Kind.VIDEO, of("video/mp4")); assertEquals(Kind.VOICE, of("audio/mp4")); assertEquals(Kind.VOICE, of("application/ogg"))
        for (t in listOf("application/pdf", "application/msword", "application/vnd.ms-excel", "application/vnd.openxmlformats-officedocument.presentationml.presentation")) assertEquals(t, Kind.DOCUMENT, of(t))
    }

    @Test fun `a file without a type is known by how it starts`() {
        val zip = ByteArrayOutputStream().also { o -> ZipOutputStream(o).use { it.putNextEntry(ZipEntry("[Content_Types].xml")); it.write(1) } }.toByteArray()
        assertEquals(Kind.PHOTO, vague(bytes(0xFF, 0xD8, 0xFF, 0xE1) + ByteArray(20))); assertEquals(Kind.PHOTO, vague(bytes(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) + ByteArray(20))); assertEquals(Kind.PHOTO, vague(box("heic")))
        assertEquals(Kind.VIDEO, vague(box("isom"))); assertEquals(Kind.VOICE, vague(box("M4A ")))
        for (s in listOf("OggS", "ID3", "#!AMR", "fLaC", "RIFF1234WAVE")) assertEquals(s, Kind.VOICE, vague(s.toByteArray() + ByteArray(20)))
        assertEquals(Kind.DOCUMENT, vague(zip)); assertEquals(Kind.DOCUMENT, vague("%PDF-1.7".toByteArray())); assertEquals(Kind.DOCUMENT, vague(ByteArray(40) + "%PDF-1.4".toByteArray()))
        assertEquals(Kind.DOCUMENT, Kind.of(null) { "%PDF-1.7".toByteArray() }); assertEquals(Kind.DOCUMENT, vague(bytes(0xD0, 0xCF, 0x11, 0xE0) + ByteArray(20)))
    }

    @Test fun `anything else is nothing, and so is an empty file`() { assertNull(vague(ByteArray(0))); assertNull(vague("hello".toByteArray())); assertNull(vague("RIFF".toByteArray())); assertNull(Kind.of("text/plain") { "hello".toByteArray() }) }
}
