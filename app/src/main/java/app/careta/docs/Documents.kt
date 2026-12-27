package app.careta.docs

import app.careta.core.tr
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import app.careta.core.DateMode
import app.careta.core.Faker
import app.careta.core.Identity
import app.careta.data.AppState
import app.careta.docs.office.OfficeJob
import app.careta.docs.pdf.PdfJob
import app.careta.media.NotSafe
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.UUID

/** What a document really is, judged by its content and not by its name. */
enum class DocKind(val label: String, val ending: String, val mime: String) {
    PDF("PDF", "pdf", "application/pdf"),
    WORD("Word", "docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
    EXCEL("Excel", "xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
    SLIDES("PowerPoint", "pptx", "application/vnd.openxmlformats-officedocument.presentationml.presentation"),
}

/** A document brought into Careta's private folder, so it can't change while it is being read. Close it to delete that. */
class Document internal constructor(private val dir: File, private val file: File, val name: String, val kind: DocKind) : Closeable {
    fun scan(step: (Float) -> Unit = {}): Report = work { if (kind == DocKind.PDF) PdfJob(file, it, step).scan() else OfficeJob(file, it, step).scan() }

    /** A checked copy called [name], which has no ending yet. Only the latest copy is kept. */
    fun make(who: Author?, keep: Boolean, name: String, step: (Float) -> Unit = {}): Made = work { w ->
        val full = "${Names.tidy(name)}.${kind.ending}"
        val m = if (kind == DocKind.PDF) PdfJob(file, w, step).make(who, keep) else OfficeJob(file, w, step).make(who, keep, full)
        val out = File(dir, "out").apply { deleteRecursively(); mkdirs() }
        Made(m.file.copyTo(File(out, full)), m.remains)
    }

    private fun <T> work(act: (File) -> T): T {
        val w = File(dir, UUID.randomUUID().toString()).apply { mkdirs() }
        try { return act(w) } finally { w.deleteRecursively() }
    }

    override fun close() { dir.deleteRecursively() }
}

object Documents {
    private const val LIMIT = 50_000_000L
    private const val DAY = 86_400_000L

    /** Types to offer in the file picker. The old ones are there so Careta can say why it can't copy them. */
    val types = DocKind.entries.map { it.mime } + listOf(
        "application/vnd.openxmlformats-officedocument.wordprocessingml.template", "application/vnd.openxmlformats-officedocument.spreadsheetml.template",
        "application/vnd.openxmlformats-officedocument.presentationml.template", "application/vnd.openxmlformats-officedocument.presentationml.slideshow",
        "application/msword", "application/vnd.ms-excel", "application/vnd.ms-powerpoint", "application/octet-stream",
    )

    /** Throws [NotSafe] with the reason when this isn't a document Careta can copy. */
    fun open(context: Context, uri: Uri): Document {
        PDFBoxResourceLoader.init(context.applicationContext)
        val all = File(context.cacheDir, "docs").apply { mkdirs() }
        // Left over when Android stopped Careta halfway.
        all.listFiles()?.filter { it.lastModified() < System.currentTimeMillis() - DAY }?.forEach { it.deleteRecursively() }
        val dir = File(all, UUID.randomUUID().toString()).apply { mkdirs() }
        try {
            val file = File(dir, "original")
            var size = 0L
            val input = try { context.contentResolver.openInputStream(uri) } catch (e: SecurityException) { throw NotSafe(tr("Careta isn’t allowed to read that file. Choose it from Careta instead."), e) } ?: throw NotSafe(tr("That file can’t be opened."))
            input.use { i -> file.outputStream().use { o ->
                val b = ByteArray(1 shl 16)
                while (true) { val n = i.read(b); if (n < 0) break; size += n; if (size > LIMIT) throw NotSafe(tr("This file is over 50 MB, which is too much for Careta.")); o.write(b, 0, n) }
            } }
            val name = runCatching { context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } }.getOrNull()
            return Document(dir, file, name ?: uri.lastPathSegment?.substringAfterLast('/') ?: "document", kind(file))
        } catch (e: Exception) {
            dir.deleteRecursively()
            throw if (e is NotSafe) e else NotSafe(tr("That file can’t be opened."), e)
        }
    }

    internal fun kind(file: File): DocKind {
        val head = ByteArray(1024).let { b -> file.inputStream().use { i -> var n = 0; while (n < b.size) { val r = i.read(b, n, b.size - n); if (r < 0) break; n += r }; b.copyOf(n) } }
        fun starts(vararg v: Int) = head.size >= v.size && v.indices.all { head[it] == v[it].toByte() }
        return when {
            String(head, Charsets.ISO_8859_1).contains("%PDF-") -> DocKind.PDF
            starts(0xD0, 0xCF, 0x11, 0xE0) -> throw NotSafe(tr("This is an old Office file (.doc, .xls or .ppt), or one locked with a password. Save it as .docx, .xlsx or .pptx without a password first."))
            starts(0x50, 0x4B, 3, 4) -> office(file)
            else -> throw NotSafe(tr("Careta reads PDF, Word, Excel and PowerPoint files. This is something else."))
        }
    }

    private fun office(file: File): DocKind {
        val names = try { java.util.zip.ZipFile(file).use { z -> z.entries().asSequence().take(20_000).map { it.name }.toList() } } catch (e: IOException) { throw NotSafe(tr("This file is damaged."), e) }
        return when {
            names.any { it.startsWith("word/") } -> DocKind.WORD
            names.any { it.startsWith("xl/") } -> DocKind.EXCEL
            names.any { it.startsWith("ppt/") } -> DocKind.SLIDES
            else -> throw NotSafe(tr("Careta reads PDF, Word, Excel and PowerPoint files. This is something else."))
        }
    }

    /** A document belongs to whoever you were when it was made, so later versions of it keep the same author. */
    fun owner(state: AppState, report: Report, now: LocalDateTime = LocalDateTime.now()): Identity = state.today(day(report, now).toLocalDate())

    fun day(report: Report, now: LocalDateTime = LocalDateTime.now()): LocalDateTime = (report.created ?: report.modified)?.takeIf { it.isBefore(now) && it.year > 1990 } ?: now

    /** Who the copy says made it, with dates moved the way the person chose. It never changed before it was made, nor in the future. */
    fun author(who: Identity, report: Report, dates: DateMode, now: ZonedDateTime = ZonedDateTime.now(), by: Int = Faker.USUAL): Author {
        val zone = ZoneId.of(who.city.zone); val here = now.withZoneSameInstant(zone)
        if (dates == DateMode.REMOVE) return Author(who.name, who.city.french, null, null)
        fun fake(t: LocalDateTime) = Faker.moved(t, dates, by, here.toLocalDateTime()).withNano(0).atZone(zone).let { if (it.isAfter(here)) here.withNano(0) else it }
        val created = fake(day(report, here.toLocalDateTime()))
        val modified = report.modified?.let(::fake)?.takeIf { it.isAfter(created) } ?: created
        return Author(who.name, who.city.french, created, modified)
    }
}

/** File names give people away too. */
object Names {
    private fun plain(s: String) = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD).filter { Character.getType(it) != Character.NON_SPACING_MARK.toInt() }.lowercase()
    private val WORD = Regex("\\p{L}[\\p{L}\\p{M}]*")

    /** A name without its ending, and without anything a phone or a computer refuses. */
    fun tidy(name: String) = name.filter { it.code >= 32 && it !in "/\\:*?\"<>|" && Character.getType(it) != Character.FORMAT.toInt() }.trim().trimStart('.').trimEnd('.', ' ').take(100).ifBlank { "document" }

    fun base(name: String) = name.substringBeforeLast('.', name).ifBlank { name }

    /** The words of [name] that belong to one of these [people]. */
    fun telling(name: String, people: Set<String>): List<String> {
        val theirs = people.flatMap { p -> WORD.findAll(p.substringBefore('@')).map { plain(it.value) } }.filterTo(HashSet()) { it.length > 2 }
        // Names are often stuck together, as in AnaLopez.
        val words = WORD.findAll(name).flatMap { m -> m.value.split(Regex("(?<=\\p{Ll})(?=\\p{Lu})")) + m.value }
        return words.filter { plain(it) in theirs }.distinct().toList()
    }

    /** A first idea for the copy's name: the same, without those words. */
    fun suggest(name: String, people: Set<String>): String {
        var s = base(name)
        for (w in telling(s, people).sortedByDescending { it.length }) s = s.replace(w, "")
        return tidy(if (s == base(name)) s else s.replace(Regex("[ _.\\-]*([ _.\\-])[ _.\\-]*"), "$1").trim(' ', '_', '-', '.', ',').replace(Regex("\\(\\s*\\)"), ""))
    }
}
