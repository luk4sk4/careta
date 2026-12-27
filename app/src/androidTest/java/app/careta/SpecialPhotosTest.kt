package app.careta

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ColorSpace
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.careta.core.*
import app.careta.media.Cover
import app.careta.media.Covers
import app.careta.media.Fill
import app.careta.media.NotSafe
import app.careta.media.Processor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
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

    /** A small RAW photo as a camera would save it: one grey for every point, and how to make colours out of them. */
    private fun raw(): ByteArray {
        val side = 256
        fun words(id: Int, vararg v: Int) = Tag(id, 3, v.size, ByteArray(v.size * 2) { (v[it / 2] shr (it % 2 * 8)).toByte() })
        fun tiff(at: Int) = ExifWriter.tiff(listOf(
            Tag.long(0x00FE, 0), Tag.long(0x0100, side), Tag.long(0x0101, side), Tag.short(0x0102, 16), Tag.short(0x0103, 1), Tag.short(0x0106, 32803),
            Tag.ascii(0x010F, "Google"), Tag.ascii(0x0110, "Pixel 7"), Tag.long(0x0111, at), Tag.short(0x0112, 1), Tag.short(0x0115, 1), Tag.long(0x0116, side),
            Tag.long(0x0117, side * side * 2), Tag.short(0x011C, 1), words(0x828D, 2, 2), Tag.bytes(0x828E, 0, 1, 1, 2),
            Tag.bytes(0xC612, 1, 4, 0, 0), Tag.bytes(0xC613, 1, 1, 0, 0), Tag.ascii(0xC614, "Google Pixel 7"), Tag.long(0xC61D, 65535),
            Tag.rational(0xC621, *Array(9) { (if (it % 4 == 0) 1L else 0L) to 1L }).let { Tag(it.id, 10, 9, it.data) },
            Tag.rational(0xC628, 1L to 1L, 1L to 1L, 1L to 1L), Tag.short(0xC65A, 21),
        ), emptyList(), emptyList(), null)
        return tiff(tiff(0).size) + ByteArray(side * side * 2) { 0x40 }
    }

    /** Spyware came into Samsungs in a RAW photo called .jpg, which Android opens as gladly as any other. */
    @Test fun a_RAW_photo_with_another_name_never_reaches_Android() {
        val file = File(app.cacheDir, "IMG-20250120-WA0005.jpg").apply { writeBytes(raw()) }
        try {
            assertNotNull("Android would open it", BitmapFactory.decodeFile(file.path))
            for (open in listOf<() -> Any>({ processor.facts(Uri.fromFile(file)) }, { processor.upright(Uri.fromFile(file), 100) }, { processor.make(Uri.fromFile(file), 5, identity, DateMode.KEEP, 9) }))
                assertTrue(assertThrows(NotSafe::class.java) { open() }.message!!.contains("RAW"))
        } finally { file.delete() }
    }

    /** Galaxys write wide colours, which must look the same whatever the original was like and whoever the copy is from. */
    @Test fun colours_look_the_same() {
        val patches = listOf(0xFF00FF00, 0xFFFF0000, 0xFF0000FF, 0xFF808080, 0xFFC98F70, 0xFF2F6B3A).map { it.toInt() }
        for (space in listOf(ColorSpace.Named.DISPLAY_P3, ColorSpace.Named.SRGB)) {
            val b = Bitmap.createBitmap(4000, 3000, Bitmap.Config.ARGB_8888, true, ColorSpace.get(space))
            val own = IntArray(4000 * 3000) { patches[it % 4000 * patches.size / 4000] }; b.setPixels(own, 0, 4000, 0, 0, 4000, 3000)
            // Numbers in the space of the picture, not in the ordinary one that setPixels takes.
            if (space == ColorSpace.Named.DISPLAY_P3) { val raw = Bitmap.createBitmap(own, 4000, 3000, Bitmap.Config.ARGB_8888).copy(Bitmap.Config.ARGB_8888, true); raw.setColorSpace(ColorSpace.get(space)); android.graphics.Canvas(b).drawBitmap(raw, 0f, 0f, null) }
            val file = File(app.cacheDir, "colours.jpg"); file.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 98, it) }; b.recycle()
            fun seen(jpeg: ByteArray): List<Color> {
                val p = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, BitmapFactory.Options().apply { inPreferredColorSpace = ColorSpace.get(ColorSpace.Named.DISPLAY_P3) })
                return patches.indices.map { p.getColor((p.width * (it + .5) / patches.size).toInt(), p.height / 2).convert(ColorSpace.get(ColorSpace.Named.DISPLAY_P3)) }.also { p.recycle() }
            }
            try {
                val before = seen(file.readBytes())
                for (key in listOf("s24", "s23", "a35", "p8")) {
                    val copy = processor.make(Uri.fromFile(file), 5, identity.copy(phoneKey = key), DateMode.KEEP, 9).bytes
                    val small = ExifInterface(copy.inputStream()).thumbnailBytes!!
                    for ((what, after) in listOf("photo" to seen(copy), "small picture" to seen(small))) for ((i, was) in before.withIndex()) {
                        // An ordinary copy can't hold the strongest of the wide colours.
                        if (key == "p8" && space == ColorSpace.Named.DISPLAY_P3 && i < 3) continue
                        val off = listOf(was.red() - after[i].red(), was.green() - after[i].green(), was.blue() - after[i].blue()).maxOf(Math::abs)
                        assertTrue("$space $key $what, patch $i: $was became ${after[i]}", off < 0.03)
                    }
                }
            } finally { file.delete() }
        }
    }

    /** A photo whose left half is grey and may be shown four times as bright, twice over, and whose right half may not. */
    private fun glowing(): ByteArray {
        val plain = Jpeg.rebuild(JpegWriter.write(JpegStyle.quality(95), 4080, 3072) { _, _, into -> into.fill(0xFF808080.toInt()) }, null)
        return BrightMap.join(Jpeg.rebuild(plain, ExifWriter.tiff(listOf(Tag.ascii(0x010F, "Google"), Tag.ascii(0x0110, "Pixel 9")), listOf(Tag.ascii(0x9003, "2026:05:01 10:20:30")), emptyList(), null)),
            BrightMap(1020, 768, ByteArray(1020 * 768) { if (it % 1020 < 510) -1 else 0 }, 2.0), samsung = false)
    }

    /** Samsungs keep a portrait photo on its side. One that another phone had already turned has to lie down with its colours and its light. */
    @Test fun a_standing_photo_lies_down_whole() {
        val file = File(app.cacheDir, "standing.jpg"); val space = ColorSpace.get(ColorSpace.Named.DISPLAY_P3)
        fun copy(key: String) = processor.make(Uri.fromFile(file), 5, identity.copy(phoneKey = key), DateMode.KEEP, 9).bytes
        fun colour(jpeg: ByteArray, x: Float, y: Float) = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, BitmapFactory.Options().apply { inPreferredColorSpace = space }).let { it.getColor((it.width * x).toInt(), (it.height * y).toInt()).convert(space) }
        try {
            val b = Bitmap.createBitmap(3000, 4000, Bitmap.Config.ARGB_8888, true, space)
            b.setPixels(IntArray(3000 * 4000) { if (it < 3000 * 2000) 0xFF2F6B3A.toInt() else 0xFFC98F70.toInt() }, 0, 3000, 0, 0, 3000, 4000)
            file.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 98, it) }; b.recycle()
            val before = file.readBytes()
            for (key in listOf("s24", "s23", "a35")) {
                val made = copy(key); assertEquals(6, ExifInterface(made.inputStream()).getAttributeInt("Orientation", 0))
                // Turned as it says, what is on its left goes on top.
                for (at in listOf(.25f, .75f)) {
                    val was = colour(before, .5f, at); val now = colour(made, at, .5f)
                    assertTrue("$key: $was became $now", listOf(was.red() - now.red(), was.green() - now.green(), was.blue() - now.blue()).all { Math.abs(it) < 0.03 })
                }
            }
            if (Build.VERSION.SDK_INT < 34) return
            val plain = Jpeg.rebuild(JpegWriter.write(JpegStyle.quality(95), 3072, 4080) { _, _, into -> into.fill(0xFF808080.toInt()) }, null)
            file.writeBytes(BrightMap.join(Jpeg.rebuild(plain, ExifWriter.tiff(listOf(Tag.ascii(0x010F, "Google"), Tag.ascii(0x0110, "Pixel 9")), listOf(Tag.ascii(0x9003, "2026:05:01 10:20:30")), emptyList(), null)),
                BrightMap(768, 1020, ByteArray(768 * 1020) { if (it < 768 * 510) -1 else 0 }, 2.0), samsung = false))
            val map = copy("s24").let { BitmapFactory.decodeByteArray(it, 0, it.size) }.gainmap!!.gainmapContents; assertTrue(map.width > map.height)
            val light = listOf(.25f, .75f).map { x -> map.copy(Bitmap.Config.ARGB_8888, false).getPixel((map.width * x).toInt(), map.height / 2).let { if (map.config == Bitmap.Config.ALPHA_8) Color.alpha(it) else Color.red(it) } }
            assertTrue("$light", light[0] > light[1] + 100)
        } finally { file.delete() }
    }

    @Test fun an_HDR_photo_keeps_its_light_but_not_under_a_cover() {
        assumeTrue(Build.VERSION.SDK_INT >= 34)
        val file = File(app.cacheDir, "glowing.jpg").apply { writeBytes(glowing()) }
        try {
            val pixel = Generator.year(7).first().copy(phoneKey = "p8")
            val face = Covers(listOf(Cover.Found(Spot(Sight.FACE, 0.1f, 0.3f, 0.2f, 0.5f))), Fill.BLUR)
            fun light(who: Identity?, covers: Covers = Covers.NONE) = processor.make(Uri.fromFile(file), 5, who, DateMode.KEEP, 9, covers = covers).bytes.let { BitmapFactory.decodeByteArray(it, 0, it.size) }.gainmap
            val gain = light(pixel)!!; val map = gain.gainmapContents
            fun at(b: Bitmap, x: Float, y: Float) = b.copy(Bitmap.Config.ARGB_8888, false).getPixel((b.width * x).toInt(), (b.height * y).toInt()).let { if (b.config == Bitmap.Config.ALPHA_8) Color.alpha(it) else Color.red(it) }
            assertEquals(1020, map.width); assertEquals(4.0f, gain.ratioMax[0], 0.05f); assertTrue(at(map, .15f, .4f) > 245); assertTrue(at(map, .8f, .4f) < 10)
            val covered = light(pixel, face)!!.gainmapContents
            assertTrue(at(covered, .15f, .4f) < 10); assertTrue(at(covered, .1f, .5f) < 10); assertTrue(at(covered, .4f, .4f) > 245)
            // This phone writes no such map, and neither does a photo without metadata.
            assertNotNull(light(pixel.copy(phoneKey = "s24"))); assertNull(light(pixel.copy(phoneKey = "s23"))); assertNull(light(null))
        } finally { file.delete() }
    }

    /** Real photos from tools/fetch_special.py, when they are there. Copies and findings are left for a person to look at. */
    @Test fun real_photos() {
        val out = File(app.getExternalFilesDir(null), "copies").apply { deleteRecursively(); mkdirs() }
        for (name in test.context.assets.list("")!!.filter { it.endsWith(".heic") || it.endsWith(".avif") || it.endsWith(".jpg") }.filter { "turned" !in it && it != "wordless.heic" }) with(name) { uri ->
            val said = runCatching {
                val f = processor.facts(uri); assertTrue(f.width > 0)
                for ((slot, id) in listOf("disguised" to identity, "galaxy" to identity.copy(phoneKey = "s24"), "clean" to null)) File(out, "$name.$slot.jpg").writeBytes(processor.make(uri, 5, id, DateMode.KEEP, 9).bytes)
                "${"HDR ".takeIf { Build.VERSION.SDK_INT >= 34 && BitmapFactory.decodeFile(File(out, "$name.disguised.jpg").path)?.hasGainmap() == true } ?: ""}${f.width}x${f.height} ${f.phone} ${f.taken} ${f.leaks.map { it.title + ": " + it.detail }}"
            }.getOrElse { "$it <- ${it.cause}" }
            Log.i("special", "$name: $said")
        }
    }
}
