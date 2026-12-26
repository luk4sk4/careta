package app.careta.docs.office

import java.io.IOException

/** One element. Names keep their prefix as written; [ns] and [local] say what they really are. */
class El(val name: String, val ns: String, val attrs: LinkedHashMap<String, String> = LinkedHashMap(), val kids: MutableList<Any> = mutableListOf()) {
    val local = name.substringAfter(':')
    /** Which prefix means which namespace here, for attributes. */
    var scope: Map<String, String> = emptyMap()

    val els: List<El> get() = kids.filterIsInstance<El>()
    fun first(local: String) = kids.firstOrNull { it is El && it.local == local } as? El
    fun attr(local: String) = attrs[local] ?: attrs.entries.firstOrNull { it.key.substringAfter(':') == local && !it.key.startsWith("xmlns") }?.value
    fun set(local: String, value: String) { val k = attrs.keys.firstOrNull { it.substringAfter(':') == local && !it.startsWith("xmlns") }; if (k != null) attrs[k] = value }
    fun drop(vararg locals: String) { attrs.keys.removeAll { !it.startsWith("xmlns") && it.substringAfter(':') in locals } }
    fun attrNs(key: String) = if (':' in key) scope[key.substringBefore(':')] ?: "" else ""

    fun walk(act: (El) -> Unit) { act(this); for (k in kids.toList()) if (k is El) k.walk(act) }
    fun all(local: String): List<El> = buildList { this@El.walk { if (it.local == local) add(it) } }
    fun text(): String = buildString { fun go(e: El) { for (k in e.kids) if (k is String) append(k) else go(k as El) }; go(this@El) }

    /** Goes through everything inside, deepest first, putting [act]'s answer in place of each element: null removes it, a list replaces it. */
    fun edit(act: (El) -> List<Any>?) {
        val out = ArrayList<Any>(kids.size)
        for (k in kids) if (k is El) { k.edit(act); act(k)?.let(out::addAll) } else out += k
        kids.clear(); kids.addAll(out)
    }
    fun remove(test: (El) -> Boolean) { kids.removeAll { it is El && test(it) }; for (k in kids) if (k is El) k.remove(test) }

    /** A new element of the same family. */
    fun make(local: String, vararg attrs: Pair<String, String>, text: String? = null) =
        El(if (':' in name) name.substringBefore(':') + ":" + local else local, ns, linkedMapOf(*attrs), if (text == null) mutableListOf() else mutableListOf<Any>(text)).also { it.scope = scope }
}

/**
 * A small XML reader and writer that behaves the same on every phone. It knows nothing of DOCTYPE, so files can't
 * use one to blow up or to fetch things, and it forgets comments and processing instructions.
 */
object Xml {
    fun parse(bytes: ByteArray): El {
        // XML counts every kind of line ending as one, and a stray half of a Windows one can make Excel call the copy damaged.
        val s = decode(bytes).let { if ('\r' in it) it.replace("\r\n", "\n").replace('\r', '\n') else it }
        var i = 0
        fun bad(): Nothing = throw IOException("Broken XML")
        val stack = ArrayList<El>()
        var root: El? = null
        while (i < s.length) {
            val lt = s.indexOf('<', i)
            val end = if (lt < 0) s.length else lt
            if (end > i) { val t = s.substring(i, end); if (stack.isNotEmpty()) stack.last().add(entities(t)) else if (t.isNotBlank() && t.trim('\uFEFF').isNotBlank()) bad() }
            if (lt < 0) break
            when {
                s.startsWith("<!--", lt) -> i = s.indexOf("-->", lt + 4).also { if (it < 0) bad() } + 3
                s.startsWith("<![CDATA[", lt) -> { val e = s.indexOf("]]>", lt); if (e < 0 || stack.isEmpty()) bad(); stack.last().add(s.substring(lt + 9, e)); i = e + 3 }
                s.startsWith("<?", lt) -> i = s.indexOf("?>", lt).also { if (it < 0) bad() } + 2
                s.startsWith("<!", lt) -> bad()
                s.startsWith("</", lt) -> {
                    val gt = s.indexOf('>', lt); if (gt < 0 || stack.isEmpty() || stack.last().name != s.substring(lt + 2, gt).trim()) bad()
                    stack.removeAt(stack.lastIndex); i = gt + 1
                }
                else -> {
                    var p = lt + 1
                    while (p < s.length && !s[p].isWhitespace() && s[p] != '>' && s[p] != '/') p++
                    val name = s.substring(lt + 1, p); if (name.isEmpty()) bad()
                    val attrs = LinkedHashMap<String, String>()
                    while (true) {
                        while (p < s.length && s[p].isWhitespace()) p++
                        if (p >= s.length) bad()
                        if (s[p] == '>' || s[p] == '/') break
                        val eq = s.indexOf('=', p); if (eq < 0) bad()
                        val key = s.substring(p, eq).trim(); p = eq + 1
                        while (p < s.length && s[p].isWhitespace()) p++
                        if (p >= s.length || (s[p] != '"' && s[p] != '\'')) bad()
                        val q = s.indexOf(s[p], p + 1); if (q < 0) bad()
                        attrs[key] = entities(s.substring(p + 1, q)); p = q + 1
                    }
                    val outer = stack.lastOrNull()?.scope ?: mapOf("xml" to "http://www.w3.org/XML/1998/namespace")
                    val scope = if (attrs.keys.any { it.startsWith("xmlns") }) outer + attrs.filterKeys { it.startsWith("xmlns") }.mapKeys { (k, _) -> if (k == "xmlns") "" else k.substring(6) } else outer
                    val e = El(name, scope[if (':' in name) name.substringBefore(':') else ""] ?: "", attrs).also { it.scope = scope }
                    if (stack.isNotEmpty()) stack.last().kids += e else if (root == null) root = e else bad()
                    if (s[p] == '/') { if (p + 1 >= s.length || s[p + 1] != '>') bad(); i = p + 2 } else { stack += e; i = p + 1; if (stack.size > 400) bad() }
                }
            }
        }
        if (stack.isNotEmpty()) bad()
        return root ?: bad()
    }

    private fun El.add(t: String) { if (t.isNotEmpty()) kids += t }

    private fun decode(b: ByteArray): String {
        if (b.size >= 2 && b[0].toInt() == -1 && b[1].toInt() == -2) return b.toString(Charsets.UTF_16LE).removePrefix("\uFEFF")
        if (b.size >= 2 && b[0].toInt() == -2 && b[1].toInt() == -1) return b.toString(Charsets.UTF_16BE).removePrefix("\uFEFF")
        val declared = Regex("encoding=[\"']([^\"']+)").find(String(b, 0, minOf(b.size, 200), Charsets.ISO_8859_1))?.groupValues?.get(1)?.lowercase()
        if (declared != null && declared !in listOf("utf-8", "utf8", "us-ascii", "ascii")) throw IOException("Unexpected encoding")
        return b.toString(Charsets.UTF_8).removePrefix("\uFEFF")
    }

    private fun entities(t: String): String {
        if ('&' !in t) return t
        return buildString(t.length) {
            var i = 0
            while (i < t.length) {
                if (t[i] != '&') { append(t[i++]); continue }
                val e = t.indexOf(';', i); if (e < 0) throw IOException("Broken XML")
                when (val n = t.substring(i + 1, e)) {
                    "lt" -> append('<'); "gt" -> append('>'); "amp" -> append('&'); "quot" -> append('"'); "apos" -> append('\'')
                    else -> { if (!n.startsWith("#")) throw IOException("Broken XML"); val c = if (n.startsWith("#x")) n.substring(2).toInt(16) else n.substring(1).toInt(); if (!Character.isValidCodePoint(c)) throw IOException("Broken XML"); appendCodePoint(c) }
                }
                i = e + 1
            }
        }
    }

    fun write(root: El): ByteArray = buildString {
        append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\r\n")
        fun put(t: String, quoted: Boolean) { for (c in t) when (c) { '<' -> append("&lt;"); '>' -> append("&gt;"); '&' -> append("&amp;"); '"' -> if (quoted) append("&quot;") else append(c); '\n' -> if (quoted) append("&#10;") else append(c); '\r' -> append("&#13;"); '\t' -> if (quoted) append("&#9;") else append(c); else -> append(c) } }
        fun go(e: El) {
            append('<').append(e.name)
            for ((k, v) in e.attrs) { append(' ').append(k).append("=\""); put(v, true); append('"') }
            if (e.kids.isEmpty()) { append("/>"); return }
            append('>')
            for (k in e.kids) if (k is String) put(k, false) else go(k as El)
            append("</").append(e.name).append('>')
        }
        go(root)
    }.toByteArray()
}
