package app.careta

import app.careta.core.BrightMap
import app.careta.core.ExifWriter
import app.careta.core.Jpeg
import app.careta.core.JpegStyle
import app.careta.core.JpegWriter
import org.junit.Assert.*
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import app.careta.core.Tag
import javax.imageio.ImageIO
import kotlin.math.log10
import kotlin.math.sin

/** Reads what [JpegWriter] makes with another decoder, the one that comes with Java. */
class JpegTest {
    private fun scene(w: Int, h: Int) = IntArray(w * h) { i ->
        val x = i % w; val y = i / w
        val r = 128 + 100 * sin(x / 17.0) * sin(y / 23.0); val g = 255.0 * x / w; val b = if ((x / 40 + y / 40) % 2 == 0) 40.0 else 210.0
        0xFF shl 24 or (r.toInt() shl 16) or (g.toInt() shl 8) or b.toInt()
    }

    private fun write(s: JpegStyle, w: Int, h: Int, px: IntArray) = JpegWriter.write(s, w, h) { y, n, into -> px.copyInto(into, 0, y * w, (y + n) * w) }

    private fun psnr(a: IntArray, b: BufferedImage): Double {
        var sum = 0.0
        for (i in a.indices) { val p = b.getRGB(i % b.width, i / b.width); for (s in listOf(0, 8, 16)) { val d = (a[i] shr s and 0xFF) - (p shr s and 0xFF); sum += d * d } }
        return 10 * log10(255.0 * 255.0 / (sum / (a.size * 3)))
    }

    @Test fun `every size and layout reads back as the same picture`() {
        for ((w, h) in listOf(640 to 480, 641 to 479, 16 to 16, 17 to 9, 1 to 1, 333 to 1000)) for (tall in listOf(true, false)) for (order in listOf("QQFHHHH", "hqF", "qFh", "FqhR", "QQFHHHHR")) {
            val restart = if ('R' !in order) 0 else if (order.length > 5) 7 else JpegStyle.QUARTER
            val px = scene(w, h); val bytes = write(JpegStyle.quality(95, tall, order.replace("R", "")).copy(order = order, restart = restart), w, h, px)
            val back = ImageIO.read(ByteArrayInputStream(bytes))
            assertEquals(w to h, back.width to back.height)
            // Colour is kept at a quarter of the size, so the checkerboard's edges are what's lost.
            assertTrue("$w x $h $order: ${psnr(px, back)}", psnr(px, back) > 27)
            assertFalse(Jpeg.hasTrailingData(bytes)); assertTrue(Jpeg.metadataMarkers(bytes).isEmpty())
        }
    }

    @Test fun `grey pictures lose almost nothing`() {
        val px = scene(800, 600).map { val g = it shr 8 and 0xFF; 0xFF shl 24 or g * 0x10101 }.toIntArray()
        val back = ImageIO.read(ByteArrayInputStream(write(JpegStyle.quality(95), 800, 600, px)))
        assertTrue("${psnr(px, back)}", psnr(px, back) > 45)
    }

    @Test fun `blocks come in the order asked for, with the tables asked for`() {
        val s = JpegStyle.quality(96, order = "hqF"); val b = write(s, 64, 64, scene(64, 64))
        assertEquals(listOf(0xC4, 0xDB, 0xC0, 0xDA, 0xD9), Jpeg.segments(b).map { it.marker })
        val q = Jpeg.segments(b)[1]
        assertEquals(s.luma, (0 until 64).map { b[q.start + 5 + it].toInt() and 0xFF }); assertEquals(s.chroma, (0 until 64).map { b[q.start + 70 + it].toInt() and 0xFF })
        assertEquals(listOf(0xDB, 0xDB, 0xC0, 0xC4, 0xC4, 0xC4, 0xC4, 0xDA, 0xD9), Jpeg.segments(write(JpegStyle.quality(95), 64, 64, scene(64, 64))).map { it.marker })
    }

    @Test fun `noise with the finest tables doesn't overflow`() {
        val random = kotlin.random.Random(4); val px = IntArray(320 * 320) { random.nextInt() }
        val back = ImageIO.read(ByteArrayInputStream(write(JpegStyle(List(64) { 1 }, List(64) { 1 }), 320, 320, px)))
        assertEquals(320, back.width)
    }

    @Test fun `a 12 megapixel photo is quick`() {
        val px = scene(4000, 3000); write(JpegStyle.quality(95), 4000, 3000, px)
        val t = System.nanoTime(); val b = write(JpegStyle.quality(95), 4000, 3000, px); val ms = (System.nanoTime() - t) / 1_000_000
        println("12 MP in $ms ms, ${b.size / 1024} KB"); assertTrue("$ms ms", ms < 3000)
    }

    @Test fun `the brightness map of an HDR photo can be read back`() {
        val exif = ExifWriter.tiff(listOf(Tag.ascii(0x010F, "Google")), emptyList(), emptyList(), null)
        val plain = Jpeg.rebuild(JpegWriter.write(JpegStyle.quality(90), 64, 48) { _, _, into -> into.fill(0xFF446688.toInt()) }, exif)
        for (samsung in listOf(false, true)) {
            val whole = BrightMap.join(plain, BrightMap(125, 94, ByteArray(125 * 94) { (it % 125 * 2).toByte() }, 1.5), samsung); val end = Jpeg.segments(whole).last().end
            val seen = ImageIO.read(whole.copyOfRange(end, whole.size).inputStream())
            assertEquals(125, seen.width); assertEquals(94, seen.height)
            for (x in 5 until 120 step 10) assertEquals(x * 2.0, seen.raster.getSample(x, 40, 0).toDouble(), 6.0)
        }
    }
}
