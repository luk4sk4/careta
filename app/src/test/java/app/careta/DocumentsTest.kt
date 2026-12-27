package app.careta

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.careta.core.*
import app.careta.data.*
import app.careta.docs.*
import app.careta.media.NotSafe
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

@RunWith(AndroidJUnit4::class)
class DocumentsTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val docs = File("src/test/resources/docs")
    private fun open(name: String) = Documents.open(context, fileUri(File(docs, name)))
    private fun report(created: LocalDateTime?, modified: LocalDateTime?) = Report(emptyList(), created, modified)

    @Test fun `documents are known by what's inside`() {
        for ((name, kind) in listOf("plain.pdf" to DocKind.PDF, "word.docx" to DocKind.WORD, "excel.xlsx" to DocKind.EXCEL, "slides.pptx" to DocKind.SLIDES)) open(name).use { assertEquals(kind, it.kind); assertEquals(name, it.name) }
        assertTrue("old Office" in runCatching { open("old.doc") }.exceptionOrNull()!!.message!!)
        val photo = File(context.cacheDir, "a.pdf").apply { writeBytes(byteArrayOf(-1, -40, -1, -32) + ByteArray(50)) }
        assertTrue(runCatching { Documents.open(context, Uri.fromFile(photo)) }.exceptionOrNull() is NotSafe)
        assertTrue(runCatching { Documents.open(context, Uri.parse("content://nobody/1")) }.exceptionOrNull() is NotSafe)
        assertEquals("Nothing may be left behind", 0, File(context.cacheDir, "docs").listFiles()!!.size)
    }

    @Test fun `a copy has the chosen name and closing leaves nothing`() {
        val d = open("word.docx"); val made = d.make(null, false, "../My: report")
        assertEquals("..My report.docx".trimStart('.'), made.file.name); assertTrue(made.file.length() > 1000)
        d.close(); assertFalse(made.file.exists()); assertEquals(0, File(context.cacheDir, "docs").listFiles()!!.size)
    }

    @Test fun `a document belongs to the month it was made`() {
        val s = AppState(5, Generator.year(5)); val now = LocalDateTime.of(2026, 12, 26, 12, 0)
        assertEquals(s.today(java.time.LocalDate.of(2026, 5, 20)), Documents.owner(s, report(LocalDateTime.of(2026, 5, 20, 9, 0), now), now))
        for (r in listOf(report(null, null), report(LocalDateTime.of(2031, 1, 1, 0, 0), null), report(LocalDateTime.of(1601, 1, 1, 0, 0), null))) assertEquals(s.today(now.toLocalDate()), Documents.owner(s, r, now))
    }

    @Test fun `dates follow the setting and stay in order`() {
        val now = ZonedDateTime.of(2026, 12, 26, 12, 0, 0, 0, ZoneId.of("Europe/Madrid")); val random = java.util.Random(1)
        repeat(400) { i ->
            val who = Generator.year(i.toLong())[i % 12]; val made = LocalDateTime.of(2026, 1, 1, 0, 0).plusSeconds(random.nextInt(30_000_000).toLong()); val changed = made.plusSeconds((random.nextInt(200_000) - 20_000).toLong())
            for (mode in DateMode.entries) {
                val a = Documents.author(who, report(made, changed), mode, now)
                assertEquals(who.name, a.name); assertEquals(who.city.french, a.french)
                if (mode == DateMode.REMOVE) { assertNull(a.created); assertNull(a.modified); continue }
                assertFalse(a.modified!!.isBefore(a.created)); assertFalse(a.modified!!.isAfter(now)); assertEquals(who.city.zone, a.created!!.zone.id)
                if (mode == DateMode.KEEP && changed.isAfter(made) && changed.isBefore(now.toLocalDateTime())) assertEquals(changed.withNano(0), a.modified!!.toLocalDateTime())
                if (mode == DateMode.SHIFT) assertEquals(made.plusMinutes(Faker.USUAL.toLong()).toLocalDate(), a.created!!.toLocalDate())
            }
        }
    }

    @Test fun `file names lose the real name and nothing else`() {
        val ana = setOf("Ana López García", "ana.lopez@corp.example")
        assertEquals("Contrato 2026", Names.suggest("Contrato_Ana_Lopez 2026.pdf".replace('_', ' '), ana))
        assertEquals("CV_2026", Names.suggest("CV_AnaLopez_2026.docx", ana)); assertEquals("Informe final v2", Names.suggest("Informe final v2.pdf", ana))
        assertEquals("Informe - final", Names.suggest("Informe - final.pdf", ana)); assertEquals("Banana", Names.suggest("Banana.pdf", ana)); assertEquals("document", Names.suggest("ana lopez.pdf", ana))
        assertEquals("nomina", Names.suggest("GARCIA nomina.pdf", ana)); assertEquals(listOf("García"), Names.telling("Nota García", ana)); assertEquals("a b", Names.tidy("a/ \u202Eb. "))
    }

    @Test fun `identities from Careta 1_0 stay and get a name`() {
        Store.reset(); val file = File(context.filesDir, "careta.json"); file.parentFile!!.mkdirs()
        val old = AppState(42, Generator.year(42).map { it.copy(name = "", author = if (it.slot == 3) "Mi Alias" else "") }, ready = true, rules = mapOf("com.wallapop" to NOTHING), copies = listOf(Copy(1, 2, 3, "a.jpg", 4)))
        val text = json.encodeToString(AppState.serializer(), old).replace(",\"name\":\"\"", ""); assertFalse("\"name\":\"\"" in text); file.writeText(text)
        val now = Store.get(context).now
        assertEquals(old, now.copy(identities = now.identities.map { it.copy(name = "") }))
        assertEquals("Mi Alias", now.identity(3).name); assertEquals(12, now.identities.map { it.name }.toSet().size); assertTrue(now.identities.all { it.name.isNotBlank() })
        Store.reset(); assertEquals("Names don't change on the next start", now, Store.get(context).now)
    }

    @Test fun `names fit the country`() {
        for (seed in 0L until 200) {
            val year = Generator.year(seed); assertEquals(12, year.map { it.name }.toSet().size); val again = Generator.another(year[2], year, seed + 1)
            assertTrue(again.name.isNotBlank() && again.name !in year.map { it.name })
        }
        val french = (0L until 300).flatMap { Generator.year(it) }.partition { it.city.french }
        assertTrue(french.first.map { it.name }.toSet().intersect(french.second.map { it.name }.toSet()).isEmpty())
    }
}
