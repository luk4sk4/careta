package app.careta.data

import app.careta.core.tr
import android.content.Context
import android.os.Build
import android.util.AtomicFile
import app.careta.core.DateMode
import app.careta.core.Faker
import app.careta.core.Generator
import app.careta.core.Identity
import app.careta.core.Rotation
import app.careta.media.Fill
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.security.SecureRandom
import java.time.LocalDate

enum class Folder {
    CAMERA, DOWNLOADS, SCREENSHOTS;

    val label get() = when (this) { CAMERA -> tr("Camera"); DOWNLOADS -> tr("Downloads"); SCREENSHOTS -> tr("Screenshots") }
    val note get() = when (this) { CAMERA -> tr("New photos you take"); DOWNLOADS -> tr("Pictures, not documents"); SCREENSHOTS -> tr("They rarely hold a location") }
}

@Serializable
data class Settings(
    val auto: Boolean = true,
    val folders: Set<Folder> = setOf(Folder.CAMERA),
    /** Other folders to watch, with everything inside them, written as Android does: "Pictures/Trips/". */
    val own: Set<String> = emptySet(),
    val dates: DateMode = DateMode.SHIFT,
    /** How many minutes to move the time, earlier when negative. */
    val shift: Int = Faker.USUAL,
    val keepDays: Int = 7,
    val lock: Boolean = false,
    val tell: Boolean = true,
    /** Copy new videos too. Off unless asked for, because each copy takes as much room as the video. */
    val videos: Boolean = false,
    /** Until version 1.4, faces got a mask or, without this, a plain shape. */
    val masks: Boolean = true,
    val faces: Fill = if (masks) Fill.MASK else Fill.PLAIN,
    /** Names and words that always change in a text for an AI. */
    val words: Set<String> = emptySet(),
)

/**
 * A photo or video in the Safe album. [slot] is the identity used, or [NOTHING] when metadata was only removed. When the person
 * asked for it, it is [kept] until they delete it, and [sourceId] is [UNKNOWN] if the original isn't in the phone's collection.
 */
@Serializable
data class Copy(val id: Long, val sourceId: Long, val slot: Int, val name: String, val made: Long, val video: Boolean = false, val kept: Boolean = false)

@Serializable
data class Problem(val sourceId: Long, val reason: String, val video: Boolean = false)

@Serializable
data class AppState(
    val seed: Long,
    val identities: List<Identity>,
    val ready: Boolean = false,
    val settings: Settings = Settings(),
    /** App package to identity slot, or [NOTHING]. Apps not listed get this month's identity. */
    val rules: Map<String, Int> = emptyMap(),
    val copies: List<Copy> = emptyList(),
    val problems: List<Problem> = emptyList(),
    /** Every photo and video up to this number has been looked at. */
    val cursor: Long = 0,
    /** Those after [cursor] that have been too. Numbers can appear out of order: a camera takes one when it shoots, but shows the photo once it's saved. */
    val seen: Set<Long> = emptySet(),
    val toldSlot: Int = -1,
    /** The apps last shared to, newest first, so they are the first ones offered. */
    val lastApps: List<String> = emptyList(),
) {
    /** Who you are on [date]. */
    fun today(date: LocalDate = LocalDate.now()) = identity(Rotation.slot(date, seed))
    fun identity(slot: Int) = identities.first { it.slot == slot }
    /** Remembers that something was shared to [app]. */
    fun sharedTo(app: String) = copy(lastApps = (listOf(app) + lastApps).distinct().take(8))
    /** Apps used lately first, then those with a rule, then the rest as they were. */
    fun <T> byUse(apps: List<T>, name: (T) -> String) = apps.sortedBy { a -> lastApps.indexOf(name(a)).let { if (it >= 0) it else if (name(a) in rules) 100 else 101 } }
    /** What [app] sees of a photo taken on [date], or null for no metadata. */
    fun ruleFor(app: String, date: LocalDate): Identity? = when (val slot = rules[app]) {
        null -> today(date)
        NOTHING -> null
        else -> identity(slot)
    }
}

const val NOTHING = -1
const val UNKNOWN = -1L

val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

/** Everything Careta remembers: one private file, never backed up to a cloud. */
class Store private constructor(dir: File) {
    private val file = AtomicFile(File(dir, "careta.json"))
    private val flow = MutableStateFlow(load())
    val state: StateFlow<AppState> get() = flow
    val now get() = flow.value

    private fun load(): AppState {
        if (!file.baseFile.exists()) return fresh().also(::save)
        val old = json.decodeFromString<AppState>(file.readFully().decodeToString())
        // Careta 1.0 had no names yet.
        return old.copy(identities = Generator.named(old.identities, old.seed)).also { if (it != old) save(it) }
    }

    @Synchronized
    fun update(change: (AppState) -> AppState) {
        val next = change(flow.value)
        if (next == flow.value) return
        save(next)
        flow.value = next
    }

    private fun save(s: AppState) {
        val out = file.startWrite()
        try {
            out.write(json.encodeToString(AppState.serializer(), s).toByteArray())
            file.finishWrite(out)
        } catch (e: Exception) {
            file.failWrite(out)
            throw e
        }
    }

    companion object {
        @Volatile private var instance: Store? = null
        fun get(context: Context) = instance ?: synchronized(this) {
            instance ?: Store(context.applicationContext.filesDir).also { instance = it }
        }

        internal fun reset() { instance = null }

        fun newSeed() = SecureRandom().nextLong()
        private fun fresh() = newSeed().let { AppState(it, Generator.year(it, Build.MODEL)) }
    }
}
