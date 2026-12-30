package app.careta.docs.pdf

import android.graphics.PointF
import app.careta.core.Jpeg
import app.careta.core.tr
import app.careta.media.NotSafe
import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.cos.*
import com.tom_roush.pdfbox.pdfparser.PDFStreamParser
import com.tom_roush.pdfbox.pdfwriter.ContentStreamWriter
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDStream
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotation
import com.tom_roush.pdfbox.util.Matrix
import java.io.ByteArrayOutputStream
import java.util.Collections
import java.util.IdentityHashMap
import java.util.zip.Inflater

/** Where something is drawn: which content (a page, or a drawing used inside it) and which instruction. */
data class Spot(val path: String, val op: Int)

/** A piece of kept text: the glyphs to show, and where its first one goes. */
class Run(val matrix: Matrix, val parts: List<COSBase>)

/** What to leave out of the new file. Text in a listed stream is placed piece by piece, so no trace of a gap's old layout remains. */
class Cuts(
    val text: Map<Spot, List<Run>> = emptyMap(),
    val textStreams: Set<String> = emptySet(),
    val drawings: Set<Spot> = emptySet(),
    val images: Map<COSStream, COSStream> = emptyMap(),
    val fonts: Map<COSDictionary, Letters> = emptyMap(),
    /** Used to find out which text can be seen: a file without any. */
    val allText: Boolean = false,
    /** The words of the removed text, page by page, to find bookmarks that repeat them. */
    val removed: List<List<String>> = emptyList(),
    /** Where the removed letters were, by page. */
    val holes: List<List<PointF>> = emptyList(),
) {
    /** Every drawing with something left out of it, and every drawing around those. */
    private val touched = buildSet {
        for (p in textStreams + drawings.map { it.path }) { var at = p; while (at.contains('/')) { add(at); at = at.substringBeforeLast('/') } }
    }

    fun touches(path: String) = path in touched
    fun keepingFonts() = Cuts(text, textStreams, drawings, images, emptyMap(), allText, removed, holes)
}

enum class Notes { FLATTEN, KEEP }

/** The made-up author of kept comments. */
class Signature(val name: String, val date: String?)

/**
 * Builds a new PDF from an old one. Nothing is copied unless it is on a list here of things needed to show the pages,
 * so attachments, scripts, private data and anything not yet invented stay behind.
 */
class PdfRebuild(private val from: PDDocument, private val cuts: Cuts = Cuts(), private val notes: Notes = Notes.FLATTEN, private val flatten: Set<Pair<Int, Int>> = emptySet(), private val signature: Signature? = null) {
    val to = PDDocument()
    private val done = IdentityHashMap<COSBase, COSBase>()
    private val layers = Layers(from)
    private val pages = IdentityHashMap<COSDictionary, COSDictionary>()
    private val fieldRoots = mutableListOf<COSDictionary>()
    /** Set when a font couldn't be freed of letters only the removed text used. */
    var fontsTell = false; private set
    /** How many instructions a viewer runs for each drawing, with the drawings inside it. */
    private val work = IdentityHashMap<COSBase, Long>()
    private var steps = 0L
    /** Where each flattened comment ended up, by page and number. */
    val drawnAt = HashMap<Pair<Int, Int>, String>()

    fun build(): PDDocument {
        to.version = 1.7f
        val old = from.pages.toList()
        val new = old.map { p -> COSDictionary().also { it.setItem(COSName.TYPE, COSName.PAGE); pages[p.cosObject] = it } }
        old.forEachIndexed { i, p -> page(i, p, new[i]) }
        new.forEach { to.addPage(PDPage(it)) }
        outline()
        if (fieldRoots.isNotEmpty()) form()
        // PdfBox makes an identifier from the time if there is none. A random one says less.
        to.document.trailer.setItem(COSName.ID, COSArray().apply { val id = COSString(ByteArray(16).also { java.security.SecureRandom().nextBytes(it) }); add(id); add(id) })
        return to
    }

    // Pages

    private fun page(index: Int, p: PDPage, out: COSDictionary) {
        fun box(name: COSName, b: com.tom_roush.pdfbox.pdmodel.common.PDRectangle) = out.setItem(name, numbers(b.lowerLeftX, b.lowerLeftY, b.upperRightX, b.upperRightY))
        // The crop is the page now: the area around it is not kept as a hidden margin.
        box(COSName.MEDIA_BOX, p.cropBox)
        if (p.rotation != 0) out.setInt(COSName.ROTATE, p.rotation)
        p.cosObject.getDictionaryObject("UserUnit")?.let { if (it is COSNumber) out.setItem("UserUnit", it) }
        (p.cosObject.getDictionaryObject(COSName.GROUP) as? COSDictionary)?.let { out.setItem(COSName.GROUP, group(it)) }
        val res = COSDictionary()
        val w = Writer("$index", p.resources?.cosObject, res)
        val tokens = if (p.hasContents()) w.rewrite(PDFStreamParser(p).also { it.parse() }.tokens) else mutableListOf()
        val live = COSArray()
        val drawn = mutableListOf<Any>()
        val placed = mutableListOf<Int>()
        p.annotations.forEachIndexed { i, a -> val had = drawn.size; annotation(index, i, a, w, drawn, live); if (drawn.size > had) placed += i }
        if (drawn.isNotEmpty()) {
            // Unbalanced pages exist: close what the page left open before drawing on top.
            var open = 0
            for (t in tokens) if (t is Operator) { if (t.name == "q") open++ else if (t.name == "Q" && open > 0) open-- }
            tokens.add(0, op("q")); repeat(open + 1) { tokens.add(op("Q")) }
            val before = tokens.count { it is Operator }
            tokens.addAll(drawn)
            placed.forEachIndexed { k, i -> drawnAt[index to i] = "$index/${before + k * 4 + 2}" }
        }
        // Drawings can hold drawings many levels deep, so a small file can ask for more work than any phone can finish.
        steps += w.cost + drawn.filterIsInstance<COSName>().sumOf { n -> (res.getDictionaryObject(COSName.XOBJECT) as? COSDictionary)?.getDictionaryObject(n)?.let(work::get) ?: 0 }
        if (steps > MOST) throw NotSafe(tr("This PDF asks for more drawing than a phone can do."))
        out.setItem(COSName.CONTENTS, flate(content(tokens)))
        out.setItem(COSName.RESOURCES, res)
        if (live.size() > 0) out.setItem(COSName.ANNOTS, live)
    }

    private fun annotation(page: Int, index: Int, a: PDAnnotation, w: Writer, drawn: MutableList<Any>, live: COSArray) {
        val d = a.cosObject
        val type = d.getNameAsString(COSName.SUBTYPE)
        if (a.isHidden || a.isNoView || type == null || type == "Popup" || layers.hides(d)) return
        if (type == "Link") {
            // Programs turn addresses into links on their own. When the address was covered, the link still says it.
            val r = a.rectangle ?: return; val crop = from.getPage(page).cropBox
            val gone = cuts.holes.getOrNull(page).orEmpty().any { r.contains(it.x, it.y) } || r.upperRightX <= crop.lowerLeftX || r.lowerLeftX >= crop.upperRightX || r.upperRightY <= crop.lowerLeftY || r.lowerLeftY >= crop.upperRightY
            if (!gone) link(d)?.let(live::add)
            return
        }
        val keep = notes == Notes.KEEP && page to index !in flatten
        if (keep && type == "Widget" && d.getInheritedName(COSName.FT) != "Sig") { widget(d)?.let(live::add); return }
        if (keep && type in KEPT_NOTES) { live.add(note(d)); return }
        if (type in NOTE_ICONS) return
        val rect = a.rectangle ?: return
        if (a.normalAppearanceStream == null) runCatching { a.constructAppearances(from) }
        val look = a.normalAppearanceStream ?: return
        // The way the format defines it: the drawing's box, after its own matrix, fills the annotation's rectangle.
        val box = look.bBox ?: return
        val m = look.matrix
        val corners = listOf(box.lowerLeftX to box.lowerLeftY, box.upperRightX to box.lowerLeftY, box.lowerLeftX to box.upperRightY, box.upperRightX to box.upperRightY).map { m.transformPoint(it.first, it.second) }
        val x0 = corners.minOf { it.x }; val x1 = corners.maxOf { it.x }; val y0 = corners.minOf { it.y }; val y1 = corners.maxOf { it.y }
        val sx = if (x1 > x0) rect.width / (x1 - x0) else 1f
        val sy = if (y1 > y0) rect.height / (y1 - y0) else 1f
        val name = w.add(COSName.XOBJECT, xobject(look.cosObject, "${w.path}/a$index", null) ?: return)
        drawn.addAll(listOf(op("q"), COSFloat(sx), COSInteger.ZERO, COSInteger.ZERO, COSFloat(sy), COSFloat(rect.lowerLeftX - x0 * sx), COSFloat(rect.lowerLeftY - y0 * sy), op("cm"), name, op("Do"), op("Q")))
    }

    private fun link(d: COSDictionary): COSDictionary? {
        val out = COSDictionary().apply { setItem(COSName.TYPE, COSName.ANNOT); setItem(COSName.SUBTYPE, COSName.getPDFName("Link")) }
        val action = d.getDictionaryObject(COSName.A) as? COSDictionary
        val address = action?.takeIf { it.getNameAsString(COSName.S) == "URI" }?.getString(COSName.URI)
        if (address != null) {
            if (!SAFE_LINK.containsMatchIn(address)) return null
            out.setItem(COSName.A, COSDictionary().apply { setName(COSName.S, "URI"); setString(COSName.URI, address) })
        } else {
            val target = d.getDictionaryObject(COSName.DEST) ?: action?.takeIf { it.getNameAsString(COSName.S) == "GoTo" }?.getDictionaryObject(COSName.D)
            out.setItem(COSName.DEST, target?.let(::destination) ?: return null)
        }
        out.take(d, "Rect", "QuadPoints", "Border", "C", "H", "BS", "F")
        return out
    }

    private fun destination(target: COSBase): COSBase? {
        val found = when (target) {
            is COSArray -> target
            is COSDictionary -> target.getDictionaryObject(COSName.D) as? COSArray
            else -> from.documentCatalog.let { c ->
                val name = (target as? COSString)?.string ?: (target as? COSName)?.name ?: return null
                (runCatching { c.names?.dests?.getValue(name)?.cosObject }.getOrNull() ?: runCatching { c.dests?.getDestination(name)?.cosObject }.getOrNull()).let { if (it is COSDictionary) it.getDictionaryObject(COSName.D) as? COSArray else it as? COSArray }
            }
        } ?: return null
        val page = when (val p = found.getObject(0)) { is COSDictionary -> pages[p]; is COSNumber -> from.pages.toList().getOrNull(p.intValue())?.let { pages[it.cosObject] }; else -> null } ?: return null
        return COSArray().apply { add(page); for (i in 1 until found.size()) found.getObject(i).let { if (it is COSNumber || it is COSName || it is COSNull) add(it) } }
    }

    private fun outline() {
        val root = from.documentCatalog.documentOutline ?: return
        val long = cuts.removed.flatten().filter { it.length > 3 }.toSet()
        val pairs = cuts.removed.flatMap { it.zipWithNext() }.toSet()
        // A whole title that was covered, however short, or one with a long word of what was covered, or two short ones in a row, like a name.
        fun tells(title: String): Boolean { val w = words(title); return w.isNotEmpty() && (w.any { t -> long.any { it in t } } || w.zipWithNext().any(pairs::contains) || cuts.removed.any { Collections.indexOfSubList(it, w) >= 0 }) }
        var left = 2000
        fun copy(old: COSDictionary, parent: COSDictionary) {
            var child = old.getDictionaryObject(COSName.FIRST) as? COSDictionary
            val seen = IdentityHashMap<COSBase, Boolean>()
            var last: COSDictionary? = null; var count = 0
            while (child != null && seen.put(child, true) == null && left-- > 0) {
                val title = child.getString(COSName.TITLE)
                val action = child.getDictionaryObject(COSName.A) as? COSDictionary
                val dest = (child.getDictionaryObject(COSName.DEST) ?: action?.takeIf { it.getNameAsString(COSName.S) == "GoTo" }?.getDictionaryObject(COSName.D))?.let(::destination)
                if (title != null && !tells(title)) {
                    val item = COSDictionary().apply { setString(COSName.TITLE, title); setItem(COSName.PARENT, parent); dest?.let { setItem(COSName.DEST, it) } }
                    if (last == null) parent.setItem(COSName.FIRST, item) else { last.setItem(COSName.NEXT, item); item.setItem(COSName.PREV, last) }
                    last = item; count++
                    copy(child, item)
                }
                child = child.getDictionaryObject(COSName.NEXT) as? COSDictionary
            }
            last?.let { parent.setItem(COSName.LAST, it); parent.setInt(COSName.COUNT, if (parent.getItem(COSName.PARENT) == null) count else -count) }
        }
        val out = COSDictionary().apply { setItem(COSName.TYPE, COSName.OUTLINES) }
        copy(root.cosObject, out)
        if (out.getItem(COSName.FIRST) != null) to.documentCatalog.cosObject.setItem(COSName.OUTLINES, out)
    }

    // Comments and forms the person chose to keep

    private fun note(d: COSDictionary) = COSDictionary().apply {
        setItem(COSName.TYPE, COSName.ANNOT)
        take(d, "Subtype", "Rect", "QuadPoints", "C", "IC", "CA", "BS", "Border", "F", "L", "LE", "Vertices", "InkList", "Name", "Q")
        d.getString(COSName.CONTENTS)?.let { setString(COSName.CONTENTS, it) }
        d.getString(COSName.DA)?.let { setString(COSName.DA, it) }
        sign(this); looks(d, this)
    }

    private fun sign(out: COSDictionary) {
        val s = signature ?: return
        out.setString(COSName.T, s.name)
        s.date?.let { out.setString(COSName.M, it); out.setString("CreationDate", it) }
    }

    private fun looks(d: COSDictionary, out: COSDictionary) {
        val normal = (d.getDictionaryObject(COSName.AP) as? COSDictionary)?.getDictionaryObject(COSName.N) ?: return
        val copy = when (normal) {
            is COSStream -> xobject(normal, "note", null)
            is COSDictionary -> COSDictionary().also { states -> for (k in normal.keySet()) (normal.getDictionaryObject(k) as? COSStream)?.let { s -> xobject(s, "note", null)?.let { states.setItem(k, it) } } }
            else -> null
        } ?: return
        out.setItem(COSName.AP, COSDictionary().apply { setItem(COSName.N, copy) })
        (d.getDictionaryObject(COSName.AS) as? COSName)?.let { out.setItem(COSName.AS, it) }
    }

    private fun widget(d: COSDictionary): COSDictionary? {
        val out = COSDictionary().apply { setItem(COSName.TYPE, COSName.ANNOT); setItem(COSName.SUBTYPE, COSName.WIDGET); take(d, "Rect", "F", "BS", "Border", "H") }
        (d.getDictionaryObject("MK") as? COSDictionary)?.let { mk -> out.setItem("MK", COSDictionary().apply { take(mk, "R", "BC", "BG"); mk.getString("CA")?.let { setString("CA", it) } }) }
        looks(d, out)
        var field: COSDictionary = d; var made = out
        if (d.getItem(COSName.FT) == null && d.getItem(COSName.T) == null) {
            val parent = d.getDictionaryObject(COSName.PARENT) as? COSDictionary ?: return null
            field = parent
            made = done.getOrPut(parent) { COSDictionary().also { it.setItem(COSName.KIDS, COSArray()); fieldRoots += it } } as COSDictionary
            (made.getDictionaryObject(COSName.KIDS) as COSArray).add(out); out.setItem(COSName.PARENT, made)
        } else fieldRoots += out
        // The names of the boxes are written by whoever made the form, so they get plain numbers.
        if (made.getItem(COSName.T) == null) made.setString(COSName.T, "Field${fieldRoots.indexOfFirst { it === made } + 1}")
        fun inherited(key: COSName): COSBase? { var f: COSDictionary? = field; repeat(20) { f?.getDictionaryObject(key)?.let { return it }; f = f?.getDictionaryObject(COSName.PARENT) as? COSDictionary }; return null }
        for (k in listOf(COSName.FT, COSName.FF, COSName.V, COSName.DA, COSName.Q, COSName.MAX_LEN, COSName.OPT)) inherited(k)?.let { plain(it, true) }?.let { made.setItem(k, it) }
        return out
    }

    private fun form() {
        val old = from.documentCatalog.cosObject.getDictionaryObject(COSName.ACRO_FORM) as? COSDictionary
        val out = COSDictionary().apply { setItem(COSName.FIELDS, COSArray().also { a -> fieldRoots.forEach(a::add) }) }
        old?.getString(COSName.DA)?.let { out.setString(COSName.DA, it) }
        ((old?.getDictionaryObject(COSName.DR) as? COSDictionary)?.getDictionaryObject(COSName.FONT) as? COSDictionary)?.let { fonts ->
            val copies = COSDictionary().also { for (k in fonts.keySet()) (fonts.getDictionaryObject(k) as? COSDictionary)?.let { f -> it.setItem(k, font(f)) } }
            out.setItem(COSName.DR, COSDictionary().apply { setItem(COSName.FONT, copies) })
        }
        to.documentCatalog.cosObject.setItem(COSName.ACRO_FORM, out)
    }

    // Drawing instructions

    /** Rewrites one list of drawing instructions, keeping only known ones and only the resources they use. */
    private inner class Writer(val path: String, val have: COSDictionary?, val res: COSDictionary) {
        private val names = HashMap<Pair<COSName, COSBase>, COSName>()

        fun add(kind: COSName, thing: COSBase): COSName {
            val of = res.getDictionaryObject(kind) as? COSDictionary ?: COSDictionary().also { res.setItem(kind, it) }
            return COSName.getPDFName(LETTER.getValue(kind.name) + (of.size() + 1)).also { of.setItem(it, thing) }
        }

        private fun find(kind: COSName, name: COSName) = (have?.getDictionaryObject(kind) as? COSDictionary)?.getDictionaryObject(name)

        private inline fun use(kind: COSName, name: COSName, copy: (COSBase) -> COSBase?): COSName? = names[kind to name] ?: find(kind, name)?.let(copy)?.let { c -> add(kind, c).also { names[kind to name] = it } }

        fun rewrite(tokens: List<Any>): MutableList<Any> {
            for (n in listOf("DefaultGray", "DefaultRGB", "DefaultCMYK")) find(COSName.COLORSPACE, COSName.getPDFName(n))?.let { c -> (res.getDictionaryObject(COSName.COLORSPACE) as? COSDictionary ?: COSDictionary().also { res.setItem(COSName.COLORSPACE, it) }).setItem(n, color(c)) }
            val out = ArrayList<Any>(tokens.size)
            val args = ArrayList<COSBase>()
            val marks = ArrayDeque<Boolean>()
            val ownText = path in cuts.textStreams
            val unused = if (cuts.drawings.isEmpty()) emptySet() else unused(tokens)
            var index = -1
            for (t in tokens) {
                if (t is COSBase) { args += if (t is COSObject) t.`object` else t; continue }
                val o = t as? Operator ?: continue
                index++
                val a = ArrayList(args); args.clear()
                val name = o.name
                if (name == "BMC" || name == "BDC") { marks += marks.lastOrNull() == true || (name == "BDC" && (a.firstOrNull() as? COSName)?.name == "OC" && (a.getOrNull(1) as? COSName)?.let { find(COSName.PROPERTIES, it) }?.let(layers::isOff) == true); continue }
                if (name == "EMC") { marks.removeLastOrNull(); continue }
                val spot = Spot(path, index)
                val off = marks.lastOrNull() == true || spot in cuts.drawings
                fun put(vararg more: Any) { out.addAll(a.filter { it is COSNumber || it is COSName }); more.forEach(out::add) }
                when (name) {
                    "Tj", "TJ", "'", "\"" -> {
                        if (name == "\"" && a.size >= 3) out.addAll(listOf(a[0], op("Tw"), a[1], op("Tc")))
                        if (name != "Tj" && name != "TJ" && !ownText) out += op("T*")
                        if (off || cuts.allText) continue
                        val runs = cuts.text[spot]
                        if (runs != null) for (r in runs) {
                            out.addAll(listOf(r.matrix.scaleX, r.matrix.shearY, r.matrix.shearX, r.matrix.scaleY, r.matrix.translateX, r.matrix.translateY).map { COSFloat(it) })
                            out += op("Tm"); out.add(COSArray().apply { r.parts.forEach(::add) }); out += op("TJ")
                        } else if (!ownText) when (val s = a.lastOrNull()) {
                            is COSString -> { out += clean(s); out += op("Tj") }
                            is COSArray -> { out.add(COSArray().apply { for (e in s) if (e is COSNumber) add(e) else if (e is COSString) add(clean(e)) }); out += op("TJ") }
                        }
                    }
                    "Td", "TD", "Tm", "T*", "TL" -> if (!ownText) put(op(name))
                    "Tf" -> (a.firstOrNull() as? COSName)?.let { f -> use(COSName.FONT, f) { font(it as COSDictionary) } }?.let { out += it; out += a.last(); out += op(name) }
                    "gs" -> (a.firstOrNull() as? COSName)?.let { g -> use(COSName.EXT_G_STATE, g) { state(it as COSDictionary) } }?.let { out += it; out += op(name) }
                    "cs", "CS" -> (a.firstOrNull() as? COSName)?.let { c -> if (c.name in DEVICE) c else use(COSName.COLORSPACE, c, ::color) }?.let { out += it; out += op(name) }
                    "scn", "SCN", "sc", "SC" -> {
                        if (index in unused) continue
                        out.addAll(a.filterIsInstance<COSNumber>())
                        (a.lastOrNull() as? COSName)?.let { p -> use(COSName.PATTERN, p) { pattern(it as COSDictionary) }?.let { out += it; cost += work[res.thing(COSName.PATTERN, it)] ?: 0 } }
                        out += op(name)
                    }
                    "sh" -> if (!off) (a.firstOrNull() as? COSName)?.let { s -> use(COSName.SHADING, s) { shading(it as COSDictionary) } }?.let { out += it; out += op(name) }
                    "Do" -> if (!off) {
                        val n = a.firstOrNull() as? COSName ?: continue
                        val x = find(COSName.XOBJECT, n) as? COSStream ?: continue
                        if (layers.hides(x)) continue
                        val image = x.getNameAsString(COSName.SUBTYPE) == "Image"
                        // A drawing used twice may need different things removed each time, so it is copied per use when it has cuts.
                        val under = "$path/$index"
                        val own = !image && cuts.touches(under)
                        val new = if (own) xobject(x, under, have)?.let { add(COSName.XOBJECT, it) } else use(COSName.XOBJECT, n) { xobject(x, under, have) }
                        if (new != null) { out += new; out += op(name); cost += work[res.thing(COSName.XOBJECT, new)] ?: 0 }
                    }
                    "BI" -> if (!off) inline(o)?.let(out::add)
                    in PAINT -> out += op(if (off) "n" else name)
                    in PLAIN -> { if (name == "d") a.firstOrNull()?.let { out += it }?.also { a.removeAt(0) }; put(op(name)) }
                }
            }
            cost += out.size
            return out
        }

        /** What drawing this once costs. */
        var cost = 0L; private set
        private fun COSDictionary.thing(kind: COSName, name: COSName) = (getDictionaryObject(kind) as? COSDictionary)?.getDictionaryObject(name)

        /** Where this content picks a paint that only drawings left out use. A photo can be the paint, so it must go with them. */
        private fun unused(tokens: List<Any>): Set<Int> {
            var now = -1 to -1; val before = ArrayDeque<Pair<Int, Int>>(); val picked = HashSet<Int>(); val used = HashSet<Int>()
            var last: Any? = null; var index = -1
            for (t in tokens) {
                if (t is COSBase) { last = t; continue }
                val name = (t as? Operator ?: continue).name; index++
                when (name) {
                    "q" -> before += now
                    "Q" -> before.removeLastOrNull()?.let { now = it }
                    "scn" -> { now = (if (last is COSName) index.also(picked::add) else -1) to now.second }
                    "SCN" -> { now = now.first to if (last is COSName) index.also(picked::add) else -1 }
                    "cs", "g", "rg", "k" -> now = -1 to now.second
                    "CS", "G", "RG", "K" -> now = now.first to -1
                    in PAINT, "Do", "BI", "Tj", "TJ", "'", "\"" -> if (Spot(path, index) !in cuts.drawings) { used += now.first; used += now.second }
                }
                last = null
            }
            return picked - used
        }

        private fun inline(o: Operator): Operator? {
            val p = o.imageParameters ?: return null
            val out = COSDictionary()
            out.take(p, "W", "Width", "H", "Height", "BPC", "BitsPerComponent", "F", "Filter", "DP", "DecodeParms", "D", "Decode", "I", "Interpolate", "IM", "ImageMask")
            for (k in listOf("CS", "ColorSpace")) p.getDictionaryObject(k)?.let { c ->
                out.setItem(k, if (c is COSName && c.name !in DEVICE_SHORT) use(COSName.COLORSPACE, c, ::color) ?: return null else plain(c, true))
            }
            val last = (p.getDictionaryObject("F") ?: p.getDictionaryObject("Filter")).let { if (it is COSArray) it.toList().singleOrNull() else it }
            val jpeg = (last as? COSName)?.name in listOf("DCT", "DCTDecode")
            return Operator.getOperator("BI").also { it.imageParameters = out; it.imageData = if (jpeg) Jpeg.forDocument(o.imageData) else o.imageData }
        }
    }

    // Things drawings use. Each has its own list of allowed entries.

    private fun xobject(s: COSStream, path: String, inherited: COSDictionary?): COSStream? {
        if (s.getNameAsString(COSName.SUBTYPE) == "Image") return image(s)
        if (s.getNameAsString(COSName.SUBTYPE) != "Form" && s.getItem(COSName.BBOX) == null) return null
        val own = cuts.touches(path)
        if (!own) done[s]?.let { return it as COSStream }
        if (path.count { it == '/' } > 24) return null
        val out = stream()
        if (!own) done[s] = out
        out.setItem(COSName.TYPE, COSName.XOBJECT); out.setItem(COSName.SUBTYPE, COSName.FORM)
        out.take(s, "BBox", "Matrix", "FormType")
        (s.getDictionaryObject(COSName.GROUP) as? COSDictionary)?.let { out.setItem(COSName.GROUP, group(it)) }
        val res = COSDictionary()
        val w = Writer(path, s.getDictionaryObject(COSName.RESOURCES) as? COSDictionary ?: inherited, res)
        val tokens = w.rewrite(PDFStreamParser(s).also { it.parse() }.tokens)
        work[out] = w.cost.coerceAtMost(MOST + 1)
        out.setItem(COSName.RESOURCES, res)
        out.createOutputStream(COSName.FLATE_DECODE).use { it.write(content(tokens)) }
        return out
    }

    private fun image(s: COSStream): COSStream = copyOnce(s) {
        val source = cuts.images[s] ?: s
        val out = stream()
        out.setItem(COSName.TYPE, COSName.XOBJECT); out.setItem(COSName.SUBTYPE, COSName.IMAGE)
        out.take(source, "Width", "Height", "BitsPerComponent", "Intent", "ImageMask", "Decode", "Interpolate", "SMaskInData", "Matte")
        source.getDictionaryObject(COSName.COLORSPACE)?.let { out.setItem(COSName.COLORSPACE, color(it)) }
        when (val m = source.getDictionaryObject(COSName.MASK)) { is COSStream -> out.setItem(COSName.MASK, image(m)); is COSArray -> out.setItem(COSName.MASK, plain(m)) }
        (source.getDictionaryObject(COSName.SMASK) as? COSStream)?.let { out.setItem(COSName.SMASK, image(it)) }
        data(source, out)
        out
    }

    private fun font(d: COSDictionary): COSDictionary = done.getOrPut(d) {
        COSDictionary().also { out ->
            done[d] = out
            out.setItem(COSName.TYPE, COSName.FONT)
            out.take(d, "Subtype", "BaseFont", "FirstChar", "LastChar", "Widths", "DW", "W", "DW2", "W2", "FontBBox", "FontMatrix")
            when (val e = d.getDictionaryObject(COSName.ENCODING)) {
                is COSStream -> out.setItem(COSName.ENCODING, charMap(e))
                is COSDictionary -> out.setItem(COSName.ENCODING, COSDictionary().apply { setItem(COSName.TYPE, COSName.ENCODING); take(e, "BaseEncoding", "Differences") })
                is COSName -> out.setItem(COSName.ENCODING, e)
            }
            when (val u = d.getDictionaryObject(COSName.TO_UNICODE)) { is COSStream -> out.setItem(COSName.TO_UNICODE, charMap(u)); is COSName -> out.setItem(COSName.TO_UNICODE, u) }
            when (val g = d.getDictionaryObject(COSName.CID_TO_GID_MAP)) { is COSStream -> out.setItem(COSName.CID_TO_GID_MAP, copyData(g)); is COSName -> out.setItem(COSName.CID_TO_GID_MAP, g) }
            (d.getDictionaryObject(COSName.CIDSYSTEMINFO) as? COSDictionary)?.let { out.setItem(COSName.CIDSYSTEMINFO, system(it)) }
            (d.getDictionaryObject(COSName.DESCENDANT_FONTS) as? COSArray)?.let { a -> out.setItem(COSName.DESCENDANT_FONTS, COSArray().apply { add(font(a.getObject(0) as COSDictionary)) }) }
            (d.getDictionaryObject(COSName.FONT_DESC) as? COSDictionary)?.let { out.setItem(COSName.FONT_DESC, descriptor(it)) }
            // Fonts made of drawings
            (d.getDictionaryObject(COSName.CHAR_PROCS) as? COSDictionary)?.let { procs ->
                val res = COSDictionary()
                val have = d.getDictionaryObject(COSName.RESOURCES) as? COSDictionary
                val w = Writer("glyph", have, res)
                out.setItem(COSName.CHAR_PROCS, COSDictionary().also { c -> for (k in procs.keySet()) (procs.getDictionaryObject(k) as? COSStream)?.let { p -> c.setItem(k, flate(content(w.rewrite(PDFStreamParser(p).also { it.parse() }.tokens)))) } })
                out.setItem(COSName.RESOURCES, res)
            }
            cuts.fonts[d]?.let { if (!FontTrim.trim(out, it)) fontsTell = true }
        }
    } as COSDictionary

    private fun system(d: COSDictionary) = COSDictionary().apply { for (k in listOf("Registry", "Ordering")) d.getString(k)?.let { setString(k, it) }; take(d, "Supplement") }

    private fun charMap(s: COSStream): COSStream = copyOnce(s) {
        stream().also { out ->
            out.take(s, "Type", "CMapName", "WMode")
            (s.getDictionaryObject(COSName.CIDSYSTEMINFO) as? COSDictionary)?.let { out.setItem(COSName.CIDSYSTEMINFO, system(it)) }
            when (val u = s.getDictionaryObject("UseCMap")) { is COSName -> out.setItem("UseCMap", u); is COSStream -> out.setItem("UseCMap", charMap(u)) }
            // Comments in these maps can name the program or its author.
            val text = s.createInputStream().use { it.readBytes() }.toString(Charsets.ISO_8859_1).lineSequence().filterNot { it.startsWith("%") && !it.startsWith("%!") }.joinToString("\n")
            out.createOutputStream(COSName.FLATE_DECODE).use { it.write(text.toByteArray(Charsets.ISO_8859_1)) }
        }
    }

    private fun descriptor(d: COSDictionary): COSDictionary = done.getOrPut(d) {
        COSDictionary().also { out ->
            out.setItem(COSName.TYPE, COSName.FONT_DESC)
            out.take(d, "FontName", "FontStretch", "FontWeight", "Flags", "FontBBox", "ItalicAngle", "Ascent", "Descent", "Leading", "CapHeight", "XHeight", "StemV", "StemH", "AvgWidth", "MaxWidth", "MissingWidth")
            for (k in listOf("FontFile", "FontFile2", "FontFile3")) (d.getDictionaryObject(k) as? COSStream)?.let { f -> out.setItem(k, copyData(f, "Length1", "Length2", "Length3", "Subtype")) }
        }
    } as COSDictionary

    private fun state(d: COSDictionary): COSDictionary = done.getOrPut(d) {
        COSDictionary().also { out ->
            out.setItem(COSName.TYPE, COSName.EXT_G_STATE)
            out.take(d, "LW", "LC", "LJ", "ML", "D", "RI", "OP", "op", "OPM", "FL", "SM", "SA", "BM", "CA", "ca", "AIS", "TK")
            (d.getDictionaryObject(COSName.FONT) as? COSArray)?.let { f -> (f.getObject(0) as? COSDictionary)?.let { out.setItem(COSName.FONT, COSArray().apply { add(font(it)); add(f.getObject(1)) }) } }
            when (val m = d.getDictionaryObject(COSName.SMASK)) {
                is COSName -> out.setItem(COSName.SMASK, m)
                is COSDictionary -> out.setItem(COSName.SMASK, COSDictionary().also { s ->
                    s.setItem(COSName.TYPE, COSName.MASK); s.take(m, "S", "BC")
                    (m.getDictionaryObject(COSName.G) as? COSStream)?.let { g -> xobject(g, "mask", null)?.let { s.setItem(COSName.G, it) } }
                    m.getDictionaryObject(COSName.TR)?.let { s.setItem(COSName.TR, function(it)) }
                })
            }
        }
    } as COSDictionary

    private fun group(d: COSDictionary) = COSDictionary().apply { setItem(COSName.TYPE, COSName.GROUP); take(d, "S", "I", "K"); d.getDictionaryObject(COSName.CS)?.let { setItem(COSName.CS, color(it)) } }

    private fun color(c: COSBase): COSBase = when (c) {
        is COSArray -> done.getOrPut(c) {
            COSArray().also { out ->
                val kind = (c.getObject(0) as? COSName)?.name
                for (i in 0 until c.size()) {
                    val v = c.getObject(i)
                    out.add(when {
                        i == 0 || v is COSName || v is COSNumber -> v
                        kind == "ICCBased" && v is COSStream -> copyData(v, "N", "Range").also { p -> v.getDictionaryObject(COSName.ALTERNATE)?.let { p.setItem(COSName.ALTERNATE, color(it)) } }
                        kind == "Indexed" || kind == "I" -> when { i == 1 -> color(v); v is COSString -> clean(v); v is COSStream -> copyData(v); else -> COSNull.NULL }
                        kind == "Separation" || kind == "DeviceN" -> when (i) { 2 -> color(v); 3 -> function(v); 1 -> plain(v); else -> null }
                        kind == "Pattern" -> color(v)
                        v is COSDictionary -> COSDictionary().apply { take(v, "WhitePoint", "BlackPoint", "Gamma", "Matrix", "Range") }
                        else -> null
                    } ?: continue)
                }
            }
        }
        is COSStream -> copyData(c, "N", "Range")
        is COSName -> c
        else -> COSName.DEVICEGRAY
    }

    private fun function(f: COSBase): COSBase = when (f) {
        is COSArray -> COSArray().also { for (x in f) it.add(function(if (x is COSObject) x.`object` else x)) }
        is COSStream -> copyData(f, *FUNCTION)
        is COSDictionary -> done.getOrPut(f) { COSDictionary().also { out -> out.take(f, *FUNCTION); f.getDictionaryObject("Functions")?.let { out.setItem("Functions", function(it)) } } }
        else -> f as? COSName ?: COSName.IDENTITY
    }

    private fun shading(d: COSDictionary): COSBase = done.getOrPut(d) {
        val out = if (d is COSStream) copyData(d, *SHADING) else COSDictionary().also { it.take(d, *SHADING) }
        d.getDictionaryObject(COSName.COLORSPACE)?.let { out.setItem(COSName.COLORSPACE, color(it)) }
        d.getDictionaryObject(COSName.FUNCTION)?.let { out.setItem(COSName.FUNCTION, function(it)) }
        out
    }

    private fun pattern(d: COSDictionary): COSBase? = done[d] ?: run {
        if (d is COSStream) {
            val out = stream(); done[d] = out
            out.take(d, "Type", "PatternType", "PaintType", "TilingType", "BBox", "XStep", "YStep", "Matrix")
            val res = COSDictionary()
            val w = Writer("pattern", d.getDictionaryObject(COSName.RESOURCES) as? COSDictionary, res)
            val tokens = w.rewrite(PDFStreamParser(d).also { it.parse() }.tokens)
            work[out] = w.cost.coerceAtMost(MOST + 1)
            out.setItem(COSName.RESOURCES, res)
            out.createOutputStream(COSName.FLATE_DECODE).use { it.write(content(tokens)) }
            out
        } else COSDictionary().also { out ->
            done[d] = out
            out.take(d, "Type", "PatternType", "Matrix")
            (d.getDictionaryObject(COSName.SHADING) as? COSDictionary)?.let { out.setItem(COSName.SHADING, shading(it)) }
            (d.getDictionaryObject(COSName.EXT_G_STATE) as? COSDictionary)?.let { out.setItem(COSName.EXT_G_STATE, state(it)) }
        }
    }

    // Raw data

    private fun stream() = to.document.createCOSStream()
    private fun flate(b: ByteArray) = stream().also { s -> s.createOutputStream(COSName.FLATE_DECODE).use { it.write(b) } }
    private inline fun <T : COSBase> copyOnce(key: T, make: () -> COSStream): COSStream = done[key] as COSStream? ?: make().also { done[key] = it }
    private fun copyData(s: COSStream, vararg keys: String) = copyOnce(s) { stream().also { it.take(s, *keys); data(s, it) } }

    /** Picture formats stay compressed as they are, minus their metadata. Everything else is unpacked and packed again. */
    private fun data(s: COSStream, out: COSStream) {
        val filters = when (val f = s.filters) { is COSArray -> f.mapNotNull { (if (it is COSObject) it.`object` else it) as? COSName }; is COSName -> listOf(f); else -> emptyList() }
        val last = filters.lastOrNull()
        val params = s.getDictionaryObject(COSName.DECODE_PARMS, COSName.DP).let { (if (it is COSArray) (if (it.size() > 0) it.getObject(it.size() - 1) else null) else it) as? COSDictionary }
        fun raw(b: ByteArray) {
            out.createRawOutputStream().use { it.write(b) }
            out.setItem(COSName.FILTER, last)
            if (params != null) out.setItem(COSName.DECODE_PARMS, COSDictionary().apply {
                take(params, "Predictor", "Colors", "BitsPerComponent", "Columns", "EarlyChange", "K", "EndOfLine", "EncodedByteAlign", "Rows", "EndOfBlock", "BlackIs1", "DamagedRowsBeforeError", "ColorTransform")
                (params.getDictionaryObject(COSName.JBIG2_GLOBALS) as? COSStream)?.let { setItem(COSName.JBIG2_GLOBALS, copyData(it)) }
            })
        }
        if (last?.name in PICTURES) {
            val b = PDStream(s).createInputStream(listOf(last!!.name)).use { it.readBytes() }
            raw(when (last.name) { "DCTDecode" -> Jpeg.forDocument(b); "JPXDecode" -> jpx(b); else -> b })
            return
        }
        if (filters.size == 1 && last == COSName.FLATE_DECODE && s.getNameAsString(COSName.SUBTYPE) == "Image") exact(s)?.let { raw(it); return }
        s.createInputStream().use { i -> out.createOutputStream(COSName.FLATE_DECODE).use { i.copyTo(it) } }
    }

    /** The packed data as it is, if nothing is hidden after its end. */
    private fun exact(s: COSStream): ByteArray? {
        val b = s.createRawInputStream().use { it.readBytes() }
        val i = Inflater()
        return try {
            i.setInput(b)
            val buffer = ByteArray(65536)
            while (!i.finished()) if (i.inflate(buffer) == 0 && (i.needsInput() || i.needsDictionary())) return null
            b.copyOf(b.size - i.remaining)
        } catch (_: java.util.zip.DataFormatException) { null } finally { i.end() }
    }

    /** JPEG 2000 files are boxes in a row. Only the ones that hold the picture stay. */
    private fun jpx(b: ByteArray): ByteArray {
        if (b.size < 12 || b[0].toInt() != 0) return b
        val out = ByteArrayOutputStream(b.size)
        var i = 0
        while (i + 8 <= b.size) {
            fun int(at: Int) = (0..3).fold(0L) { v, k -> v shl 8 or (b[at + k].toLong() and 0xFF) }
            var length = int(i)
            if (length == 1L && i + 16 <= b.size) length = int(i + 8) shl 32 or int(i + 12)
            if (length == 0L) length = (b.size - i).toLong()
            require(length >= 8 && i + length <= b.size) { "Broken picture" }
            if (String(b, i + 4, 4, Charsets.ISO_8859_1) in listOf("jP  ", "ftyp", "jp2h", "jp2c")) out.write(b, i, length.toInt())
            i += length.toInt()
        }
        return out.toByteArray()
    }

    companion object {
        private val LETTER = mapOf("Font" to "F", "XObject" to "X", "ExtGState" to "G", "ColorSpace" to "C", "Pattern" to "P", "Shading" to "S")
        private val DEVICE = setOf("DeviceGray", "DeviceRGB", "DeviceCMYK", "Pattern")
        private val DEVICE_SHORT = DEVICE + setOf("G", "RGB", "CMYK")
        private val PICTURES = setOf("DCTDecode", "JPXDecode", "JBIG2Decode", "CCITTFaxDecode")
        val PAINT = setOf("S", "s", "f", "F", "f*", "B", "B*", "b", "b*")
        private val PLAIN = setOf("q", "Q", "cm", "w", "J", "j", "M", "d", "ri", "i", "m", "l", "c", "v", "y", "h", "re", "n", "W", "W*", "G", "g", "RG", "rg", "K", "k", "BT", "ET", "Tc", "Tw", "Tz", "Tr", "Ts", "d0", "d1")
        private val FUNCTION = arrayOf("FunctionType", "Domain", "Range", "Size", "BitsPerSample", "Order", "Encode", "Decode", "C0", "C1", "N", "Bounds")
        private val SHADING = arrayOf("ShadingType", "Background", "BBox", "AntiAlias", "Coords", "Domain", "Extend", "Matrix", "BitsPerCoordinate", "BitsPerComponent", "BitsPerFlag", "Decode", "VerticesPerRow")
        val NOTE_ICONS = setOf("Text", "FileAttachment", "Sound", "Movie", "Screen", "RichMedia", "3D", "TrapNet", "PrinterMark")
        private val KEPT_NOTES = setOf("Text", "FreeText", "Line", "Square", "Circle", "Polygon", "PolyLine", "Highlight", "Underline", "Squiggly", "StrikeOut", "Stamp", "Caret", "Ink")
        /** The densest maps and plans run a few million instructions. */
        private const val MOST = 20_000_000L
        /** A text as plain words, to compare it with another however each is written. */
        fun words(s: String) = Regex("[\\p{L}\\p{N}]+").findAll(s.lowercase()).map { it.value }.toList()
        private val SAFE_LINK = Regex("^(https?|mailto|tel):", RegexOption.IGNORE_CASE)

        fun op(name: String): Operator = Operator.getOperator(name)
        fun numbers(vararg f: Float) = COSArray().apply { f.forEach { add(COSFloat(it)) } }
        private fun clean(s: COSString) = COSString(s.bytes)
        private fun content(tokens: List<Any>) = ByteArrayOutputStream().also { ContentStreamWriter(it).writeTokens(tokens) }.toByteArray()

        /** Numbers, names and lists of them. Words only where asked for. */
        private fun plain(v: COSBase?, words: Boolean = false): COSBase? = when (v) {
            is COSNumber, is COSName, is COSBoolean, is COSNull -> v
            is COSString -> if (words) clean(v) else null
            is COSArray -> COSArray().also { out -> for (i in 0 until v.size()) plain(v.getObject(i), words)?.let(out::add) }
            else -> null
        }

        private fun COSDictionary.take(from: COSDictionary, vararg keys: String) {
            for (k in keys) plain(from.getDictionaryObject(k), k == "Filter").let { if (it != null) setItem(k, it) }
            for (k in listOf("DP", "DecodeParms")) if (k in keys) (from.getDictionaryObject(k) as? COSDictionary)?.let { p -> setItem(k, COSDictionary().also { it.take(p, "Predictor", "Colors", "BitsPerComponent", "Columns", "K", "Rows", "BlackIs1", "EncodedByteAlign") }) }
        }

        private fun COSDictionary.getInheritedName(key: COSName): String? {
            var d: COSDictionary? = this
            repeat(20) { (d?.getDictionaryObject(key) as? COSName)?.let { return it.name }; d = d?.getDictionaryObject(COSName.PARENT) as? COSDictionary }
            return null
        }
    }
}

/** Which layers are switched off. What they hold is never shown, so it is never copied. */
class Layers(doc: PDDocument) {
    private val off = IdentityHashMap<COSBase, Boolean>()
    val names = mutableListOf<String>()

    init {
        val props = doc.documentCatalog.cosObject.getDictionaryObject(COSName.OCPROPERTIES) as? COSDictionary
        val d = props?.getDictionaryObject(COSName.D) as? COSDictionary
        fun each(a: COSBase?, act: (COSDictionary) -> Unit) { (a as? COSArray)?.let { for (i in 0 until it.size()) (it.getObject(i) as? COSDictionary)?.let(act) } }
        if (d?.getNameAsString("BaseState") == "OFF") each(props.getDictionaryObject(COSName.OCGS)) { off[it] = true }
        each(d?.getDictionaryObject("OFF")) { off[it] = true }
        each(d?.getDictionaryObject("ON")) { off.remove(it) }
        off.keys.forEach { (it as COSDictionary).getString(COSName.NAME)?.let(names::add) }
    }

    fun hides(d: COSDictionary) = d.getDictionaryObject("OC")?.let(::isOff) == true

    fun isOff(b: COSBase): Boolean {
        if (b !is COSDictionary) return false
        if (b.getNameAsString(COSName.TYPE) != "OCMD") return off.containsKey(b)
        (b.getDictionaryObject("VE") as? COSArray)?.let { return !shown(it, 0) }
        val of = when (val g = b.getDictionaryObject(COSName.OCGS)) { is COSArray -> (0 until g.size()).mapNotNull { g.getObject(it) as? COSDictionary }; is COSDictionary -> listOf(g); else -> emptyList() }
        if (of.isEmpty()) return false
        val on = of.map { !off.containsKey(it) }
        return !when (b.getNameAsString("P")) { "AllOn" -> on.all { it }; "AnyOff" -> on.any { !it }; "AllOff" -> on.none { it }; else -> on.any { it } }
    }

    private fun shown(e: COSBase?, depth: Int): Boolean {
        if (depth > 20 || e == null) return true
        if (e is COSDictionary) return !off.containsKey(e)
        val a = e as? COSArray ?: return true
        val rest = (1 until a.size()).map { shown(a.getObject(it), depth + 1) }
        return when ((a.getObject(0) as? COSName)?.name) { "And" -> rest.all { it }; "Or" -> rest.any { it }; "Not" -> !(rest.firstOrNull() ?: false); else -> true }
    }
}
