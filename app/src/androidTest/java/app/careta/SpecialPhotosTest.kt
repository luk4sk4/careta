package app.careta

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.careta.core.*
import app.careta.media.Covers
import app.careta.media.Processor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** What only a real Android can do, such as opening HEIC. Needs a phone or an emulator: ./gradlew :app:connectedDebugAndroidTest */
@RunWith(AndroidJUnit4::class)
class SpecialPhotosTest {
    private val test = InstrumentationRegistry.getInstrumentation()
    private val app = test.targetContext
    private val processor = Processor(app)
    private val identity = Generator.year(7).first().copy(phoneKey = "p8")

    private fun <T> with(name: String, act: (Uri) -> T): T {
        val file = File(app.cacheDir, name)
        try { test.context.assets.open(name).use { from -> file.outputStream().use(from::copyTo) }; return act(Uri.fromFile(file)) } finally { file.delete() }
    }

    /** The colours near the four corners of a copy as people see it, from the top left on, clockwise. */
    private fun corners(jpeg: ByteArray): String {
        val b = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)
        val turn = when (ExifInterface(jpeg.inputStream()).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)) { 3 -> 2; 6 -> 1; 8 -> 3; else -> 0 }
        val x = b.width / 8; val y = b.height / 8
        val seen = listOf(x to y, b.width - x to y, b.width - x to b.height - y, x to b.height - y).map { (h, v) ->
            val c = b.getPixel(h, v); val r = Color.red(c) > 128; val g = Color.green(c) > 128
            if (r && g) "yellow" else if (r) "red" else if (g) "green" else "blue"
        }
        return (0..3).joinToString { seen[Math.floorMod(it - turn, 4)] }
    }

    @Test fun a_HEIC_comes_out_the_right_way_up() {
        for (name in (1..8).map { "turned$it.heic" } + "wordless.heic") with(name) { uri ->
            val facts = processor.facts(uri)
            assertEquals(name, "Samsung SM-S911B", facts.phone); assertEquals(name, 2024, facts.taken!!.year)
            for (who in listOf(identity, null)) {
                val copy = processor.make(uri, 5, who, DateMode.KEEP, 9)
                assertEquals("$name $who", "red, green, blue, yellow", corners(copy.bytes)); assertEquals("image/jpeg", copy.mime)
            }
        }
    }

    /** A photo whose left half is grey and may be shown four times as bright, twice over, and whose right half may not. */
    private fun glowing(): ByteArray {
        val plain = Jpeg.rebuild(JpegWriter.write(JpegStyle.quality(95), 4080, 3072) { _, _, into -> into.fill(0xFF808080.toInt()) }, null)
        return BrightMap.join(Jpeg.rebuild(plain, ExifWriter.tiff(listOf(Tag.ascii(0x010F, "Google"), Tag.ascii(0x0110, "Pixel 9")), listOf(Tag.ascii(0x9003, "2026:05:01 10:20:30")), emptyList(), null)),
            BrightMap(1020, 768, ByteArray(1020 * 768) { if (it % 1020 < 510) -1 else 0 }, 2.0), samsung = false)
    }

    @Test fun an_HDR_photo_keeps_its_light_but_not_under_a_cover() {
        assumeTrue(Build.VERSION.SDK_INT >= 34)
        val file = File(app.cacheDir, "glowing.jpg").apply { writeBytes(glowing()) }
        try {
            val pixel = Generator.year(7).first().copy(phoneKey = "p8")
            val face = Covers(listOf(Spot(Sight.FACE, 0.1f, 0.3f, 0.2f, 0.5f)), null)
            fun light(who: Identity?, covers: Covers = Covers.NONE) = processor.make(Uri.fromFile(file), 5, who, DateMode.KEEP, 9, covers = covers).bytes.let { BitmapFactory.decodeByteArray(it, 0, it.size) }.gainmap
            val gain = light(pixel)!!; val map = gain.gainmapContents
            fun at(b: Bitmap, x: Float, y: Float) = b.copy(Bitmap.Config.ARGB_8888, false).getPixel((b.width * x).toInt(), (b.height * y).toInt()).let { if (b.config == Bitmap.Config.ALPHA_8) Color.alpha(it) else Color.red(it) }
            assertEquals(1020, map.width); assertEquals(4.0f, gain.ratioMax[0], 0.05f); assertTrue(at(map, .15f, .4f) > 245); assertTrue(at(map, .8f, .4f) < 10)
            val covered = light(pixel, face)!!.gainmapContents
            assertTrue(at(covered, .15f, .4f) < 10); assertTrue(at(covered, .1f, .5f) < 10); assertTrue(at(covered, .4f, .4f) > 245)
            // This phone writes no such map, and neither does a photo without metadata.
            assertNull(light(pixel.copy(phoneKey = "s23"))); assertNull(light(null))
        } finally { file.delete() }
    }

    /** Real photos from tools/fetch_special.py, when they are there. Copies and findings are left for a person to look at. */
    @Test fun real_photos() {
        val out = File(app.getExternalFilesDir(null), "copies").apply { deleteRecursively(); mkdirs() }
        for (name in test.context.assets.list("")!!.filter { it.endsWith(".heic") || it.endsWith(".avif") || it.endsWith(".jpg") }.filter { "turned" !in it && it != "wordless.heic" }) with(name) { uri ->
            val said = runCatching {
                val f = processor.facts(uri); assertTrue(f.width > 0)
                for ((slot, id) in listOf("disguised" to identity, "clean" to null)) File(out, "$name.$slot.jpg").writeBytes(processor.make(uri, 5, id, DateMode.KEEP, 9).bytes)
                "${"HDR ".takeIf { Build.VERSION.SDK_INT >= 34 && BitmapFactory.decodeFile(File(out, "$name.disguised.jpg").path)?.hasGainmap() == true } ?: ""}${f.width}x${f.height} ${f.phone} ${f.taken} ${f.leaks.map { it.title + ": " + it.detail }}"
            }.getOrElse { "$it <- ${it.cause}" }
            Log.i("special", "$name: $said")
        }
    }
}
