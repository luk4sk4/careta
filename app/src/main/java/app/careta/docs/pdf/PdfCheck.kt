package app.careta.docs.pdf

import app.careta.core.tr
import android.graphics.RectF
import app.careta.docs.Author
import app.careta.media.NotSafe
import com.tom_roush.pdfbox.cos.*
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import java.io.File

/** Opens a finished copy as if it came from a stranger. Anything unexpected means there is no copy. */
object PdfCheck {
    /** How much a file may unpack to: some tiny ones grow until the phone is full. */
    fun memory(work: File): MemoryUsageSetting = MemoryUsageSetting.setupMixed(40_000_000, 400_000_000).setTempDir(work)
    private fun fail(why: String): Nothing = throw NotSafe(tr("The copy didn’t pass its check, so it was thrown away. {0}", why))

    /** The rebuilt pages look like the original ones, apart from the places where comments were. */
    fun sameLook(original: File, plain: File, doc: PDDocument, step: (Float) -> Unit) = PagePictures.open(original).use { a -> PagePictures.open(plain).use { b ->
        val count = doc.numberOfPages
        for (i in 0 until count) {
            val x = a.page(i); val y = b.page(i); val page = doc.getPage(i)
            val map = PageMap(page.cropBox, page.rotation, y)
            // Icons of notes and attachments keep their size however small their box is.
            val masks = page.annotations.filter { it.rectangle != null }.map { n -> val r = n.rectangle; val m = if (n.cosObject.getNameAsString(COSName.SUBTYPE) in listOf("Text", "FileAttachment")) 30 else 2; map.rect(listOf(android.graphics.PointF(r.lowerLeftX - m, r.lowerLeftY - m), android.graphics.PointF(r.upperRightX + m, r.upperRightY + m))) }
            if (!same(x, y, masks)) fail(tr("Page {0} would look different.", i + 1))
            step((i + 1f) / count)
        }
    } }

    fun check(plain: File, copy: File, masks: List<List<RectF>>, words: List<String>, secrets: Set<String>, who: Author?, step: (Float) -> Unit) {
        ends(copy)
        PDDocument.load(copy, memory(copy.parentFile)).use { d ->
            if (d.numberOfPages != words.size) fail(tr("Pages are missing."))
            inside(d, secrets, who)
            for (i in words.indices) {
                val now = PageWalk(d.getPage(i), i).run().glyphs.filter { !it.isSpace }.joinToString("") { it.text }
                if (now != words[i]) fail(tr("The text of page {0} would change.", i + 1))
            }
        }
        PagePictures.open(plain).use { a -> PagePictures.open(copy).use { b ->
            for (i in words.indices) { if (!same(a.page(i), b.page(i), masks[i])) fail(tr("Page {0} would look different.", i + 1)); step((i + 1f) / words.size) }
        } }
    }

    /** One version, and nothing after it. */
    private fun ends(f: File) {
        val b = f.readBytes(); val mark = "%%EOF".toByteArray()
        var n = 0; var last = 0
        for (i in 0..b.size - mark.size) if (b[i] == mark[0] && mark.indices.all { b[i + it] == mark[it] }) { n++; last = i }
        if (n != 1 || b.size - last - mark.size > 2) fail(tr("It holds more than one version."))
    }

    private fun inside(d: PDDocument, secrets: Set<String>, who: Author?) {
        val catalog = d.documentCatalog.cosObject
        if (!CATALOG.containsAll(catalog.keySet().map { it.name })) fail(tr("It holds something unknown."))
        if (who == null && (catalog.getItem(COSName.METADATA) != null || d.documentInformation.cosObject.size() > 0)) fail(tr("It still says who made it."))
        for (p in d.pages) if (!PAGE.containsAll(p.cosObject.keySet().map { it.name })) fail(tr("A page holds something unknown."))
        val info = d.documentInformation.cosObject
        val said = info.keySet().mapNotNull { info.getString(it) }
        val look = secrets.filter { s -> said.none { it == s } }
        fun secret(s: String, where: String) { look.firstOrNull { s.contains(it) }?.let { fail(tr("{0} still names something from the original.", where)) } }
        val seen = java.util.IdentityHashMap<COSBase, Boolean>()
        fun go(b: COSBase?, key: String, depth: Int) {
            if (b == null || depth > 60) return
            when (b) {
                is COSObject -> go(b.`object`, key, depth)
                is COSString -> if (key !in WRITTEN) { secret(b.string, key) }
                is COSArray -> if (seen.put(b, true) == null) for (i in 0 until b.size()) go(b.get(i), key, depth + 1)
                is COSDictionary -> if (seen.put(b, true) == null) {
                    for (k in b.keySet()) { if (k.name in BANNED || (k == COSName.METADATA && b !== catalog)) fail(tr("It still has {0} data.", k.name)); go(b.getItem(k), k.name, depth + 1) }
                    if (b is COSStream && b.getNameAsString(COSName.SUBTYPE) == "XML") secret(b.createInputStream().use { it.readBytes() }.toString(Charsets.UTF_8), tr("Its description"))
                }
            }
        }
        for (o in d.document.objects) go(o, "", 0)
    }

    /** Pages match when no small square of one is clearly different from the other. Single stray pixels don't count. */
    fun same(a: PagePixels, b: PagePixels, masks: List<RectF>): Boolean {
        if (a.w != b.w || a.h != b.h) return false
        for (ty in 0 until a.h step TILE) for (tx in 0 until a.w step TILE) {
            var n = 0
            for (y in ty until minOf(ty + TILE, a.h)) for (x in tx until minOf(tx + TILE, a.w)) if (a.differs(b, x, y, 40) && masks.none { x >= it.left - 2 && x <= it.right + 2 && y >= it.top - 2 && y <= it.bottom + 2 }) n++
            if (n > 40) return false
        }
        return true
    }

    private const val TILE = 16
    private val CATALOG = setOf("Type", "Pages", "Version", "Outlines", "AcroForm", "Metadata")
    private val PAGE = setOf("Type", "Parent", "MediaBox", "Rotate", "UserUnit", "Group", "Contents", "Resources", "Annots")
    /** What people wrote on purpose, and readers can see. */
    private val WRITTEN = setOf("Title", "Contents", "URI", "V", "Opt", "CA", "ID", "Author", "Creator", "Producer", "CreationDate", "ModDate", "Registry", "Ordering", "DA")
    private val BANNED = setOf("JS", "JavaScript", "AA", "OpenAction", "Launch", "EF", "EmbeddedFiles", "AF", "Names", "PieceInfo", "LastModified", "Thumb", "StructTreeRoot", "StructParents", "OCProperties", "OC", "Properties", "ActualText", "XFA", "RichMediaContent", "OPI", "Perms", "TU", "RC", "Popup", "NM", "ByteRange")
}
