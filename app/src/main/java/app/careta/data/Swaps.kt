package app.careta.data

import android.content.Context
import android.util.AtomicFile
import app.careta.core.Swap
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import java.io.File
import java.time.LocalDate

/** The made-up data given to an AI and what it stands for, to read its answer. In a private file of its own, and forgotten as soon as copies are. */
class Swaps(context: Context) {
    @Serializable
    private data class Kept(val swap: Swap, val day: Long)

    private val file = AtomicFile(File(context.applicationContext.filesDir, "swaps.json"))
    private val list = ListSerializer(Kept.serializer())

    private fun read(days: Int) = runCatching { json.decodeFromString(list, file.readFully().decodeToString()) }.getOrDefault(emptyList()).filter { it.day > LocalDate.now().toEpochDay() - days }

    /** Those used in the last [days]. The older ones are deleted. */
    fun all(days: Int): List<Swap> = synchronized(lock) {
        if (!file.baseFile.exists()) return emptyList()
        val kept = read(days); write(kept); return kept.map { it.swap }
    }

    fun keep(used: List<Swap>, days: Int): Unit = synchronized(lock) {
        if (used.isEmpty()) return
        val today = LocalDate.now().toEpochDay(); val keys = used.mapTo(HashSet()) { it.key }
        write(read(days).filter { it.swap.key !in keys } + used.map { Kept(it, today) })
    }

    fun forget() = synchronized(lock) { file.delete() }

    private fun write(kept: List<Kept>) {
        if (kept.isEmpty()) return forget()
        val out = file.startWrite()
        try { out.write(json.encodeToString(list, kept).toByteArray()); file.finishWrite(out) } catch (e: Exception) { file.failWrite(out); throw e }
    }

    private companion object { val lock = Any() }
}
