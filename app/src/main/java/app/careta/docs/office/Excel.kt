package app.careta.docs.office

import app.careta.core.listed
import app.careta.core.tr
import app.careta.docs.*

/** Excel: hidden sheets, rows and columns, pivot data, comments, links to other files and leftover words. */
class Excel : Cleaner {
    override fun follows(link: Link, wish: Wish) = link.kind in FOLLOWED || (wish.keep && link.kind in KEPT)

    private class Sheet(val name: String, val hidden: Boolean, val part: String, val root: El, val entry: El)
    private fun sheets(doc: Tree): List<Sheet> {
        val links = doc.links(doc.main).associateBy { it.id }
        return doc.tree(doc.main)!!.first("sheets")?.els.orEmpty().mapNotNull { s ->
            val l = s.attrs.entries.firstOrNull { ':' in it.key && s.attrNs(it.key).endsWith("/relationships") }?.value?.let(links::get) ?: return@mapNotNull null
            doc.tree(l.target)?.let { Sheet(s.attr("name") ?: "", s.attr("state") in listOf("hidden", "veryHidden"), l.target, it, s) }
        }
    }
    private fun yes(e: El, k: String) = e.attr(k) in listOf("1", "true")
    private fun column(ref: String) = ref.takeWhile { it.isLetter() }.uppercase().fold(0) { n, c -> n * 26 + (c - 'A' + 1) }
    private fun hiddenColumns(s: El) = s.first("cols")?.els.orEmpty().filter { yes(it, "hidden") }.map { (it.attr("min")?.toIntOrNull() ?: 0)..(it.attr("max")?.toIntOrNull() ?: 0) }
    private fun rows(s: El) = s.first("sheetData")?.els.orEmpty().filter { it.local == "row" }
    private fun hiddenCells(s: El): List<El> { val cols = hiddenColumns(s); return rows(s).flatMap { r -> r.els.filter { c -> c.local == "c" && (yes(r, "hidden") || cols.any { column(c.attr("r") ?: "") in it }) } } }
    private fun strings(doc: Tree) = doc.linked(doc.main, "sharedStrings").firstOrNull()?.second
    private fun words(si: El): String = buildString { fun go(e: El) { if (e.local == "rPh") return; if (e.local == "t") append(e.text()); e.els.forEach(::go) }; go(si) }
    private fun value(c: El, table: List<String>) = when (c.attr("t")) { "s" -> c.first("v")?.text()?.trim()?.toIntOrNull()?.let(table::getOrNull) ?: ""; "inlineStr" -> c.first("is")?.let(::words) ?: ""; else -> c.first("v")?.text() ?: "" }
    private fun table(doc: Tree) = strings(doc)?.els?.filter { it.local == "si" }?.map(::words) ?: emptyList()

    override fun scan(doc: Tree, out: MutableList<Finding>, people: MutableSet<String>): Ask? {
        val all = sheets(doc); val table = table(doc); val found = mutableListOf<String>()
        val hidden = all.filter { it.hidden }
        if (hidden.isNotEmpty()) { found += tr("hidden sheets"); out += Finding(Level.CRITICAL, if (hidden.size == 1) tr("1 hidden sheet") else tr("{0} hidden sheets", hidden.size), quote(hidden.map { s -> s.name + rows(s.root).flatMap { it.els }.map { value(it, table) }.filter(String::isNotBlank).take(6).joinToString(", ").let { if (it.isEmpty()) "" else ": $it" } })) }
        val cells = all.filter { !it.hidden }.flatMap { hiddenCells(it.root) }.map { value(it, table) }.filter(String::isNotBlank)
        if (cells.isNotEmpty()) { found += tr("hidden rows or columns"); out += Finding(Level.CRITICAL, tr("Hidden rows or columns"), quote(cells)) }
        val pivots = all.any { doc.linked(it.part, "pivotTable").isNotEmpty() } || doc.links(doc.main).any { it.kind == "pivotCacheDefinition" }
        if (pivots) {
            found += tr("pivot tables")
            val by = doc.linked(doc.main, "pivotCacheDefinition").mapNotNull { it.second.attr("refreshedBy") }.distinct(); people += by
            out += Finding(Level.CRITICAL, tr("All the data behind a pivot table"), tr("Even the rows it doesn’t show") + if (by.isEmpty()) "" else tr("\nLast updated by {0}", by.joinToString(", ")))
        }
        val comments = all.flatMap { doc.linked(it.part, "comments").map { c -> c.second } }
        val said = comments.flatMap { it.all("comment") }
        if (said.isNotEmpty()) {
            val who = (comments.flatMap { it.all("author") }.map { it.text().trim() }.filter { it.isNotEmpty() && !it.startsWith("tc=") } + doc.linked(doc.main, "person").flatMap { it.second.all("person") }.mapNotNull { it.attr("displayName") }).distinct(); people += who
            found += tr("comments"); out += Finding(Level.CRITICAL, if (said.size == 1) tr("1 comment") else tr("{0} comments", said.size), (if (who.isEmpty()) "" else tr("By {0}\n", who.joinToString(", "))) + quote(said.map(::words)))
        }
        val used = all.flatMap { rows(it.root).flatMap { r -> r.els } }.filter { it.attr("t") == "s" }.mapNotNull { it.first("v")?.text()?.trim()?.toIntOrNull() }.toSet()
        val left = table.filterIndexed { i, s -> i !in used && s.isNotBlank() }
        if (left.isNotEmpty()) out += Finding(Level.CRITICAL, tr("Deleted words still inside"), quote(left))
        val linked = doc.links(doc.main).count { it.kind == "externalLink" }
        if (linked > 0) out += Finding(Level.CRITICAL, tr("Data copied from other files"), quote(doc.linked(doc.main, "externalLink").flatMap { it.second.all("v").map { v -> v.text() } }).ifEmpty { tr("Links to {0} other files", linked) })
        val sources = doc.linked(doc.main, "connections").flatMap { it.second.all("connection") }.mapNotNull { it.all("dbPr").firstOrNull()?.attr("connection") ?: it.attr("sourceFile") ?: it.attr("name") }
        if (sources.isNotEmpty()) out += Finding(Level.WHO, tr("Connections to databases or files"), quote(sources))
        val names = doc.tree(doc.main)!!.all("definedName").filter { yes(it, "hidden") && it.attr("name")?.startsWith("_xlnm") == false }.map { "${it.attr("name")}: ${it.text()}" }
        if (names.isNotEmpty()) out += Finding(Level.MINOR, tr("Hidden names"), quote(names))
        if (found.isEmpty()) return null
        val freeze = hidden.isNotEmpty() || cells.isNotEmpty()
        return Ask(tr("This workbook has {0}", listed(found)), tr("Take them out"), if (freeze) tr("Formulas become plain values, so every result stays as it looks now.") else tr("What you see in the cells stays."), tr("Keep them"), if (said.isEmpty()) tr("Anyone can find them.") else tr("Comments get the made-up name. Anyone can find the rest."))
    }

    override fun prepare(doc: Tree, wish: Wish) = Unit

    override fun clean(doc: Tree, wish: Wish) {
        val main = doc.tree(doc.main)!!; val all = sheets(doc)
        val gone = if (wish.keep) emptyList() else all.filter { it.hidden }
        val stay = all - gone.toSet()
        val empty = if (wish.keep) emptyMap() else stay.associateWith { hiddenCells(it.root) }
        val freeze = gone.isNotEmpty() || empty.values.any { it.isNotEmpty() }
        val names = gone.map { it.name }
        fun lost(f: String) = Regex("\\[\\d+]").containsMatchIn(f) || "#REF!" in f || names.any { n -> f.contains("$n!", true) || f.contains("${n.replace("'", "''")}'!", true) } || (!wish.keep && f.contains("GETPIVOTDATA", true))

        // Sheets
        doc.dropped += gone.map { it.part }
        val order = all.mapIndexed { i, s -> i to stay.indexOf(s) }.toMap()
        main.first("sheets")!!.kids.removeAll { e -> gone.any { it.entry === e } }
        main.remove { it.local in listOf("externalReferences", "workbookProtection", "functionGroups") || (!wish.keep && it.local == "pivotCaches") || it.local in SLICERS }
        main.first("bookViews")?.els?.forEach { v -> for (k in listOf("activeTab", "firstSheet")) v.attr(k)?.toIntOrNull()?.let { v.set(k, "${(order[it] ?: 0).coerceAtLeast(0)}") } }
        main.first("definedNames")?.let { d ->
            d.kids.removeAll { n -> n is El && (lost(n.text()) || (yes(n, "hidden") && n.attr("name")?.startsWith("_xlnm") != true) || n.attr("name")?.startsWith("Slicer_") == true || n.attr("localSheetId")?.toIntOrNull()?.let { order[it] ?: -1 < 0 } == true) }
            d.els.forEach { n -> n.drop("comment"); n.attr("localSheetId")?.toIntOrNull()?.let { n.set("localSheetId", "${order[it]}") } }
            if (d.els.isEmpty()) main.remove { it === d }
        }

        // Cells
        for (s in stay) {
            val root = s.root; val blank = empty[s].orEmpty()
            rows(root).forEach { r -> r.kids.removeAll { c -> blank.any { it === c } } }
            val cells = rows(root).flatMap { it.els }.filter { it.local == "c" }
            val shared = cells.mapNotNull { it.first("f") }.filter { it.attr("t") == "shared" && lost(it.text()) }.mapNotNull { it.attr("si") }.toSet()
            for (c in cells) {
                val f = c.first("f") ?: continue
                if (!(freeze || lost(f.text()) || (f.attr("t") == "shared" && f.attr("si") in shared))) continue
                c.kids.remove(f); c.drop("cm")
                if (c.attr("t") == "str") { val t = c.first("v")?.text() ?: ""; c.kids.clear(); c.set("t", "inlineStr"); c.kids += c.make("is").also { i -> i.kids += c.make("t", "xml:space" to "preserve", text = t) } }
            }
            for (c in cells) if (c.attr("vm") != null) { c.drop("vm"); if (c.attr("t") == "e") { c.kids.clear(); c.drop("t"); wish.remains += tr("Pictures and live data placed inside cells were left out.") } }
            root.edit { e ->
                when {
                    e.local in listOf("protectedRanges", "scenarios", "dataConsolidate") || e.local in SLICERS -> null
                    e.local in listOf("legacyDrawing") && !wish.keep -> null
                    e.local in listOf("cfRule", "dataValidation", "sparkline") && e.all("formula").plus(e.all("formula1")).plus(e.all("formula2")).plus(e.all("f")).any { lost(it.text()) } -> null
                    e.local in listOf("conditionalFormatting", "dataValidations", "conditionalFormattings", "sparklines", "sparklineGroup", "sparklineGroups") && e.els.none { it.local != "sqref" && it.local != "extLst" && !it.local.startsWith("color") } -> null
                    e.local == "dataValidations" -> listOf(e.also { it.set("count", "${it.els.size}") })
                    e.local == "autoFilter" && blank.isNotEmpty() -> listOf(e.also { it.kids.clear() })
                    else -> listOf(e)
                }
            }
            root.all("sheetProtection").forEach { it.drop("algorithmName", "hashValue", "saltValue", "spinCount", "password") }
            // Tables that lost cells would no longer match their own description.
            for ((name, t) in doc.linked(s.part, "table")) {
                t.drop("connectionId", "tableType", "insertRow", "comment"); t.all("tableColumn").forEach { it.drop("queryTableFieldId", "uniqueName") }
                if (freeze) t.remove { it.local in listOf("calculatedColumnFormula", "totalsRowFormula") } else t.walk { e -> e.kids.removeAll { it is El && it.local.endsWith("Formula") && lost(it.text()) } }
                if (blank.isNotEmpty()) { t.all("autoFilter").forEach { it.kids.clear() }; if (blank.any { inside(it.attr("r") ?: "", t.attr("ref") ?: "") }) doc.dropped += name }
            }
            root.remove { p -> p.local == "tablePart" && p.attrs.values.any { id -> doc.links(s.part).any { it.id == id && it.target in doc.dropped } } }
            root.first("tableParts")?.let { p -> if (p.els.isEmpty()) root.remove { it === p } else if (p.attr("count") != null) p.set("count", "${p.els.size}") }
            for (l in doc.links(s.part)) if (!wish.keep && l.kind == "vmlDrawing" && root.first("legacyDrawingHF")?.attrs?.values?.contains(l.id) != true) doc.unlinked += s.part to l.id

            for ((dn, d) in doc.linked(s.part, "drawing")) {
                d.kids.removeAll { a -> a is El && (a.all("slicer") + a.all("timeslicer")).isNotEmpty() }
                for ((_, c) in doc.linked(dn, "chart")) { if (!wish.keep) c.remove { it.local in listOf("pivotSource", "pivotFmts") }; loosen(c, blank.isNotEmpty(), ::lost) }
            }
            for ((_, c) in doc.linked(s.part, "comments")) {
                val old = c.all("author").map { it.text().trim() }
                c.first("authors")?.let { a -> a.kids.clear(); a.kids += a.make("author", text = wish.name) }
                c.all("comment").forEach { m -> m.set("authorId", "0"); m.all("t").firstOrNull()?.let { t -> val x = t.text(); old.firstOrNull { it.isNotEmpty() && x.startsWith("$it:") }?.let { o -> t.kids.clear(); t.kids += wish.name + x.substring(o.length) } } }
            }
        }
        for ((_, p) in doc.linked(doc.main, "pivotCacheDefinition")) { p.drop("refreshedDate", "refreshedDateIso"); if (p.attr("refreshedBy") != null) p.set("refreshedBy", wish.name) }
        doc.linked(doc.main, "sheetMetadata").forEach { (_, m) -> m.remove { it.local == "valueMetadata" || (it.local == "metadataType" && it.attr("name") == "XLRICHVALUE") || (it.local == "futureMetadata" && it.attr("name") == "XLRICHVALUE") } }

        // Only the words some cell still shows, in a new order.
        strings(doc)?.let { t ->
            val old = t.els.filter { it.local == "si" }; val fresh = LinkedHashMap<Int, Int>()
            for (s in stay) for (c in rows(s.root).flatMap { it.els }) if (c.attr("t") == "s") c.first("v")?.let { v -> val i = v.text().trim().toInt(); val n = fresh.getOrPut(i) { fresh.size }; v.kids.clear(); v.kids += "$n" }
            t.kids.clear(); fresh.keys.forEach { t.kids += old[it] }; t.drop("count", "uniqueCount")
        }
    }

    private fun inside(cell: String, area: String): Boolean {
        val (a, b) = area.split(':').let { it.first() to it.last() }
        fun row(r: String) = r.dropWhile { it.isLetter() }.toIntOrNull() ?: 0
        return column(cell) in column(a)..column(b) && row(cell) in row(a)..row(b)
    }

    /** Charts keep a copy of their numbers. Where the cells are gone, the chart keeps that and forgets the cells. */
    private fun loosen(chart: El, all: Boolean, lost: (String) -> Boolean) {
        chart.edit { e ->
            val f = e.first("f")?.text()
            if (f == null || !(all || lost(f))) return@edit listOf(e)
            when (e.local) {
                "numRef", "strRef" -> { val lit = e.make(if (e.local == "numRef") "numLit" else "strLit"); e.first(if (e.local == "numRef") "numCache" else "strCache")?.let { lit.kids.addAll(it.els.filter { k -> k.local != "extLst" }) }; listOf(lit) }
                "multiLvlStrRef" -> listOf(e.make("strLit").also { l -> e.first("multiLvlStrCache")?.let { c -> l.kids.addAll(c.els.filter { it.local == "ptCount" }); l.kids.addAll(c.first("lvl")?.els?.filter { it.local == "pt" }.orEmpty()) } })
                else -> listOf(e)
            }
        }
        // A name can't be a list: a series takes plain words, a title takes rich ones.
        chart.walk { e ->
            if (e.local != "tx") return@walk
            val lit = e.first("strLit") ?: return@walk
            val text = lit.all("v").joinToString(" ") { it.text() }; e.kids.clear()
            // Which one it was shows in what surrounds it, so both are tried by the caller's parent below.
            e.kids += e.make("v", text = text)
        }
        chart.walk { t ->
            if (t.local != "title") return@walk
            val tx = t.first("tx") ?: return@walk; val v = tx.first("v") ?: return@walk
            val a = "http://schemas.openxmlformats.org/drawingml/2006/main"
            tx.kids.clear(); tx.kids += tx.make("rich").also { r -> r.kids += El("a:bodyPr", a, linkedMapOf("xmlns:a" to a)); r.kids += El("a:p", a, linkedMapOf("xmlns:a" to a), mutableListOf(El("a:r", a, kids = mutableListOf(El("a:t", a, kids = mutableListOf(v.text())))))) }
        }
    }

    override fun visible(doc: Tree, wish: Wish): List<String> {
        val table = table(doc)
        return sheets(doc).filter { wish.keep || !it.hidden }.map { s ->
            val hidden = if (wish.keep) emptySet() else hiddenCells(s.root).mapTo(HashSet()) { it.attr("r") }
            s.name + "\n" + rows(s.root).flatMap { it.els }.filter { it.local == "c" && it.attr("r") !in hidden && !(it.attr("vm") != null && it.attr("t") == "e") }.map { it.attr("r") to value(it, table) }.filter { it.second.isNotEmpty() }.joinToString("\n") { "${it.first}=${it.second}" }
        }
    }

    private companion object {
        val SLICERS = setOf("slicerCaches", "slicerList", "timelineCacheRefs", "timelineRefs", "slicerCachePivotTables", "pivotCacheDefinition14")
        val FOLLOWED = setOf("worksheet", "chartsheet", "sharedStrings", "styles", "theme", "themeOverride", "drawing", "chart", "chartEx", "chartStyle", "chartColorStyle", "chartUserShapes", "image", "table", "vmlDrawing", "sheetMetadata", "diagramData", "diagramLayout", "diagramQuickStyle", "diagramColors", "diagramDrawing")
        val KEPT = setOf("comments", "pivotTable", "pivotCacheDefinition", "pivotCacheRecords")
    }
}
