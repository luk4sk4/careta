package app.careta.docs.office

import app.careta.core.listed
import app.careta.core.tr
import app.careta.docs.*
import java.util.UUID

/** PowerPoint: notes, hidden slides, things beside the slide, and comments. */
class Slides : Cleaner {
    override fun follows(link: Link, wish: Wish) = link.kind in FOLLOWED || (wish.keep && link.kind in KEPT)

    /** Slides in the order they are shown. */
    private fun slides(doc: Tree): List<Pair<String, El>> {
        val main = doc.tree(doc.main)!!; val links = doc.links(doc.main).associateBy { it.id }
        return main.all("sldId").filter { it.ns == main.ns }.mapNotNull { s -> s.attrs.entries.firstOrNull { ':' in it.key && s.attrNs(it.key).endsWith("/relationships") }?.value?.let(links::get)?.target?.let { t -> doc.tree(t)?.let { t to it } } }
    }
    private fun isHidden(slide: El) = slide.attr("show") in listOf("0", "false")

    /** Shapes nobody sees: switched off, or wholly outside the slide. */
    private fun unseen(doc: Tree, slide: El): List<El> {
        val size = doc.tree(doc.main)!!.first("sldSz"); val w = size?.attr("cx")?.toLongOrNull() ?: 9144000; val h = size?.attr("cy")?.toLongOrNull() ?: 6858000
        val tree = slide.first("cSld")?.first("spTree") ?: return emptyList()
        fun off(s: El): Boolean {
            if (s.els.firstOrNull { it.local.startsWith("nv") }?.first("cNvPr")?.attr("hidden") in listOf("1", "true")) return true
            val x = (s.first("spPr") ?: s.first("grpSpPr") ?: s).first("xfrm") ?: return false
            val at = x.first("off") ?: return false; val ext = x.first("ext") ?: return false
            val l = at.attr("x")?.toLongOrNull() ?: return false; val t = at.attr("y")?.toLongOrNull() ?: return false; val cx = ext.attr("cx")?.toLongOrNull() ?: 0; val cy = ext.attr("cy")?.toLongOrNull() ?: 0
            return l + cx <= 0 || t + cy <= 0 || l >= w || t >= h
        }
        return buildList { fun go(e: El) { for (k in e.els) if (k.local in SHAPES) { if (off(k)) add(k) else if (k.local == "grpSp") k.els.filter { it.local in SHAPES && it.els.firstOrNull { n -> n.local.startsWith("nv") }?.first("cNvPr")?.attr("hidden") in listOf("1", "true") }.let(::addAll) } else if (k.local == "AlternateContent") k.els.forEach(::go) }; go(tree) }
    }
    private fun words(e: El) = e.all("t").joinToString(" ") { it.text() }.trim()
    private fun notes(doc: Tree, slide: String) = doc.linked(slide, "notesSlide").flatMap { (_, n) -> n.all("sp").filter { s -> s.all("ph").none { it.attr("type") in listOf("sldNum", "sldImg", "dt", "hdr", "ftr") } }.map(::words) }.filter { it.isNotEmpty() }

    override fun scan(doc: Tree, out: MutableList<Finding>, people: MutableSet<String>): Ask? {
        val all = slides(doc); val found = mutableListOf<String>()
        val hidden = all.filter { isHidden(it.second) }
        if (hidden.isNotEmpty()) { found += tr("hidden slides"); out += Finding(Level.CRITICAL, if (hidden.size == 1) tr("1 hidden slide") else tr("{0} hidden slides", hidden.size), quote(hidden.map { words(it.second) }).ifEmpty { tr("Without words") }) }
        val notes = all.flatMap { notes(doc, it.first) }
        if (notes.isNotEmpty()) { found += tr("speaker notes"); out += Finding(Level.CRITICAL, tr("Speaker notes"), quote(notes)) }
        val off = all.filter { !isHidden(it.second) }.flatMap { unseen(doc, it.second) }
        if (off.isNotEmpty()) { found += tr("things nobody sees"); out += Finding(Level.CRITICAL, if (off.size == 1) tr("Something beside a slide, or switched off") else tr("{0} things beside the slides, or switched off", off.size), quote(off.map(::words)).ifEmpty { tr("Without words") }) }
        val authors = doc.linked(doc.main, "commentAuthors").flatMap { it.second.all("cmAuthor") } + doc.linked(doc.main, "authors").flatMap { it.second.all("author") }
        val comments = all.flatMap { (n, _) -> doc.linked(n, "comments").flatMap { it.second.all("cm") } }
        val who = authors.mapNotNull { it.attr("name") }.distinct(); people += who
        if (comments.isNotEmpty()) { found += tr("comments"); out += Finding(Level.CRITICAL, if (comments.size == 1) tr("1 comment") else tr("{0} comments", comments.size), tr("By {0}\n", who.joinToString(", ")) + quote(comments.map { c -> (c.first("text")?.text() ?: words(c)).trim() })) } else if (who.isNotEmpty()) out += Finding(Level.WHO, tr("People who left comments"), who.joinToString("\n"))
        val parts = doc.tree(doc.main)!!.all("section").mapNotNull { it.attr("name") }
        if (parts.isNotEmpty()) out += Finding(Level.MINOR, tr("Section names"), quote(parts))
        if (found.isEmpty()) return null
        return Ask(tr("This presentation has {0}", listed(found)), tr("Take them out"), tr("Only what people see on the slides stays."), tr("Keep them"), if (comments.isEmpty()) tr("Anyone can find them.") else tr("Comments get the made-up name and dates. Anyone can find the rest."))
    }

    override fun prepare(doc: Tree, wish: Wish) = Unit

    override fun clean(doc: Tree, wish: Wish) {
        val main = doc.tree(doc.main)!!
        main.remove { it.local == "custShowLst" }
        doc.linked(doc.main, "presProps").forEach { it.second.remove { e -> e.local == "custShow" } }
        if (wish.keep) return sign(doc, wish)
        val hidden = slides(doc).filter { isHidden(it.second) }.map { it.first }
        val gone = doc.links(doc.main).filter { it.target in hidden }.map { it.id }
        doc.dropped += hidden
        main.remove { it.local == "sldId" && it.attrs.any { (k, v) -> ':' in k && v in gone } }
        for (k in listOf("notesMasterIdLst", "handoutMasterIdLst")) main.remove { it.local == k }
        for ((_, s) in slides(doc)) {
            val off = unseen(doc, s); if (off.isEmpty()) continue
            val ids = off.flatMap { it.all("cNvPr") }.mapNotNull { it.attr("id") }.toSet()
            s.remove { e -> off.any { it === e } }
            // Animations of something that is gone break the file.
            if (s.first("timing")?.all("spTgt")?.any { it.attr("spid") in ids } == true) s.remove { it.local == "timing" }
        }
        for ((_, s) in slides(doc)) if (s.first("timing")?.all("cMediaNode")?.isNotEmpty() == true) s.remove { it.local == "timing" }
    }

    private fun sign(doc: Tree, wish: Wish) {
        for ((_, a) in doc.linked(doc.main, "commentAuthors")) a.all("cmAuthor").forEach { it.set("name", wish.name); it.set("initials", wish.initials); it.remove { e -> e.local == "extLst" } }
        val ids = HashMap<String, String>()
        for ((_, a) in doc.linked(doc.main, "authors")) a.all("author").forEach { e ->
            e.set("name", wish.name); e.set("initials", wish.initials); e.set("userId", wish.name); e.set("providerId", "None")
            e.attr("id")?.let { old -> val new = "{${UUID.randomUUID().toString().uppercase()}}"; ids[old] = new; e.set("id", new) }
        }
        for ((n, s) in slides(doc)) {
            for ((_, c) in doc.linked(n, "comments")) c.walk { e ->
                for (k in listOf("dt", "created")) if (e.attr(k) != null) wish.date?.let { e.set(k, it.removeSuffix("Z") + ".000") } ?: if (k == "dt") e.drop(k) else e.set(k, "2000-01-01T00:00:00.000")
                e.attr("authorId")?.let { ids[it] }?.let { e.set("authorId", it) }
            }
            if (s.first("timing")?.all("cMediaNode")?.isNotEmpty() == true) s.remove { it.local == "timing" }
        }
    }

    override fun visible(doc: Tree, wish: Wish) = slides(doc).filter { wish.keep || !isHidden(it.second) }.map { (n, s) ->
        val off = if (wish.keep) emptyList() else unseen(doc, s)
        buildString {
            fun go(e: El) { if (off.any { it === e }) return; if (e.local == "t") append(e.text()).append('\n'); e.els.forEach(::go) }
            go(s); if (wish.keep) notes(doc, n).forEach(::append)
        }
    }

    private companion object {
        val SHAPES = setOf("sp", "pic", "graphicFrame", "grpSp", "cxnSp")
        val FOLLOWED = setOf("slide", "slideLayout", "slideMaster", "theme", "themeOverride", "image", "chart", "chartEx", "chartStyle", "chartColorStyle", "chartUserShapes", "diagramData", "diagramLayout", "diagramQuickStyle", "diagramColors", "diagramDrawing", "tableStyles", "presProps", "font")
        val KEPT = setOf("notesSlide", "notesMaster", "comments", "commentAuthors", "authors")
    }
}
