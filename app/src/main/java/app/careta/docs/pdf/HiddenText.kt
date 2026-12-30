package app.careta.docs.pdf

import android.graphics.PointF
import android.graphics.RectF
import android.graphics.Region
import app.careta.docs.pdf.PageWalk.Companion.has
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSNumber
import com.tom_roush.pdfbox.cos.COSString
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.util.Matrix
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

/** Turns points on the page into pixels of its picture, however the page is turned. */
class PageMap(private val box: PDRectangle, private val turn: Int, pixels: PagePixels) {
    private val side = turn % 180 != 0
    private val squeezes = PagePictures.squeezes()
    private fun exact(scale: Float, length: Float) = if (squeezes && length >= 1) scale * length.toInt() / length else scale
    private val sx = exact(pixels.scale, if (side) box.height else box.width)
    private val sy = exact(pixels.scale, if (side) box.width else box.height)
    val size = PointF(box.width, box.height)

    fun at(p: PointF): PointF {
        val u = p.x - box.lowerLeftX; val v = box.upperRightY - p.y
        val (x, y) = when (turn) { 90 -> box.height - v to u; 180 -> box.width - u to box.height - v; 270 -> v to box.width - u; else -> u to v }
        return PointF(x * sx, y * sy)
    }
    fun rect(points: List<PointF>): RectF = points.map(::at).let { q -> RectF(q.minOf { it.x }, q.minOf { it.y }, q.maxOf { it.x }, q.maxOf { it.y }) }
    fun on(p: PointF) = p.x > box.lowerLeftX && p.x < box.upperRightX && p.y > box.lowerLeftY && p.y < box.upperRightY
}

class HiddenPhrase(val page: Int, val text: String, val how: Hidden)

/** Finds what a page holds but doesn't show, and works out how to write the page without it. */
class HiddenText(private val walk: PageWalk, private val page: Int, private val map: PageMap, private val seen: PagePixels, private val bare: PagePixels) {
    val phrases = mutableListOf<HiddenPhrase>()
    /** Text under something see-through and dark: probably meant to be hidden, but anyone can read it. */
    val faint = mutableListOf<String>()
    val text = HashMap<Spot, List<Run>>()
    val streams = HashSet<String>()
    val drawings = HashSet<Spot>()
    /** Where the new page is allowed to look different: text moved to hide the width of what was there. */
    val changed = mutableListOf<RectF>()
    /** Whether part of a picture is under something that can't erase it: a see-through box, or any box when the picture can't be blanked in part. */
    var openPicture = false; private set
    /** The middle of each hidden letter, to find the links over them. */
    val middles get() = glyphs.filter { it.hidden != null && !it.isSpace }.map { it.at(.5f, .4f) }
    /** The boxes of hidden letters, in points on the page. */
    val boxes get() = glyphs.filter { it.hidden == Hidden.COVERED || it.hidden == Hidden.INVISIBLE }.map { g -> listOf(g.at(0f, 0f), g.at(1f, 0f), g.at(0f, .7f), g.at(1f, .7f)).let { q -> RectF(q.minOf { it.x }, q.minOf { it.y }, q.maxOf { it.x }, q.maxOf { it.y }) } }
    /** What the page says once the hidden letters are gone. */
    val kept get() = glyphs.filter { it.hidden == null && !it.isSpace }.joinToString("") { it.text }
    var hasScanText = false; private set

    private val glyphs = walk.glyphs
    private val solid = walk.covers.filter { it.solid }
    private val scans = walk.pictures.filter { p -> p.matrix.let { abs(it.scaleX * it.scaleY - it.shearX * it.shearY) } >= 0.6f * map.size.x * map.size.y }

    fun find() {
        for (g in glyphs) if (!g.isSpace) g.hidden = judge(g)
        val words = words()
        scanned(words)
        for (w in words) {
            // Half a covered word is still a clue, so the rest goes too.
            if (w.count { it.hidden == Hidden.COVERED } * 2 >= w.size && w.any { it.hidden == Hidden.COVERED }) for (g in w) if (g.hidden == null) { g.hidden = Hidden.COVERED; changed += box(g) }
        }
        spaces()
        collect()
        drawings()
        write()
    }

    private fun box(g: Glyph) = map.rect(listOf(g.at(-.1f, -.3f), g.at(1.1f, -.3f), g.at(-.1f, 1.05f), g.at(1.1f, 1.05f)))

    private fun samples(g: Glyph) = SPOTS.map { (a, b) -> g.at(a, b) }

    private fun judge(g: Glyph): Hidden? {
        val points = samples(g)
        if (points.none(map::on) || (g.clip != null && points.none { g.clip.has(it) })) return if (shown(g, 10, 1)) null else Hidden.OUTSIDE
        val over = solid.filter { it.order > g.order && it.area.quickContainsAny(points) }
        if (over.isNotEmpty() && points.count { p -> over.any { it.area.has(p) } } >= points.size - 1) {
            // The picture of the page has the last word, unless other letters were written on top.
            val b = box(g)
            if (glyphs.any { it !== g && it.order > g.order && !it.isSpace && RectF.intersects(box(it), b) } || !shown(g, 60, 6)) return Hidden.COVERED
        }
        if (g.faint) return Hidden.INVISIBLE
        // Does the page look any different where this letter is, compared with a page without text?
        if (shown(g, 10, 1)) return null
        // A font that isn't in the file can lack letters here and have them on another device, unless something else is drawn over them.
        val c = g.color
        if (c != null && !under(g, points) && !g.font.isEmbedded) { val p = map.at(g.at(.5f, .4f)); if (contrast(c, bare[p.x.toInt().coerceIn(0, bare.w - 1), p.y.toInt().coerceIn(0, bare.h - 1)]) > 60) return null }
        return Hidden.INVISIBLE
    }

    private fun under(g: Glyph, points: List<PointF>) = walk.shapes.any { s -> s.order > g.order && points.all { s.bounds.contains(it.x, it.y) } && points.all { s.area.has(it) } } ||
        walk.pictures.any { p -> p.order > g.order && points.all { q -> (p.clip == null || p.clip.has(q)) && p.matrix.inside(q).let { it.x in 0f..1f && it.y in 0f..1f } } }

    private fun contrast(a: Int, b: Int) = maxOf(abs((a shr 16 and 255) - (b shr 16 and 255)), abs((a shr 8 and 255) - (b shr 8 and 255)), abs((a and 255) - (b and 255)))

    /** Whether at least [need] pixels where this letter draws are different from a page without text. */
    private fun shown(g: Glyph, by: Int, need: Int): Boolean {
        val ink = ink(g)
        val b = map.rect(listOf(g.at(ink.left, ink.top), g.at(ink.right, ink.top), g.at(ink.left, ink.bottom), g.at(ink.right, ink.bottom)))
        var n = 0
        val x0 = b.left.toInt().coerceIn(0, seen.w - 1); val x1 = (ceil(b.right).toInt()).coerceIn(x0, seen.w - 1)
        val y0 = b.top.toInt().coerceIn(0, seen.h - 1); val y1 = (ceil(b.bottom).toInt()).coerceIn(y0, seen.h - 1)
        for (y in y0..y1) for (x in x0..x1) if (seen.differs(bare, x, y, by) && ++n >= need) return true
        return false
    }

    /** Where a letter really draws, along it and up it. Big signs in formulas hang far below their line. */
    private val inks = HashMap<Pair<com.tom_roush.pdfbox.pdmodel.font.PDFont, Int>, RectF?>()
    private fun ink(g: Glyph): RectF = inks.getOrPut(g.font to g.code) {
        val usual = RectF(0f, -.25f, 1f, .95f)
        if (g.vertical || g.width < .01f) return@getOrPut usual
        // Fonts made of big signs hang everything below the line, and their letters can't always be looked up by name.
        val low = (runCatching { g.font.fontDescriptor?.fontBoundingBox?.lowerLeftY }.getOrNull() ?: 0f) / 1000
        if (low < -1f) return@getOrPut RectF(0f, low.coerceAtLeast(-4f), 1f, .95f)
        val f = g.font as? com.tom_roush.pdfbox.pdmodel.font.PDVectorFont ?: return@getOrPut usual
        runCatching {
            val b = RectF().also { f.getPath(g.code).computeBounds(it, true) }
            val d = (g.font as? com.tom_roush.pdfbox.pdmodel.font.PDType0Font)?.descendantFont
            val k = when { d is com.tom_roush.pdfbox.pdmodel.font.PDCIDFontType2 -> 1f / d.trueTypeFont.unitsPerEm; g.font is com.tom_roush.pdfbox.pdmodel.font.PDTrueTypeFont -> 1f / (g.font as com.tom_roush.pdfbox.pdmodel.font.PDTrueTypeFont).trueTypeFont.unitsPerEm; else -> g.font.fontMatrix.scaleY }
            // Only for signs that leave the usual place. For the rest it is safer to look at the whole letter.
            if (b.isEmpty) return@runCatching usual
            val wide = k * g.height / g.width
            if (b.top * k > -.4f && b.bottom * k < 1.1f && b.left * wide > -.5f && b.right * wide < 1.5f) usual else RectF(minOf(0f, b.left * wide), (b.top * k).coerceAtLeast(-4f), maxOf(1f, b.right * wide), (b.bottom * k).coerceAtMost(4f))
        }.getOrDefault(usual)
    } ?: RectF(0f, -.25f, 1f, .95f)

    private fun Region.quickContainsAny(points: List<PointF>) = bounds.let { r -> points.any { it.x * PageWalk.SCALE >= r.left && it.x * PageWalk.SCALE <= r.right && it.y * PageWalk.SCALE >= r.top && it.y * PageWalk.SCALE <= r.bottom } }

    private fun follows(a: Glyph, b: Glyph): Boolean {
        val gap = kotlin.math.hypot(b.x - (a.x + a.dx), b.y - (a.y + a.dy))
        return gap < 0.25f * a.height && a.spot.path == b.spot.path
    }

    private fun words(): List<List<Glyph>> {
        val all = mutableListOf<MutableList<Glyph>>()
        var last: Glyph? = null
        for (g in glyphs) {
            if (g.isSpace) { last = null; continue }
            if (last == null || !follows(last, g)) all += mutableListOf<Glyph>()
            all.last() += g; last = g
        }
        return all
    }

    /** Scanned pages have an unseen text layer so they can be searched. It stays where the scan shows the word, and goes where the scan is blacked out. */
    private fun scanned(words: List<List<Glyph>>) {
        if (scans.isEmpty()) return
        val cover = solid.filter { !it.picture }
        for (w in words) {
            if (w.any { it.hidden != Hidden.INVISIBLE && it.hidden != Hidden.COVERED }) continue
            if (w.any { g -> samples(g).any { p -> cover.any { it.order > g.order && it.area.has(p) } } && samples(g).count { p -> cover.any { it.order > g.order && it.area.has(p) } } >= 5 }) continue
            if (scans.none { s -> w.first().let { g -> val u = s.matrix.inside(g.at(.5f, .4f)); u.x in 0f..1f && u.y in 0f..1f } }) continue
            val b = map.rect(w.flatMap { g -> listOf(g.at(0f, 0f), g.at(1f, 0f), g.at(0f, .75f), g.at(1f, .75f)) })
            if (shows(b)) { w.forEach { it.hidden = null }; hasScanText = true }
            else w.forEach { it.hidden = Hidden.COVERED }
        }
    }

    /** Whether this part of the page has something like a word in it, rather than one flat colour. */
    private fun shows(b: RectF): Boolean {
        val counts = IntArray(32); var n = 0
        for (y in b.top.toInt().coerceAtLeast(0)..b.bottom.toInt().coerceAtMost(seen.h - 1)) for (x in b.left.toInt().coerceAtLeast(0)..b.right.toInt().coerceAtMost(seen.w - 1)) {
            val c = seen[x, y]; counts[((c shr 16 and 255) * 3 + (c shr 8 and 255) * 6 + (c and 255)) / 10 shr 3]++; n++
        }
        if (n == 0) return false
        val top = counts.indices.maxBy { counts[it] }
        val share = (counts[top] + counts.getOrElse(top - 1) { 0 } + counts.getOrElse(top + 1) { 0 }) / n.toFloat()
        return share < if (top < 12) 0.82f else 0.985f
    }

    private fun spaces() {
        for ((i, g) in glyphs.withIndex()) if (g.isSpace && g.hidden == null) {
            val before = glyphs.subList(0, i).asReversed().firstOrNull { !it.isSpace }?.hidden
            val after = glyphs.subList(i + 1, glyphs.size).firstOrNull { !it.isSpace }?.hidden
            if (before != null && (after != null || i == glyphs.lastIndex)) g.hidden = before
        }
    }

    private fun collect() {
        fun join(some: List<Glyph>): List<String> {
            val out = mutableListOf<String>(); var s = StringBuilder(); var last: Glyph? = null
            for (g in some) {
                val l = last
                val sameLine = l != null && abs((g.x - l.x) * -l.dy + (g.y - l.y) * l.dx) <= 0.4f * l.height * maxOf(l.width, .01f)
                if (l != null && (!sameLine || g.order - l.order > 40)) { out += s.toString(); s = StringBuilder() }
                else if (l != null && !follows(l, g) && !g.isSpace && !l.isSpace) s.append(' ')
                s.append(g.text); last = g
            }
            out += s.toString()
            return out.map { it.replace(PageWalk.UNKNOWN, "•").trim().replace(Regex("\\s+"), " ") }.filter { it.isNotEmpty() }
        }
        for (h in Hidden.entries) join(glyphs.filter { it.hidden == h }).forEach { phrases += HiddenPhrase(page, it, h) }
        val dark = walk.covers.filter { !it.solid }
        if (dark.isNotEmpty()) join(glyphs.filter { g -> g.hidden == null && !g.isSpace && dark.any { c -> c.order > g.order && samples(g).count { c.area.has(it) } >= 6 } }).forEach { faint += it }
    }

    /** Drawings wholly under something solid, or off the page. */
    private fun drawings() {
        for (s in walk.shapes) {
            val b = s.bounds
            val points = listOf(PointF(b.left, b.top), PointF(b.right, b.top), PointF(b.left, b.bottom), PointF(b.right, b.bottom), PointF(b.centerX(), b.centerY()))
            val box = map.rect(points)
            if (box.right < 0 || box.bottom < 0 || box.left > seen.w || box.top > seen.h || solid.any { c -> c.order > s.order && points.all { c.area.has(it) } && c.area.holds(b) }) drawings += s.spot
            else if (s.photo && solid.any { c -> c.order > s.order && c.area.touches(b) }) openPicture = true
        }
        // A design can put a see-through band with words on a photo. One that hides nearly everything is there to hide.
        val veils = walk.covers.filter { !it.solid && it.alpha >= .8 }
        for (p in walk.pictures) if (veils.any { c -> c.order > p.order && c.area.touches(p.bounds()) && !c.area.holds(p.bounds()) }) openPicture = true
    }

    private fun Picture.bounds() = listOf(0f to 0f, 1f to 0f, 0f to 1f, 1f to 1f).map { matrix.transformPoint(it.first, it.second) }.let { c -> RectF(c.minOf { it.x }, c.minOf { it.y }, c.maxOf { it.x }, c.maxOf { it.y }) }
    private fun Region.touches(b: RectF) = !Region(this).apply { op(pixels(b), Region.Op.INTERSECT) }.isEmpty
    private fun pixels(b: RectF) = android.graphics.Rect((b.left * PageWalk.SCALE).toInt(), (b.top * PageWalk.SCALE).toInt(), (b.right * PageWalk.SCALE).toInt() + 1, (b.bottom * PageWalk.SCALE).toInt() + 1)

    private fun Region.holds(b: RectF) = !Region(pixels(b)).op(this, Region.Op.DIFFERENCE)

    // Writing the page without the hidden letters

    private fun write() {
        if (glyphs.none { it.hidden != null }) return
        val moved = shifts()
        for (g in glyphs) if (g.hidden != null || g in moved) streams += g.spot.path
        for (s in walk.shows) if (s.spot.path in streams) text[s.spot] = runs(s, moved)
    }

    /**
     * The exact place of the next word gives away how wide the hidden one was, and with that often what it said.
     * So whatever follows on the same line moves on to a rounded place.
     */
    private fun shifts(): Map<Glyph, Float> {
        val out = HashMap<Glyph, Float>()
        val lines = glyphs.filter { (it.width > 0 || it.isSpace) && !it.vertical }.groupBy { g ->
            val l = maxOf(g.width, 1e-4f); val ux = g.dx / l; val uy = g.dy / l
            listOf((ux * 50).roundToInt(), (uy * 50).roundToInt(), (g.x * -uy + g.y * ux).roundToInt())
        }
        for (line in lines.values) {
            if (line.none { it.hidden != null }) continue
            val f = line.first { it.width > 0 }; val ux = f.dx / f.width; val uy = f.dy / f.width
            fun start(g: Glyph) = g.x * ux + g.y * uy
            var shift = 0f; var end = Float.NaN; var from = Float.NaN; var gone = Float.NaN
            for (g in line.sortedBy(::start)) {
                val s = start(g); val em = g.height
                if (g.hidden != null) {
                    if (from.isNaN()) from = if (end.isNaN() || s - end > 2 * em) s else end + shift
                    gone = maxOf(if (gone.isNaN()) s + g.width else gone, s + g.width)
                    continue
                }
                if (!from.isNaN()) {
                    // Text on top of the hidden words, such as a label, has nothing to do with their width.
                    if (s < gone - 0.3f * em) continue
                    shift = if (s - gone > 2 * em) 0f else from + ceil((s + shift - from) / (em / 2)) * em / 2 - s
                    from = Float.NaN; gone = Float.NaN
                } else if (!end.isNaN() && s - end > 2 * em) shift = 0f
                if (abs(shift) > 0.01f) { out[g] = shift; if (!g.isSpace) { changed += box(g); changed += RectF(box(g)).apply { val o = map.at(PointF(0f, 0f)); val p = map.at(PointF(ux * shift, uy * shift)); offset(p.x - o.x, p.y - o.y) } } }
                end = s + g.width
            }
        }
        return out
    }

    private fun runs(s: Show, moved: Map<Glyph, Float>): List<Run> {
        val out = mutableListOf<Run>()
        var parts: MutableList<COSBase>? = null
        var at = Matrix(); var shift = 0f; var i = 0
        fun close() { parts?.takeIf { p -> p.any { it is COSString } }?.let { p -> out += Run(at, p.dropLastWhile { it is COSNumber }) }; parts = null }
        for (piece in s.pieces) when (piece) {
            is COSNumber -> parts?.add(piece)
            is COSString -> {
                val b = piece.bytes; var from = 0; var o = 0
                fun flush() { if (o > from) { val now = parts; now?.add(COSString(b.copyOfRange(from, o))) }; from = o }
                while (o < b.size && i < s.glyphs.size) {
                    val g = s.glyphs[i]; val n = s.lengths[i]
                    val move = moved[g] ?: 0f
                    if (g.hidden != null || (parts != null && abs(move - shift) > 0.001f)) { flush(); close() }
                    if (g.hidden != null) { o += n; from = o; i++; continue }
                    if (parts == null) { from = o; parts = mutableListOf(); shift = move; at = if (move == 0f) g.start else place(g, move) }
                    o += n; i++
                }
                flush()
            }
        }
        close()
        return out
    }

    private fun place(g: Glyph, shift: Float): Matrix {
        val vx = g.dx / g.width.coerceAtLeast(1e-4f) * shift; val vy = g.dy / g.width.coerceAtLeast(1e-4f) * shift
        val c = g.page; val det = c.scaleX * c.scaleY - c.shearX * c.shearY
        val x = (vx * c.scaleY - vy * c.shearX) / det; val y = (vy * c.scaleX - vx * c.shearY) / det
        return Matrix(g.start.scaleX, g.start.shearY, g.start.shearX, g.start.scaleY, g.start.translateX + x, g.start.translateY + y)
    }

    private companion object {
        val SPOTS = listOf(.15f, .5f, .85f).flatMap { a -> listOf(.05f, .3f, .55f).map { a to it } }
    }
}

/** Where a point of the page is inside a picture placed with this matrix, 0 to 1 each way. */
fun Matrix.inside(p: PointF): PointF {
    val det = scaleX * scaleY - shearX * shearY
    val x = p.x - translateX; val y = p.y - translateY
    return PointF((x * scaleY - y * shearX) / det, (y * scaleX - x * shearY) / det)
}
