package app.careta.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import app.careta.core.FaceFinder
import app.careta.core.Sight
import app.careta.core.Small
import app.careta.core.Spot
import app.careta.core.Spots
import app.careta.core.TextFinder
import app.careta.ui.looks
import app.careta.ui.paintMask
import androidx.compose.ui.graphics.toArgb
import kotlin.math.max

/**
 * What to paint over in a photo. Every cover is solid: blurred or pixelated faces and text can sometimes be recovered.
 * [mask] is the mask to put on faces, or null for a plain shape.
 */
data class Covers(val spots: List<Spot>, val mask: Int?) {

    /** Paints on [b], which is still turned the way the camera held it. */
    fun paint(b: Bitmap, orientation: Int, colour: ((Float, Float) -> Int)? = null): Bitmap {
        if (spots.isEmpty()) return b
        val turn = Processor.upright(orientation) ?: Matrix()
        val whole = RectF(0f, 0f, b.width.toFloat(), b.height.toFloat()).also(turn::mapRect)
        turn.postTranslate(-whole.left, -whole.top)
        val back = Matrix().also { require(turn.invert(it)) }
        val canvas = Canvas(b).apply { concat(back) }
        val at = FloatArray(2)
        draw(canvas, whole.width(), whole.height(), colour ?: { x, y ->
            at[0] = x; at[1] = y; back.mapPoints(at)
            b.getPixel(at[0].toInt().coerceIn(0, b.width - 1), at[1].toInt().coerceIn(0, b.height - 1))
        })
        return b
    }

    /** Draws on an upright picture of [w] by [h]. [colour] tells the colour of the picture at a point. */
    fun draw(canvas: Canvas, w: Float, h: Float, colour: (Float, Float) -> Int) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        // Colours first: one cover must not be taken for the surroundings of the next.
        for ((s, plain) in spots.map { it to around(it, w, h, colour) }) {
            val r = reach(s, w, h)
            if (s.kind == Sight.FACE) {
                canvas.save(); canvas.rotate(s.tilt, r.centerX(), r.centerY())
                paint.color = if (mask != null) looks[mask].main.toArgb() else plain
                canvas.drawOval(r, paint)
                if (mask != null) paintMask(canvas, mask, r.centerX(), r.centerY(), max(r.width() * 1.12f, r.height() * 0.96f))
                canvas.restore()
            } else { paint.color = plain; val round = minOf(r.width(), r.height()) * 0.12f; canvas.drawRoundRect(r, round, round, paint) }
        }
    }

    /** The same places in the small grey picture that comes with an HDR photo, where a face can be made out too. Black says nothing. */
    fun black(b: Bitmap, orientation: Int): Bitmap {
        val wider = spots.map { s -> val dx = 3f / b.width + (s.right - s.left) * 0.05f; val dy = 3f / b.height + (s.bottom - s.top) * 0.05f; s.copy(left = s.left - dx, top = s.top - dy, right = s.right + dx, bottom = s.bottom + dy) }
        return Covers(wider, null).paint(b, orientation) { _, _ -> Color.BLACK }
    }

    companion object {
        val NONE = Covers(emptyList(), null)

        /** The area a cover hides, in pixels. An oval has to be larger than the face to hide its corners and the hair. */
        fun reach(s: Spot, w: Float, h: Float): RectF {
            val r = RectF(s.left * w, s.top * h, s.right * w, s.bottom * h); val dx = r.width(); val dy = r.height()
            if (s.kind == Sight.FACE) { r.left -= dx * 0.22f; r.right += dx * 0.22f; r.top -= dy * 0.24f; r.bottom += dy * 0.22f }
            else { val d = minOf(dx, dy) * 0.08f; r.inset(-d, -d) }
            return r
        }

        /** The middle colour of what surrounds a spot, so a plain cover doesn't shout. It says nothing about what is under it. */
        private fun around(s: Spot, w: Float, h: Float, colour: (Float, Float) -> Int): Int {
            val r = reach(s, w, h).apply { val d = minOf(width(), height()) * 0.1f + 2; inset(-d, -d) }
            val found = (0 until 48).map { i ->
                val t = (i % 12 + 0.5f) / 12
                when (i / 12) {
                    0 -> colour(r.left + t * r.width(), r.top.coerceAtLeast(0f)); 1 -> colour(r.left + t * r.width(), r.bottom.coerceAtMost(h - 1))
                    2 -> colour(r.left.coerceAtLeast(0f), r.top + t * r.height()); else -> colour(r.right.coerceAtMost(w - 1), r.top + t * r.height())
                }
            }
            fun middle(part: (Int) -> Int) = found.map(part).sorted()[found.size / 2]
            return Color.rgb(middle(Color::red), middle(Color::green), middle(Color::blue))
        }
    }
}

/** Looks for what a photo shows, on the phone and with models that come inside the app. */
class Looker(private val context: Context) {
    /**
     * First the whole photo, then each quarter up close, where small signs and people far away show up. [onFound] gets
     * what is known so far. [check] can stop it by throwing.
     */
    fun look(upright: Bitmap, check: () -> Unit = {}, onFound: (List<Spot>) -> Unit = {}): List<Spot> {
        val faceFinder = FaceFinder(context.assets.open("faces.net")); val textFinder = TextFinder(context.assets.open("signs.net"))
        val whole = Rect(0, 0, upright.width, upright.height)
        var found = faceFinder.find(small(upright, whole), check = check); onFound(found)
        found = Spots.merge(found, textFinder.find(small(upright, whole), check)); onFound(found)
        if (maxOf(upright.width, upright.height) > SIDE * 1.2) for (part in quarters(upright.width, upright.height)) {
            val p = small(upright, part)
            val more = (faceFinder.find(p, 0.7f, check) + textFinder.find(p, check)).map { it.within(part, upright.width, upright.height) }
            found = Spots.merge(found, more); onFound(found)
        }
        return found
    }

    private fun Spot.within(r: Rect, w: Int, h: Int) = copy(
        left = (r.left + left * r.width()) / w, right = (r.left + right * r.width()) / w, top = (r.top + top * r.height()) / h, bottom = (r.top + bottom * r.height()) / h,
    )

    /** Overlapping, so nothing is cut in two by the edge between them. */
    private fun quarters(w: Int, h: Int): List<Rect> {
        val pw = w * 9 / 16; val ph = h * 9 / 16
        return listOf(0 to 0, w - pw to 0, 0 to h - ph, w - pw to h - ph).map { (x, y) -> Rect(x, y, x + pw, y + ph) }
    }

    private fun small(b: Bitmap, part: Rect): Small {
        val (w, h) = Small.size(part.width(), part.height(), SIDE)
        val s = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(s).drawBitmap(b, part, Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG))
        return Small(w, h, IntArray(w * h).also { s.getPixels(it, 0, w, 0, 0, w, h) }).also { s.recycle() }
    }

    companion object {
        private const val SIDE = 960
        /** What to load a photo at, so a quarter of it is still sharp. */
        const val PREVIEW = 1600
    }
}
