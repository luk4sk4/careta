package app.careta

import app.careta.core.*
import org.junit.Assert.*
import org.junit.Test
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs

/** crew.jpg is the portrait of the Expedition 61 crew, by NASA, in the public domain. */
class VisionTest {
    private fun model(name: String) = File("../app/src/main/assets/$name").inputStream()
    private fun small(name: String, long: Int = 640): Small {
        val from = javaClass.getResourceAsStream("/$name").use { ImageIO.read(it) }
        val (w, h) = Small.size(from.width, from.height, long)
        val to = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB).also { it.createGraphics().apply { setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR) }.drawImage(from, 0, 0, w, h, null) }
        return Small(w, h, to.getRGB(0, 0, w, h, null, 0, w))
    }

    @Test fun `finds the faces OpenCV finds with the same model`() {
        val p = small("crew.jpg"); val faces = FaceFinder(model("faces.net")).find(p)
        for (f in faces) println("face %.1f %.1f %.1f %.1f %.2f".format(f.left * p.w, f.top * p.h, f.width * p.w, f.height * p.h, f.sure))
        assertEquals(CREW.size, faces.size)
        for ((x, y, w, h) in CREW) {
            val real = Spot(Sight.FACE, x / p.w, y / p.h, (x + w) / p.w, (y + h) / p.h)
            assertTrue("$x $y", faces.any { it.overlap(real) > 0.9f })
        }
    }

    @Test fun `finds people far away by looking closer`() {
        val from = javaClass.getResourceAsStream("/crew.jpg").use { ImageIO.read(it) }
        // The crew as a small group in a corner of a large grey photo.
        val photo = BufferedImage(1600, 1200, BufferedImage.TYPE_INT_RGB); val w = 200; val h = w * from.height / from.width
        photo.createGraphics().apply { color = java.awt.Color(0x8090A0); fillRect(0, 0, 1600, 1200); setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC); drawImage(from.getScaledInstance(w, h, java.awt.Image.SCALE_AREA_AVERAGING), 1300, 900, null) }
        val asked = mutableListOf<Double>()
        val found = Search.faces(FaceFinder(model("faces.net")), 1600, 1200) { p, grow ->
            asked += grow; val (sw, sh) = Small.size(p.w, p.h, Search.SIDE, grow); val to = BufferedImage(sw, sh, BufferedImage.TYPE_INT_RGB)
            to.createGraphics().apply { setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR); drawImage(photo, 0, 0, sw, sh, p.x, p.y, p.x + p.w, p.y + p.h, null) }
            Small(sw, sh, to.getRGB(0, 0, sw, sh, null, 0, sw))
        }
        assertEquals(5, asked.size); assertEquals(CREW.size, found.size)
        val across = Small.size(from.width, from.height, 640).first
        for ((x, y, fw, fh) in CREW) {
            val k = w / across.toFloat(); val real = Spot(Sight.FACE, (1300 + x * k) / 1600, (900 + y * k) / 1200, (1300 + (x + fw) * k) / 1600, (900 + (y + fh) * k) / 1200)
            assertTrue("$x $y", found.any { it.overlap(real) > 0.5f })
        }
    }

    @Test fun `a small picture is enlarged twice at most`() {
        assertEquals(Pair(224, 160), Small.size(112, 84, Search.SIDE, Search.GROW)); assertEquals(Pair(128, 96), Small.size(112, 84, Search.SIDE))
    }

    @Test fun `finds a street sign and a number plate and leaves the rest`() {
        val p = small("signs.png"); val signs = TextFinder(model("signs.net")).find(p)
        for (f in signs) println("text %.0f %.0f %.0f %.0f %.2f".format(f.left * p.w, f.top * p.h, f.right * p.w, f.bottom * p.h, f.sure))
        assertEquals(2, signs.size)
        val (street, plate) = signs.sortedBy { it.top }
        assertTrue(abs(street.left * p.w - 75) < 14 && abs(street.right * p.w - 395) < 20 && street.top * p.h < 84 && street.bottom * p.h > 107)
        assertTrue(plate.left * p.w < 416 && plate.right * p.w > 575 && plate.top * p.h < 246 && plate.bottom * p.h > 266)
    }

    @Test fun `an empty picture has nothing in it`() {
        val p = Small(320, 320, IntArray(320 * 320) { 0xFF8090A0.toInt() })
        assertTrue(FaceFinder(model("faces.net")).find(p).isEmpty()); assertTrue(TextFinder(model("signs.net")).find(p).isEmpty())
    }

    @Test fun `looking at a photo is quick`() {
        val p = Small(960, 736, IntArray(960 * 736) { i -> i * 7919 })
        val faces = FaceFinder(model("faces.net")); val text = TextFinder(model("signs.net")); faces.find(p); text.find(p)
        val t = System.nanoTime(); faces.find(p); val m = System.nanoTime(); text.find(p); val e = System.nanoTime()
        println("${p.w}x${p.h}: faces ${(m - t) / 1_000_000} ms, text ${(e - m) / 1_000_000} ms")
    }

    companion object {
        /** Left, top, width and height of each face, from cv2.FaceDetectorYN 4.11. */
        val CREW = listOf(listOf(457.5f, 94.8f, 44.5f, 59.6f), listOf(305.3f, 70.3f, 49.0f, 65.8f), listOf(141.8f, 50.0f, 49.4f, 63.3f))
    }
}
