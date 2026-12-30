package app.careta.docs.pdf

import android.graphics.Matrix as AndroidMatrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import android.graphics.Region
import com.tom_roush.pdfbox.contentstream.PDFGraphicsStreamEngine
import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.contentstream.operator.color.SetNonStrokingColorN
import com.tom_roush.pdfbox.contentstream.operator.color.SetStrokingColorN
import com.tom_roush.pdfbox.cos.*
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdfparser.PDFStreamParser
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.font.PDType3Font
import com.tom_roush.pdfbox.pdmodel.font.PDVectorFont
import com.tom_roush.pdfbox.pdmodel.graphics.blend.BlendMode
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDColor
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDColorSpace
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDTransparencyGroup
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImage
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.pdmodel.graphics.pattern.PDTilingPattern
import com.tom_roush.pdfbox.pdmodel.graphics.state.RenderingMode
import com.tom_roush.pdfbox.util.Matrix
import com.tom_roush.pdfbox.util.Vector
import java.io.ByteArrayInputStream

/** One letter on a page. [x], [y] is where it starts, [dx], [dy] the way it runs (its width), [ux], [uy] its height, all in points on the page. */
class Glyph(
    val spot: Spot, val index: Int, val order: Int, val font: PDFont, val code: Int, val text: String, val start: Matrix,
    val x: Float, val y: Float, val dx: Float, val dy: Float, val ux: Float, val uy: Float,
    val faint: Boolean, val clip: Region?, val page: Matrix, val vertical: Boolean,
    /** Its colour, when it is a plain one. */
    val color: Int?,
) {
    var hidden: Hidden? = null
    /** A point inside the letter: [a] along it, [b] up it, both 0 to 1. */
    fun at(a: Float, b: Float) = PointF(x + dx * a + ux * b, y + dy * a + uy * b)
    val isSpace = text.isBlank()
    val width get() = kotlin.math.hypot(dx, dy)
    val height get() = kotlin.math.hypot(ux, uy)
}

enum class Hidden { COVERED, INVISIBLE, OUTSIDE }

/** One instruction that shows text, with what is needed to write part of it again. */
class Show(val spot: Spot, val pieces: List<COSBase>, val glyphs: List<Glyph>, val lengths: List<Int>)

/** Something painted over a part of the page. When it isn't [solid] it is dark but lets what is under it through, more or less as [alpha] says. */
class Cover(val spot: Spot, val order: Int, val area: Region, val picture: Boolean, val solid: Boolean, val alpha: Double = 1.0)
/** Something drawn. [photo]: it is a small picture written inside the page, or it is painted with one, so it can't be blanked in part. */
class Shape(val spot: Spot, val order: Int, val bounds: RectF, val photo: Boolean, paint: () -> Region) { val area by lazy(LazyThreadSafetyMode.NONE, paint) }
class Picture(val spot: Spot, val order: Int, val stream: COSStream?, val matrix: Matrix, val clip: Region?)

/** Goes through a page the way a viewer draws it, and notes where each thing lands and in what order. */
class PageWalk(page: PDPage, private val index: Int) : PDFGraphicsStreamEngine(page) {
    val shows = mutableListOf<Show>()
    val covers = mutableListOf<Cover>()
    val shapes = mutableListOf<Shape>()
    val pictures = mutableListOf<Picture>()
    val glyphs get() = shows.flatMap { it.glyphs }

    private class Level(val path: String) { var op = -1; var busy = false }
    private val levels = ArrayDeque<Level>()
    private val clips = ArrayDeque<Region?>().apply { add(null) }
    private var order = 0
    private var quiet = 0
    private var path = Path()
    private var at = PointF()
    private var clipNext = false
    private val everything = page.cropBox.let { Region(((it.lowerLeftX - 50) * SCALE).toInt(), ((it.lowerLeftY - 50) * SCALE).toInt(), ((it.upperRightX + 50) * SCALE).toInt(), ((it.upperRightY + 50) * SCALE).toInt()) }

    // The library doesn't know patterns and takes whatever they paint for black. Keeping their name is enough to tell them apart.
    init {
        addOperator(object : SetNonStrokingColorN() { override fun process(operator: Operator, arguments: List<COSBase>) { val s = graphicsState; pattern(arguments, s.nonStrokingColorSpace)?.let { s.nonStrokingColor = it } ?: super.process(operator, arguments) } })
        addOperator(object : SetStrokingColorN() { override fun process(operator: Operator, arguments: List<COSBase>) { val s = graphicsState; pattern(arguments, s.strokingColorSpace)?.let { s.strokingColor = it } ?: super.process(operator, arguments) } })
    }
    private fun pattern(a: List<COSBase>, space: PDColorSpace?) = if (a.lastOrNull() is COSName) PDColor(COSArray().apply { a.forEach(::add) }, space) else null

    fun run(): PageWalk { levels += Level("$index"); processPage(page); return this }

    private val spot get() = levels.last().let { Spot(it.path, it.op) }

    // Every instruction is counted, so its place can be found again when writing. Some are carried out by calling others, which aren't in the file.
    override fun processOperator(operator: Operator, operands: List<COSBase>) {
        val level = levels.last()
        if (quiet > 0 || level.busy) return super.processOperator(operator, operands)
        level.op++; order++; level.busy = true
        try {
            if (operator.name != "TJ" && operator.name != "Tj") return super.processOperator(operator, operands)
            show.clear(); lengths.clear()
            val pieces = when (val o = operands.lastOrNull()) { is COSArray -> (0 until o.size()).map { o.getObject(it) }; is COSString -> listOf(o); else -> emptyList() }
            super.processOperator(operator, operands)
            shows += Show(spot, pieces, show.toList(), lengths.toList())
            show.clear()
        } finally { level.busy = false }
    }

    override fun operatorException(operator: Operator, operands: List<COSBase>, e: java.io.IOException) {
        if (operator.name in listOf("TJ", "Tj", "Tf", "Do", "cm", "Tm")) throw e
    }

    override fun saveGraphicsState() { super.saveGraphicsState(); clips += clips.last() }
    override fun restoreGraphicsState() { super.restoreGraphicsState(); if (clips.size > 1) clips.removeLast() }

    private inline fun inside(act: () -> Unit) {
        val deep = levels.size
        if (deep > 24) return
        levels += Level("${levels.last().path}/${levels.last().op}")
        val clip = clips.last()
        try { act() } finally { while (levels.size > deep) levels.removeLast(); clips[clips.lastIndex] = clip }
    }
    override fun showForm(form: PDFormXObject) = if (quiet > 0) super.showForm(form) else inside { super.showForm(form) }
    override fun showTransparencyGroup(group: PDTransparencyGroup) {
        if (quiet > 0) return super.showTransparencyGroup(group)
        // A group is drawn as one, with the settings around it. Things in a see-through group cover nothing.
        val s = graphicsState; val was = veil; val marked = marker
        if (s.softMask != null || !(plain(s.blendMode) || darkens(s.blendMode)) || s.nonStrokeAlphaConstant < .3) veil = 0.0 else veil *= s.nonStrokeAlphaConstant
        marker = marker || darkens(s.blendMode)
        try { inside { super.showTransparencyGroup(group) } } finally { veil = was; marker = marked }
    }
    /** How much of what is under them the groups around hide, and whether one of them mixes its colours like a marker. */
    private var veil = 1.0
    private var marker = false
    private fun plain(b: BlendMode?) = b == null || b == BlendMode.NORMAL || b == BlendMode.COMPATIBLE
    private fun darkens(b: BlendMode?) = b == BlendMode.MULTIPLY || b == BlendMode.DARKEN

    // Text

    private val show = mutableListOf<Glyph>()
    private val lengths = mutableListOf<Int>()

    override fun showText(string: ByteArray) {
        if (quiet == 0) graphicsState.textState.font?.let { f ->
            val i = ByteArrayInputStream(string)
            while (i.available() > 0) { val had = i.available(); f.readCode(i); lengths += had - i.available() }
        }
        super.showText(string)
    }

    @Deprecated("Deprecated in PdfBox, but it is the one that brings the text")
    override fun showGlyph(trm: Matrix, font: PDFont, code: Int, unicode: String?, displacement: Vector) {
        if (quiet > 0) return
        val s = graphicsState; val t = s.textState
        val scale = t.horizontalScaling / 100f
        // Along the letter and up it, in text space, then onto the page.
        val ctm = s.currentTransformationMatrix
        val m = textMatrix.multiply(ctm)
        fun way(a: Float, b: Float): PointF { val o = m.transformPoint(0f, 0f); val p = m.transformPoint(a, b); return PointF(p.x - o.x, p.y - o.y) }
        val vertical = font.isVertical
        val along = if (vertical) way(t.fontSize * scale, 0f) else way(displacement.x * t.fontSize * scale, 0f)
        val up = way(0f, t.fontSize)
        val from = m.transformPoint(if (vertical) -t.fontSize * scale / 2 else 0f, t.rise + if (vertical) displacement.y * t.fontSize else 0f)
        val mode = t.renderingMode
        val seen = when { mode == RenderingMode.NEITHER || mode == RenderingMode.NEITHER_CLIP -> 0.0; mode.isFill -> s.nonStrokeAlphaConstant; else -> s.alphaConstant }
        show += Glyph(spot, show.size, order, font, code, if (unicode.isNullOrBlank() && draws(font, code)) UNKNOWN else unicode ?: "", textMatrix.clone(), from.x, from.y, along.x, along.y, up.x, up.y, seen < 0.02, clips.last(), ctm, vertical, if (!mode.isFill || s.nonStrokingColor?.isPattern == true) null else runCatching { s.nonStrokingColor.toRGB() }.getOrNull())
    }

    /** Some fonts don't say which letter each sign is. A sign that draws something is still a letter, not a space. */
    private val drawn = HashMap<Pair<PDFont, Int>, Boolean>()
    private fun draws(f: PDFont, code: Int) = drawn.getOrPut(f to code) {
        runCatching { when (f) {
            is PDType3Font -> f.getCharProc(code)?.let { p -> PDFStreamParser(p).also { it.parse() }.tokens.any { it is Operator && (it.name in PdfRebuild.PAINT || it.name in INKS) } } == true
            is PDVectorFont -> !f.getPath(code).isEmpty
            else -> false
        } }.getOrDefault(false)
    }

    override fun processType3Stream(proc: com.tom_roush.pdfbox.pdmodel.font.PDType3CharProc, trm: Matrix) = Unit

    // Drawing

    override fun appendRectangle(a: PointF, b: PointF, c: PointF, d: PointF) { path.moveTo(a.x, a.y); path.lineTo(b.x, b.y); path.lineTo(c.x, c.y); path.lineTo(d.x, d.y); path.close(); at = a }
    override fun moveTo(x: Float, y: Float) { path.moveTo(x, y); at = PointF(x, y) }
    override fun lineTo(x: Float, y: Float) { path.lineTo(x, y); at = PointF(x, y) }
    override fun curveTo(a: Float, b: Float, c: Float, d: Float, x: Float, y: Float) { path.cubicTo(a, b, c, d, x, y); at = PointF(x, y) }
    override fun getCurrentPoint() = at
    override fun closePath() = path.close()
    override fun clip(rule: Path.FillType) { path.fillType = rule; clipNext = true }
    override fun endPath() {
        if (clipNext) { clips[clips.lastIndex] = region(path, clips.last()); clipNext = false }
        path = Path()
    }

    override fun strokePath() { pen(); shape(graphicsState.lineWidth, false); endPath() }
    override fun fillPath(rule: Path.FillType) { path.fillType = rule; fill(); shape(0f, true); endPath() }
    override fun fillAndStrokePath(rule: Path.FillType) { path.fillType = rule; fill(); pen(); shape(graphicsState.lineWidth, true); endPath() }
    override fun shadingFill(name: COSName) {
        if (quiet > 0) return
        val area = clips.last() ?: everything
        shapes += Shape(spot, order, area.bounds.let { RectF(it.left / SCALE, it.top / SCALE, it.right / SCALE, it.bottom / SCALE) }, false) { area }
    }

    private fun shape(line: Float, filled: Boolean) {
        if (quiet > 0) return
        val b = RectF().also { path.computeBounds(it, true) }
        val m = graphicsState.currentTransformationMatrix
        val w = line * maxOf(m.scalingFactorX, m.scalingFactorY) / 2 + 0.3f
        b.inset(-w, -w)
        val p = path; val clip = clips.last(); val outline = if (filled) null else outline()
        shapes += Shape(spot, order, b, filled && graphicsState.nonStrokingColor.let { it != null && it.isPattern && photos(it) }) { region(outline?.invoke(p) ?: p, clip) }
    }

    /** Whether this paint is a tile with a photo in it. */
    private fun photos(c: PDColor) = runCatching { (resources.getPattern(c.patternName) as? PDTilingPattern)?.resources?.let { r -> r.xObjectNames.any(r::isImageXObject) } == true }.getOrDefault(false)

    private fun fill() { if (quiet == 0) cover(path, graphicsState.nonStrokingColor, graphicsState.nonStrokeAlphaConstant) }

    /** People cross things out with a pen as often as with a box. Thin lines hide nothing, and dashed ones leave gaps. */
    private fun pen() {
        if (quiet > 0) return
        val s = graphicsState; val m = s.currentTransformationMatrix
        if (s.lineWidth * minOf(m.scalingFactorX, m.scalingFactorY) < 3 || s.lineDashPattern?.dashArray?.isNotEmpty() == true) return
        cover(outline()(path), s.strokingColor, s.alphaConstant)
    }

    /** The area the pen paints when it follows a path. */
    private fun outline(): (Path) -> Path {
        val s = graphicsState; val width = s.lineWidth * s.currentTransformationMatrix.let { minOf(it.scalingFactorX, it.scalingFactorY) }; val cap = s.lineCap; val join = s.lineJoin
        return { p -> Path().also { Paint().apply { style = Paint.Style.STROKE; strokeWidth = width; strokeCap = cap; strokeJoin = join }.getFillPath(p, it) } }
    }

    private fun cover(p: Path, c: PDColor?, alpha: Double) {
        val s = graphicsState; val marker = marker || darkens(s.blendMode); val hides = alpha * veil
        if (c == null || c.isPattern || s.softMask != null || !(plain(s.blendMode) || marker) || hides < 0.3) return
        val light = runCatching { c.toRGB().let { (it shr 16 and 255) * 3 + (it shr 8 and 255) * 6 + (it and 255) } }.getOrDefault(2550)
        // A marker only darkens: a black one hides what is under it, a yellow one is there to be read through.
        val solid = hides > 0.98 && (!marker || light < 200)
        if (!solid && light >= 900) return
        val area = region(p, clips.last())
        val b = area.bounds
        if (b.width() >= 3 * SCALE && b.height() >= 3 * SCALE) covers += Cover(spot, order, area, false, solid, hides)
    }

    override fun drawImage(image: PDImage) {
        if (quiet > 0) return
        val m = graphicsState.currentTransformationMatrix
        val d = (image as? PDImageXObject)?.cosObject
        val p = Path().apply { for ((i, c) in listOf(0f to 0f, 1f to 0f, 1f to 1f, 0f to 1f).withIndex()) { val q = m.transformPoint(c.first, c.second); if (i == 0) moveTo(q.x, q.y) else lineTo(q.x, q.y) }; close() }
        val clip = clips.last()
        pictures += Picture(spot, order, d, m.clone(), clip)
        if (d == null) shapes += Shape(spot, order, RectF().also { p.computeBounds(it, true) }, true) { region(p, clip) }
        val s = graphicsState
        val opaque = veil > 0.98 && !marker && !image.isStencil && s.nonStrokeAlphaConstant > 0.98 && s.softMask == null && plain(s.blendMode) && d?.getItem(COSName.SMASK) == null && d?.getItem(COSName.MASK) == null
        if (!opaque) return
        covers += Cover(spot, order, region(p, clip), true, true)
    }

    private fun region(p: Path, within: Region?): Region {
        val big = Path().also { p.transform(AndroidMatrix().apply { setScale(SCALE, SCALE) }, it) }
        big.fillType = p.fillType
        return Region().apply { setPath(big, within ?: everything) }
    }

    companion object {
        const val SCALE = 4f
        /** Stands for a letter the file doesn't name. */
        const val UNKNOWN = "\uFFFD"
        private val INKS = setOf("Do", "BI", "sh", "Tj", "TJ", "'", "\"")
        fun Region.has(p: PointF) = contains((p.x * SCALE).toInt().let { if (p.x < 0) it - 1 else it }, (p.y * SCALE).toInt().let { if (p.y < 0) it - 1 else it })
    }
}
