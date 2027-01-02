package app.careta.core

import kotlinx.serialization.Serializable
import java.io.InputStream
import kotlin.math.atan2
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

@Serializable
enum class Sight { FACE, TEXT }

/** Something visible that may say who or where you are. The edges go from 0 to 1 across the picture. */
@Serializable
data class Spot(
    val kind: Sight, val left: Float, val top: Float, val right: Float, val bottom: Float, val sure: Float = 1f,
    /** How far a head leans, in degrees clockwise. */
    val tilt: Float = 0f,
) {
    val width get() = right - left
    val height get() = bottom - top
    fun holds(x: Float, y: Float) = x in left..right && y in top..bottom
    fun overlap(o: Spot): Float {
        val shared = max(0f, min(right, o.right) - max(left, o.left)) * max(0f, min(bottom, o.bottom) - max(top, o.top))
        return shared / (width * height + o.width * o.height - shared).coerceAtLeast(1e-9f)
    }
}

object Spots {
    /** Adds [more] to [old] without saying the same thing twice. What was already there keeps its place, so a cover on it stays valid. */
    fun merge(old: List<Spot>, more: List<Spot>): List<Spot> {
        val kept = old.toMutableList()
        for (s in more.sortedByDescending { it.sure }) if (kept.none { it.kind == s.kind && (it.overlap(s) > 0.3f || inside(s, it) > 0.7f) }) {
            // Seen up close a sign can turn out to be larger. The larger one replaces its pieces.
            kept.removeAll { it.kind == Sight.TEXT && s.kind == Sight.TEXT && inside(it, s) > 0.7f }
            kept += s
        }
        return kept
    }

    /** How much of [a] is inside [b]. */
    private fun inside(a: Spot, b: Spot) =
        max(0f, min(a.right, b.right) - max(a.left, b.left)) * max(0f, min(a.bottom, b.bottom) - max(a.top, b.top)) / (a.width * a.height).coerceAtLeast(1e-9f)
}

/** A small upright picture as 0xAARRGGBB. The sides must be multiples of 32. */
class Small(val w: Int, val h: Int, val px: IntArray) {
    init { require(w % 32 == 0 && h % 32 == 0 && w > 0 && h > 0 && px.size >= w * h) }

    /** Blue, green, red: the order both models learned with. */
    internal fun layers(mean: FloatArray, scale: FloatArray) = Layers(3, h, w).also { l ->
        for (c in 0 until 3) for (i in 0 until w * h) l.v[c * w * h + i] = ((px[i] shr 8 * c and 0xFF) - mean[c]) * scale[c]
    }

    companion object {
        /** The size to look at a [w] by [h] picture in, with the long side near [long]. A smaller one is enlarged [grow] times at most. */
        fun size(w: Int, h: Int, long: Int, grow: Double = 1.0): Pair<Int, Int> {
            val s = min(grow, long / max(w, h).toDouble())
            fun side(v: Int) = max(32, ((v * s + 16) / 32).toInt() * 32)
            return side(w) to side(h)
        }
    }
}

/**
 * How a photo is searched for faces: whole, and then each quarter up close and enlarged, where people far away show up.
 * `./gradlew -p core-tests faces` measures how many are missed. A wrong mark costs a glance and a missed face can't be taken back,
 * so the bar is low.
 */
object Search {
    const val SIDE = 960
    const val GROW = 2.0
    const val WHOLE = 0.5f
    const val QUARTER = 0.6f

    /** A part of a picture, in its pixels. */
    data class Part(val x: Int, val y: Int, val w: Int, val h: Int) {
        /** Says where in the whole [pw] by [ph] picture something found in this part is. */
        fun place(s: Spot, pw: Int, ph: Int) = s.copy(left = (x + s.left * w) / pw, right = (x + s.right * w) / pw, top = (y + s.top * h) / ph, bottom = (y + s.bottom * h) / ph)
    }

    /** Overlapping, so nothing is cut in two by the edge between them. */
    fun quarters(w: Int, h: Int): List<Part> {
        val pw = max(1, w * 9 / 16); val ph = max(1, h * 9 / 16)
        return listOf(0 to 0, w - pw to 0, 0 to h - ph, w - pw to h - ph).map { (x, y) -> Part(x, y, pw, ph) }
    }

    /** [small] gives a part of the [w] by [h] picture, enlarged that many times at most. [onFound] gets what is known so far. */
    fun faces(finder: FaceFinder, w: Int, h: Int, check: () -> Unit = {}, onFound: (List<Spot>) -> Unit = {}, small: (Part, Double) -> Small): List<Spot> {
        var found = finder.find(small(Part(0, 0, w, h), 1.0), WHOLE, check); onFound(found)
        for (part in quarters(w, h)) { found = Spots.merge(found, finder.find(small(part, GROW), QUARTER, check).map { part.place(it, w, h) }); onFound(found) }
        return found
    }
}

/** Finds faces with YuNet. */
class FaceFinder(model: InputStream) {
    private val net = Net(model)

    fun find(p: Small, least: Float = Search.WHOLE, check: () -> Unit = {}): List<Spot> {
        val out = net.run(p.layers(FloatArray(3), floatArrayOf(1f, 1f, 1f)), check)
        val found = mutableListOf<Spot>()
        for (scale in 0 until 3) {
            val step = 8 shl scale; val cls = out[scale]; val obj = out[3 + scale]; val box = out[6 + scale]; val marks = out[9 + scale]; val n = cls.h * cls.w
            for (i in 0 until n) {
                val sure = sqrt(cls.v[i].coerceIn(0f, 1f) * obj.v[i].coerceIn(0f, 1f))
                if (sure < least) continue
                val x = (i % cls.w + box.v[i]) * step; val y = (i / cls.w + box.v[n + i]) * step
                val w = exp(box.v[2 * n + i]) * step; val h = exp(box.v[3 * n + i]) * step
                // The first two marks are the eyes, the one on the left of the picture first.
                val tilt = Math.toDegrees(atan2((marks.v[3 * n + i] - marks.v[n + i]).toDouble(), (marks.v[2 * n + i] - marks.v[i]).toDouble())).toFloat()
                found += Spot(Sight.FACE, (x - w / 2) / p.w, (y - h / 2) / p.h, (x + w / 2) / p.w, (y + h / 2) / p.h, sure, tilt)
            }
        }
        // The same face is found several times. Keep the surest.
        val kept = mutableListOf<Spot>()
        for (s in found.sortedByDescending { it.sure }) if (kept.none { it.overlap(s) > 0.3f }) kept += s
        return kept
    }
}

/** Finds writing with the first half of PP-OCR: where it is, not what it says. */
class TextFinder(model: InputStream) {
    private val net = Net(model)

    fun find(p: Small, check: () -> Unit = {}): List<Spot> {
        val map = net.run(p.layers(floatArrayOf(123.675f, 116.28f, 103.53f), floatArrayOf(1 / 58.395f, 1 / 57.12f, 1 / 57.375f)), check).single()
        val w = map.w; val h = map.h; val v = map.v
        val seen = BooleanArray(w * h); val queue = IntArray(w * h); val lines = mutableListOf<Spot>()
        for (start in v.indices) {
            if (seen[start] || v[start] < 0.3f) continue
            var head = 0; var tail = 0; queue[tail++] = start; seen[start] = true
            var x0 = w; var x1 = 0; var y0 = h; var y1 = 0; var sum = 0f
            while (head < tail) {
                val i = queue[head++]; val x = i % w; val y = i / w
                x0 = min(x0, x); x1 = max(x1, x); y0 = min(y0, y); y1 = max(y1, y); sum += v[i]
                for (d in 0 until 4) {
                    val nx = x + DX[d]; val ny = y + DY[d]
                    if (nx in 0 until w && ny in 0 until h) { val j = ny * w + nx; if (!seen[j] && v[j] >= 0.3f) { seen[j] = true; queue[tail++] = j } }
                }
            }
            if (tail < 12 || sum / tail < 0.55f) continue
            // The model marks a strip along the middle of the letters. The letters reach further out.
            val bw = x1 - x0 + 1f; val bh = y1 - y0 + 1f; val out = tail / (2 * (bw + bh)) * 1.9f
            lines += Spot(Sight.TEXT, ((x0 - out) / w).coerceIn(0f, 1f), ((y0 - out) / h).coerceIn(0f, 1f), ((x1 + 1 + out) / w).coerceIn(0f, 1f), ((y1 + 1 + out) / h).coerceIn(0f, 1f), sum / tail)
        }
        return join(lines, w.toFloat() / h)
    }

    companion object {
        private val DX = intArrayOf(1, -1, 0, 0); private val DY = intArrayOf(0, 0, 1, -1)

        /** Lines close together are one sign, one page or one plate. [ratio] is width by height. */
        internal fun join(lines: List<Spot>, ratio: Float): List<Spot> {
            val all = lines.toMutableList()
            var i = 0
            while (i < all.size) {
                val a = all[i]
                val j = all.indices.firstOrNull { it != i && near(a, all[it], ratio) }
                if (j == null) { i++; continue }
                val b = all[j]
                all[i] = Spot(Sight.TEXT, min(a.left, b.left), min(a.top, b.top), max(a.right, b.right), max(a.bottom, b.bottom), max(a.sure, b.sure))
                all.removeAt(j); i = 0
            }
            return all
        }

        private fun near(a: Spot, b: Spot, ratio: Float): Boolean {
            // Compare lines by their smaller one, so a big sign doesn't swallow everything around it.
            val line = min(min(a.height, a.width * ratio), min(b.height, b.width * ratio))
            val dx = max(0f, max(a.left, b.left) - min(a.right, b.right)) * ratio; val dy = max(0f, max(a.top, b.top) - min(a.bottom, b.bottom))
            return dx < line * 0.6f && dy < line * 0.6f
        }
    }
}
