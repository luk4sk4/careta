import app.careta.core.Style
import app.careta.core.Swap
import app.careta.core.Swapper
import app.careta.core.tr
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.LocalDate
import kotlin.system.exitProcess
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

// The same as "Text for an AI" in the app, for the clipboard of a computer: README.md, "On a computer".

@Serializable
private data class Kept(val swap: Swap, val day: Long)

private const val DAYS = 7
private val home: Path = Path.of(System.getenv("CARETA_HOME") ?: (System.getProperty("user.home") + "/.careta"))
private val file = home.resolve("swaps.json")
private val list = ListSerializer(Kept.serializer())
private val today = LocalDate.now().toEpochDay()

private fun known() = if (Files.exists(file)) Json.decodeFromString(list, Files.readString(file)).filter { it.day > today - DAYS } else emptyList()
private fun save(kept: List<Kept>) {
    Files.createDirectories(home); val part = home.resolve("swaps.part")
    Files.writeString(part, Json.encodeToString(list, kept)); Files.move(part, file, StandardCopyOption.REPLACE_EXISTING)
}

private fun words(): List<String> = home.resolve("words.txt").let { if (Files.exists(it)) Files.readAllLines(it).map(String::trim).filter(String::isNotEmpty) else emptyList() }

fun main(args: Array<String>) {
    val piped = "-" in args; val board by lazy { Toolkit.getDefaultToolkit().systemClipboard }
    fun read() = if (piped) System.`in`.readBytes().decodeToString() else runCatching { board.getData(DataFlavor.stringFlavor) as String }.getOrDefault("")
    fun write(s: String) { if (piped) System.out.write(s.toByteArray()) else board.setContents(StringSelection(s), null); System.out.flush() }
    /** What was done goes to the error output, so a pipe carries the text alone. */
    fun say(s: String) = System.err.println(s)
    when (args.firstOrNull()) {
        "out" -> {
            val text = read(); if (text.isBlank()) { say(tr("There is no text to change.")); exitProcess(1) }
            val before = known(); val (new, used) = Swapper.swap(text, Swapper.find(text, words()), before.map { it.swap })
            val keys = used.mapTo(HashSet()) { it.key }; if (used.isNotEmpty()) save(before.filter { it.swap.key !in keys } + used.map { Kept(it, today) })
            write(if ("--plain" in args) Style.plain(new).first else new)
            say(if (used.isEmpty()) tr("No personal data found") else used.joinToString("\n") { "${it.kind.label}: ${it.real} -> ${it.fake}" })
        }
        "back" -> { val a = Swapper.restore(read(), known().map { it.swap }); write(a.text); say(if (a.marks.isEmpty()) tr("Nothing to put back") else tr("{0} put back", a.marks.size)) }
        "forget" -> { Files.deleteIfExists(file); say(tr("Forgotten")) }
        else -> { say("careta out [--plain] [-]\ncareta back [-]\ncareta forget"); exitProcess(2) }
    }
    exitProcess(0)
}
