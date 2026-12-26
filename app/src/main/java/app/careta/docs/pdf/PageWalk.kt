package app.careta.docs.pdf

import android.graphics.Matrix as AndroidMatrix
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import android.graphics.Region
import com.tom_roush.pdfbox.contentstream.PDFGraphicsStreamEngine
import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.cos.*
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.graphics.blend.BlendMode
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDTransparencyGroup
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImage
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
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
    val isSpace get() = text.isBlank()
    val width get() = kotlin.math.hypot(dx, dy)
    val height get() = kotlin.math.hypot(ux, uy)
}

enum class Hidden { COVERED, INVISIBLE, OUTSIDE }

/** One instruction that shows text, with what is needed to write part of it again. */
class Show(val spot: Spot, val pieces: List<COSBase>, val glyphs: List<Glyph>, val lengths: List<Int>)

class Cover(val spot: Spot, val order: Int, val area: Region, val picture: Boolean, val solid: Boolean)
class Shape(val spot: Spot, val order: Int, val bounds: RectF, val clip: Region?)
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
        val s = graphicsState; val was = veil
        if (s.softMask != null || !plain(s.blendMode) || s.nonStrokeAlphaConstant < .3) veil = 2 else if (s.nonStrokeAlphaConstant <= .98) veil = maxOf(veil, 1)
        try { inside { super.showTransparencyGroup(group) } } finally { veil = was }
    }
    private var veil = 0
    private fun plain(b: BlendMode?) = b == null || b == BlendMode.NORMAL || b == BlendMode.COMPATIBLE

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
        show += Glyph(spot, show.size, order, font, code, unicode ?: "", textMatrix.clone(), from.x, from.y, along.x, along.y, up.x, up.y, seen < 0.02, clips.last(), ctm, vertical, if (!mode.isFill || s.nonStrokingColorSpace?.name == "Pattern") null else runCatching { s.nonStrokingColor.toRGB() }.getOrNull())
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

    override fun strokePath() { shape(graphicsState.lineWidth); endPath() }
    override fun fillPath(rule: Path.FillType) { path.fillType = rule; cover(); shape(0f); endPath() }
    override fun fillAndStrokePath(rule: Path.FillType) { path.fillType = rule; cover(); shape(graphicsState.lineWidth); endPath() }
    override fun shadingFill(name: COSName) = Unit

    private fun shape(line: Float) {
        if (quiet > 0) return
        val b = RectF().also { path.computeBounds(it, true) }
        val m = graphicsState.currentTransformationMatrix
        val w = line * maxOf(m.scalingFactorX, m.scalingFactorY) / 2 + 0.3f
        b.inset(-w, -w)
        shapes += Shape(spot, order, b, clips.last())
    }

    private fun cover() {
        if (quiet > 0) return
        val s = graphicsState
        if (s.nonStrokingColorSpace?.name == "Pattern" || s.softMask != null || !plain(s.blendMode) || veil == 2) return
        val area = region(path, clips.last())
        val b = area.bounds
        if (b.width() < 3 * SCALE || b.height() < 3 * SCALE) return
        if (s.nonStrokeAlphaConstant > 0.98 && veil == 0) covers += Cover(spot, order, area, false, true)
        else if (s.nonStrokeAlphaConstant >= 0.3 && runCatching { val c = s.nonStrokingColor.toRGB(); (c shr 16 and 255) * 3 + (c shr 8 and 255) * 6 + (c and 255) < 900 }.getOrDefault(false)) covers += Cover(spot, order, area, false, false)
    }

    override fun drawImage(image: PDImage) {
        if (quiet > 0) return
        val m = graphicsState.currentTransformationMatrix
        pictures += Picture(spot, order, (image as? PDImageXObject)?.cosObject, m.clone(), clips.last())
        val s = graphicsState
        val d = (image as? PDImageXObject)?.cosObject
        val opaque = veil == 0 && !image.isStencil && s.nonStrokeAlphaConstant > 0.98 && s.softMask == null && plain(s.blendMode) && d?.getItem(COSName.SMASK) == null && d?.getItem(COSName.MASK) == null
        if (!opaque) return
        val p = Path().apply { for ((i, c) in listOf(0f to 0f, 1f to 0f, 1f to 1f, 0f to 1f).withIndex()) { val q = m.transformPoint(c.first, c.second); if (i == 0) moveTo(q.x, q.y) else lineTo(q.x, q.y) }; close() }
        covers += Cover(spot, order, region(p, clips.last()), true, true)
    }

    private fun region(p: Path, within: Region?): Region {
        val big = Path().also { p.transform(AndroidMatrix().apply { setScale(SCALE, SCALE) }, it) }
        big.fillType = p.fillType
        return Region().apply { setPath(big, within ?: everything) }
    }

    companion object {
        const val SCALE = 4f
        fun Region.has(p: PointF) = contains((p.x * SCALE).toInt().let { if (p.x < 0) it - 1 else it }, (p.y * SCALE).toInt().let { if (p.y < 0) it - 1 else it })
    }
}
