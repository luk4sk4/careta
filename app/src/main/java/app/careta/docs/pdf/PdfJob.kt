package app.careta.docs.pdf

import app.careta.core.spoken
import app.careta.core.tr
import android.graphics.PointF
import android.graphics.RectF
import androidx.exifinterface.media.ExifInterface
import app.careta.docs.*
import app.careta.media.NotSafe
import com.tom_roush.pdfbox.cos.*
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.common.PDStream
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.IdentityHashMap
import java.util.Locale

/** Reads one PDF and makes copies of it. [work] is a private folder that is emptied afterwards. */
class PdfJob(private val file: File, private val work: File, private val step: (Float) -> Unit = {}) {
    private class Page(val phrases: List<HiddenPhrase>, val faint: List<String>, val openPicture: Boolean, val changed: List<RectF>, val covering: List<Int>, val kept: String)
    /** A PDF rebuilt but with its hidden things still in it ([plain]), and what has to go. The cuts point into [doc], so it stays open. */
    private class Study(val plain: File, val doc: PDDocument, val pages: List<Page>, val cuts: Cuts, val photos: Int, val scanText: Boolean) : Closeable { override fun close() = doc.close() }

    // Looking

    fun scan(): Report = guarded { load(file).use { doc ->
        val c = doc.documentCatalog.cosObject
        val out = mutableListOf<Finding>()
        val study = study(doc, Notes.FLATTEN, emptySet(), "scan").also { it.close() }
        fun list(all: List<String>) = all.distinct().take(6).joinToString("\n") { "“${it.take(120)}”" } + if (all.distinct().size > 6) tr("\nand {0} more", all.distinct().size - 6) else ""
        val phrases = study.pages.flatMap { it.phrases }.filter { p -> p.text.any(Char::isLetterOrDigit) || p.text.count { it == '•' } > 1 }
        phrases.filter { it.how == Hidden.COVERED }.map { it.text }.let { if (it.isNotEmpty()) out += Finding(Level.CRITICAL, tr("Covered text you can still copy"), list(it)) }
        phrases.filter { it.how == Hidden.INVISIBLE }.map { it.text }.let { if (it.isNotEmpty()) out += Finding(Level.CRITICAL, tr("Invisible text"), list(it)) }
        phrases.filter { it.how == Hidden.OUTSIDE }.map { it.text }.let { if (it.isNotEmpty()) out += Finding(Level.CRITICAL, tr("Text outside the visible page"), list(it)) }
        study.pages.flatMap { it.faint }.let { if (it.isNotEmpty()) out += Finding(Level.CRITICAL, tr("Badly covered text"), tr("You can read this through its cover. Cover it properly before you share.\n") + list(it), stays = true) }
        if (study.pages.any { it.openPicture }) out += Finding(Level.CRITICAL, tr("Badly covered picture"), tr("Part of a picture is under something that doesn’t erase it. Cover it with a solid black box before you share."), stays = true)
        if (study.photos > 0) out += Finding(Level.CRITICAL, tr("Hidden parts of photos"), if (study.photos == 1) tr("A photo is cropped or partly covered, but the whole photo is inside") else tr("{0} photos are cropped or partly covered, but they are whole inside", study.photos))
        older(doc)?.let { out += it }
        val layers = Layers(doc)
        if (layers.names.isNotEmpty()) out += Finding(Level.CRITICAL, tr("Hidden layers"), list(layers.names))

        val notes = doc.pages.flatMap { it.annotations }.filter { it.cosObject.getNameAsString(COSName.SUBTYPE) !in listOf("Link", "Popup", null) }
        val widgets = notes.filter { it.cosObject.getNameAsString(COSName.SUBTYPE) == "Widget" }
        val fields = widgets.filter { inherited(it.cosObject, COSName.FT)?.let { f -> (f as? COSName)?.name } != "Sig" }
        val comments = notes - widgets.toSet()
        val writers = comments.mapNotNull { it.cosObject.getString(COSName.T)?.trim()?.takeIf(String::isNotEmpty) }.distinct()
        val said = comments.mapNotNull { it.contents?.trim()?.takeIf(String::isNotEmpty) }
        if (comments.isNotEmpty()) out += Finding(Level.CRITICAL, if (comments.size == 1) tr("1 comment or drawing") else tr("{0} comments or drawings", comments.size), (if (writers.isEmpty()) "" else tr("By {0}\n", writers.joinToString(", "))) + list(said).ifEmpty { tr("Without words") })
        if (fields.isNotEmpty()) out += Finding(Level.WHO, if (fields.size == 1) tr("A form with 1 box") else tr("A form with {0} boxes", fields.size), tr("Its boxes have names the readers don’t see"))
        val signer = widgets.filter { it !in fields }.mapNotNull { inherited(it.cosObject, COSName.V) as? COSDictionary }
        if (signer.isNotEmpty()) out += Finding(Level.WHO, tr("A digital signature"), tr("It names who signed and when. No copy can keep it valid."))

        val info = doc.documentInformation
        val xmp = xmp(c.getDictionaryObject(COSName.METADATA))
        val authors = (listOfNotNull(info.author) + xmp.named("creator") + xmp.named("Author")).map(String::trim).filter(String::isNotEmpty).distinct()
        if (authors.isNotEmpty()) out += Finding(Level.WHO, tr("Author"), authors.joinToString(", "), brief = true)
        val titles = (listOfNotNull(info.title, info.subject, info.keywords) + xmp.named("title")).map(String::trim).filter(String::isNotEmpty).distinct()
        if (titles.isNotEmpty()) out += Finding(Level.WHO, tr("Title"), titles.joinToString("\n"), brief = true)
        val made = date(info.cosObject.getString(COSName.CREATION_DATE)) ?: xmp.named("CreateDate").firstNotNullOfOrNull(::iso)
        val changed = date(info.cosObject.getString(COSName.MOD_DATE)) ?: xmp.named("ModifyDate").firstNotNullOfOrNull(::iso)
        if (made != null || changed != null) out += Finding(Level.WHO, tr("Date"), listOfNotNull(made?.let { tr("Created {0}", it.toLocalDateTime().format(SHOWN)) }, changed?.takeIf { it != made }?.let { tr("Changed {0}", it.toLocalDateTime().format(SHOWN)) }).joinToString("\n") + (made ?: changed)!!.offset.let { tr("\nTime zone UTC{0}", if (it.totalSeconds == 0) "" else it.id) }, brief = true)
        photos(doc).let { out += it }
        val files = mutableListOf<String>()
        everything(doc) { d -> if (d.getItem(COSName.EF) != null) files += d.getString(COSName.UF) ?: d.getString(COSName.F) ?: tr("a file") }
        if (files.isNotEmpty()) out += Finding(Level.CRITICAL, tr("Attached files"), list(files))
        val away = doc.pages.flatMap { it.annotations }.mapNotNull { (it.cosObject.getDictionaryObject(COSName.A) as? COSDictionary)?.let { a -> a.getString(COSName.URI) ?: a.getString(COSName.F) } }.filter { !Regex("^(https?|mailto|tel):", RegexOption.IGNORE_CASE).containsMatchIn(it) }
        if (away.isNotEmpty()) out += Finding(Level.WHO, tr("Links to files on a computer"), list(away))

        val tools = (listOfNotNull(info.creator, info.producer) + xmp.named("CreatorTool") + xmp.named("Producer")).map(String::trim).filter(String::isNotEmpty).distinct()
        if (tools.isNotEmpty()) out += Finding(Level.MINOR, tr("Program"), tools.joinToString("\n"), brief = true)
        var scripts = false; var private = false
        everything(doc) { d -> if (d.getItem(COSName.JS) != null) scripts = true; if (d.getItem("PieceInfo") != null) private = true }
        if (scripts) out += Finding(Level.MINOR, tr("Scripts"), tr("Small programs that run when someone opens it"))
        if (private) out += Finding(Level.MINOR, tr("Private data of a program"), tr("Left inside by the app that made it"))
        if (doc.document.trailer.getItem(COSName.ID) != null || xmp.named("DocumentID").isNotEmpty()) out += Finding(Level.MINOR, tr("Identifier"), tr("A number that links copies and versions of this file"))
        if (c.getItem(COSName.STRUCT_TREE_ROOT) != null) out += Finding(Level.MINOR, tr("Accessibility tags"), tr("They repeat the text, and can keep text you removed. Screen readers will work less well with the copy."))
        if (study.scanText) out += Finding(Level.MINOR, tr("Searchable text behind a scan"), tr("It stays, except where the scan is blacked out. Check that it says the same as the picture."), stays = true)

        val ask = if (comments.isEmpty() && fields.isEmpty()) null else Ask(
            if (fields.isEmpty()) tr("This PDF has comments") else if (comments.isEmpty()) tr("This PDF is a form") else tr("This PDF has comments and a form"),
            tr("Take them out"), if (fields.isEmpty()) tr("Notes go. Highlights and drawings become part of the page.") else tr("Notes go. Answers, highlights and drawings become part of the page."),
            tr("Keep them"), if (comments.isEmpty()) tr("People can still fill it in.") else tr("They get the made-up name and dates."),
        )
        Report(out.sortedBy { it.level }, made?.toLocalDateTime(), changed?.toLocalDateTime(), ask, signer.isNotEmpty(), (authors + writers).toSet())
    } }

    // Making

    /** A checked copy. [who] null leaves out everything about its author. Throws [NotSafe] rather than hand over a doubtful one. */
    fun make(who: Author?, keepNotes: Boolean): Made = guarded {
        load(file).use { doc ->
            // A drawing that covers text has to become part of the page. As a comment, anyone could move it.
            val covering = if (keepNotes) study(doc, Notes.FLATTEN, emptySet(), "first").use { s -> s.pages.flatMapIndexed { i, p -> p.covering.map { i to it } }.toSet() } else emptySet()
            val notes = if (keepNotes) Notes.KEEP else Notes.FLATTEN
            study(doc, notes, covering, "make").use { study ->
            PdfCheck.sameLook(file, study.plain, doc) { step(.5f + it * .2f) }
            val signature = who?.let { Signature(it.name, it.modified?.let(::stamp)) } ?: Signature("", null)
            val out = File(work, "copy.pdf")
            val gone = study.pages.flatMap { it.phrases }.map { it.text }
            fun write(cuts: Cuts): Boolean {
                val r = PdfRebuild(study.doc, cuts, notes, emptySet(), signature)
                r.build().use { describe(it, who); it.save(out) }
                PdfCheck.check(study.plain, out, study.pages.map { it.changed }, study.pages.map { it.kept }, secrets(doc), who) { step(.7f + it * .3f) }
                return r.fontsTell
            }
            // Some fonts can't lose letters without breaking. Then they stay whole, and the person is told.
            val tells = try { write(study.cuts) } catch (e: NotSafe) { if (study.cuts.fonts.values.all { it.gone.isEmpty() }) throw e; write(study.cuts.keepingFonts()); true }
            Made(out, buildList {
                if (study.pages.any { it.faint.isNotEmpty() }) add(tr("Some text can still be read through its cover."))
                if (study.pages.any { it.openPicture }) add(tr("Part of a picture can still be recovered from under its cover."))
                if (study.pages.any { p -> p.phrases.any { it.how == Hidden.COVERED } }) add(tr("The size of a black box still hints at how long the text under it was."))
                if (tells) add(tr("A font still lists which letters the removed text used."))
                if (doc.pages.any { p -> p.annotations.any { inherited(it.cosObject, COSName.FT) == COSName.getPDFName("Sig") && it.normalAppearanceStream != null && it.rectangle.let { r -> r.width > 1 && r.height > 1 } } }) add(tr("The stamp of the signature is still on the page, with whatever name it shows."))
                if (study.scanText) add(tr("The searchable text behind the scan is still there, where the scan shows it."))
            })
            }
        }
    }

    private fun study(doc: PDDocument, notes: Notes, flatten: Set<Pair<Int, Int>>, name: String): Study {
        val plain = File(work, "$name-plain.pdf"); val bare = File(work, "$name-bare.pdf")
        val first = PdfRebuild(doc, notes = notes, flatten = flatten).also { r -> r.build().use { it.save(plain) } }
        PdfRebuild(doc, Cuts(allText = true), notes, flatten).build().use { it.save(bare) }
        val pages = mutableListOf<Page>()
        val text = HashMap<Spot, List<Run>>(); val streams = HashSet<String>(); val drawings = HashSet<Spot>(); val words = mutableListOf<List<String>>(); val holes = mutableListOf<List<PointF>>()
        val pixels = HiddenPixels(); var scan = false
        val letters = IdentityHashMap<COSDictionary, Letters>()
        val p = load(plain)
        try { PagePictures.open(plain).use { seen -> PagePictures.open(bare).use { empty ->
            val count = p.numberOfPages
            for (i in 0 until count) {
                val page = p.getPage(i); val look = seen.page(i)
                val walk = PageWalk(page, i).run()
                val map = PageMap(page.cropBox, page.rotation, look)
                val h = HiddenText(walk, i, map, look, empty.page(i)).also { it.find() }
                text += h.text; streams += h.streams; drawings += h.drawings; scan = scan || h.hasScanText
                for (g in walk.glyphs) letters.getOrPut(g.font.cosObject) { Letters(g.font) }.add(g)
                val boxes = h.boxes
                // Boxes to fill in often have a solid background, which only matters when there is something under it.
                val under = walk.pictures.filter { q -> first.drawnAt.values.none { q.spot.path == it || q.spot.path.startsWith("$it/") } }.map { q -> listOf(0f to 0f, 1f to 0f, 0f to 1f, 1f to 1f).map { q.matrix.transformPoint(it.first, it.second) }.let { c -> RectF(c.minOf { it.x }, c.minOf { it.y }, c.maxOf { it.x }, c.maxOf { it.y }) } }
                val covering = first.drawnAt.filter { (k, path) ->
                    if (k.first != i) return@filter false
                    val note = doc.getPage(i).annotations[k.second]; val r = note.rectangle
                    fun over(all: List<RectF>) = all.any { it.intersects(r.lowerLeftX, r.lowerLeftY, r.upperRightX, r.upperRightY) }
                    over(boxes) || walk.covers.any { it.solid && (it.spot.path == path || it.spot.path.startsWith("$path/")) } && (note.cosObject.getNameAsString(COSName.SUBTYPE) != "Widget" || over(under))
                }.keys.map { it.second }
                pages += Page(h.phrases, h.faint, h.openPicture, h.changed, covering, h.kept)
                words += h.phrases.flatMap { PdfRebuild.words(it.text) }; holes += h.middles
                pixels.look(walk, map)
                step((i + 1f) / count * .5f)
            }
        } }
        } catch (e: Throwable) { p.close(); throw e }
        // Fonts the kept comments and boxes use may need letters that no page shows.
        for (page in p.pages) for (a in page.annotations) (a.normalAppearanceStream?.resources?.cosObject?.getDictionaryObject(COSName.FONT) as? COSDictionary)?.let { f -> f.keySet().forEach { letters.remove(f.getDictionaryObject(it)) } }
        // What the shapes on a page say isn't always how it looks, so blanking is tried out first.
        val blank = if (pixels.found().isEmpty()) emptyMap() else runCatching { pixels.blanked(p) }.getOrDefault(emptyMap())
        if (blank.isNotEmpty() || drawings.isNotEmpty()) {
            val test = File(work, "$name-test.pdf")
            PdfRebuild(p, Cuts(images = blank, drawings = drawings.toSet()), notes, emptySet()).build().use { it.save(test) }
            PagePictures.open(plain).use { a -> PagePictures.open(test).use { b ->
                for (i in 0 until p.numberOfPages) { val page = p.getPage(i); val walk = PageWalk(page, i).run(); val mine = walk.shapes.filter { it.spot in drawings }
                    if (mine.isEmpty() && !pixels.has(walk, blank.keys)) continue
                    val look = a.page(i); val without = b.page(i); val map = PageMap(page.cropBox, page.rotation, look)
                    pixels.confirm(walk, map, look, without)
                    for (s in mine) { val r = map.rect(listOf(PointF(s.bounds.left, s.bounds.top), PointF(s.bounds.right, s.bounds.bottom))); if (look.differsIn(without, r, 12)) drawings -= s.spot }
                }
            } }
        }
        val photos = pixels.found().size
        return Study(plain, p, pages, Cuts(text, streams, drawings, if (name == "make") pixels.blanked(p) else emptyMap(), letters, removed = words, holes = holes), photos, scan)
    }

    // Describing the copy

    private fun describe(d: PDDocument, who: Author?) {
        if (who == null) return
        val program = if (who.french) "Microsoft® Word pour Microsoft 365" else "Microsoft® Word per Microsoft 365"
        d.documentInformation = com.tom_roush.pdfbox.pdmodel.PDDocumentInformation().apply {
            author = who.name; creator = program; producer = program
            who.created?.let { cosObject.setString(COSName.CREATION_DATE, stamp(it)) }
            (who.modified ?: who.created)?.let { cosObject.setString(COSName.MOD_DATE, stamp(it)) }
        }
        fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        val iso = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssxxx", Locale.ROOT)
        val text = """<?xpacket begin="${'\uFEFF'}" id="W5M0MpCehiHzreSzNTczkc9d"?><x:xmpmeta xmlns:x="adobe:ns:meta/"><rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">""" +
            """<rdf:Description rdf:about="" xmlns:pdf="http://ns.adobe.com/pdf/1.3/"><pdf:Producer>${esc(program)}</pdf:Producer></rdf:Description>""" +
            """<rdf:Description rdf:about="" xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:creator><rdf:Seq><rdf:li>${esc(who.name)}</rdf:li></rdf:Seq></dc:creator></rdf:Description>""" +
            """<rdf:Description rdf:about="" xmlns:xmp="http://ns.adobe.com/xap/1.0/"><xmp:CreatorTool>${esc(program)}</xmp:CreatorTool>${who.created?.let { "<xmp:CreateDate>${it.format(iso)}</xmp:CreateDate>" } ?: ""}${(who.modified ?: who.created)?.let { "<xmp:ModifyDate>${it.format(iso)}</xmp:ModifyDate>" } ?: ""}</rdf:Description>""" +
            """</rdf:RDF></x:xmpmeta><?xpacket end="w"?>"""
        val s = d.document.createCOSStream()
        s.createOutputStream().use { it.write(text.toByteArray()) }
        s.setItem(COSName.TYPE, COSName.METADATA); s.setItem(COSName.SUBTYPE, COSName.getPDFName("XML"))
        d.documentCatalog.cosObject.setItem(COSName.METADATA, s)
    }

    private fun stamp(t: ZonedDateTime) = "D:" + t.format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss", Locale.ROOT)) + t.offset.totalSeconds.let { "%s%02d'%02d'".format(if (it < 0) "-" else "+", Math.abs(it) / 3600, Math.abs(it) / 60 % 60) }

    // Reading

    private fun load(f: File): PDDocument = PDDocument.load(f, PdfCheck.memory(work))

    private inline fun <T> guarded(act: () -> T): T = try {
        if (file.length() > 50_000_000) throw NotSafe(tr("This PDF is over 50 MB, which is too much for Careta."))
        load(file).use { d ->
            if (d.isEncrypted) throw NotSafe(tr("This PDF is protected. Careta doesn’t open protected files."))
            if (d.numberOfPages == 0) throw NotSafe(BROKEN)
            if (d.numberOfPages > 300) throw NotSafe(tr("This PDF has {0} pages. Careta takes up to 300.", d.numberOfPages))
            if ((d.documentCatalog.cosObject.getDictionaryObject(COSName.ACRO_FORM) as? COSDictionary)?.getItem("XFA") != null) throw NotSafe(tr("This PDF is an Adobe form that Careta can’t copy safely."))
        }
        act()
    } catch (e: NotSafe) { throw e
    } catch (e: InvalidPasswordException) { throw NotSafe(tr("This PDF needs a password. Careta doesn’t open protected files."), e)
    } catch (e: OutOfMemoryError) { throw NotSafe(tr("This PDF is too large for your phone’s free memory."), e)
    } catch (e: StackOverflowError) { throw NotSafe(BROKEN, e)
    } catch (e: IOException) { throw NotSafe(BROKEN, e)
    } catch (e: RuntimeException) { throw NotSafe(BROKEN, e) }

    /** Text of versions saved before the last one, if it isn't in the current one. */
    private fun older(doc: PDDocument): Finding? {
        val bytes = file.readBytes()
        val ends = mutableListOf<Int>()
        var i = 0
        while (i < bytes.size - 5) { if (bytes[i] == '%'.code.toByte() && String(bytes, i, 5, Charsets.ISO_8859_1) == "%%EOF") ends += i + 5; i++ }
        if (ends.size < 2) return null
        fun lines(d: PDDocument) = runCatching { PDFTextStripper().getText(d).lines().map(String::trim).filter { it.length > 2 } }.getOrDefault(emptyList())
        val now = lines(doc).toSet()
        val then = ends.dropLast(1).takeLast(4).flatMap { end -> runCatching { File(work, "old.pdf").apply { writeBytes(bytes.copyOf(end)) }.let { f -> load(f).use(::lines) } }.getOrDefault(emptyList()) }.distinct().filter { it !in now }
        if (then.isNotEmpty()) return Finding(Level.CRITICAL, tr("Text from an earlier version"), then.take(6).joinToString("\n") { "“${it.take(120)}”" } + if (then.size > 6) tr("\nand {0} more lines", then.size - 6) else "")
        return Finding(Level.MINOR, tr("Earlier versions"), tr("It was saved {0} times, and each version is still inside", ends.size))
    }

    private fun photos(doc: PDDocument): List<Finding> {
        val places = mutableSetOf<String>(); val phones = mutableSetOf<String>()
        everything(doc) { s ->
            if (s is COSStream && s.getNameAsString(COSName.SUBTYPE) == "Image" && s.filters.let { (if (it is COSArray && it.size() > 0) it.getObject(it.size() - 1) else it) == COSName.DCT_DECODE }) runCatching {
                // The photo file itself can be packed once more, as text for example.
                val e = ExifInterface(java.io.ByteArrayInputStream(PDStream(s).createInputStream(listOf("DCTDecode")).use { it.readBytes() }))
                e.latLong?.let { places += "%.4f, %.4f".format(Locale.ROOT, it[0], it[1]) }
                listOfNotNull(e.getAttribute(ExifInterface.TAG_MAKE), e.getAttribute(ExifInterface.TAG_MODEL), e.getAttribute(ExifInterface.TAG_ARTIST)).joinToString(" ").trim().takeIf(String::isNotEmpty)?.let(phones::add)
            }
        }
        return buildList {
            if (places.isNotEmpty()) add(Finding(Level.WHO, tr("Where photos were taken"), places.take(5).joinToString("\n")))
            if (phones.isNotEmpty()) add(Finding(Level.WHO, tr("What took the photos"), phones.take(5).joinToString("\n")))
        }
    }

    private fun everything(doc: PDDocument, act: (COSDictionary) -> Unit) {
        for (o in doc.document.objects) (o.`object` as? COSDictionary)?.let { d -> act(d); for (k in d.keySet()) (d.getItem(k) as? COSDictionary)?.let(act) }
    }

    private fun inherited(d: COSDictionary, key: COSName): COSBase? { var at: COSDictionary? = d; repeat(20) { at?.getDictionaryObject(key)?.let { return it }; at = at?.getDictionaryObject(COSName.PARENT) as? COSDictionary }; return null }

    /** Every name, date and program the original states, to look for in the copy. */
    private fun secrets(doc: PDDocument): Set<String> = buildSet {
        val i = doc.documentInformation.cosObject
        for (k in i.keySet()) i.getString(k)?.let(::add)
        xmp(doc.documentCatalog.cosObject.getDictionaryObject(COSName.METADATA)).let { x -> for (n in listOf("creator", "Author", "title", "CreateDate", "ModifyDate", "DocumentID", "InstanceID", "Producer", "CreatorTool")) addAll(x.named(n)) }
        for (p in doc.pages) for (a in p.annotations) a.cosObject.getString(COSName.T)?.takeIf { a.cosObject.getNameAsString(COSName.SUBTYPE) != "Widget" }?.let(::add)
    }.map(String::trim).filterTo(HashSet()) { it.length > 4 }

    private class Xmp(val text: String) {
        fun named(tag: String): List<String> = (Regex("<(?:\\w+:)?$tag(?:\\s[^>]*)?>(.*?)</(?:\\w+:)?$tag>", RegexOption.DOT_MATCHES_ALL).findAll(text).map { it.groupValues[1].replace(Regex("<[^>]+>"), " ") } + Regex("\\w+:$tag=\"([^\"]*)\"").findAll(text).map { it.groupValues[1] })
            .map { it.trim().replace(Regex("\\s+"), " ").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&") }.filter(String::isNotEmpty).distinct().toList()
    }
    private fun xmp(b: COSBase?) = Xmp((b as? COSStream)?.let { s -> runCatching { s.createInputStream().use { it.readBytes() }.toString(Charsets.UTF_8) }.getOrNull() }?.take(500_000) ?: "")

    private fun date(s: String?): ZonedDateTime? = s?.let { runCatching { com.tom_roush.pdfbox.util.DateConverter.toCalendar(it)?.let { c -> ZonedDateTime.ofInstant(c.toInstant(), c.timeZone.toZoneId()) } }.getOrNull() }
    private fun iso(s: String): ZonedDateTime? = runCatching { ZonedDateTime.parse(s) }.recoverCatching { LocalDateTime.parse(s).atZone(ZoneId.of("UTC")) }.getOrNull()

    private companion object {
        val BROKEN get() = tr("This PDF is damaged, or isn’t really a PDF.")
        val SHOWN: DateTimeFormatter get() = spoken("d MMMM yyyy, HH:mm")
    }
}
