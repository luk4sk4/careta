package app.careta.docs.pdf

import com.tom_roush.pdfbox.cos.*
import com.tom_roush.pdfbox.pdmodel.font.*
import java.io.ByteArrayOutputStream

/** Which letters of a font are still shown ([kept], with what they mean) and which only the removed text used ([gone]). */
class Letters(val font: PDFont) {
    val kept = HashMap<Int, String>()
    private val cut = HashSet<Int>()
    val gone get() = cut.filterTo(HashSet()) { it !in kept }
    fun add(g: Glyph) { if (g.hidden == null) kept[g.code] = g.text else cut += g.code }
}

/**
 * A font inside a PDF often holds only the letters the document uses. After removing text, letters nobody shows any more
 * would tell which ones it had. This takes them out: their shapes, widths and names.
 */
object FontTrim {
    /** [copy] is the new font, already filled. False when some trace is left. */
    fun trim(copy: COSDictionary, l: Letters): Boolean {
        val gone = l.gone
        if (gone.isEmpty()) return true
        return try { Trim(copy, l, gone).run() } catch (_: Exception) { false }
    }

    private class Trim(val copy: COSDictionary, val l: Letters, val gone: Set<Int>) {
        val font = l.font

        fun run(): Boolean {
            if (copy.getDictionaryObject(COSName.TO_UNICODE) is COSStream) unicode(copy.getDictionaryObject(COSName.TO_UNICODE) as COSStream)
            if (font is PDType0Font) return composite(font)
            val first = copy.getInt(COSName.FIRST_CHAR, 0)
            (copy.getDictionaryObject(COSName.WIDTHS) as? COSArray)?.let { w -> for (c in gone) if (c - first in 0 until w.size()) w.set(c - first, COSInteger.ZERO) }
            val names = differences(font)
            if (font is PDType3Font) {
                val procs = copy.getDictionaryObject(COSName.CHAR_PROCS) as COSDictionary
                val used = l.kept.keys.mapNotNull { font.encoding?.getName(it) }.toSet()
                for (n in names) if (n !in used) procs.removeItem(COSName.getPDFName(n))
                return true
            }
            val d = copy.getDictionaryObject(COSName.FONT_DESC) as? COSDictionary ?: return true
            val file = file(d) ?: return true
            return when {
                font is PDTrueTypeFont && file.first == "FontFile2" -> {
                    val out = TrueType(file.second.bytes()).without(gone.map(font::codeToGID).toSet() - l.kept.keys.map(font::codeToGID).toSet(), false) ?: return false
                    write(file.second, out); true
                }
                font is PDType1CFont && file.first == "FontFile3" -> {
                    val used = l.kept.keys.map(font::codeToName).toSet()
                    val cff = Cff(file.second.bytes())
                    val ok = cff.blank(gone.map(font::codeToName).filter { it !in used }.map { font.cffType1Font.nameToGID(it) }.filter { it > 0 }.toSet(), false)
                    write(file.second, cff.b); ok
                }
                else -> false
            }
        }

        private fun differences(font: PDFont): Set<String> {
            val simple = font as? PDSimpleFont ?: return emptySet()
            val names = gone.mapNotNull { simple.encoding?.getName(it) }.toSet()
            val e = copy.getDictionaryObject(COSName.ENCODING) as? COSDictionary ?: return names
            val d = e.getDictionaryObject(COSName.DIFFERENCES) as? COSArray ?: return names
            var code = 0
            for (i in 0 until d.size()) when (val v = d.getObject(i)) { is COSNumber -> code = v.intValue(); is COSName -> { if (code !in l.kept) d.set(i, COSName.getPDFName(".notdef")); code++ } }
            return names
        }

        private fun composite(font: PDType0Font): Boolean {
            val child = (copy.getDictionaryObject(COSName.DESCENDANT_FONTS) as COSArray).getObject(0) as COSDictionary
            val used = l.kept.keys.map(font::codeToCID).toSet()
            if (child.getItem(COSName.W) != null) child.setItem(COSName.W, COSArray().apply { for ((cid, code) in l.kept.keys.associateBy(font::codeToCID).toSortedMap()) { add(COSInteger.get(cid.toLong())); add(COSArray().apply { add(COSFloat(font.getWidth(code))) }) } })
            child.removeItem(COSName.getPDFName("W2"))
            (child.getDictionaryObject(COSName.CID_TO_GID_MAP) as? COSStream)?.let { m ->
                val b = m.bytes()
                for (i in 0 until b.size / 2) if (i !in used) { b[i * 2] = 0; b[i * 2 + 1] = 0 }
                write(m, b)
            }
            if (copy.getDictionaryObject(COSName.ENCODING) is COSStream) return false
            val file = file(child.getDictionaryObject(COSName.FONT_DESC) as? COSDictionary ?: return true) ?: return true
            val glyphs = gone.map(font::codeToGID).toSet() - l.kept.keys.map(font::codeToGID).toSet()
            return when (file.first) {
                "FontFile2" -> { write(file.second, TrueType(file.second.bytes()).without(glyphs, true) ?: return false); true }
                "FontFile3" -> { val cff = Cff(file.second.bytes()); cff.blank(glyphs.filter { it > 0 }.toSet(), true).also { write(file.second, cff.b) } }
                else -> false
            }
        }

        private fun file(d: COSDictionary) = listOf("FontFile", "FontFile2", "FontFile3").firstNotNullOfOrNull { k -> (d.getDictionaryObject(k) as? COSStream)?.let { k to it } }
        private fun COSStream.bytes() = createInputStream().use { it.readBytes() }

        private fun write(s: COSStream, b: ByteArray) {
            s.createOutputStream(COSName.FLATE_DECODE).use { it.write(b) }
            if (s.getItem("Length1") != null) s.setInt("Length1", b.size)
        }

        private fun unicode(s: COSStream) {
            val wide = font is PDType0Font
            fun code(c: Int) = if (wide) "<%04X>".format(c) else "<%02X>".format(c)
            val lines = l.kept.toSortedMap().filter { it.value.isNotEmpty() }.map { (c, t) -> code(c) + " <" + t.map { "%04X".format(it.code) }.joinToString("") + ">" }
            val text = buildString {
                append("/CIDInit /ProcSet findresource begin\n12 dict begin\nbegincmap\n/CIDSystemInfo << /Registry (Adobe) /Ordering (UCS) /Supplement 0 >> def\n/CMapName /Adobe-Identity-UCS def\n/CMapType 2 def\n1 begincodespacerange\n")
                append(if (wide) "<0000> <FFFF>\n" else "<00> <FF>\n").append("endcodespacerange\n")
                for (part in lines.chunked(100)) append("${part.size} beginbfchar\n").append(part.joinToString("\n")).append("\nendbfchar\n")
                append("endcmap\nCMapName currentdict /CMap defineresource pop\nend\nend\n")
            }
            write(s, text.toByteArray(Charsets.US_ASCII))
        }
    }
}

/** Just enough TrueType to empty some letters. */
internal class TrueType(private val b: ByteArray) {
    private val tables = LinkedHashMap<String, Pair<Int, Int>>()
    private fun u8(i: Int) = b[i].toInt() and 255
    private fun u16(i: Int) = u8(i) shl 8 or u8(i + 1)
    private fun u32(i: Int) = u16(i) shl 16 or u16(i + 2)

    init { for (i in 0 until u16(4)) { val e = 12 + i * 16; tables[String(b, e, 4, Charsets.ISO_8859_1)] = u32(e + 8) to u32(e + 12) } }

    /** Null if a letter that stays is built from one that should go. */
    fun without(gone: Set<Int>, byNumber: Boolean): ByteArray? {
        val count = u16(tables.getValue("maxp").first + 4)
        val long = u16(tables.getValue("head").first + 50) != 0
        val loca = tables.getValue("loca").first; val glyf = tables.getValue("glyf").first
        fun offset(g: Int) = if (long) u32(loca + g * 4) else u16(loca + g * 2) * 2
        for (g in 0 until count) if (g !in gone && offset(g + 1) > offset(g) && u16(glyf + offset(g)) >= 0x8000) {
            var i = glyf + offset(g) + 10
            while (true) {
                val flags = u16(i); if (u16(i + 2) in gone) return null
                i += 4 + (if (flags and 1 != 0) 4 else 2) + when { flags and 8 != 0 -> 2; flags and 0x40 != 0 -> 4; flags and 0x80 != 0 -> 8; else -> 0 }
                if (flags and 0x20 == 0) break
            }
        }
        val shapes = ByteArrayOutputStream(); val index = ByteArrayOutputStream()
        fun mark() { val o = shapes.size(); if (long) index.write(byteArrayOf((o shr 24).toByte(), (o shr 16).toByte(), (o shr 8).toByte(), o.toByte())) else index.write(byteArrayOf((o / 2 shr 8).toByte(), (o / 2).toByte())) }
        for (g in 0 until count) { mark(); if (g !in gone) shapes.write(b, glyf + offset(g), offset(g + 1) - offset(g)) }
        mark()
        val new = LinkedHashMap<String, ByteArray>()
        for ((name, place) in tables) if (name in KEEP) new[name] = b.copyOfRange(place.first, minOf(b.size, place.first + place.second))
        new["glyf"] = shapes.toByteArray(); new["loca"] = index.toByteArray()
        val metrics = u16(tables.getValue("hhea").first + 34)
        for (g in gone) { val h = new.getValue("hmtx"); val at = if (g < metrics) g * 4 else metrics * 4 + (g - metrics) * 2; for (k in at until minOf(h.size, at + if (g < metrics) 4 else 2)) h[k] = 0 }
        // Fonts used by number don't need the list of which letter is which. The others get one without the removed letters.
        if (!byNumber) tables["cmap"]?.let { new["cmap"] = cmap(it.first, gone) ?: return null }
        return file(new)
    }

    private fun cmap(at: Int, gone: Set<Int>): ByteArray? {
        val n = u16(at + 2)
        val subs = (0 until n).map { i ->
            val e = at + 4 + i * 8; val s = at + u32(e + 4)
            val map = sortedMapOf<Int, Int>()
            when (u16(s)) {
                0 -> for (c in 0..255) map[c] = u8(s + 6 + c)
                6 -> for (k in 0 until u16(s + 8)) map[u16(s + 6) + k] = u16(s + 10 + k * 2)
                4 -> {
                    val seg = u16(s + 6) / 2
                    for (k in 0 until seg) {
                        val end = u16(s + 14 + k * 2); val start = u16(s + 16 + seg * 2 + k * 2); val delta = u16(s + 16 + seg * 4 + k * 2); val ro = s + 16 + seg * 6 + k * 2
                        for (c in start..end) { if (c == 0xFFFF) continue; map[c] = if (u16(ro) == 0) c + delta and 0xFFFF else u16(ro + u16(ro) + (c - start) * 2).let { if (it == 0) 0 else it + delta and 0xFFFF } }
                    }
                }
                else -> return null
            }
            Triple(u16(e), u16(e + 2), map.filterValues { it != 0 && it !in gone }.toSortedMap())
        }
        val out = ByteArrayOutputStream()
        fun w16(v: Int, to: ByteArrayOutputStream = out) { to.write(v shr 8 and 255); to.write(v and 255) }
        val bodies = subs.map { (_, _, m) ->
            val runs = mutableListOf<IntArray>()
            for ((c, g) in m) runs.lastOrNull()?.takeIf { it[1] == c - 1 && it[2] + c - it[0] == g }?.let { it[1] = c } ?: run { runs += intArrayOf(c, c, g) }
            runs += intArrayOf(0xFFFF, 0xFFFF, 0)
            ByteArrayOutputStream().also { o ->
                val seg = runs.size; var p = 1; var log = 0; while (p * 2 <= seg) { p *= 2; log++ }
                for (v in listOf(4, 16 + seg * 8, 0, seg * 2, p * 2, log, (seg - p) * 2)) w16(v, o)
                runs.forEach { w16(it[1], o) }; w16(0, o); runs.forEach { w16(it[0], o) }; runs.forEach { w16(if (it[0] == 0xFFFF) 1 else it[2] - it[0], o) }; runs.forEach { _ -> w16(0, o) }
            }.toByteArray()
        }
        w16(0); w16(n)
        var offset = 4 + n * 8
        for ((i, s) in subs.withIndex()) { w16(s.first); w16(s.second); w16(offset shr 16); w16(offset); offset += bodies[i].size }
        bodies.forEach(out::write)
        return out.toByteArray()
    }

    private fun file(t: Map<String, ByteArray>): ByteArray {
        val names = t.keys.sorted()
        val out = ByteArrayOutputStream()
        fun w16(v: Int) { out.write(v shr 8 and 255); out.write(v and 255) }
        fun w32(v: Int) { w16(v ushr 16); w16(v) }
        w32(0x00010000); w16(names.size)
        var p = 1; var log = 0; while (p * 2 <= names.size) { p *= 2; log++ }
        w16(p * 16); w16(log); w16((names.size - p) * 16)
        var at = 12 + names.size * 16
        for (n in names) {
            val d = t.getValue(n); var sum = 0
            for (i in d.indices) sum += (d[i].toInt() and 255) shl (24 - i % 4 * 8)
            out.write(n.toByteArray(Charsets.ISO_8859_1)); w32(sum); w32(at); w32(d.size); at += (d.size + 3) / 4 * 4
        }
        for (n in names) { val d = t.getValue(n); out.write(d); repeat((4 - d.size % 4) % 4) { out.write(0) } }
        return out.toByteArray()
    }

    private companion object { val KEEP = setOf("cvt ", "fpgm", "prep", "head", "hhea", "hmtx", "maxp") }
}

/** Just enough CFF, the other font format, to empty some letters in place. */
internal class Cff(source: ByteArray) {
    var b = source; private set
    private fun u8(i: Int) = b[i].toInt() and 255
    private fun u16(i: Int) = u8(i) shl 8 or u8(i + 1)

    private inner class Index(val at: Int) {
        val count = u16(at); val size = if (count == 0) 0 else u8(at + 2)
        val data = at + 3 + (count + 1) * size - 1
        fun offset(i: Int): Int { var v = 0; for (k in 0 until size) v = v shl 8 or u8(at + 3 + i * size + k); return v }
        fun put(i: Int, v: Int) { for (k in 0 until size) b[at + 3 + i * size + k] = (v shr (size - 1 - k) * 8).toByte() }
        fun start(i: Int) = data + offset(i)
        val end get() = if (count == 0) at + 2 else start(count)
    }

    fun blank(glyphs: Set<Int>, byNumber: Boolean): Boolean {
        if (glyphs.isEmpty()) return true
        require(u8(0) == 1)
        val names = Index(u8(2)); val top = Index(names.end); val strings = Index(top.end)
        var charset = 0; var chars = 0
        val stack = ArrayList<Int>()
        var i = top.start(0)
        while (i < top.start(1)) {
            val v = u8(i)
            when {
                v == 28 -> { stack += u16(i + 1).toShort().toInt(); i += 3 }
                v == 29 -> { stack += u16(i + 1) shl 16 or u16(i + 3); i += 5 }
                v == 30 -> { i++; while (u8(i) and 15 != 15 && u8(i) shr 4 != 15) i++; i++; stack += 0 }
                v in 32..246 -> { stack += v - 139; i++ }
                v in 247..250 -> { stack += (v - 247) * 256 + u8(i + 1) + 108; i += 2 }
                v in 251..254 -> { stack += -(v - 251) * 256 - u8(i + 1) - 108; i += 2 }
                else -> { if (v == 12) i++ else if (v == 15) charset = stack.last() else if (v == 17) chars = stack.last(); stack.clear(); i++ }
            }
        }
        // The shapes: a removed letter becomes "end", and the space saved goes after the last letter, where nothing reads it.
        val shapes = Index(chars)
        val old = (0 until shapes.count).map { b.copyOfRange(shapes.start(it), shapes.start(it + 1)) }
        val end = shapes.offset(shapes.count)
        var o = 1
        for (g in old.indices) { shapes.put(g, o); val d = if (g in glyphs) byteArrayOf(14) else old[g]; d.copyInto(b, shapes.data + o); o += d.size }
        b.fill(14, shapes.data + o, shapes.data + end); shapes.put(old.size, end)
        // The names.
        if (charset <= 2) return !byNumber
        if (u8(charset) != 0) return false
        for (g in glyphs) {
            val e = charset + 1 + (g - 1) * 2
            val name = u16(e)
            if (!byNumber && name >= 391 && name - 391 < strings.count) b.fill('x'.code.toByte(), strings.start(name - 391), strings.start(name - 390))
            val none = if (byNumber) 0xFFFF else 390
            b[e] = (none shr 8).toByte(); b[e + 1] = none.toByte()
        }
        return true
    }
}
