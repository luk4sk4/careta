package app.careta

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.careta.docs.Author
import app.careta.docs.Level
import app.careta.docs.office.*
import app.careta.docs.office.Package
import app.careta.media.NotSafe
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.ZonedDateTime
import java.util.zip.ZipFile

@RunWith(AndroidJUnit4::class)
class OfficeTest {
    private val docs = File("src/test/resources/docs")
    private val who = Author("Camille Laurent", true, ZonedDateTime.parse("2026-03-02T10:20:30+01:00"), ZonedDateTime.parse("2026-03-09T16:05:07+01:00"))
    private fun work() = File.createTempFile("work", "").let { it.delete(); it.mkdirs(); it }
    private fun make(name: String, who: Author?, keep: Boolean): File {
        val m = OfficeJob(File(docs, name), work()).make(who, keep, "report.${name.substringAfterLast('.')}")
        println("SAY $name keep=$keep remains=${m.remains}")
        // Kept so other programs can look at them too.
        return m.file.copyTo(File("build/office/${name.substringBefore('.')}-${if (keep) "keep" else if (who == null) "nothing" else "as"}.${name.substringAfterLast('.')}").also { it.parentFile!!.mkdirs() }, true)
    }
    /** Everything in the file as plain text, files inside files included. */
    private fun all(f: File): String = ZipFile(f).use { z -> z.entries().asSequence().joinToString("\n") { e -> val b = z.getInputStream(e).readBytes(); e.name + "\n" + String(b, Charsets.ISO_8859_1) + if (e.name.endsWith(".xlsx")) File.createTempFile("inside", ".zip").let { t -> t.writeBytes(b); all(t) } else "" } }
    private fun traps(f: File) = Regex("SECRET[A-Za-z]*").findAll(all(f)).map { it.value }.toSortedSet()

    private fun checkSample(name: String, atLeast: Set<String>, says: List<String>) {
        val source = File(docs, name)
        assertTrue("The sample must hold ${atLeast - traps(source)}", traps(source).containsAll(atLeast))
        val r = OfficeJob(source, work()).scan()
        r.findings.forEach { println("SAY   ${it.level} | ${it.title} | ${it.detail.replace("\n", " / ")}") }; println("SAY   ask ${r.ask?.question} | ${r.ask?.dropNote} | ${r.ask?.keepNote}")
        val told = r.findings.joinToString("\n") { it.title + ": " + it.detail }
        for (s in says) assertTrue("The scan should tell about $s", s in told)
        assertEquals("2026-03-04", r.created!!.toLocalDate().toString())
        assertTrue("SECRETauthor Lopez" in r.people)
        for (w in listOf(who, null)) {
            val out = make(name, w, false)
            assertEquals("Nothing hidden may be left", emptySet<String>(), traps(out))
            assertFalse("COMMENT" in all(out)); assertFalse("Marks of edits are left", "rsid" in all(out))
            for (d in listOf("2026-03-04", "2026-05-06", "2026-04-05")) assertFalse(d, d in all(out))
            val core = Package.open(out).part("docProps/core.xml")
            if (w == null) assertNull(core) else Xml.parse(core!!).let { assertEquals(w.name, it.first("creator")!!.text()); assertEquals("2026-03-02T09:20:30Z", it.first("created")!!.text()) }
        }
    }

    @Test fun word() {
        checkSample("word.docx", setOf("SECRETauthor", "SECRETdeleted", "SECREThidden", "SECRETbystyle", "SECRETreviewer", "SECRETmail", "SECRETuser", "SECRETdocvar", "SECRETcompany", "SECRETcam", "SECRETpng", "SECRETrow", "SECRETcustomxml", "SECRETclient"),
            listOf("SECRETdeleted", "SECREThidden", "SECRETbystyle", "COMMENTtext", "SECRETreviewer", "SECRETmail@corp.example", "SECRETcompany SL", "40.4164", "SECRETuser", "SECRETclient"))
        val text = String(Package.open(File("build/office/word-as.docx")).part("word/document.xml")!!)
        for (s in listOf("Kept ", "added ", "words", "Commented words", "Camille Laurent", "report.docx", "https", "Last line.").filter { it != "https" }) assertTrue(s, s in text)
        assertTrue("https://example.org/" in all(File("build/office/word-as.docx")))
        val joined = Xml.parse(text.toByteArray()).all("p").map { it.text() }
        assertTrue("A deleted paragraph end joins its halves", "First half second half" in joined)
    }

    @Test fun `word with changes kept`() {
        val out = make("word.docx", who, true)
        assertEquals("Only the words the person chose to keep", setOf("SECRETdeleted", "SECRETrow"), traps(out))
        val t = all(out); assertTrue("COMMENTtext to check" in t); assertTrue("w:author=\"Camille Laurent\"" in t); assertFalse("2026-04-05" in t)
        val none = make("word.docx", null, true); assertFalse("reviewer" in all(none))
    }

    @Test fun excel() {
        checkSample("excel.xlsx", setOf("SECRETsheet", "SECRETrowtext", "SECRETcolumn", "SECRETleftover", "SECRETexternal", "SECRETserver", "SECRETuser", "SECRETreviewer"),
            listOf("SECRETsheet", "SECRETrowtext", "SECRETcolumn", "SECRETleftover", "SECRETexternal", "SECRETserver", "COMMENTtext"))
        val t = all(File("build/office/excel-as.xlsx")); assertFalse("7777" in t); assertFalse("8888" in t); assertTrue("日本" in String(t.toByteArray(Charsets.ISO_8859_1)))
        val kept = make("excel.xlsx", who, true)
        assertEquals(setOf("SECRETsheet", "SECRETrowtext", "SECRETcolumn"), traps(kept)); assertTrue("Camille Laurent:" in all(kept)); assertTrue("Formulas stay", "B2*C2" in all(kept))
    }

    @Test fun slides() {
        checkSample("slides.pptx", setOf("SECRETnotes", "SECRETbeside", "SECRETswitchedoff", "SECRETslide", "SECRETreviewer", "SECRETembedded", "SECRETuser"),
            listOf("SECRETnotes", "SECRETbeside", "SECRETswitchedoff", "SECRETslide", "COMMENTtext", "A whole file inside"))
        val kept = make("slides.pptx", who, true)
        assertEquals(setOf("SECRETnotes", "SECRETbeside", "SECRETswitchedoff", "SECRETslide"), traps(kept)); assertTrue("name=\"Camille Laurent\"" in all(kept))
    }

    @Test fun `windows line endings don't leave marks`() {
        val x = "<?xml version=\"1.0\"?>\r\n<a>\r\n  <b>one\r\ntwo\rthree&#13;</b>\r\n</a>"
        val out = String(Xml.write(Xml.parse(x.toByteArray()))); assertEquals("Only a real one stays", 1, Regex("&#13;").findAll(out).count()); assertTrue("one\ntwo\nthree" in out)
    }

    @Test fun `plain file has nothing to ask`() { assertNull(OfficeJob(File(docs, "wordplain.docx"), work()).scan().ask); assertEquals(emptySet<String>(), traps(make("wordplain.docx", who, false))) }

    @Test fun `files that can't be copied say why`() {
        for (n in listOf("bomb.docx", "old.doc", "doctype.docx", "macros.docm", "half.docx", "plain.pdf")) for (act in listOf<(OfficeJob) -> Any>({ it.scan() }, { it.make(who, false, "x") })) {
            assertTrue(n, File(docs, n).exists())
            val e = runCatching { act(OfficeJob(File(docs, n), work())) }.exceptionOrNull()
            assertTrue("$n: $e", e is NotSafe); println("SAY $n: ${e!!.message}")
        }
    }

    /** The check has to notice what the cleaning might miss one day, so here copies are spoiled on purpose. */
    @Test fun `a spoiled copy is rejected`() {
        val good = OfficeJob(File(docs, "word.docx"), work()).make(who, false, "report.docx").file
        val clean = Word(); val wish = Wish(who, false, "report.docx"); val before = clean.visible(Tree(Package.open(good)), wish)
        fun check(f: File) = OfficeCheck.check(f, clean, wish, before, setOf("SECRETauthor Lopez"), emptySet(), who)
        check(good)
        fun spoiled(change: (LinkedHashMap<String, ByteArray>) -> Unit) = File(work(), "x.docx").also { f ->
            val parts = LinkedHashMap<String, ByteArray>(); ZipFile(good).use { z -> z.entries().asSequence().forEach { parts[it.name] = z.getInputStream(it).readBytes() } }
            change(parts); Package.write(f, parts)
        }
        fun edit(old: String, new: String) = spoiled { p -> val t = p.getValue("word/document.xml").decodeToString(); assertTrue(old in t); p["word/document.xml"] = t.replaceFirst(old, new).toByteArray() }
        val bad = mapOf(
            "a loose part" to spoiled { it["word/comments.xml"] = "<a/>".toByteArray() },
            "an edit number" to edit("<w:p>", "<w:p w:rsidR=\"00AA11BB\">"),
            "changed words" to edit("Last line.", "Last lime."),
            "the author" to edit("<w:p>", "<w:p w:author=\"SECRETauthor Lopez\">"),
            "a linked file" to spoiled { p -> val n = "word/_rels/document.xml.rels"; p[n] = p.getValue(n).decodeToString().replace("</Relationships>", "<Relationship Id=\"rX\" Type=\"http://x/attachedTemplate\" Target=\"file:///C:/a.dotx\" TargetMode=\"External\"/></Relationships>").toByteArray() },
        )
        for ((what, f) in bad) { val e = runCatching { check(f) }.exceptionOrNull(); assertTrue("$what should be noticed, but: $e", e is NotSafe) }
    }
}
