package app.careta

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.careta.ui.contrast
import app.careta.ui.looks
import app.careta.ui.paintMask
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** The colours of every month can be read, and its mask seen, whatever the month. */
@RunWith(AndroidJUnit4::class)
class LookTest {
    private fun drawn(slot: Int, ground: Color, worn: Boolean = false, edge: Color? = ground) = Bitmap.createBitmap(240, 280, Bitmap.Config.ARGB_8888).also { b ->
        Canvas(b).apply { drawColor(ground.toArgb()); translate(60f, 70f); looks[slot].draw(this, 120f, edge, worn) }
    }

    @Test fun `everything written can be read in the colours of every month`() {
        for ((i, p) in looks.map { it.palette }.withIndex()) for ((what, pair) in mapOf(
            "on/back" to (p.on to p.back), "deep/lit" to (p.deep to p.lit), "soft/deep" to (p.soft to p.deep), "white/deep" to (Color.White to p.deep),
            "lit/lift" to (p.lit to p.lift), "soft/lift" to (p.soft to p.lift), "white/rule" to (Color.White to p.rule),
        )) assertTrue("$what in month ${i + 1}: ${contrast(pair.first, pair.second)}", contrast(pair.first, pair.second) >= 4.5f)
    }

    @Test fun `no two months have the same mask`() {
        val all = looks.indices.map { drawn(it, Color.Gray) }
        for (a in all.indices) for (b in 0 until a) assertFalse("$a and $b", all[a].sameAs(all[b]))
        val sheet = Bitmap.createBitmap(240 * 6, 280 * 6, Bitmap.Config.ARGB_8888); val c = Canvas(sheet)
        for (i in looks.indices) for ((row, b) in listOf(drawn(i, looks[i].back, edge = null), drawn(i, looks[i].palette.deep), drawn(i, looks[i].back, worn = true)).withIndex()) c.drawBitmap(b, i % 6 * 240f, (i / 6 * 3 + row) * 280f, null)
        File("build/screens").mkdirs(); File("build/screens/masks.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** A moretta is black, so on the cloak it would be half a mask. */
    @Test fun `every mask can be told from the cloak on both sides`() {
        for (i in looks.indices) {
            val deep = looks[i].palette.deep; val b = drawn(i, deep)
            fun seen(from: Int) = (from until from + 60).sumOf { x -> (70 until 210).count { y -> contrast(Color(b.getPixel(x, y)), deep) > 2f } }
            assertTrue("Left of ${i + 1}: ${seen(60)}", seen(60) > 800); assertTrue("Right of ${i + 1}: ${seen(120)}", seen(120) > 800)
        }
    }

    @Test fun `the mask on a saved picture is the same as on the screen`() {
        val saved = Bitmap.createBitmap(240, 280, Bitmap.Config.ARGB_8888); Canvas(saved).apply { drawColor(android.graphics.Color.GRAY); paintMask(this, 11, 120f, 140f, 120f) }
        assertTrue(saved.sameAs(drawn(11, Color(android.graphics.Color.GRAY), edge = null)))
    }
}
