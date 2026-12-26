package app.careta.core

import java.time.format.DateTimeFormatter
import java.util.Locale

/** The language Careta speaks: the phone's when it is Spanish, otherwise English. Android changes the default when the person does. */
val language: Locale get() = if (Locale.getDefault().language == "es") Locale.forLanguageTag("es-ES") else Locale.ENGLISH

private val HOLE = Regex("\\{(\\d)\\}")
/** Words that change the rest of the sentence in other languages ("esta foto", "este vídeo"), so they are part of what is looked up. */
private val NOUNS = setOf("photo", "photos", "video", "videos", "file", "files", "Photos", "Videos", "Files")

/**
 * Says [text] in the person's language, with [parts] in place of {0}, {1} and so on. The English sentence itself is the key, as in
 * GNU gettext, because the engine has things to say too and knows nothing about Android's resources.
 */
fun tr(text: String, vararg parts: Any?): String {
    val table = if (language == Locale.ENGLISH) null else SPANISH
    var whole = text
    parts.forEachIndexed { i, p -> if (p is String && p in NOUNS) whole = whole.replace("{$i}", p) }
    val said = if (table == null) text else table[whole] ?: table[text] ?: text
    if (parts.isEmpty()) return said
    return HOLE.replace(said) { m -> parts.getOrNull(m.groupValues[1].toInt()).toString().let { p -> if (p in NOUNS) table?.get(p) ?: p else p } }
}

/** "a", "a and b" or "a, b and c". */
fun listed(all: List<String>): String = if (all.size < 2) all.joinToString() else tr("{0} and {1}", all.dropLast(1).joinToString(", "), all.last())

/** Dates as people write them: "24 December 2026" or "24 de diciembre de 2026". */
fun spoken(pattern: String): DateTimeFormatter =
    DateTimeFormatter.ofPattern(if (language == Locale.ENGLISH) pattern else pattern.replace(" MMMM", " 'de' MMMM").replace("MMMM yyyy", "MMMM 'de' yyyy"), language)
