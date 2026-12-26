package app.careta

import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.util.Log
import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.careta.core.DateMode
import app.careta.core.Generator
import app.careta.media.Processor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** What only a real Android can do, such as opening HEIC. Needs a phone or an emulator: ./gradlew :app:connectedDebugAndroidTest */
@RunWith(AndroidJUnit4::class)
class SpecialPhotosTest {
    private val test = InstrumentationRegistry.getInstrumentation()
    private val app = test.targetContext
    private val processor = Processor(app)
    private val identity = Generator.year(7).first()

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

    /** Real photos from tools/fetch_special.py, when they are there. Copies and findings are left for a person to look at. */
    @Test fun real_photos() {
        val out = File(app.getExternalFilesDir(null), "copies").apply { deleteRecursively(); mkdirs() }
        for (name in test.context.assets.list("")!!.filter { it.endsWith(".heic") || it.endsWith(".avif") || it.endsWith(".jpg") }.filter { "turned" !in it && it != "wordless.heic" }) with(name) { uri ->
            val said = runCatching {
                val f = processor.facts(uri); assertTrue(f.width > 0)
                for ((slot, id) in listOf("disguised" to identity, "clean" to null)) File(out, "$name.$slot.jpg").writeBytes(processor.make(uri, 5, id, DateMode.KEEP, 9).bytes)
                "${f.width}x${f.height} ${f.phone} ${f.taken} ${f.leaks.map { it.title + ": " + it.detail }}"
            }.getOrElse { "$it <- ${it.cause}" }
            Log.i("special", "$name: $said")
        }
    }
}
