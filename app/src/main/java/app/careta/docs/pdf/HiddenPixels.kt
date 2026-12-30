package app.careta.docs.pdf

import app.careta.core.tr
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.Region
import app.careta.core.Jpeg
import app.careta.docs.pdf.PageWalk.Companion.has
import app.careta.media.NotSafe
import com.tom_roush.pdfbox.cos.*
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.common.PDStream
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import java.io.ByteArrayOutputStream
import java.util.IdentityHashMap
import kotlin.math.ceil
import kotlin.math.hypot

/** Parts of photos that no page shows: cropped away, or under a box. A photo used twice only loses what neither place shows. */
class HiddenPixels {
    private class Grid(val w: Int, val h: Int) { val hidden = BooleanArray(w * h) { true } }
    private val grids = IdentityHashMap<COSStream, Grid>()

    fun look(walk: PageWalk, map: PageMap) {
        for (p in walk.pictures) {
            val s = p.stream ?: continue
            val grid = grids.getOrPut(s) { Grid(cells(hypot(p.matrix.scaleX, p.matrix.shearY)), cells(hypot(p.matrix.shearX, p.matrix.scaleY))) }
            val over = Region()
            for (c in walk.covers) if (c.solid && c.order > p.order) over.op(c.area, Region.Op.UNION)
            fun unseen(x: Float, y: Float): Boolean { val q = p.matrix.transformPoint(x, y); return !map.on(q) || (p.clip != null && !p.clip.has(q)) || over.has(q) }
            // Each corner is shared by four cells, so it is worked out once.
            val corner = BooleanArray((grid.w + 1) * (grid.h + 1)) { unseen((it % (grid.w + 1)) / grid.w.toFloat(), (it / (grid.w + 1)) / grid.h.toFloat()) }
            for (y in 0 until grid.h) for (x in 0 until grid.w) {
                val i = y * grid.w + x
                if (!grid.hidden[i]) continue
                val k = y * (grid.w + 1) + x
                grid.hidden[i] = corner[k] && corner[k + 1] && corner[k + grid.w + 1] && corner[k + grid.w + 2] && unseen((x + .5f) / grid.w, (y + .5f) / grid.h)
            }
        }
    }

    /** Parts that turn out to be seen: where [without], a page with them blanked, looks different from [seen]. */
    fun confirm(walk: PageWalk, map: PageMap, seen: PagePixels, without: PagePixels) {
        for (p in walk.pictures) {
            val g = grids[p.stream ?: continue] ?: continue
            val show = BooleanArray(g.w * g.h)
            // Half a cell in pixels, so none between two cells is missed.
            val (o, u, v) = listOf(map.at(p.matrix.transformPoint(0f, 0f)), map.at(p.matrix.transformPoint(1f / g.w, 0f)), map.at(p.matrix.transformPoint(0f, 1f / g.h)))
            val reach = ceil(maxOf(hypot(u.x - o.x, u.y - o.y), hypot(v.x - o.x, v.y - o.y)) / 2).toInt().coerceIn(1, 12)
            for (y in 0 until g.h) for (x in 0 until g.w) if (g.hidden[y * g.w + x]) {
                val q = p.matrix.transformPoint((x + .5f) / g.w, (y + .5f) / g.h); if (!map.on(q)) continue
                val a = map.at(q); val ax = a.x.toInt(); val ay = a.y.toInt()
                if ((-reach..reach).any { dy -> (-reach..reach).any { dx -> ax + dx in 0 until seen.w && ay + dy in 0 until seen.h && seen.differs(without, ax + dx, ay + dy, 12) } }) show[y * g.w + x] = true
            }
            for (y in 0 until g.h) for (x in 0 until g.w) if (show[y * g.w + x]) for (dy in -1..1) for (dx in -1..1) if (x + dx in 0 until g.w && y + dy in 0 until g.h) g.hidden[(y + dy) * g.w + x + dx] = false
        }
    }
    fun has(walk: PageWalk, some: Set<COSStream>) = walk.pictures.any { it.stream in some }

    private fun cells(points: Float) = ceil(points / 1.5f).toInt().coerceIn(8, 500)

    /** Photos with a real part hidden. Slivers at the edges are how pages are laid out, not a secret. */
    fun found(): Set<COSStream> = grids.filterValues(::hasBlock).keys

    /** Whether the hidden part is at least a small square, about 8 points a side. */
    private fun hasBlock(g: Grid): Boolean {
        val need = minOf(5, g.w / 2, g.h / 2)
        val side = IntArray(g.w + 1); var corner: Int
        for (y in 0 until g.h) { corner = 0; for (x in 1..g.w) { val up = side[x]; side[x] = if (g.hidden[y * g.w + x - 1]) minOf(up, side[x - 1], corner) + 1 else 0; corner = up; if (side[x] >= need) return true } }
        return false
    }

    /** Copies of those photos with the hidden parts made blank. */
    fun blanked(doc: PDDocument): Map<COSStream, COSStream> = IdentityHashMap<COSStream, COSStream>().also { out -> for (s in found()) out[s] = blank(doc, s, grids.getValue(s)) }

    private fun blank(doc: PDDocument, s: COSStream, g: Grid): COSStream {
        val out = doc.document.createCOSStream()
        for (k in s.keySet()) if (k !in listOf(COSName.FILTER, COSName.DECODE_PARMS, COSName.LENGTH, COSName.SMASK, COSName.MASK)) out.setItem(k, s.getItem(k))
        (s.getDictionaryObject(COSName.SMASK) as? COSStream)?.let { out.setItem(COSName.SMASK, blank(doc, it, g)) }
        when (val m = s.getDictionaryObject(COSName.MASK)) { is COSStream -> out.setItem(COSName.MASK, blank(doc, m, g)); is COSArray -> out.setItem(COSName.MASK, m) }
        val w = s.getInt(COSName.WIDTH); val h = s.getInt(COSName.HEIGHT)
        if (w <= 0 || h <= 0 || w.toLong() * h > 60_000_000) throw NotSafe(CANT)
        val filter = when (val f = s.filters) { is COSArray -> (0 until f.size()).map { (f.getObject(it) as COSName).name }; is COSName -> listOf(f.name); else -> emptyList() }
        when (filter.lastOrNull()) {
            "JPXDecode", "JBIG2Decode" -> throw NotSafe(CANT)
            "DCTDecode" -> {
                val jpeg = Jpeg.forDocument(PDStream(s).createInputStream(listOf("DCTDecode")).use { it.readBytes() })
                val parts = Jpeg.components(jpeg)
                if (parts == 4) throw NotSafe(CANT)
                val b = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, BitmapFactory.Options().apply { inMutable = true; inPreferredConfig = Bitmap.Config.ARGB_8888; inScaled = false }) ?: throw NotSafe(CANT)
                val c = Canvas(b); val paint = Paint().apply { color = Color.GRAY }
                each(g, b.width, b.height) { x0, y0, x1, y1 -> c.drawRect(x0.toFloat(), y0.toFloat(), x1.toFloat(), y1.toFloat(), paint) }
                if (parts == 1) {
                    val row = IntArray(b.width)
                    out.createOutputStream(COSName.FLATE_DECODE).buffered().use { o -> for (y in 0 until b.height) { b.getPixels(row, 0, b.width, 0, y, b.width, 1); for (p in row) o.write(p and 255) } }
                } else {
                    val j = ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, 93, it) }.toByteArray()
                    out.createRawOutputStream().use { it.write(Jpeg.forDocument(j)) }
                    out.setItem(COSName.FILTER, COSName.DCT_DECODE)
                }
                b.recycle()
            }
            else -> {
                val bits = if (s.getBoolean(COSName.IMAGE_MASK, false)) 1 else s.getInt(COSName.BITS_PER_COMPONENT, COSName.BPC, 8)
                val palette = (s.getDictionaryObject(COSName.COLORSPACE, COSName.CS) as? COSArray)?.let { it.size() > 0 && (it.getObject(0) as? COSName)?.name in listOf("Indexed", "I") } == true
                val parts = if (palette || s.getBoolean(COSName.IMAGE_MASK, false)) 1 else runCatching { PDImageXObject(PDStream(s), null).colorSpace.numberOfComponents }.getOrElse { throw NotSafe(CANT) }
                val line = (w * parts * bits + 7) / 8
                val data = s.createInputStream().use { it.readBytes() }.copyOf(line * h)
                each(g, w, h) { x0, y0, x1, y1 ->
                    for (y in y0 until y1) { val a = x0 * parts * bits; val b = x1 * parts * bits; for (i in a until b) if (i % 8 == 0 && i + 8 <= b) { data[y * line + i / 8] = 0 } else if (i % 8 != 0 || i + 8 > b) data[y * line + i / 8] = (data[y * line + i / 8].toInt() and (0x80 shr (i % 8)).inv()).toByte() }
                }
                out.createOutputStream(COSName.FLATE_DECODE).use { it.write(data) }
            }
        }
        return out
    }

    /**
     * Hidden cells as pixel boxes. Pages count up from the bottom, pictures down from the top. Cells and dots don't line up, so a line of dots
     * between two rows of cells belongs to both: it goes when both are hidden. Left out, those lines were enough to read what was covered.
     */
    private fun each(g: Grid, w: Int, h: Int, act: (Int, Int, Int, Int) -> Unit) {
        fun first(y: Int) = (y.toLong() * g.h / h).toInt()
        fun last(y: Int) = (((y + 1L) * g.h - 1) / h).toInt()
        var y0 = 0
        while (y0 < h) {
            val a = first(y0); val b = last(y0)
            var y1 = y0 + 1
            while (y1 < h && first(y1) == a && last(y1) == b) y1++
            fun gone(x: Int) = (a..b).all { g.hidden[(g.h - 1 - it) * g.w + x] }
            var x = 0
            while (x < g.w) {
                if (!gone(x)) { x++; continue }
                val from = x
                while (x < g.w && gone(x)) x++
                val x0 = ceil(from * w / g.w.toFloat()).toInt(); val x1 = if (x == g.w) w else x * w / g.w
                if (x1 > x0) act(x0, y0, x1, y1)
            }
            y0 = y1
        }
    }

    private companion object { val CANT get() = tr("Part of a photo in this PDF is hidden, and Careta can’t erase that part in this kind of photo.") }
}
