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
        for (o in 1..8) for (mask in listOf(null, 3)) {
            val b = held(picture(400, 300), o); assertTrue(b.loud() > 1000)
            assertEquals(if (o in 5..8) 300 else 400, b.width)
            Covers(listOf(face, sign), mask).paint(b, o)
            assertEquals("Orientation $o with mask $mask", 0, b.loud())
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
            val open = make(Covers.NONE); val hidden = make(Covers(listOf(face, sign), 2))
            assertTrue(BitmapFactory.decodeByteArray(open, 0, open.size).count() > 1000)
            assertEquals(0, BitmapFactory.decodeByteArray(hidden, 0, hidden.size).count())
            if (who != null) {
                fun thumb(b: ByteArray) = ExifInterface(b.inputStream()).thumbnailBitmap
                thumb(open)?.let { assertTrue(it.count() > 20); assertEquals(0, thumb(hidden)!!.count()) }
            }
        }
    }

    @Test fun `spots found twice are kept once`() {
        val again = face.copy(left = 0.21f, sure = 0.99f); val piece = Spot(Sight.TEXT, 0.62f, 0.71f, 0.7f, 0.79f, 0.8f); val other = Spot(Sight.FACE, 0.7f, 0.1f, 0.75f, 0.2f)
        assertEquals(listOf(face, sign, other), Spots.merge(listOf(face, sign), listOf(again, piece, other)))
        assertEquals("The whole sign replaces its piece", listOf(face, sign), Spots.merge(listOf(face, piece), listOf(sign)))
        assertEquals("Writing on a face is its own thing", 2, Spots.merge(listOf(face), listOf(face.copy(kind = Sight.TEXT))).size)
    }

    @Test fun `tapping covers, drawing adds and everything can be undone`() {
        val s = Sights().apply { picture = picture(1200, 900); found = listOf(face, sign); looking = false }
        var masks by mutableStateOf(true); var done = false
        ui.setContent { CaretaTheme { CoverScreen(s, 4, masks, { masks = it }) { done = true } } }
        ui.waitForIdle(); ui.onRoot().captureRoboImage("build/screens/cover.png")
        val photo = ui.onNodeWithContentDescription("The photo, with 0 covered and 2 more found")
        val size = photo.fetchSemanticsNode().size; val fit = minOf(size.width / 1200f, size.height / 900f)
        fun at(x: Float, y: Float) = Offset(size.width / 2 + (x - 0.5f) * 1200 * fit, size.height / 2 + (y - 0.5f) * 900 * fit)
        val any = ui.onNode(hasContentDescription("The photo, with", substring = true))
        any.performTouchInput { click(at(0.3f, 0.2f)) }; ui.runOnIdle { assertEquals(listOf(face), s.covered) }
        any.performTouchInput { click(at(0.3f, 0.2f)) }; ui.runOnIdle { assertEquals(emptyList<Spot>(), s.covered) }
        any.performTouchInput { swipe(at(0.5f, 0.4f), at(0.8f, 0.6f), 200) }
        ui.runOnIdle { val d = s.covered.single(); assertEquals(0.5f, d.left, 0.03f); assertEquals(0.6f, d.bottom, 0.03f) }
        ui.onNodeWithText("Cover all").performClick(); ui.runOnIdle { assertEquals(3, s.covered.size) }
        ui.onRoot().captureRoboImage("build/screens/cover-all.png")
        ui.onNodeWithText("Plain shapes").performClick(); ui.runOnIdle { assertFalse(masks) }; ui.onRoot().captureRoboImage("build/screens/cover-plain.png")
        // Two fingers zoom without leaving a cover behind, and a tap still lands on what is under it.
        any.performTouchInput { pinch(center - Offset(40f, 0f), center - Offset(160f, 0f), center + Offset(40f, 0f), center + Offset(160f, 0f)) }
        ui.runOnIdle { assertEquals(3, s.covered.size) }; ui.onRoot().captureRoboImage("build/screens/cover-zoom.png")
        ui.onNodeWithText("Uncover all").performClick(); ui.runOnIdle { assertEquals(0, s.covered.size) }
        ui.onNodeWithText("Done").performClick(); assertTrue(done)
    }
}
