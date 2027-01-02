package app.careta.data

import android.content.Context
import android.util.AtomicFile
import app.careta.core.Swap
import kotlinx.serialization.Serializable
import java.io.File
import java.time.LocalDate

/** What happens to the way a text is written. [ASK] leaves it to the AI that gets it, which does it best. */
enum class Manner { SAME, PLAIN, ASK }

/** A text for an AI as it was left: what is going out, the [answer], and which of the two was in sight. [swaps] keeps the same made-up names for it. */
@Serializable
data class Draft(
    val text: String = "", val answer: String = "", val back: Boolean = false, val off: Set<String> = emptySet(), val manner: Manner = Manner.SAME,
    val swaps: List<Swap> = emptyList(), val day: Long = 0,
) {
    val empty get() = text.isBlank() && answer.isBlank()
}

/** Keeps the [Draft] in a private file, because Android closes apps that aren't in sight. It is forgotten when copies are, or when the person deletes it. */
class Drafts(context: Context) {
    private val file = AtomicFile(File(context.applicationContext.filesDir, "draft.json"))

    /** The one left in the last [days]. An older one is deleted. */
    fun read(days: Int): Draft = synchronized(lock) {
        if (!file.baseFile.exists()) return Draft()
        val kept = runCatching { json.decodeFromString(Draft.serializer(), file.readFully().decodeToString()) }.getOrNull()
        if (kept != null && kept.day > LocalDate.now().toEpochDay() - days) return kept
        forget(); return Draft()
    }

    fun keep(d: Draft) = synchronized(lock) {
        if (d.empty) return forget()
        val out = file.startWrite()
        try { out.write(json.encodeToString(Draft.serializer(), d.copy(day = LocalDate.now().toEpochDay())).toByteArray()); file.finishWrite(out) } catch (e: Exception) { file.failWrite(out); throw e }
    }

    fun forget() = synchronized(lock) { file.delete() }

    /** Copies are tidied in another thread, perhaps while the person leaves the screen. */
    private companion object { val lock = Any() }
}
