package app.careta.ui

import android.content.Context
import android.util.AtomicFile
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import app.careta.core.Stamp
import app.careta.data.json
import app.careta.media.Cover
import java.io.File
import java.time.LocalDate
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.nullable

/**
 * What is seen and covered in each photo that is being shared, null for videos. Android can close Careta while the person is in another app,
 * so the covers are kept in a private file: painted lines may be too long for what an activity can save. If they can't be brought back
 * they are [lost], and nothing should be shared, or it would go out without them.
 */
class Covering(val sights: List<Sights?>, private val id: String = UUID.randomUUID().toString(), val lost: Boolean = false) {
    @Serializable
    private class Kept(val covers: List<Cover>, val hideAll: Boolean, val who: String?, val why: String, val day: Long)

    /** Returns how to find it again, or null when there is nothing to keep. */
    private fun keep(context: Context): String? {
        if (sights.none { it != null && (it.covered.isNotEmpty() || it.stamp != null) }) { forget(context); return null }
        return runCatching {
            val all = sights.map { s -> s?.let { Kept(it.covered, it.hideAll, it.stamp?.who, it.stamp?.why.orEmpty(), it.stamp?.day?.toEpochDay() ?: 0) } }
            val file = file(context, id); file.baseFile.parentFile!!.mkdirs(); val out = file.startWrite()
            try { out.write(json.encodeToString(list, all).toByteArray()); file.finishWrite(out) } catch (e: Exception) { file.failWrite(out); throw e }
            id
        }.getOrDefault(LOST)
    }

    fun forget(context: Context) = file(context, id).delete()

    companion object {
        private const val LOST = "lost"
        private const val DAY = 86_400_000L
        private val list = ListSerializer(Kept.serializer().nullable)
        private fun folder(context: Context) = File(context.noBackupFilesDir, "covers")
        private fun file(context: Context, id: String) = AtomicFile(File(folder(context), "$id.json"))

        private fun read(context: Context, id: String): Covering = runCatching {
            Covering(json.decodeFromString(list, file(context, id).readFully().decodeToString()).map { k ->
                k?.let { Sights().apply { bringBack(it.covers, it.who?.let { who -> Stamp(who, k.why, LocalDate.ofEpochDay(k.day)) }, it.hideAll) } }
            }, id)
        }.getOrElse { Covering(emptyList(), id, lost = true) }

        /** Those of screens that were swiped away. */
        fun clean(context: Context) { folder(context).listFiles()?.filter { it.lastModified() < System.currentTimeMillis() - DAY }?.forEach(File::delete) }

        fun saver(context: Context) = Saver<Covering, String>(save = { it.keep(context) }, restore = { read(context, it) })
    }
}

/** [videos] says which of the things shared are videos, where nothing is looked for. */
@Composable
fun rememberCovering(videos: List<Boolean>): Covering {
    val context = LocalContext.current.applicationContext
    return rememberSaveable(saver = Covering.saver(context)) { Covering.clean(context); Covering(videos.map { if (it) null else Sights() }) }
}
