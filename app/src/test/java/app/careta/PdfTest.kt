package app.careta

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.careta.docs.*
import app.careta.docs.pdf.*
import app.careta.media.NotSafe
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.cos.*
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.text.PDFTextStripper
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.*
import java.time.ZoneId
import java.time.ZonedDateTime

/** Draws pages with pdfium, the engine inside Android's own PDF viewer, through a small Python helper. */
class DesktopPictures(file: File) : PagePictures {
    private val p = ProcessBuilder("python3", "../tools/render_pdf.py", file.absolutePath).redirectError(ProcessBuilder.Redirect.to(File("/dev/null"))).start()
    private val input = DataInputStream(p.inputStream.buffered(1 shl 20))
    override fun page(index: Int): PagePixels {
        p.outputStream.write("$index\n".toByteArray()); p.outputStream.flush()
        val w = input.readInt(); val h = input.readInt(); val scale = input.readFloat()
        val b = ByteArray(w * h * 4).also(input::readFully)
        return PagePixels(w, h, scale, IntArray(w * h).also { java.nio.ByteBuffer.wrap(b).asIntBuffer().get(it) })
    }
    override fun close() { p.destroy() }
}

@RunWith(AndroidJUnit4::class)
class PdfTest {
    private val docs = File("src/test/resources/docs")
    private val paris = ZoneId.of("Europe/Paris")
    private val who = Author("Camille Laurent", true, ZonedDateTime.of(2026, 3, 4, 9, 12, 5, 0, paris), ZonedDateTime.of(2026, 3, 5, 16, 1, 44, 0, paris))
    private fun work() = File.createTempFile("work", "").let { it.delete(); it.mkdirs(); it }

    @Before fun setUp() { PDFBoxResourceLoader.init(ApplicationProvider.getApplicationContext<Application>()); PagePictures.open = ::DesktopPictures }

    private fun text(d: PDDocument, page: Int = 0) = PDFTextStripper().apply { if (page > 0) { startPage = page; endPage = page } }.getText(d)
    private fun text(f: File) = PDDocument.load(f).use { text(it) }

    /** Every trap word anywhere in the file: raw, inside packed data, in names, in strings and in the words of the pages. */
    private fun traps(f: File): Set<String> {
        val b = f.readBytes(); val ends = Regex("%%EOF").findAll(b.toString(Charsets.ISO_8859_1)).map { it.range.last + 1 }.toList().dropLast(1)
        return ends.flatMapTo(sortedSetOf()) { e -> runCatching { version(File(work(), "old.pdf").apply { writeBytes(b.copyOf(e)) }) }.getOrDefault(emptySet()) } + version(f)
    }

    private fun version(f: File): Set<String> {
        val all = StringBuilder(f.readBytes().toString(Charsets.ISO_8859_1))
        PDDocument.load(f).use { d ->
            for (o in d.document.objects) {
                val seen = java.util.IdentityHashMap<COSBase, Boolean>()
                fun go(b: COSBase?) { when (b) {
                    is COSString -> all.append('\n').append(b.string)
                    is COSName -> all.append('\n').append(b.name)
                    is COSArray -> if (seen.put(b, true) == null) for (i in 0 until b.size()) go(b.get(i))
                    is COSDictionary -> if (seen.put(b, true) == null) {
                        for (k in b.keySet()) { go(k); go(b.getItem(k)) }
                        if (b is COSStream) runCatching { b.createInputStream().use { all.append('\n').append(it.readBytes().toString(Charsets.ISO_8859_1)) } }
                    }
                } }
                go(o.`object`)
            }
            all.append('\n').append(text(d))
        }
        return Regex("SECRET[A-Za-z]*").findAll(all).map { it.value }.toSortedSet()
    }

    /** [has]: what the original holds. [tells]: what the scan must say. [stays]: words readers can still see in the copy. */
    private class Case(val file: String, val has: String, val tells: String, val stays: String)
    private val cases = listOf(
        Case("plain.pdf", "SECRETauthor SECRETtitle SECRETcreator SECRETmake SECRETmodel SECRETphotographer SECRETjpegcomment", "Who wrote it|SECRETauthor Lucia Real|39.4621|SECRETmodel", "Quarterly report, visible text|Texto con acentos: ñ á é í|Second page"),
        Case("covered.pdf", "SECRETbox SECRETwhite SECRETblack SECRETlabel SECRETinvisible SECREToffpage SECRETclipped SECRETunderphoto", "Covered text you can still copy|SECRETbox|SECRETblack|SECRETlabel|SECRETinvisible|SECREToffpage|SECRETunderphoto|Badly covered text", "Salary of Ana is|euros a year|Visible after invisible|[Name removed]|Highlighted but readable"),
        Case("objectstreams.pdf", "SECRETbox SECRETwhite", "SECRETbox", "Salary of Ana is"),
        Case("hidden_parts.pdf", "SECRETauthor", "Hidden parts of photos", "Photos with hidden parts"),
        Case("scan.pdf", "SECRETscan", "SECRETscan", "Scanned letter with readable words|The code is"),
        Case("cmyk.pdf", "SECRETauthor", "Who wrote it", "CMYK text"),
        Case("form.pdf", "SECRETfieldname SECRETtooltip", "A form with 2 boxes", "Name:"),
        Case("comments.pdf", "SECRETcommenter SECRETannot", "comments or drawings|SECRETcommenter|Please check this number|SECRETannot", "A highlighted sentence with a note|Hidden by an annotation"),
        Case("traps.pdf", "SECRETattached SECRETscript SECRETpiece SECRETlang SECRETpagemeta SECRETthumb SECRETlayeroff SECRETunused SECRETcodecomment SECREThiddenlayer SECRETactual SECRETalt SECRETuser SECRETtrailing",
            "Attached files|SECRETattached.txt|Hidden layers|SECRETlayeroff|Links to files on a computer|SECRETuser|Scripts|Private data of a program", "Looks innocent|Shown layer|Tagged words"),
        Case("revisions.pdf", "SECREToldversion", "Text from an earlier version|SECREToldversion", "New version"),
        Case("cropped.pdf", "SECREToutsidecrop", "Text outside the visible page|SECREToutsidecrop", "Inside the crop"),
        Case("chrome.pdf", "SECRETpagetitle SECRETcss", "SECRETcss", "Printed from Chrome|camión, señal|日本語のテキスト|Page two"),
        Case("libreoffice.pdf", "SECRETdocauthor", "SECRETdocauthor", "Made in LibreOffice|señal"),
    )

    private fun each(act: (Case) -> Unit) {
        val pool = java.util.concurrent.Executors.newFixedThreadPool(3)
        val bad = cases.map { c -> pool.submit(java.util.concurrent.Callable { runCatching { act(c) }.exceptionOrNull()?.let { "${c.file}: $it" } }) }.mapNotNull { it.get() }
        pool.shutdown(); assertEquals("", bad.joinToString("\n"))
    }

    @Test fun `what is hidden is told, then gone, and the rest stays text`() = each { c ->
        val f = File(docs, c.file)
        assertTrue("The sample must hold ${c.has.split(' ') - traps(f)}", traps(f).containsAll(c.has.split(' ')))
        val r = PdfJob(f, work()).scan()
        val told = r.findings.joinToString("\n") { "${it.title}: ${it.detail}" }
        for (t in c.tells.split('|')) assertTrue("The scan should tell about $t in\n$told", t in told)
        for (w in listOf(who, null)) {
            val m = PdfJob(f, work()).make(w, false)
            m.file.copyTo(File("build/pdf/${c.file.dropLast(4)}-${if (w == null) "nothing" else "as"}.pdf"), true) // for other programs to look at
            assertEquals("Nothing hidden may be left", emptySet<String>(), traps(m.file))
            val words = text(m.file)
            for (t in c.stays.split('|')) assertTrue("“$t” should still be text", t in words)
            PDDocument.load(m.file).use { d ->
                val i = d.documentInformation
                assertEquals(w?.name, i.author); assertEquals(w?.modified?.toInstant(), i.modificationDate?.toInstant())
                val xmp = d.documentCatalog.metadata?.exportXMPMetadata()?.use { it.readBytes().toString(Charsets.UTF_8) }
                if (w == null) { assertNull(xmp); assertEquals(0, i.cosObject.size()) } else for (s in listOf("Camille Laurent", "2026-03-04T09:12:05+01:00", "2026-03-05T16:01:44+01:00")) assertTrue(s, s in xmp!!)
                assertEquals("Pages are never turned into a picture", PDDocument.load(f).use { o -> o.pages.map { p -> p.resources.xObjectNames.count { p.resources.isImageXObject(it) } } }.zip(d.pages.map { p -> p.resources.xObjectNames.count { p.resources.isImageXObject(it) } }).all { (a, b) -> b <= a }, true)
            }
        }
    }

    @Test fun `it notices whether the viewer squeezes pages`() = assertEquals(System.getenv("RENDER") == "android-old", PagePictures.squeezes())

    @Test fun `comments and forms can stay, under the made-up name`() {
        val c = PdfJob(File(docs, "comments.pdf"), work()); assertNotNull(c.scan().ask)
        PDDocument.load(c.make(who, true).file).use { d ->
            val a = d.getPage(0).annotations; assertTrue(a.size >= 2)
            for (n in a) n.cosObject.getString(COSName.T)?.let { assertEquals("Camille Laurent", it) }
            assertTrue("Please check this number" in a.mapNotNull { it.contents })
            assertFalse("A cover must become part of the page", "SECRETannot" in text(d))
        }
        val out = PdfJob(File(docs, "form.pdf"), work()).make(null, true).file.copyTo(File("build/pdf/form-keep.pdf"), true)
        PDDocument.load(out).use { d -> val f = d.documentCatalog.acroForm.fields; assertEquals(2, f.size); assertTrue(f.any { it.valueAsString == "Answer typed here" }) }
        assertEquals(emptySet<String>(), traps(out))
    }

    @Test fun `signed, protected and broken files`() {
        assertTrue(PdfJob(File(docs, "signed.pdf"), work()).scan().signed)
        val signed = PdfJob(File(docs, "signed.pdf"), work()).make(who, false); assertTrue(signed.remains.any { "stamp" in it })
        PDDocument.load(signed.file).use { assertTrue(it.signatureDictionaries.isEmpty()) }
        val half = File(work(), "half.pdf").apply { writeBytes(ByteArray(3_000) { (it * 31).toByte() }) }; val empty = File(work(), "empty.pdf").apply { writeBytes(ByteArray(0)) }
        for (f in listOf("password.pdf", "restricted.pdf", "cut.pdf", "fake.pdf").map { File(docs, it) } + half + empty) for (act in listOf<(PdfJob) -> Any>({ it.scan() }, { it.make(who, false) })) {
            val e = runCatching { act(PdfJob(f, work())) }.exceptionOrNull(); assertTrue("${f.name}: $e", e is NotSafe)
        }
    }

    /** The check has to notice what the rebuilding might miss one day, so here copies are spoiled on purpose. */
    @Test fun `a spoiled copy is rejected`() {
        val w = work(); val good = PdfJob(File(docs, "plain.pdf"), w).make(who, false).file; val plain = File(w, "make-plain.pdf")
        val words = PDDocument.load(plain).use { d -> d.pages.mapIndexed { i, p -> PageWalk(p, i).run().glyphs.filter { !it.isSpace }.joinToString("") { it.text } } }
        fun check(f: File) = PdfCheck.check(plain, f, words.map { emptyList() }, words, setOf("SECRETauthor Lucia Real"), who) {}
        check(good)
        fun spoiled(name: String, act: (PDDocument) -> Unit) = File(w, "$name.pdf").also { f -> PDDocument.load(good).use { d -> act(d); d.save(f) } }
        fun page(d: PDDocument, ops: String) { PDPageContentStream(d, d.getPage(0), PDPageContentStream.AppendMode.APPEND, true, true).use { it.appendRawCommands(ops) } }
        val bad = mapOf(
            "script" to spoiled("script") { d -> d.documentCatalog.cosObject.setItem("OpenAction", COSDictionary().apply { setName("S", "JavaScript"); setString("JS", "x") }) },
            "author" to spoiled("author") { d -> d.getPage(0).annotations[0].cosObject.setString("NM", "By SECRETauthor Lucia Real") },
            "page data" to spoiled("page") { d -> d.getPage(0).cosObject.setItem("PieceInfo", COSDictionary()) },
            "attachment" to spoiled("file") { d -> d.documentCatalog.cosObject.setItem("Names", COSDictionary().apply { setItem("EmbeddedFiles", COSDictionary()) }) },
            "drawing" to spoiled("drawing") { d -> page(d, "q 0 0 0 rg 300 300 40 40 re f Q ") },
            "missing page" to spoiled("less") { d -> d.removePage(1) },
            "lost text" to spoiled("text") { d -> d.getPage(1).setContents(com.tom_roush.pdfbox.pdmodel.common.PDStream(d)) },
            "second version" to File(w, "tail.pdf").apply { writeBytes(good.readBytes() + "1 0 obj\n(old)\nendobj\n%%EOF\n".toByteArray()) },
        )
        for ((what, f) in bad) { val e = runCatching { check(f) }.exceptionOrNull(); assertTrue("$what should be noticed, but: $e", e is NotSafe) }
    }
}
