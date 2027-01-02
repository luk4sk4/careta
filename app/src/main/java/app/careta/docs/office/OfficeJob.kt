package app.careta.docs.office

import app.careta.core.spoken
import app.careta.core.tr
import androidx.exifinterface.media.ExifInterface
import app.careta.docs.*
import app.careta.media.NotSafe
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.zip.ZipException

enum class OfficeKind(val program: String, val main: String) { WORD("Microsoft Office Word", "wordprocessingml"), EXCEL("Microsoft Excel", "spreadsheetml"), SLIDES("Microsoft Office PowerPoint", "presentationml") }

/** What to do with the things only the person can decide about, and who the copy is from. */
class Wish(val who: Author?, val keep: Boolean, val fileName: String) {
    /** What the person should still know about the copy. */
    val remains = LinkedHashSet<String>()
    val name get() = who?.name ?: "Author"
    val initials get() = name.split(' ', '-').mapNotNull { it.firstOrNull()?.uppercase() }.joinToString("").take(3)
    val date: String? get() = (who?.modified ?: who?.created)?.let(::stamp)
    companion object { fun stamp(t: ZonedDateTime): String = t.withZoneSameInstant(ZoneOffset.UTC).truncatedTo(ChronoUnit.SECONDS).format(DateTimeFormatter.ISO_INSTANT) }
}

/** The rules for one kind of Office file. */
interface Cleaner {
    /** Adds what this kind of file can hide, and returns what to ask, if anything. */
    fun scan(doc: Tree, out: MutableList<Finding>, people: MutableSet<String>): Ask?
    /** Puts other words where the file prints its author, its name or its dates by itself. */
    fun prepare(doc: Tree, wish: Wish)
    /** Changes the parts before they are copied. */
    fun clean(doc: Tree, wish: Wish)
    /** Links that are followed. Whatever nothing links to is not copied. */
    fun follows(link: Link, wish: Wish): Boolean
    /** Every piece of text a reader sees, in order. */
    fun visible(doc: Tree, wish: Wish): List<String>
}

/** An Office file with its parts read into trees, which can be changed. */
class Tree(val pack: Package) {
    private val trees = HashMap<String, El>()
    val dropped = HashSet<String>()
    /** Links that no longer count: the part they are in, and their id. */
    val unlinked = HashSet<Pair<String, String>>()

    val main = pack.links("").firstOrNull { it.kind == "officeDocument" }?.target ?: throw IOException("Not an Office file")
    val kind = pack.kind(main).let { k ->
        if ("macroEnabled" in k || pack.parts.keys.any { it.endsWith("vbaProject.bin", true) }) throw NotSafe(tr("This file has macros, small programs inside it. Careta doesn’t copy those. Save it without macros first."))
        OfficeKind.entries.firstOrNull { it.main in k } ?: throw NotSafe(tr("Careta can’t read this kind of Office file."))
    }

    fun tree(name: String): El? = trees[name] ?: pack.part(name)?.let { if (name.endsWith(".vml", true)) Xml.parse(String(it).replace(Regex("<br\\s*>"), "<br/>").toByteArray()) else Xml.parse(it) }?.also { trees[name] = it }
    fun links(name: String) = pack.links(name).filter { (name to it.id) !in unlinked }
    fun linked(from: String, kind: String) = links(from).filter { it.kind == kind && !it.outside && it.target !in dropped }.mapNotNull { l -> tree(l.target)?.let { l.target to it } }

    /** Every XML part that can be reached, with its name. */
    fun reach(follow: (Link) -> Boolean): List<String> {
        val seen = LinkedHashSet<String>(); val todo = ArrayDeque(listOf(main))
        while (todo.isNotEmpty()) {
            val n = todo.removeFirst()
            if (n in dropped || pack.part(n) == null || !seen.add(n)) continue
            links(n).filter { !it.outside && follow(it) }.forEach { todo += it.target }
        }
        return seen.toList()
    }
}

/** Reads one Office file and makes copies of it. */
class OfficeJob(private val file: File, private val work: File, private val step: (Float) -> Unit = {}) {
    private fun cleaner(k: OfficeKind): Cleaner = when (k) { OfficeKind.WORD -> Word(); OfficeKind.EXCEL -> Excel(); OfficeKind.SLIDES -> Slides() }

    fun scan(): Report = guarded {
        val doc = Tree(Package.open(file)); step(.3f)
        val out = mutableListOf<Finding>(); val people = LinkedHashSet<String>()
        val ask = cleaner(doc.kind).scan(doc, out, people); step(.6f)
        var created: LocalDateTime? = null; var modified: LocalDateTime? = null
        val props = properties(doc)
        fun list(l: Collection<String>) = l.distinct().take(6).joinToString("\n") + if (l.distinct().size > 6) tr("\nand {0} more", l.distinct().size - 6) else ""

        val writers = listOfNotNull(props["creator"], props["lastModifiedBy"], props["Manager"]).distinct()
        people += writers
        if (writers.isNotEmpty()) out += Finding(Level.WHO, tr("Author"), list(writers), brief = true)
        props["Company"]?.let { out += Finding(Level.WHO, tr("Company"), it, brief = true); people += it }
        val titles = listOf("title", "subject", "keywords", "description", "category", "contentStatus").mapNotNull { props[it] }
        if (titles.isNotEmpty()) out += Finding(Level.WHO, tr("Title"), list(titles), brief = true)
        fun date(k: String) = props[k]?.let { runCatching { ZonedDateTime.parse(it).withZoneSameInstant(java.time.ZoneId.systemDefault()).toLocalDateTime() }.getOrNull() }
        created = date("created"); modified = date("modified")
        val shown = spoken("d MMMM yyyy, HH:mm")
        val times = listOfNotNull(created?.let { tr("Created {0}", it.format(shown)) }, modified?.takeIf { it != created }?.let { tr("Changed {0}", it.format(shown)) }, date("lastPrinted")?.let { tr("Printed {0}", it.format(shown)) }, props["TotalTime"]?.toIntOrNull()?.takeIf { it > 0 }?.let { tr("Edited for {0}", if (it < 120) tr("{0} minutes", it) else tr("{0} hours", it / 60)) })
        if (times.isNotEmpty()) out += Finding(Level.WHO, tr("Date"), times.joinToString("\n"), brief = true)
        val custom = props.filterKeys { it.startsWith("custom:") }
        if (custom.isNotEmpty()) out += Finding(Level.WHO, tr("Extra properties"), list(custom.map { "${it.key.substring(7)}: ${it.value}" }))

        val places = LinkedHashSet<String>(); val cameras = LinkedHashSet<String>()
        for ((n, b) in doc.pack.parts) if (Pictures.kind(b) == Pictures.Kind.JPEG) runCatching {
            val e = ExifInterface(ByteArrayInputStream(b))
            e.latLong?.let { places += "%.4f, %.4f".format(Locale.ROOT, it[0], it[1]) }
            listOfNotNull(e.getAttribute(ExifInterface.TAG_MAKE), e.getAttribute(ExifInterface.TAG_MODEL), e.getAttribute(ExifInterface.TAG_ARTIST)).joinToString(" ").trim().takeIf { it.isNotEmpty() }?.let(cameras::add)
        }
        if (places.isNotEmpty()) out += Finding(Level.WHO, tr("Where photos were taken"), list(places))
        if (cameras.isNotEmpty()) out += Finding(Level.WHO, tr("What took the photos"), list(cameras))
        var cropped = 0; val paths = LinkedHashSet<String>()
        for ((n, _) in doc.pack.parts) if (n.endsWith(".xml") && !n.startsWith("docProps") && !n.startsWith("customXml")) doc.tree(n)?.walk { e ->
            if (e.local == "srcRect" && cuts(e) != null) cropped++
            if (e.local == "docPr" || e.local == "cNvPr") listOfNotNull(e.attr("descr"), e.attr("name")).filter { isPath(it) && !Regex("(?i)(image|picture|imagen)\\d*\\.\\w+").matches(it) }.forEach(paths::add)
            if (e.local == "absPath") e.attr("url")?.let(paths::add)
        }
        for ((n, _) in doc.pack.parts) if (n.endsWith(".rels")) runCatching { Xml.parse(doc.pack.parts.getValue(n)).els.filter { it.attr("TargetMode") == "External" }.mapNotNull { it.attr("Target") }.filter { !WEB.containsMatchIn(it) }.forEach { paths += java.net.URLDecoder.decode(it, "UTF-8") } }
        if (cropped > 0) out += Finding(Level.CRITICAL, tr("Cropped pictures"), if (cropped == 1) tr("1 picture is cropped, but the whole picture is inside") else tr("{0} pictures are cropped, but the whole picture is inside", cropped))
        if (paths.isNotEmpty()) out += Finding(Level.WHO, tr("Folders and files on your computer"), list(paths))
        val away = doc.pack.parts.keys.filter { it.endsWith(".rels") }.flatMap { n -> runCatching { Xml.parse(doc.pack.parts.getValue(n)).els.filter { it.attr("TargetMode") == "External" && it.attr("Type")?.endsWith("/image") == true }.mapNotNull { it.attr("Target") } }.getOrDefault(emptyList()) }.filter { WEB.containsMatchIn(it) }
        if (away.isNotEmpty()) out += Finding(Level.WHO, tr("Pictures loaded from the internet"), tr("They tell their owner when someone opens the file\n") + list(away))
        val books = doc.pack.parts.keys.count { it.contains("/embeddings/", true) }
        if (books > 0) out += Finding(Level.CRITICAL, if (books == 1) tr("A whole file inside") else tr("{0} whole files inside", books), tr("Charts and pasted objects can carry the complete original. The copy keeps only what’s shown."))
        if (doc.pack.parts.keys.any { it.contains("/media/", true) && it.substringAfterLast('.').lowercase() in MOVIES }) out += Finding(Level.MINOR, tr("Video or sound"), tr("Careta can’t clean these yet, so the copy leaves them out"))
        props["Application"]?.let { out += Finding(Level.MINOR, tr("Program"), it + (props["AppVersion"]?.let { v -> " $v" } ?: "") + (props["Template"]?.let { t -> "\n" + tr("Template: {0}", t) } ?: ""), brief = true) }
        if (doc.pack.parts.keys.any { it.startsWith("customXml/") }) out += Finding(Level.MINOR, tr("Private data of a program"), tr("Left inside by the app or the company that made it"))
        step(1f)
        Report(out.sortedBy { it.level }, created, modified, ask, doc.pack.parts.keys.any { it.startsWith("_xmlsignatures") }, people.filterTo(LinkedHashSet()) { it.isNotBlank() })
    }

    fun make(who: Author?, keep: Boolean, fileName: String): Made = guarded {
        val doc = Tree(Package.open(file)); val clean = cleaner(doc.kind); val wish = Wish(who, keep, fileName)
        val props = properties(doc); step(.2f)
        clean.prepare(doc, wish)
        val before = clean.visible(doc, wish)
        clean.clean(doc, wish); step(.4f)
        val remains = wish.remains
        val names = doc.reach { clean.follows(it, wish) }
        val out = LinkedHashMap<String, ByteArray>(); val kinds = LinkedHashMap<String, String>()
        val pictures = names.filter { doc.pack.kind(it).startsWith("image/") }
        // Pictures get plain numbers: their old names can come from the original file.
        val renamed = pictures.withIndex().associate { (i, n) -> n to n.substringBeforeLast('/', "") + "/image${i + 1}.${n.substringAfterLast('.').lowercase()}" }.toMutableMap()
        var number = pictures.size
        for (n in names) {
            val kind = doc.pack.kind(n)
            if (kind.startsWith("image/")) continue
            if (isFont(n)) { out[n] = doc.pack.part(n)!!; kinds[n] = kind; continue }
            if (!isXml(n)) throw NotSafe(tr("This file holds something Careta doesn’t know: {0}", n.substringAfterLast('/')))
            val tree = doc.tree(n)!!
            val links = doc.links(n)
            val kept = LinkedHashMap<String, Link>()
            for (l in links) if (l.outside) { if (l.kind == "image") remains += tr("Pictures loaded from another place were left out."); if (l.kind == "hyperlink" && WEB.containsMatchIn(l.target)) kept[l.id] = l } else if (clean.follows(l, wish) && l.target in names) kept[l.id] = l
            crop(doc, tree, kept) { bytes, like -> val name = like.substringBeforeLast('/') + "/image${++number}.${like.substringAfterLast('.').lowercase()}"; out[name] = bytes; kinds[name] = doc.pack.kind(like); renamed[name] = name; name }.let { if (it) remains += tr("A cropped picture is still whole inside, because Careta can’t cut that kind.") }
            tidy(tree, kept.keys)
            out[n] = Xml.write(tree); kinds[n] = if (n == doc.main) MAIN.getValue(doc.kind) else kind
            val used = kept.values.filter { l -> l.outside || l.kind != "image" || usedIds(tree).contains(l.id) }
            if (used.isNotEmpty()) {
                val dir = n.substringBeforeLast('/', "")
                out["$dir/_rels/${n.substringAfterLast('/')}.rels"] = rels(used.map { l -> Link(l.id, l.type, if (l.outside) l.target else "/" + (renamed[l.target] ?: l.target), l.outside) })
            }
        }
        val linked = out.filterKeys { it.endsWith(".rels") }.values.flatMap { Xml.parse(it).els.mapNotNull { r -> r.attr("Target") } }.toSet()
        for (n in pictures) if ("/" + renamed.getValue(n) in linked) {
            val name = renamed.getValue(n)
            out[name] = runCatching { Pictures.clean(doc.pack.part(n)!!) }.getOrNull() ?: throw NotSafe(tr("It holds a picture Careta can’t clean ({0}).", n.substringAfterLast('.').uppercase()))
            kinds[name] = doc.pack.kind(n)
        }
        step(.7f)
        val top = mutableListOf(Link("rId1", doc.pack.links("").first { it.kind == "officeDocument" }.type, doc.main, false))
        if (who != null) {
            out["docProps/core.xml"] = core(who); kinds["docProps/core.xml"] = "application/vnd.openxmlformats-package.core-properties+xml"
            out["docProps/app.xml"] = app(doc.kind); kinds["docProps/app.xml"] = "application/vnd.openxmlformats-officedocument.extended-properties+xml"
            top += Link("rId2", "http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties", "docProps/core.xml", false)
            top += Link("rId3", "http://schemas.openxmlformats.org/officeDocument/2006/relationships/extended-properties", "docProps/app.xml", false)
        }
        val all = LinkedHashMap<String, ByteArray>()
        all["[Content_Types].xml"] = types(kinds); all["_rels/.rels"] = rels(top); all += out
        val copy = File(work, "copy." + when (doc.kind) { OfficeKind.WORD -> "docx"; OfficeKind.EXCEL -> "xlsx"; OfficeKind.SLIDES -> "pptx" })
        Package.write(copy, all); step(.8f)
        if (doc.pack.parts.keys.any { it.contains("/media/", true) && it.substringAfterLast('.').lowercase() in MOVIES }) remains += tr("Videos and sounds were left out.")
        remains += OfficeCheck.check(copy, clean, wish, before, secrets(props), people(props), who); step(1f)
        Made(copy, remains.toList())
    }

    // Pieces every kind shares

    /** Cuts cropped pictures for real. True when one couldn't be cut. */
    private fun crop(doc: Tree, tree: El, kept: MutableMap<String, Link>, add: (ByteArray, String) -> String): Boolean {
        var whole = false; val made = HashMap<String, String>()
        tree.walk { fill ->
            val rect = fill.first("srcRect") ?: return@walk
            val c = cuts(rect) ?: return@walk
            val blip = fill.first("blip") ?: return@walk
            val id = blip.attrs.keys.firstOrNull { it.endsWith(":embed") }?.let(blip.attrs::get) ?: return@walk
            val link = kept[id] ?: return@walk
            val key = "$id ${c.joinToString()}"
            val new = made[key] ?: run {
                val bytes = Pictures.crop(doc.pack.part(link.target) ?: return@walk, c[0].coerceAtLeast(0f), c[1].coerceAtLeast(0f), c[2].coerceAtLeast(0f), c[3].coerceAtLeast(0f))
                if (bytes == null) { whole = true; return@walk }
                var n = 1; while ("rIdP$n" in kept) n++
                val name = add(bytes, link.target)
                kept["rIdP$n"] = Link("rIdP$n", link.type, name, false); made[key] = "rIdP$n"; "rIdP$n"
            }
            blip.set("embed", new)
            // Another version of the same picture, such as a vector one, would still be whole.
            blip.remove { it.local == "extLst" }
            // What is left of the crop is the padding, where the frame is larger than the picture.
            val left = listOf("l", "t", "r", "b").mapIndexed { i, k -> k to c[i] }.filter { it.second < 0 }
            rect.attrs.clear()
            for ((k, v) in left) { val other = when (k) { "l", "r" -> 1 - c[0].coerceAtLeast(0f) - c[2].coerceAtLeast(0f); else -> 1 - c[1].coerceAtLeast(0f) - c[3].coerceAtLeast(0f) }; rect.attrs[k] = "${(v / other * 100000).toInt()}" }
        }
        return whole
    }

    /** How much of each side is cut, or null if nothing is. */
    private fun cuts(r: El): List<Float>? = listOf("l", "t", "r", "b").map { k -> r.attr(k)?.let { if (it.endsWith("%")) it.dropLast(1).toFloatOrNull()?.div(100) else it.toFloatOrNull()?.div(100000) } ?: 0f }.takeIf { c -> c.any { it > 0.003f } && c[0].coerceAtLeast(0f) + c[2].coerceAtLeast(0f) < .99f && c[1].coerceAtLeast(0f) + c[3].coerceAtLeast(0f) < .99f }

    private fun usedIds(e: El): Set<String> = buildSet { e.walk { x -> for ((k, v) in x.attrs) if (isLink(x, k)) add(v) } }
    /** The people and companies the original names, to look for in the words of the copy. */
    private fun people(p: Map<String, String>) = listOf("creator", "lastModifiedBy", "Manager", "Company").mapNotNullTo(HashSet()) { p[it] }

    /** What every part loses: edit numbers, private corners of programs, file paths in picture names, and pointers to parts left behind. */
    private fun tidy(root: El, ids: Set<String>) {
        root.edit { e ->
            if (e !== root && e.ns.isNotEmpty() && FAMILIES.none { e.ns.startsWith(it) }) return@edit null
            if (e.local in LEFT || e.local.startsWith("filtered") || (e.local == "Choice" && e.all("contentPart").isNotEmpty()) || (e.local == "ext" && e.attr("uri")?.uppercase() in EXTRAS)) return@edit null
            for (k in e.attrs.keys.toList()) if (isLink(e, k) && e.attrs[k]!!.isNotEmpty() && e.attrs[k] !in ids) {
                if (e.local in listOf("hyperlink", "pageSetup", "blip", "imagedata", "fill", "stroke", "background", "worksheetSource")) e.attrs.remove(k) else return@edit null
            }
            if (e.local == "blip" && e.attrs.keys.none { isLink(e, it) } && e.els.isEmpty()) return@edit listOf(e)
            listOf(e)
        }
        // An extension list, or a choice between versions, that lost everything inside.
        root.edit { e -> if ((e.local == "extLst" || e.local == "ext" && e.attr("uri") != null || e.local == "Choice") && e.els.isEmpty()) null else if (e.local == "AlternateContent" && e.first("Choice") == null) (e.first("Fallback")?.kids ?: emptyList()) else listOf(e) }
        root.walk { e ->
            e.attrs.keys.removeAll { k -> !k.startsWith("xmlns") && (k.substringAfter(':') in MARKS || k.substringAfter(':').startsWith("rsid") || (':' in k && e.attrNs(k).let { n -> n.isNotEmpty() && (FAMILIES.none { n.startsWith(it) } || n.contains("/spreadsheetml/") && n.contains("/revision")) })) }
            if (e.local == "docPr" || e.local == "cNvPr") { if (e.attr("name")?.let(::isPath) == true) e.set("name", "Picture ${e.attr("id") ?: 1}"); for (k in listOf("descr", "title")) if (e.attr(k)?.let(::isPath) == true) e.drop(k) }
            if (e.local == "shape" || e.local == "imagedata") for (k in listOf("alt", "title")) if (e.attr(k)?.let(::isPath) == true) e.drop(k)
        }
        // Programs refuse a file that says it can skip a family it never names.
        root.attrs.keys.firstOrNull { it.endsWith(":Ignorable") }?.let { k -> root.attrs[k] = root.attrs.getValue(k).split(' ').filter { it.isNotEmpty() && "xmlns:$it" in root.attrs }.joinToString(" "); if (root.attrs[k] == "") root.attrs.remove(k) }
    }

    private fun properties(doc: Tree): Map<String, String> = buildMap {
        for (l in doc.pack.links("")) {
            val part = doc.pack.part(l.target)?.takeIf { l.kind in listOf("core-properties", "extended-properties", "custom-properties") } ?: continue
            val root = runCatching { Xml.parse(part) }.getOrNull() ?: continue
            for (e in root.els) if (l.kind == "custom-properties") put("custom:" + (e.attr("name") ?: ""), e.text().trim()) else if (e.els.isEmpty()) e.text().trim().takeIf(String::isNotEmpty)?.let { put(e.local, it) }
        }
    }

    /** Names, companies and dates of the original, to look for in the copy. */
    private fun secrets(p: Map<String, String>) = p.filterKeys { it in listOf("creator", "lastModifiedBy", "Manager", "Company", "created", "modified", "lastPrinted", "Template", "HyperlinkBase") || it.startsWith("custom:") }.values.filterTo(HashSet()) { it.length > 4 && it.any(Char::isLetter) && it !in listOf("Normal.dotm", "false") }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
    private val head = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\r\n"
    private fun core(a: Author) = (head + """<cp:coreProperties xmlns:cp="http://schemas.openxmlformats.org/package/2006/metadata/core-properties" xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:dcterms="http://purl.org/dc/terms/" xmlns:dcmitype="http://purl.org/dc/dcmitype/" xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"><dc:creator>${esc(a.name)}</dc:creator><cp:lastModifiedBy>${esc(a.name)}</cp:lastModifiedBy>""" +
        (a.created?.let { "<dcterms:created xsi:type=\"dcterms:W3CDTF\">${Wish.stamp(it)}</dcterms:created>" } ?: "") + ((a.modified ?: a.created)?.let { "<dcterms:modified xsi:type=\"dcterms:W3CDTF\">${Wish.stamp(it)}</dcterms:modified>" } ?: "") + "</cp:coreProperties>").toByteArray()
    private fun app(k: OfficeKind) = (head + """<Properties xmlns="http://schemas.openxmlformats.org/officeDocument/2006/extended-properties"><Application>${k.program}</Application><DocSecurity>0</DocSecurity><AppVersion>16.0000</AppVersion></Properties>""").toByteArray()
    private fun rels(l: List<Link>) = (head + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" + l.joinToString("") { "<Relationship Id=\"${esc(it.id)}\" Type=\"${esc(it.type)}\" Target=\"${esc(it.target)}\"${if (it.outside) " TargetMode=\"External\"" else ""}/>" } + "</Relationships>").toByteArray()
    private fun types(k: Map<String, String>) = (head + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"><Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"xml\" ContentType=\"application/xml\"/>" +
        k.filterKeys { !it.endsWith(".xml") }.entries.associate { it.key.substringAfterLast('.').lowercase() to it.value }.entries.joinToString("") { "<Default Extension=\"${it.key}\" ContentType=\"${esc(it.value)}\"/>" } +
        k.filterKeys { it.endsWith(".xml") }.entries.joinToString("") { "<Override PartName=\"/${esc(it.key)}\" ContentType=\"${esc(it.value)}\"/>" } + "</Types>").toByteArray()

    private inline fun <T> guarded(act: () -> T): T = try {
        if (file.length() > 50_000_000) throw NotSafe(tr("This file is over 50 MB, which is too much for Careta."))
        act()
    } catch (e: NotSafe) { throw e
    } catch (e: OutOfMemoryError) { throw NotSafe(tr("This file is too large for your phone’s free memory."), e)
    } catch (e: StackOverflowError) { throw NotSafe(BROKEN, e)
    } catch (e: ZipException) { throw NotSafe(BROKEN, e)
    } catch (e: IOException) { throw NotSafe(BROKEN, e)
    } catch (e: RuntimeException) { throw NotSafe(BROKEN, e) }

    companion object {
        private val BROKEN get() = tr("This file is damaged, or isn’t really an Office file.")
        fun isXml(n: String) = n.endsWith(".xml", true) || n.endsWith(".vml", true)
        fun isFont(n: String) = n.endsWith(".odttf", true) || n.endsWith(".fntdata", true)
        fun isLink(e: El, key: String) = ':' in key && !key.startsWith("xmlns") && e.attrNs(key).endsWith("/relationships")
        /** Templates and shows become plain files, as the copy's ending says. */
        private val MAIN = mapOf(OfficeKind.WORD to "wordprocessingml.document", OfficeKind.EXCEL to "spreadsheetml.sheet", OfficeKind.SLIDES to "presentationml.presentation").mapValues { "application/vnd.openxmlformats-officedocument.${it.value}.main+xml" }
        val WEB = Regex("^(https?|mailto|tel):", RegexOption.IGNORE_CASE)
        val MOVIES = setOf("mp4", "m4v", "mov", "avi", "wmv", "mpg", "mpeg", "mp3", "m4a", "wav", "wma", "aac")
        fun isPath(s: String) = Regex("[A-Za-z]:\\\\|\\\\\\\\|^/|file:|\\.(jpe?g|png|gif|tiff?|heic|bmp|svg|webp|emf|wmf|pdf|docx?|xlsx?|pptx?)\$|^(IMG|DSC|PXL|WhatsApp|Screenshot|Captura)[ _-]", RegexOption.IGNORE_CASE).containsMatchIn(s.trim())

        /** XML families Office uses to show a document. Anything else is some program's private data. */
        val FAMILIES = listOf("http://schemas.openxmlformats.org/", "http://schemas.microsoft.com/office/", "http://purl.oclc.org/ooxml/", "urn:schemas-microsoft-com:", "http://www.w3.org/", "http://purl.org/dc/")
        /** Elements that only say who, when, where or with what. */
        private val LEFT = setOf("rsids", "rsid", "docId", "docVars", "attachedTemplate", "mailMerge", "saveThroughXslt", "writeProtection", "documentProtection", "modifyVerifier", "proofErr", "permStart", "permEnd", "lastRenderedPageBreak",
            "dataBinding", "placeholder", "absPath", "fileSharing", "webPublishing", "fileRecoveryPr", "customWorkbookViews", "customSheetViews", "custDataLst", "custData", "creationId", "modId", "sectionLst", "revisionPtr", "externalData", "smartTagTypes", "docPartObj", "imgProps", "documentId", "webPublishObjects", "smartTagPr", "chartTrackingRefBased", "OLEObject", "control", "controls", "oleObjects", "customPr", "customProperties", "webPublishItems", "ovmlDocument", "media", "videoFile", "audioFile", "wavAudioFile", "quickTimeFile", "glossaryDocument", "printerSettings")
        private val EXTRAS = setOf("{521415D9-36F7-43E2-AB2F-B90AF26B5E84}", "{DAA4B4D4-6D71-4841-9C94-3DE7FCFB9230}")
        private val MARKS = setOf("paraId", "textId", "anchorId", "editId", "uid", "codeName", "spid_owner", "documentId")
    }
}
