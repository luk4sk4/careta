package app.careta.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import app.careta.core.FaceFinder
import app.careta.core.Sight
import app.careta.core.Small
import app.careta.core.Spot
import app.careta.core.Spots
import app.careta.core.TextFinder
import app.careta.core.mix
import app.careta.ui.looks
import app.careta.ui.paintMask
import androidx.compose.ui.graphics.toArgb
import kotlinx.serialization.Serializable
import java.security.SecureRandom
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

/** What a cover puts over the picture. */
@Serializable
enum class Fill { MASK, PLAIN, BLUR }

/** What a finger can draw with. */
enum class Tool(val fill: Fill, val line: Boolean = false) { BOX(Fill.PLAIN), OVAL(Fill.PLAIN), BRUSH(Fill.PLAIN, line = true), MASK(Fill.MASK), BLUR(Fill.BLUR, line = true) }

/** Something to hide. The edges go from 0 to 1 across the upright picture. */
sealed interface Cover {
    val left: Float; val top: Float; val right: Float; val bottom: Float

    /** Something the app found. */
    data class Found(val spot: Spot) : Cover {
        override val left get() = spot.left; override val top get() = spot.top; override val right get() = spot.right; override val bottom get() = spot.bottom
    }

    /** What a finger drew. A [Tool] with a line has its points in [line], as x, y, x, y… and is [thick], as a part of the picture's width. */
    data class Drawn(val tool: Tool, override val left: Float, override val top: Float, override val right: Float, override val bottom: Float, val line: List<Float> = emptyList(), val thick: Float = 0f) : Cover {
        /** The same line, going on to a new point. */
        fun to(x: Float, y: Float) = copy(left = min(left, x), top = min(top, y), right = max(right, x), bottom = max(bottom, y), line = line + x + y)
    }
}

/**
 * What to paint over in a photo. Masks and plain covers are solid. A blur isn't a filter that could be undone: all that stays
 * of what was there are a few rough colours, see [Smear].
 * [faces] is what goes on the faces the app found, and [slot] whose mask it is.
 */
data class Covers(val covers: List<Cover>, val faces: Fill = Fill.PLAIN, val slot: Int = 0) {

    /** Paints on [b], which is still turned the way the camera held it. */
    fun paint(b: Bitmap, orientation: Int, colour: ((Float, Float) -> Int)? = null): Bitmap {
        if (covers.isEmpty()) return b
        val turn = Processor.upright(orientation) ?: Matrix()
        val whole = RectF(0f, 0f, b.width.toFloat(), b.height.toFloat()).also(turn::mapRect)
        turn.postTranslate(-whole.left, -whole.top)
        val back = Matrix().also { require(turn.invert(it)) }
        val at = FloatArray(2)
        val ready = ready(whole.width(), whole.height(), colour ?: { x, y ->
            at[0] = x; at[1] = y; back.mapPoints(at)
            b.getPixel(at[0].toInt().coerceIn(0, b.width - 1), at[1].toInt().coerceIn(0, b.height - 1))
        })
        draw(Canvas(b).apply { concat(back) }, whole.width(), whole.height(), ready)
        return b
    }

    /** A cover with the colours it needs, taken from the picture before anything was painted. */
    class Ready(val cover: Cover, val fill: Fill, val plain: Int, val smear: Bitmap?)

    /**
     * Everything to paint on an upright picture of [w] by [h]. [colour] tells the colour of the picture at a point. All the colours
     * are read first, because one cover must not be taken for the surroundings of the next. Blurs go below the rest: on top of a
     * solid cover they would show a little of what it hides.
     */
    fun ready(w: Float, h: Float, colour: (Float, Float) -> Int): List<Ready> = covers.map { c ->
        val fill = when (c) { is Cover.Drawn -> c.tool.fill; is Cover.Found -> if (c.spot.kind == Sight.FACE) faces else Fill.PLAIN }
        Ready(c, fill, if (fill == Fill.PLAIN) around(c, w, h, colour) else 0, if (fill == Fill.BLUR) Smear.of(reach(c, w, h), if (c is Cover.Drawn) c.thick * w else 0f, w, h, colour) else null)
    }.sortedBy { it.fill != Fill.BLUR }

    /** Draws what is [ready] on an upright picture of any size. */
    fun draw(canvas: Canvas, w: Float, h: Float, ready: List<Ready>) {
        for (r in ready) {
            val c = r.cover; val area = reach(c, w, h); val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            when (r.fill) {
                Fill.MASK -> paint.color = looks[slot].main.toArgb()
                Fill.PLAIN -> paint.color = r.plain
                Fill.BLUR -> paint.shader = r.smear!!.let { s -> BitmapShader(s, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(Matrix().apply { setRectToRect(RectF(0f, 0f, s.width.toFloat(), s.height.toFloat()), area, Matrix.ScaleToFit.FILL) }) } }
            }
            canvas.save()
            if (c is Cover.Found && c.spot.kind == Sight.FACE) canvas.rotate(c.spot.tilt, area.centerX(), area.centerY())
            when {
                c is Cover.Drawn && c.tool.line -> canvas.drawPath(path(c, w, h), paint.apply { style = Paint.Style.STROKE; strokeWidth = c.thick * w; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND })
                c is Cover.Found && c.spot.kind == Sight.FACE || c is Cover.Drawn && c.tool != Tool.BOX -> canvas.drawOval(area, paint)
                else -> { val round = minOf(area.width(), area.height()) * 0.12f; canvas.drawRoundRect(area, round, round, paint) }
            }
            if (r.fill == Fill.MASK) paintMask(canvas, slot, area.centerX(), area.centerY(), max(area.width() * 1.12f, area.height() * 0.96f))
            canvas.restore()
        }
    }

    /** The same places in the small grey picture that comes with an HDR photo, where a face can be made out too. Black says nothing. */
    fun black(b: Bitmap, orientation: Int): Bitmap {
        val dx = 3f / b.width; val dy = 3f / b.height
        val wider = covers.map { c ->
            val x = dx + (c.right - c.left) * 0.05f; val y = dy + (c.bottom - c.top) * 0.05f
            when (c) {
                is Cover.Found -> c.spot.run { Cover.Found(copy(left = left - x, top = top - y, right = right + x, bottom = bottom + y)) }
                is Cover.Drawn -> if (c.tool.line) c.copy(tool = Tool.BRUSH, thick = c.thick * 1.1f + 2 * max(dx, dy)) else c.copy(tool = if (c.tool == Tool.BOX) Tool.BOX else Tool.OVAL, left = c.left - x, top = c.top - y, right = c.right + x, bottom = c.bottom + y)
            }
        }
        return Covers(wider).paint(b, orientation) { _, _ -> Color.BLACK }
    }

    companion object {
        val NONE = Covers(emptyList())

        /** The area a cover hides, in pixels. An oval on a face has to be larger than the face to hide its corners and the hair. */
        fun reach(c: Cover, w: Float, h: Float): RectF {
            val r = RectF(c.left * w, c.top * h, c.right * w, c.bottom * h); val dx = r.width(); val dy = r.height()
            when {
                c is Cover.Drawn -> if (c.tool.line) (c.thick * w / 2).let { r.inset(-it, -it) }
                c is Cover.Found && c.spot.kind == Sight.FACE -> { r.left -= dx * 0.22f; r.right += dx * 0.22f; r.top -= dy * 0.24f; r.bottom += dy * 0.22f }
                else -> { val d = minOf(dx, dy) * 0.08f; r.inset(-d, -d) }
            }
            return r
        }

        /** Through the middle of each pair of points, so a line drawn fast has no corners. */
        private fun path(c: Cover.Drawn, w: Float, h: Float) = Path().apply {
            val p = c.line; moveTo(p[0] * w, p[1] * h)
            for (i in 2 until p.size step 2) quadTo(p[i - 2] * w, p[i - 1] * h, (p[i - 2] + p[i]) / 2 * w, (p[i - 1] + p[i + 1]) / 2 * h)
            // The last point again: a line of no length still leaves a dot.
            lineTo(p[p.size - 2] * w + 0.01f, p[p.size - 1] * h)
        }

        /** The middle colour of what surrounds a cover, so a plain one doesn't shout. It says nothing about what is under it. */
        private fun around(c: Cover, w: Float, h: Float, colour: (Float, Float) -> Int): Int {
            val r = reach(c, w, h).apply { val d = minOf(width(), height()) * 0.1f + 2; inset(-d, -d) }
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

/**
 * A blur that can't be undone. A usual one is a sum of what was there, and both faces and writing have been recovered from it
 * (Hill and others, "On the (In)effectiveness of Mosaicing and Blurring as Tools for Document Redaction", 2016). Here a face
 * becomes about five by six colours and a line of writing one colour for every two letters or so, each a bit wrong at random.
 */
object Smear {
    /** How many colours fit across the short side of what is covered. */
    private const val ACROSS = 5
    /** How wrong each colour may be, of 255. One letter more or less seldom changes it that much. */
    private const val WRONG = 12
    private const val SOFT = 8
    /** Nobody else knows it, so nobody can take the mistakes out again. The same while the app runs, or the preview would flicker. */
    private val salt = SecureRandom().nextLong()

    /** The colours for [area] of a picture of [w] by [h], in a small bitmap to be stretched over it. A line is [thick]; other covers pass 0. */
    fun of(area: RectF, thick: Float, w: Float, h: Float, colour: (Float, Float) -> Int): Bitmap {
        // Along a line, one colour is as large as the line is thick, whatever shape it has as a whole. Never very small: large
        // letters filled in with a thin line would still be readable.
        val cell = max(if (thick > 0) max(thick, min(w, h) * 0.05f) else min(area.width(), area.height()) / ACROSS, max(area.width(), area.height()) / 40).coerceAtLeast(1f)
        val nx = max(1, ceil(area.width() / cell).toInt()); val ny = max(1, ceil(area.height() / cell).toInt())
        val random = Random(mix(salt, (area.left / w * 1e4f).toLong(), (area.top / h * 1e4f).toLong(), nx.toLong(), ny.toLong()))
        val cells = Array(3) { FloatArray(nx * ny) }
        for (y in 0 until ny) for (x in 0 until nx) {
            val sum = IntArray(3)
            for (i in 0 until 64) {
                val px = area.left + (x + (i % 8 + 0.5f) / 8) / nx * area.width(); val py = area.top + (y + (i / 8 + 0.5f) / 8) / ny * area.height()
                val c = colour(px.coerceIn(0f, w - 1), py.coerceIn(0f, h - 1))
                sum[0] += Color.red(c); sum[1] += Color.green(c); sum[2] += Color.blue(c)
            }
            val wrong = random.nextInt(-WRONG, WRONG + 1)
            for (c in 0..2) cells[c][y * nx + x] = sum[c] / 64f + wrong + random.nextInt(-2, 3)
        }
        return Bitmap.createBitmap(nx * SOFT, ny * SOFT, Bitmap.Config.ARGB_8888).apply {
            val px = IntArray(width * height) { i ->
                val x = (i % width + 0.5f) / SOFT - 0.5f; val y = (i / width + 0.5f) / SOFT - 0.5f
                val v = FloatArray(3)
                // Each colour runs into the ones around it along a smooth curve (a cubic B-spline), without visible squares.
                for (dy in -1..2) for (dx in -1..2) {
                    val cx = kotlin.math.floor(x).toInt(); val cy = kotlin.math.floor(y).toInt()
                    val part = soft(x - cx - dx) * soft(y - cy - dy); val at = (cy + dy).coerceIn(0, ny - 1) * nx + (cx + dx).coerceIn(0, nx - 1)
                    for (c in 0..2) v[c] += cells[c][at] * part
                }
                Color.rgb(v[0].toInt().coerceIn(0, 255), v[1].toInt().coerceIn(0, 255), v[2].toInt().coerceIn(0, 255))
            }
            setPixels(px, 0, width, 0, 0, width, height)
        }
    }

    private fun soft(d: Float): Float { val a = kotlin.math.abs(d); return if (a < 1) (4 - 6 * a * a + 3 * a * a * a) / 6 else if (a < 2) (2 - a) * (2 - a) * (2 - a) / 6 else 0f }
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
