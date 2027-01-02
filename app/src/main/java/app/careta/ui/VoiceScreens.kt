package app.careta.ui

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.MediaPlayer
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.careta.core.tr
import app.careta.media.Audios
import app.careta.media.Library
import app.careta.media.NotSafe
import app.careta.media.VoiceWork
import app.careta.share.ShareActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Replaced in tests. */
var openVoice: (Context, Uri) -> VoiceWork = ::Audios

/** One sound at a time. */
private class Player(private val context: Context) {
    private var now: MediaPlayer? = null
    var playing by mutableStateOf<Uri?>(null)
        private set

    fun toggle(uri: Uri) {
        val same = playing == uri; stop(); if (same) return
        runCatching { now = MediaPlayer().apply { setDataSource(context, uri); setOnCompletionListener { stop() }; prepare(); start() }; playing = uri }.onFailure { stop() }
    }
    fun stop() { now?.release(); now = null; playing = null }
}

/** A recording that gets another voice before it goes anywhere. [onClose] leaves. */
@Composable
fun VoiceScreen(uri: Uri, onClose: () -> Unit) {
    val context = LocalContext.current; val scope = rememberCoroutineScope(); val player = remember { Player(context) }
    val work = remember { openVoice(context, uri) }
    var ready by remember { mutableStateOf(false) }
    var made by remember { mutableStateOf<File?>(null) }
    var turn by remember { mutableIntStateOf(0) }
    var progress by remember { mutableFloatStateOf(0f) }
    var problem by remember { mutableStateOf<String?>(null) }
    var kept by remember { mutableStateOf<String?>(null) }
    var shared by remember { mutableStateOf(false) }; var leaving by remember { mutableStateOf(false) }
    val unsaved = made != null && kept == null && !shared
    val leave = { if (unsaved) leaving = true else onClose() }
    BackHandler(unsaved, leave)

    // Thousands of steps, but only a hundred drawings.
    fun show(p: Float) { if (p - progress >= 0.01f) progress = p }

    DisposableEffect(Unit) { onDispose { player.stop() } }
    LaunchedEffect(Unit) { try { kotlinx.coroutines.awaitCancellation() } finally { withContext(NonCancellable + Dispatchers.IO) { work.close() } } }
    LaunchedEffect(turn) {
        player.stop(); made = null; kept = null; shared = false; progress = 0f
        try {
            made = withContext(Dispatchers.Default) {
                if (!ready) { work.read { ensureActive(); show(it * 0.55f) }; ready = true }
                work.make { ensureActive(); show(0.55f + it * 0.45f) }
            }
        } catch (e: CancellationException) { throw e } catch (e: NotSafe) { problem = e.message } catch (_: Exception) { problem = if (ready) tr("The new voice couldn’t be saved") else tr("Can’t open the recording") }
    }

    suspend fun keep(file: File) { kept = withContext(Dispatchers.IO) { runCatching { tr("Saved in Download/Safe as {0}", Library(context).keep(file, Audios.MIME).second) }.getOrElse { tr("The new voice couldn’t be saved") } } }
    if (leaving) Leave(tr("Leave without this voice?"), tr("It was made only for this note. Next time it will be another one."), { leaving = false }, onClose, tr("Keep a copy")) {
        leaving = false; made?.let { scope.launch { keep(it); Toast.makeText(context, kept, Toast.LENGTH_LONG).show(); onClose() } }
    }

    Column(Modifier.fillMaxSize().background(Ground)) {
        Bar(tr("Another voice"), leave)
        val file = made
        when {
            problem != null -> Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
                Card(Color(0xFFFBDDD6)) { Section(tr("No copy of this one")); Text(problem!!, Modifier.padding(top = 6.dp)) }
                Spacer(Modifier.weight(1f)); BigButton(tr("Close"), Modifier.padding(vertical = 12.dp).navigationBarsPadding(), onClick = onClose)
            }
            file == null -> Waiting(null, tr("Changing the voice…"), progress, Glyph.MIC, tr("It’s done on this phone."))
            else -> Column(Modifier.fillMaxSize().padding(horizontal = 20.dp).navigationBarsPadding()) {
                val new = Uri.fromFile(file)
                Card(Color.White) {
                    Section(tr("Listen to it first"))
                    Note(tr("The pitch, the tune and the shape of the mouth are other ones. What you say and how you say it stays."), Modifier.padding(top = 6.dp, bottom = 14.dp))
                    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
                        BigButton(if (player.playing == new) tr("Stop") else tr("The new one"), Modifier.weight(1f)) { player.toggle(new) }
                        BigButton(if (player.playing == uri) tr("Stop") else tr("Yours"), Modifier.weight(1f), light = true, back = Ground) { player.toggle(uri) }
                    }
                }
                SmallButton(tr("Try another voice"), Modifier.padding(top = 14.dp), light = true) { turn++ }
                Note(tr("Each note gets a different voice, so two of them are harder to link. Your words, your accent and the noise behind you may still say who you are, and a program made to compare voices may see through it."), Modifier.padding(top = 14.dp))
                kept?.let { Note(it, Modifier.padding(top = 10.dp)) }
                Spacer(Modifier.weight(1f))
                Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), Arrangement.spacedBy(10.dp)) {
                    BigButton(tr("Keep a copy"), Modifier.weight(1f), light = true) { scope.launch { keep(file) } }
                    BigButton(tr("Share"), Modifier.weight(1f)) {
                        player.stop(); scope.launch {
                            val out = withContext(Dispatchers.IO) { Library(context).shareable(file) }; Away.leaving(); shared = true
                            context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType(Audios.MIME).putExtra(Intent.EXTRA_STREAM, out).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).apply { clipData = android.content.ClipData.newRawUri(null, out) }, null)
                                .putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(ComponentName(context, ShareActivity::class.java))))
                        }
                    }
                }
            }
        }
    }
}
