package app.careta

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.careta.core.*
import app.careta.media.Looker
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** The search as the phone does it, with the models inside the app. The pictures are the ones of VisionTest. */
@RunWith(AndroidJUnit4::class)
class LookerTest {
    private val looker = Looker(ApplicationProvider.getApplicationContext<Application>())
    private fun picture(name: String): Bitmap = BitmapFactory.decodeFile(File("../core-tests/src/test/resources/$name").path)

    /** [name] at [width] points wide, with its corner at [x], [y] of a large grey photo. */
    private fun far(name: String, x: Float, y: Float, width: Float): Bitmap {
        val from = picture(name); val to = Bitmap.createBitmap(1600, 1200, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF8090A0.toInt()) }
        val small = Bitmap.createScaledBitmap(from, (width * 2).toInt(), (width * 2 * from.height / from.width).toInt(), true)
        Canvas(to).drawBitmap(small, null, RectF(x, y, x + width, y + width * from.height / from.width), Paint(Paint.FILTER_BITMAP_FLAG))
        return to
    }

    @Test fun `finds far away faces in the corner where they are`() {
        val steps = mutableListOf<Int>()
        val faces = looker.look(far("crew.jpg", 1300f, 900f, 200f), onFound = { steps += it.size }).filter { it.kind == Sight.FACE }
        assertEquals(3, faces.size)
        assertTrue("$faces", faces.all { it.left * 1600 > 1300 && it.right * 1600 < 1500 && it.top * 1200 > 900 })
        assertEquals("tells what it knows as it goes", steps.sorted(), steps)
    }

    @Test fun `still finds writing, also in a small picture`() {
        assertEquals(2, looker.look(picture("signs.png")).count { it.kind == Sight.TEXT })
    }

    @Test fun `an empty photo and a tiny one have nothing`() {
        for ((w, h) in listOf(1600 to 1200, 40 to 9, 1 to 1)) assertTrue(looker.look(Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF8090A0.toInt()) }).isEmpty())
    }
}
