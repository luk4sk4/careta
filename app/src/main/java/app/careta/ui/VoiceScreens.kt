package app.careta.ui

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.MediaPlayer
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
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
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.careta.core.tr
import app.careta.media.Audios
import app.careta.media.Library
import app.careta.media.NotSafe
import app.careta.media.Spoken
import app.careta.media.VoiceWork
import app.careta.share.ShareActivity
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Replaced in tests. */
var openVoice: (Context, Uri) -> VoiceWork = ::Audios

/** One sound at a time. */
private class Player(private val context: Context) {
    private var now: MediaPlayer? = null
    var playing by mutableStateOf<Uri?>(null)
        private set
    /** How much of it has been heard, from 0 to 1. */
    val heard get() = now?.let { p -> runCatching { p.currentPosition / p.duration.coerceAtLeast(1).toFloat() }.getOrNull() } ?: 0f

    fun toggle(uri: Uri) {
        val same = playing == uri; stop(); if (same) return
        runCatching { now = MediaPlayer().apply { setDataSource(context, uri); setOnCompletionListener { stop() }; prepare(); start() }; playing = uri }.onFailure { stop() }
    }
    fun stop() { now?.release(); now = null; playing = null }
}

/** A recording that gets another voice before it goes anywhere. [slot] is the mask of the month, and [onClose] leaves. */
@Composable
fun VoiceScreen(slot: Int, uri: Uri, onClose: () -> Unit) {
    val context = LocalContext.current; val scope = rememberCoroutineScope(); val player = remember { Player(context) }; val p = LocalPalette.current
    val work = remember { openVoice(context, uri) }
    var yours by remember { mutableStateOf<List<Float>?>(null) }
    var made by remember { mutableStateOf<Spoken?>(null) }
    var turn by remember { mutableIntStateOf(0) }
    var progress by remember { mutableFloatStateOf(0f) }
    var problem by remember { mutableStateOf<String?>(null) }
    var kept by remember { mutableStateOf<String?>(null) }
    var shared by remember { mutableStateOf(false) }; var leaving by remember { mutableStateOf(false) }
    val unsaved = made != null && kept == null && !shared
    val leave = { if (unsaved) leaving = true else onClose() }
    BackHandler(unsaved, leave)

    // Thousands of steps, but only a hundred drawings.
    fun show(at: Float) { if (at - progress >= 0.01f) progress = at }

    DisposableEffect(Unit) { onDispose { player.stop() } }
    LaunchedEffect(Unit) { try { kotlinx.coroutines.awaitCancellation() } finally { withContext(NonCancellable + Dispatchers.IO) { work.close() } } }
    LaunchedEffect(turn) {
        player.stop(); made = null; kept = null; shared = false; progress = 0f
        try {
            made = withContext(Dispatchers.Default) {
                if (yours == null) yours = work.read { ensureActive(); show(it * 0.55f) }
                work.make { ensureActive(); show(0.55f + it * 0.45f) }
            }
        } catch (e: CancellationException) { throw e } catch (e: NotSafe) { problem = e.message } catch (_: Exception) { problem = if (yours != null) tr("The new voice couldn’t be saved") else tr("Can’t open the recording") }
    }

    fun keep(file: File) { scope.launch {
        try { val name = withContext(Dispatchers.IO) { Library(context).keep(file, Audios.MIME).second }; kept = tr("Saved in Download/Safe as {0}", name) }
        catch (e: CancellationException) { throw e } catch (_: Exception) { Toast.makeText(context, tr("The new voice couldn’t be saved"), Toast.LENGTH_LONG).show() }
    } }
    fun share(file: File) { player.stop(); scope.launch {
        val out = try { withContext(Dispatchers.IO) { Library(context).shareable(file) } } catch (e: CancellationException) { throw e } catch (_: Exception) {
            Toast.makeText(context, tr("The new voice couldn’t be saved"), Toast.LENGTH_LONG).show(); return@launch
        }
        Away.leaving(); shared = true
        context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType(Audios.MIME).putExtra(Intent.EXTRA_STREAM, out).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).apply { clipData = android.content.ClipData.newRawUri(null, out) }, null)
            .putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(ComponentName(context, ShareActivity::class.java))))
    } }

    Box(Modifier.fillMaxSize().background(p.deep)) {
        val m = made
        when {
            problem != null -> Refused(problem!!, tr("Your original hasn’t changed."), onClose)
            m == null -> Waiting(slot, tr("Changing the voice"), progress, onClose)
            else -> Column(Modifier.fillMaxSize()) {
                val new = Uri.fromFile(m.file); var old by remember { mutableStateOf(false) }
                Exit(tr("Close"), Glyph.CLOSE, onClick = leave)
                // On a small phone the bars leave room for what plays them.
                BoxWithConstraints(Modifier.weight(1f)) { val low = maxHeight < 480.dp * LocalDensity.current.fontScale; Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
                    Title(tr("Another voice"), if (low) 36.sp else 46.sp, Modifier.padding(top = if (low) 4.dp else 14.dp), p.lit, least = 24.sp)
                    Wave(if (old) yours!! else m.levels, player, Modifier.padding(vertical = if (low) 16.dp else 44.dp).fillMaxWidth().height(if (low) 72.dp else 190.dp))
                    Buttons {
                        Hear(tr("The new one"), player.playing == new, Modifier.weight(1f).fillMaxHeight()) { old = false; player.toggle(new) }
                        Hear(tr("Yours"), player.playing == uri, Modifier.weight(1f).fillMaxHeight()) { old = true; player.toggle(uri) }
                    }
                    Link(tr("Try another voice"), Modifier.heightIn(min = 60.dp), p.lit, Glyph.AGAIN) { turn++ }
                } }
                Text(kept ?: tr("Your words and your accent are still yours."), Modifier.padding(horizontal = 20.dp, vertical = 12.dp), color = p.soft, fontSize = 16.sp)
                Buttons(Modifier.padding(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 22.dp).navigationBarsPadding()) {
                    Quiet(tr("Save"), Modifier.weight(1f).fillMaxHeight(), enabled = kept == null) { keep(m.file) }; Primary(tr("Share"), Modifier.weight(1f).fillMaxHeight()) { share(m.file) }
                }
            }
        }
    }
    if (leaving) Lose(tr("Leave without this voice?"), tr("Next time it will be another one."), { leaving = false }, onClose)
}

/** How loud it is along the way, with what has been heard in the colour of the month. */
@Composable
private fun Wave(levels: List<Float>, player: Player, modifier: Modifier) {
    val p = LocalPalette.current; var heard by remember { mutableFloatStateOf(1f) }
    LaunchedEffect(player.playing) { while (player.playing != null) { withFrameNanos { }; heard = player.heard }; heard = 1f }
    Canvas(modifier) {
        val step = size.width / levels.size; val wide = step * .62f
        levels.forEachIndexed { i, v ->
            val tall = (size.height * v).coerceAtLeast(wide)
            drawRoundRect(if (i < heard * levels.size) p.lit else lerp(p.deep, Color.White, .35f), Offset(i * step + (step - wide) / 2, (size.height - tall) / 2), Size(wide, tall), CornerRadius(wide / 2))
        }
    }
}

@Composable
private fun Hear(text: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val p = LocalPalette.current; val color = if (on) p.deep else Color.White; val shape = RoundedCornerShape(20.dp)
    Row(
        modifier.heightIn(min = 64.dp).clip(shape).background(if (on) Color.White else p.rule).clickable(role = Role.Button, onClickLabel = if (on) tr("Stop") else tr("Listen"), onClick = onClick).padding(horizontal = 12.dp),
        Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), Alignment.CenterVertically,
    ) { Icon(if (on) Glyph.STOP else Glyph.PLAY, 26.dp, color); Text(text, color = color, fontWeight = FontWeight.Bold) }
}
