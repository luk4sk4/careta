package app.careta

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.exifinterface.media.ExifInterface
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.careta.core.*
import app.careta.media.*
import app.careta.ui.*
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ContentProviderController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import java.time.Instant

/** What the person decides to hide must be gone from the copy, whichever way the camera was held. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w390dp-h844dp-xhdpi")
class CoverTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private lateinit var media: FakeMedia
    private val secret = 0xFFFF00FF.toInt()
    private val face = Spot(Sight.FACE, 0.20f, 0.10f, 0.40f, 0.35f, tilt = 12f)
    private val sign = Spot(Sight.TEXT, 0.60f, 0.70f, 0.90f, 0.80f)
    private val both = listOf(Cover.Found(face), Cover.Found(sign))

    @Before fun setUp() {
        media = FakeMedia(); ContentProviderController.of(media).create("media"); ShadowContentResolver.registerProviderInternal("media", media)
        shadowOf(app).grantPermissions(android.Manifest.permission.READ_MEDIA_IMAGES, android.Manifest.permission.ACCESS_MEDIA_LOCATION)
    }

    /** An upright picture with a loud colour under both spots. */
    private fun picture(w: Int, h: Int) = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also {
        val c = Canvas(it); val p = Paint().apply { color = secret }; c.drawColor(0xFF7FA98C.toInt())
        c.drawRect(sign.left * w, sign.top * h, sign.right * w, sign.bottom * h, p)
        // A head leans and is round. The finder gives the box around it.
        c.rotate(face.tilt, (face.left + face.right) / 2 * w, (face.top + face.bottom) / 2 * h)
        c.drawOval(face.left * w, face.top * h, face.right * w, face.bottom * h, p)
    }
    /** The same picture as a camera held in [orientation] stores it. */
    private fun held(upright: Bitmap, orientation: Int): Bitmap {
        val back = Matrix(); Processor.upright(orientation)?.invert(back)
        return Bitmap.createBitmap(upright, 0, 0, upright.width, upright.height, back, false).copy(Bitmap.Config.ARGB_8888, true)
    }
    private fun Bitmap.loud(): Int { var n = 0; for (y in 0 until height step 2) for (x in 0 until width step 2) { val c = getPixel(x, y); if (Color.red(c) > 190 && Color.green(c) < 70 && Color.blue(c) > 190) n++ }; return n }

    @Test fun `a cover hides the same place however the phone was held`() {
        for (o in 1..8) for (fill in listOf(Fill.PLAIN, Fill.MASK)) {
            val b = held(picture(400, 300), o); assertTrue(b.loud() > 1000)
            assertEquals(if (o in 5..8) 300 else 400, b.width)
            Covers(both, fill, 3).paint(b, o)
            assertEquals("Orientation $o with $fill", 0, b.loud())
        }
    }

    @Test fun `nothing under a cover reaches the copy or its thumbnail`() {
        val turned = java.io.File.createTempFile("photo", ".jpg").apply { writeBytes(held(picture(4000, 3000), 6).jpeg(95)) }
        ExifInterface(turned).apply { setAttribute(ExifInterface.TAG_ORIENTATION, "6"); setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, "2026:12:24 14:32:07"); saveAttributes() }
        val id = media.add("20261224_143207.jpg", "DCIM/Camera/", turned.readBytes())
        val now = Instant.parse("2026-12-26T11:00:00Z")
        for (who in listOf(Generator.year(5)[0], null)) {
            fun make(c: Covers) = (Processor(app).make(Library(app).uri(id), id, who, DateMode.SHIFT, 4, now = now, covers = c)).bytes
            fun Bitmap.count() = loud()
            val open = make(Covers.NONE); val hidden = make(Covers(both, Fill.MASK, 2))
            assertTrue(BitmapFactory.decodeByteArray(open, 0, open.size).count() > 1000)
            assertEquals(0, BitmapFactory.decodeByteArray(hidden, 0, hidden.size).count())
            if (who != null) {
                fun thumb(b: ByteArray) = ExifInterface(b.inputStream()).thumbnailBitmap
                thumb(open)?.let { assertTrue(it.count() > 20); assertEquals(0, thumb(hidden)!!.count()) }
            }
        }
    }

    /** Black and white stripes as fine as writing: how much of them is left tells how much of a text would be. */
    private fun stripes(w: Int, h: Int, wide: Int) = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { b -> b.setPixels(IntArray(w * h) { if (it % w / wide % 2 == 0) Color.BLACK else Color.WHITE }, 0, w, 0, 0, w, h) }
    /** The largest step between a pixel and the one [far] to its right, inside a part of the picture. */
    private fun Bitmap.step(far: Int, l: Float, t: Float, r: Float, b: Float): Int {
        var most = 0
        for (y in (t * height).toInt() until (b * height).toInt() step 5) for (x in (l * width).toInt() until (r * width).toInt() - far) most = maxOf(most, Math.abs(Color.red(getPixel(x, y)) - Color.red(getPixel(x + far, y))))
        return most
    }

    @Test fun `a blur leaves no letters, whichever way the phone was held`() {
        val line = Cover.Drawn(Tool.BLUR, 0.2f, 0.5f, 0.2f, 0.5f, listOf(0.2f, 0.5f), 0.12f).to(0.5f, 0.5f).to(0.8f, 0.5f)
        val head = Spot(Sight.FACE, 0.35f, 0.3f, 0.65f, 0.7f)
        for (o in 1..8) {
            val upright = stripes(1200, 900, 9); assertEquals(255, upright.step(9, 0.3f, 0.47f, 0.7f, 0.53f))
            for (c in listOf(line, Cover.Found(head))) {
                val b = Covers(listOf(c), Fill.BLUR).paint(held(upright, o), o); val seen = Bitmap.createBitmap(b, 0, 0, b.width, b.height, Processor.upright(o), false)
                val step = seen.step(9, 0.42f, 0.47f, 0.58f, 0.53f); assertTrue("Orientation $o: $step", step < 25)
                assertEquals("The rest stays", 255, seen.step(9, 0f, 0f, 0.2f, 0.1f))
            }
        }
        // Filling in large letters with a thin line would leave them readable if each line only mixed what is right under it.
        val large = stripes(1200, 900, 20); val thin = (0..12).map { i -> (0.44f + i * 0.01f).let { y -> Cover.Drawn(Tool.BLUR, 0.2f, y, 0.2f, y, listOf(0.2f, y), 0.012f).to(0.8f, y) } }
        assertTrue(Covers(thin).paint(large, 1).step(20, 0.42f, 0.47f, 0.58f, 0.53f) < 60)
    }

    @Test fun `a blur never shows through a solid cover, whichever was drawn first`() {
        val box = Cover.Drawn(Tool.BOX, 0.55f, 0.6f, 0.95f, 0.9f); val line = Cover.Drawn(Tool.BLUR, 0.5f, 0.75f, 0.5f, 0.75f, listOf(0.5f, 0.75f), 0.2f).to(1f, 0.75f)
        val b = Covers(listOf(box, line)).paint(picture(800, 600), 1)
        assertEquals("One colour from side to side", 1, (0.62f..0.88f).let { r -> (0..20).map { i -> b.getPixel(((r.start + (r.endInclusive - r.start) * i / 20) * 800).toInt(), 450) }.toSet().size })
    }

    @Test fun `every tool hides what it is drawn over, also in the brightness of an HDR photo`() {
        fun drawn(t: Tool) = if (t.line) Cover.Drawn(t, 0.55f, 0.75f, 0.55f, 0.75f, listOf(0.55f, 0.75f), 0.2f).to(0.95f, 0.75f) else Cover.Drawn(t, 0.45f, 0.55f, 1f, 0.95f)
        for (t in Tool.entries) for (o in listOf(1, 6)) {
            val map = Covers(listOf(drawn(t))).black(held(Bitmap.createBitmap(100, 75, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }, o), o)
            val seen = Bitmap.createBitmap(map, 0, 0, map.width, map.height, Processor.upright(o), false); for (x in 62..88) assertEquals("$t $o", Color.BLACK, seen.getPixel(x, 56))
            if (t == Tool.BLUR) continue
            val b = Covers(listOf(drawn(t)), slot = 3).paint(held(picture(800, 600), o), o); val left = Bitmap.createBitmap(b, 0, 0, b.width, b.height, Processor.upright(o), false)
            val c = left.getPixel(600, 450); assertFalse("$t $o", Color.red(c) > 190 && Color.green(c) < 70 && Color.blue(c) > 190)
        }
    }

    @Test fun `spots found twice are kept once`() {
        val again = face.copy(left = 0.21f, sure = 0.99f); val piece = Spot(Sight.TEXT, 0.62f, 0.71f, 0.7f, 0.79f, 0.8f); val other = Spot(Sight.FACE, 0.7f, 0.1f, 0.75f, 0.2f)
        assertEquals(listOf(face, sign, other), Spots.merge(listOf(face, sign), listOf(again, piece, other)))
        assertEquals("The whole sign replaces its piece", listOf(face, sign), Spots.merge(listOf(face, piece), listOf(sign)))
        assertEquals("Writing on a face is its own thing", 2, Spots.merge(listOf(face), listOf(face.copy(kind = Sight.TEXT))).size)
    }

    @Test fun `each tool draws its own cover, and going back and forth loses nothing`() {
        val s = Sights().apply { picture = picture(1200, 900); looking = false }
        ui.setContent { CaretaTheme { CoverScreen(s, 4, Fill.MASK, {}) {} } }
        val any = ui.onNode(hasContentDescription("The photo, with", substring = true)); val size = any.fetchSemanticsNode().size; val fit = minOf(size.width / 1200f, size.height / 900f)
        fun at(x: Float, y: Float) = Offset(size.width / 2 + (x - 0.5f) * 1200 * fit, size.height / 2 + (y - 0.5f) * 900 * fit)
        ui.onNodeWithContentDescription("Undo").assertIsNotEnabled(); ui.onNodeWithContentDescription("Redo the change").assertIsNotEnabled()
        for ((i, name) in listOf("Box", "Oval", "Brush", "Mask", "Blur").withIndex()) {
            ui.onNodeWithText(name).performClick().assertIsSelected()
            val y = 0.12f + i * 0.18f; any.performTouchInput { swipe(at(0.1f + i * 0.08f, y), at(0.4f + i * 0.12f, y + 0.12f), 200) }
            ui.runOnIdle { assertEquals(Tool.entries.take(i + 1), s.covered.map { (it as Cover.Drawn).tool }) }
        }
        ui.waitForIdle(); ui.onRoot().captureRoboImage("build/screens/cover-tools.png")
        val all = s.covered
        repeat(5) { n -> ui.onNodeWithContentDescription("Undo").performClick(); ui.runOnIdle { assertEquals(all.take(4 - n), s.covered) } }
        ui.onNodeWithContentDescription("Undo").assertIsNotEnabled(); repeat(5) { ui.onNodeWithContentDescription("Redo the change").performClick() }; ui.runOnIdle { assertEquals(all, s.covered) }
        // With a brush a short touch paints a dot, also on top of what is there. With a shape it takes that away.
        any.performTouchInput { click(at(0.25f, 0.18f)) }; ui.runOnIdle { assertEquals(6, s.covered.size) }
        ui.onNodeWithContentDescription("Undo").performClick(); ui.onNodeWithText("Box").performClick(); any.performTouchInput { click(at(0.25f, 0.18f)) }; ui.runOnIdle { assertEquals(all.drop(1), s.covered) }
        ui.onNodeWithContentDescription("Redo the change").assertIsNotEnabled()
        // A touch with the mask leaves one there.
        ui.onNodeWithText("Mask").performClick(); any.performTouchInput { click(at(0.9f, 0.12f)) }; ui.runOnIdle { assertEquals(5, s.covered.size); assertEquals(0.9f, (s.covered.last().left + s.covered.last().right) / 2, 0.01f) }
    }

    @Test fun `a photo that can't be opened leaves the cover screen on its own`() {
        val s = Sights(); var done = false; ui.setContent { CaretaTheme { CoverScreen(s, 4, Fill.MASK, {}) { done = true } } }
        ui.onNodeWithText("Opening the photo…").assertExists(); assertFalse(done); s.failed = true; s.looking = false; ui.waitForIdle(); assertTrue(done)
    }

    @Test fun `tapping covers, drawing adds and everything can be undone`() {
        val s = Sights().apply { picture = picture(1200, 900); found = listOf(face, sign); looking = false }
        var faces by mutableStateOf(Fill.MASK); var done = false
        ui.setContent { CaretaTheme { CoverScreen(s, 4, faces, { faces = it }) { done = true } } }
        ui.waitForIdle(); ui.onRoot().captureRoboImage("build/screens/cover.png")
        val photo = ui.onNodeWithContentDescription("The photo, with 0 covered and 2 more found")
        val size = photo.fetchSemanticsNode().size; val fit = minOf(size.width / 1200f, size.height / 900f)
        fun at(x: Float, y: Float) = Offset(size.width / 2 + (x - 0.5f) * 1200 * fit, size.height / 2 + (y - 0.5f) * 900 * fit)
        val any = ui.onNode(hasContentDescription("The photo, with", substring = true))
        any.performTouchInput { click(at(0.3f, 0.2f)) }; ui.runOnIdle { assertEquals(listOf<Cover>(both[0]), s.covered) }
        any.performTouchInput { click(at(0.3f, 0.2f)) }; ui.runOnIdle { assertEquals(emptyList<Cover>(), s.covered) }
        any.performTouchInput { swipe(at(0.5f, 0.4f), at(0.8f, 0.6f), 200) }
        ui.runOnIdle { val d = s.covered.single(); assertEquals(0.5f, d.left, 0.03f); assertEquals(0.6f, d.bottom, 0.03f) }
        ui.onNodeWithText("Cover all").performClick(); ui.runOnIdle { assertEquals(3, s.covered.size) }
        ui.onRoot().captureRoboImage("build/screens/cover-all.png")
        ui.onNodeWithText("Plain").performClick(); ui.runOnIdle { assertEquals(Fill.PLAIN, faces) }; ui.onRoot().captureRoboImage("build/screens/cover-plain.png")
        ui.onNodeWithText("Blurred").performClick(); ui.runOnIdle { assertEquals(Fill.BLUR, faces) }; ui.onNodeWithText("A blur leaves rough colours. Use a box for names and numbers.").assertExists(); ui.onRoot().captureRoboImage("build/screens/cover-blur.png")
        // Two fingers zoom without leaving a cover behind, and a tap still lands on what is under it.
        any.performTouchInput { pinch(center - Offset(40f, 0f), center - Offset(160f, 0f), center + Offset(40f, 0f), center + Offset(160f, 0f)) }
        ui.runOnIdle { assertEquals(3, s.covered.size) }; ui.onRoot().captureRoboImage("build/screens/cover-zoom.png")
        ui.onNodeWithText("Uncover all").performClick(); ui.runOnIdle { assertEquals(0, s.covered.size) }
        ui.onNodeWithText("Done").performClick(); assertTrue(done)
    }
}
