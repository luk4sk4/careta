package app.careta.docs.office

import app.careta.core.listed
import app.careta.core.tr
import app.careta.docs.*
import app.careta.media.NotSafe
import java.time.format.DateTimeFormatter
import java.util.Collections
import java.util.IdentityHashMap

/** Word: comments, tracked changes, hidden text, and fields that print the author's or the file's name. */
class Word : Cleaner {
    private val story = setOf("document", "hdr", "ftr", "footnotes", "endnotes", "comments")
    private fun stories(doc: Tree) = (listOf(doc.main) + listOf("header", "footer", "footnotes", "endnotes", "comments").flatMap { k -> doc.linked(doc.main, k).map { it.first } }).distinct().mapNotNull(doc::tree).filter { it.local in story }

    override fun follows(link: Link, wish: Wish) = link.kind in FOLLOWED || (link.kind == "comments" && wish.keep)

    // Which text is hidden

    private fun on(e: El?) = e != null && e.attr("val")?.lowercase() !in listOf("0", "false", "off")
    private fun hiddenStyles(doc: Tree): Set<String> {
        val styles = doc.linked(doc.main, "styles").flatMap { it.second.els.filter { s -> s.local == "style" } }.associateBy { it.attr("styleId") ?: "" }
        fun hidden(id: String?, depth: Int): Boolean { val s = styles[id] ?: return false; val v = s.first("rPr")?.first("vanish"); return if (v != null) on(v) else depth < 20 && hidden(s.first("basedOn")?.attr("val"), depth + 1) }
        return styles.keys.filterTo(HashSet()) { hidden(it, 0) }
    }
    private fun isHidden(run: El, paragraphHidden: Boolean, styles: Set<String>): Boolean {
        val pr = run.first("rPr")
        pr?.first("vanish")?.let { return on(it) }
        pr?.first("rStyle")?.attr("val")?.let { if (it in styles) return true }
        return paragraphHidden
    }
    /** Every hidden run, except the bones of a field. */
    private fun hiddenRuns(root: El, styles: Set<String>): List<El> = buildList {
        fun go(e: El, para: Boolean) {
            val p = if (e.local == "p") e.first("pPr")?.first("pStyle")?.attr("val") in styles else para
            if (e.local == "r" && isHidden(e, p, styles) && e.els.none { it.local == "fldChar" || it.local == "instrText" }) add(e)
            for (k in e.els) go(k, p)
        }
        go(root, false)
    }

    // Fields

    private class Field(val instr: StringBuilder = StringBuilder(), val bones: MutableList<El> = mutableListOf(), val shown: MutableList<El> = mutableListOf(), var inside: Boolean = false)
    private fun fields(root: El): List<Field> = buildList {
        val open = ArrayList<Field>()
        root.walk { e ->
            when (e.local) {
                "fldChar" -> when (e.attr("fldCharType")) {
                    "begin" -> open += Field().also { it.bones += e }
                    "separate" -> open.lastOrNull()?.let { it.bones += e; it.inside = true }
                    "end" -> open.removeLastOrNull()?.let { it.bones += e; add(it) }
                }
                "instrText", "delInstrText" -> open.lastOrNull()?.let { it.instr.append(e.text()); it.bones += e }
                "t", "tab", "br" -> open.filter { it.inside }.forEach { it.shown += e }
            }
        }
    }
    private fun verb(instr: String) = instr.trim().substringBefore(' ').uppercase()
    private fun banned(instr: String): Boolean = verb(instr) in GONE || (verb(instr) == "HYPERLINK" && Regex("\"([^\"]*)\"").find(instr)?.groupValues?.get(1)?.let { '\\' + "l" !in instr && !OfficeJob.WEB.containsMatchIn(it) } == true)
    /** What such a field shows instead, or null to leave the words that are there. */
    private fun shows(instr: String, wish: Wish): String? = when (verb(instr)) {
        in NAMES -> if (wish.who == null) "" else wish.name
        "USERINITIALS" -> if (wish.who == null) "" else wish.initials
        "FILENAME" -> wish.fileName
        in TIMES -> (wish.who?.let { if (verb(instr) == "CREATEDATE") it.created else it.modified ?: it.created })?.format(DateTimeFormatter.ofPattern("dd/MM/yyyy")) ?: ""
        in listOf("TEMPLATE", "USERADDRESS", "EDITTIME", "REVNUM", "DOCPROPERTY", "DOCVARIABLE", "INFO") -> ""
        else -> null
    }

    override fun scan(doc: Tree, out: MutableList<Finding>, people: MutableSet<String>): Ask? {
        val all = stories(doc); val styles = hiddenStyles(doc)
        val changes = all.flatMap { r -> buildList { r.walk { if (it.attr("author") != null && it.local != "comment") add(it) } } }
        if (changes.isNotEmpty()) {
            val who = changes.mapNotNull { it.attr("author") }.distinct(); people += who
            val deleted = changes.filter { it.local == "del" || it.local == "moveFrom" }.map { it.text().trim() }.filter { it.isNotEmpty() }
            out += Finding(Level.CRITICAL, if (changes.size == 1) tr("1 tracked change") else tr("{0} tracked changes", changes.size), tr("By {0}", who.joinToString(", ")) + if (deleted.isEmpty()) "" else tr("\nDeleted, but still inside:\n") + quote(deleted))
        }
        val comments = doc.linked(doc.main, "comments").flatMap { it.second.els.filter { c -> c.local == "comment" } }
        if (comments.isNotEmpty()) {
            val who = comments.mapNotNull { it.attr("author") }.distinct(); people += who
            out += Finding(Level.CRITICAL, if (comments.size == 1) tr("1 comment") else tr("{0} comments", comments.size), tr("By {0}\n", who.joinToString(", ")) + quote(comments.map { it.text().trim() }))
        }
        val accounts = doc.linked(doc.main, "people").flatMap { it.second.all("presenceInfo") }.mapNotNull { it.attr("userId")?.split("::")?.firstOrNull { p -> '@' in p } }
        if (accounts.isNotEmpty()) out += Finding(Level.WHO, tr("Accounts of the people who wrote it"), accounts.distinct().joinToString("\n"))
        val hidden = all.flatMap { r -> hiddenRuns(r, styles).map { it.text() } + r.all("tr").filter { on(it.first("trPr")?.first("hidden")) }.map { it.text() } }.filter { it.isNotBlank() }
        if (hidden.isNotEmpty()) out += Finding(Level.CRITICAL, tr("Hidden text"), quote(hidden))
        val auto = all.flatMap { r -> (fields(r).map { it.instr.toString() to it.shown.joinToString("") { s -> s.text() } } + r.all("fldSimple").map { (it.attr("instr") ?: "") to it.text() }) }.filter { (i, _) -> verb(i) in NAMES || verb(i) in TIMES || verb(i) == "FILENAME" }
        if (auto.isNotEmpty()) out += Finding(Level.WHO, tr("The page prints it by itself"), auto.map { it.second.trim() }.filter { it.isNotEmpty() }.distinct().joinToString("\n"))
        val settings = doc.linked(doc.main, "settings").map { it.second }
        if (settings.any { it.all("rsid").isNotEmpty() }) out += Finding(Level.MINOR, tr("Edit numbers"), tr("They show which parts were written together, and link versions of the same file"))
        settings.flatMap { it.all("docVar") }.mapNotNull { it.attr("val") }.let { if (it.isNotEmpty()) out += Finding(Level.WHO, tr("Saved values"), quote(it)) }
        if (changes.isEmpty() && comments.isEmpty()) return null
        return Ask(tr("This document has {0}", listed(listOfNotNull(tr("comments").takeIf { comments.isNotEmpty() }, tr("tracked changes").takeIf { changes.isNotEmpty() }))),
            tr("Take them out"), if (changes.isEmpty()) tr("The text stays as it is.") else tr("Changes are accepted: added text stays, deleted text goes."), tr("Keep them"), tr("They get the made-up name and dates. Deleted text can still be read."))
    }

    override fun prepare(doc: Tree, wish: Wish) {
        for (root in stories(doc)) {
            if (root.all("altChunk").isNotEmpty() || root.all("subDoc").isNotEmpty()) throw NotSafe(tr("This document has other whole documents inside it. Careta can’t copy that safely."))
            val cut = Collections.newSetFromMap(IdentityHashMap<El, Boolean>())
            fun put(shown: List<El>, text: String?) { if (text == null) return; shown.forEachIndexed { i, e -> if (i == 0 && e.local == "t") { e.kids.clear(); if (text.isNotEmpty()) e.kids += text } else cut += e } }
            for (f in fields(root)) if (banned(f.instr.toString())) { cut += f.bones; put(f.shown, shows(f.instr.toString(), wish)) }
            root.edit { e ->
                when {
                    e in cut -> null
                    e.local == "fldSimple" && banned(e.attr("instr") ?: "") -> { put(e.all("t"), shows(e.attr("instr") ?: "", wish)); e.kids.filter { it !is El || it.local != "fldData" } }
                    else -> listOf(e)
                }
            }
            root.edit { if (it in cut) null else listOf(it) }
            for (s in root.all("sdt")) if (s.first("sdtPr")?.all("dataBinding")?.any { b -> b.attr("xpath")?.let { "creator" in it || "lastModifiedBy" in it } == true } == true) put(s.first("sdtContent")?.all("t") ?: emptyList(), if (wish.who == null) "" else wish.name)
        }
    }

    override fun clean(doc: Tree, wish: Wish) {
        val styles = hiddenStyles(doc)
        for (root in stories(doc)) {
            val hidden = Collections.newSetFromMap(IdentityHashMap<El, Boolean>()).apply { addAll(hiddenRuns(root, styles)) }
            root.edit { e ->
                when {
                    e in hidden || (e.local == "tr" && on(e.first("trPr")?.first("hidden"))) -> null
                    e.local in listOf("alias", "tag") -> null
                    wish.keep -> listOf(e.also { sign(it, wish) })
                    e.local in listOf("commentRangeStart", "commentRangeEnd") -> null
                    e.local == "r" && e.els.any { it.local == "commentReference" } -> null
                    e.local == "tr" && e.first("trPr")?.let { it.first("del") ?: it.first("moveFrom") } != null -> null
                    e.local == "tc" && e.first("tcPr")?.first("cellDel") != null -> null
                    e.local == "tbl" && e.els.none { it.local == "tr" || it.local == "sdt" } -> null
                    // Inside properties these say what happened to a paragraph's end or a row; joining needs the first kind later.
                    e.local == "ins" || e.local == "moveTo" -> if (e.kids.isEmpty()) null else e.kids.toList()
                    (e.local == "del" || e.local == "moveFrom") && e.kids.isNotEmpty() -> null
                    e.local.endsWith("Change") || e.local in listOf("cellIns", "cellMerge") -> null
                    e.local.startsWith("moveFromRange") || e.local.startsWith("moveToRange") || Regex("customXml(Ins|Del|MoveFrom|MoveTo)Range.*").matches(e.local) -> null
                    else -> listOf(e)
                }
            }
            join(root, wish.keep, styles)
        }
        if (!wish.keep) doc.linked(doc.main, "settings").forEach { it.second.remove { e -> e.local == "trackRevisions" } }
        // Style and numbering changes are tracked too.
        for (k in listOf("styles", "numbering")) for ((_, r) in doc.linked(doc.main, k)) if (wish.keep) r.walk { sign(it, wish) } else r.remove { it.local.endsWith("Change") || (it.local == "ins" && it.kids.isEmpty()) }
        // Notes nobody refers to any more.
        for (k in listOf("footnote", "endnote")) for ((_, r) in doc.linked(doc.main, k + "s")) {
            val used = stories(doc).flatMap { it.all(k + "Reference") }.mapNotNull { it.attr("id") }.toSet()
            r.kids.removeAll { it is El && it.local == k && it.attr("type") == null && it.attr("id") !in used }
        }
    }

    private fun sign(e: El, wish: Wish) {
        if (e.attr("author") == null) return
        e.set("author", wish.name); if (e.attr("initials") != null) e.set("initials", wish.initials)
        val d = wish.date; if (d == null) e.drop("date", "dateUtc") else { e.set("date", d); e.drop("dateUtc") }
    }

    /** A paragraph whose end was deleted or hidden runs into the next one. */
    private fun join(e: El, keep: Boolean, styles: Set<String>) {
        for (k in e.els) join(k, keep, styles)
        var i = 0
        while (i < e.kids.size) {
            val p = e.kids[i] as? El
            val mark = if (p?.local == "p") p.first("pPr")?.first("rPr") else null
            val gone = !keep && (mark?.first("del") ?: mark?.first("moveFrom")) != null
            val unseen = on(mark?.first("vanish")) && p!!.els.all { it.local == "pPr" || it.local.startsWith("bookmark") || it.local == "proofErr" }
            if (gone || unseen) {
                val next = (i + 1 until e.kids.size).firstOrNull { (e.kids[it] as? El)?.local?.startsWith("bookmark") == false }?.let { e.kids[it] as El }
                if (next?.local == "p") {
                    val at = next.kids.indexOfFirst { it is El && it.local == "pPr" } + 1
                    next.kids.addAll(at, p!!.kids.filter { it is El && it.local != "pPr" }); e.kids.removeAt(i); continue
                }
                mark!!.kids.removeAll { it is El && (it.local == "del" || it.local == "moveFrom") }
            }
            i++
        }
    }

    override fun visible(doc: Tree, wish: Wish): List<String> {
        val styles = hiddenStyles(doc)
        return stories(doc).filter { it.local != "comments" || wish.keep }.map { root ->
            val used = if (root.local == "footnotes" || root.local == "endnotes") stories(doc).flatMap { usable(it, wish) }.toSet() else emptySet()
            buildString {
                fun go(e: El, para: Boolean) {
                    if (e.local in listOf("moveFrom", "del") && !wish.keep) return
                    if (e.local == "tr" && (on(e.first("trPr")?.first("hidden")) || (!wish.keep && e.first("trPr")?.first("del") != null))) return
                    if (e.local == "tc" && !wish.keep && e.first("tcPr")?.first("cellDel") != null) return
                    if ((e.local == "footnote" || e.local == "endnote") && e.attr("type") == null && e.local + e.attr("id") !in used) return
                    val p = if (e.local == "p") e.first("pPr")?.first("pStyle")?.attr("val") in styles else para
                    if (e.local == "r" && (isHidden(e, p, styles) || (!wish.keep && e.first("commentReference") != null))) return
                    if (e.local == "t" || e.local == "delText") append(e.text())
                    for (k in e.els) go(k, p)
                }
                go(root, false)
            }
        }.filter { it.isNotEmpty() }
    }
    private fun usable(root: El, wish: Wish): List<String> = buildList {
        fun go(e: El) { if (!wish.keep && e.local in listOf("del", "moveFrom")) return; if (e.local.endsWith("noteReference")) add(e.local.removeSuffix("Reference") + e.attr("id")); e.els.forEach(::go) }
        go(root)
    }

    companion object {
        private val FOLLOWED = setOf("styles", "settings", "fontTable", "font", "theme", "themeOverride", "numbering", "footnotes", "endnotes", "header", "footer", "image", "chart", "chartEx", "chartStyle", "chartColorStyle", "chartUserShapes", "diagramData", "diagramLayout", "diagramQuickStyle", "diagramColors", "diagramDrawing")
        private val NAMES = setOf("AUTHOR", "LASTSAVEDBY", "USERNAME")
        private val TIMES = setOf("CREATEDATE", "SAVEDATE", "PRINTDATE")
        private val GONE = NAMES + TIMES + setOf("FILENAME", "USERINITIALS", "USERADDRESS", "EDITTIME", "REVNUM", "TEMPLATE", "INFO", "DOCPROPERTY", "DOCVARIABLE", "TITLE", "SUBJECT", "KEYWORDS", "COMMENTS", "FILESIZE", "LINK", "INCLUDETEXT", "INCLUDEPICTURE", "IMPORT", "INCLUDE", "DATABASE", "DDE", "DDEAUTO", "MERGEFIELD", "PRIVATE", "XE", "TC", "TA", "RD", "MACROBUTTON", "ADDIN")
    }
}

internal fun quote(all: List<String>) = all.filter { it.isNotBlank() }.distinct().let { d -> d.take(6).joinToString("\n") { "“${it.trim().take(120)}”" } + if (d.size > 6) tr("\nand {0} more", d.size - 6) else "" }
