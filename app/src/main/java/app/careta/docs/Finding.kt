package app.careta.docs

import app.careta.core.tr
import java.time.LocalDateTime

enum class Level { CRITICAL, WHO, MINOR;
    val label get() = when (this) { CRITICAL -> tr("Critical"); WHO -> tr("Who and where"); MINOR -> tr("Minor") }
}

/** Something a file gives away that its reader wouldn't see. [stays] when no copy can take it out. */
data class Finding(val level: Level, val title: String, val detail: String, val stays: Boolean = false)

/** What a file says about itself. [ask] is a question for the person, when there is something only they can decide. */
class Report(
    val findings: List<Finding>, val created: LocalDateTime?, val modified: LocalDateTime?, val ask: Ask? = null, val signed: Boolean = false,
    /** Names of real people in the metadata, so the file's own name can be checked for them. */
    val people: Set<String> = emptySet(),
)

class Ask(val question: String, val drop: String, val dropNote: String, val keep: String, val keepNote: String)

/** Who a copy says made it, and when. Null dates are left out. */
class Author(val name: String, val french: Boolean, val created: java.time.ZonedDateTime?, val modified: java.time.ZonedDateTime?)

/** A finished copy, and what the person should still know about it. */
class Made(val file: java.io.File, val remains: List<String>)
