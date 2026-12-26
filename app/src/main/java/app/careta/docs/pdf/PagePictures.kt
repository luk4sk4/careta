package app.careta.docs.pdf

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import java.io.Closeable
import java.io.File
import kotlin.math.sqrt

/** A page as pixels, to see what a person would see. Never used in the copy itself. */
class PagePixels(val w: Int, val h: Int, /** Pixels per point. The picture is cut to whole pixels, so its size doesn't say this exactly. */ val scale: Float, private val argb: IntArray) {
    operator fun get(x: Int, y: Int) = argb[y * w + x]
    fun differs(o: PagePixels, x: Int, y: Int, by: Int): Boolean {
        val a = argb[y * w + x]; val b = o.argb[y * w + x]
        return a != b && (kotlin.math.abs((a shr 16 and 255) - (b shr 16 and 255)) > by || kotlin.math.abs((a shr 8 and 255) - (b shr 8 and 255)) > by || kotlin.math.abs((a and 255) - (b and 255)) > by)
    }
    /** Whether anything in this part of the page differs, a pixel around it included. */
    fun differsIn(o: PagePixels, r: android.graphics.RectF, by: Int): Boolean {
        for (y in (r.top.toInt() - 1).coerceAtLeast(0)..(r.bottom.toInt() + 1).coerceAtMost(h - 1)) for (x in (r.left.toInt() - 1).coerceAtLeast(0)..(r.right.toInt() + 1).coerceAtMost(w - 1)) if (differs(o, x, y, by)) return true
        return false
    }
}

interface PagePictures : Closeable {
    fun page(index: Int): PagePixels

    companion object {
        /** Tests put another engine here, because this one only exists on a phone. */
        var open: (File) -> PagePictures = ::AndroidPictures
            set(value) { field = value; whole = null }
        private var whole: Boolean? = null

        /**
         * Some versions of the viewer squeeze a page of 595.3 points into 595 before drawing it. That moves the far
         * corner by a pixel or two, enough to miss the edge of a black box, so it is measured once with a mark on a page.
         */
        @Synchronized fun squeezes(): Boolean = whole ?: File.createTempFile("mark", ".pdf").let { f ->
            try {
                PDDocument().use { d ->
                    val p = PDPage(PDRectangle(100.9f, 100.9f)).also(d::addPage)
                    PDPageContentStream(d, p).use { it.addRect(90f, 0f, 20f, 200f); it.fill() }
                    d.save(f)
                }
                open(f).use { it.page(0) }.let { p -> (0 until p.w).firstOrNull { x -> p[x, p.h / 2] and 255 < 128 }?.let { it / p.scale < 89.6f } ?: false }
            } finally { f.delete() }
        }.also { whole = it }
        /** Sharp enough for small print, within what a phone can hold. */
        fun scale(w: Float, h: Float) = minOf(2.5f, sqrt(6_000_000f / (w * h).coerceAtLeast(1f)))
    }
}

private class AndroidPictures(file: File) : PagePictures {
    private val pdf = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).let { fd -> try { PdfRenderer(fd) } catch (e: Exception) { fd.close(); throw e } }
    override fun page(index: Int): PagePixels = pdf.openPage(index).use { p ->
        val scale = PagePictures.scale(p.width.toFloat(), p.height.toFloat())
        val w = (p.width * scale).toInt().coerceAtLeast(1); val h = (p.height * scale).toInt().coerceAtLeast(1)
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
        p.render(b, null, Matrix().apply { setScale(scale, scale) }, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
        PagePixels(w, h, scale, IntArray(w * h).also { b.getPixels(it, 0, w, 0, 0, w, h) }).also { b.recycle() }
    }
    override fun close() = pdf.close()
}
