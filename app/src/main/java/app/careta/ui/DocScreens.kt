package app.careta.ui

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.careta.core.Identity
import app.careta.core.tr
import app.careta.data.AppState
import app.careta.data.NOTHING
import app.careta.docs.*
import app.careta.media.Library
import app.careta.media.NotSafe
import java.io.IOException
import kotlinx.coroutines.*

/** What a document screen works with, so tests can use their own. */
interface DocWork {
    val name: String
    val kind: DocKind
    fun scan(step: (Float) -> Unit): Report
    fun make(who: Author?, keep: Boolean, name: String, step: (Float) -> Unit): Made
    fun close()
}

private class RealDoc(val d: Document) : DocWork {
    override val name get() = d.name
    override val kind get() = d.kind
    override fun scan(step: (Float) -> Unit) = d.scan(step)
    override fun make(who: Author?, keep: Boolean, name: String, step: (Float) -> Unit) = d.make(who, keep, name, step)
    override fun close() = d.close()
}

/** Replaced in tests. */
var openDoc: (Context, Uri) -> DocWork = { context, uri -> RealDoc(Documents.open(context, uri)) }

private sealed interface Stage {
    data object Reading : Stage
    data class Failed(val why: String) : Stage
    data object Found : Stage
    data object Sending : Stage
    data class Done(val name: String, val uri: Uri, val who: Identity?, val remains: List<String>) : Stage
}

/** From reading a document to its copy. [sending] when another app shared it here, so it's on its way somewhere. */
@Composable
fun DocScreen(state: AppState, uri: Uri, sending: Boolean, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var stage by remember { mutableStateOf<Stage>(Stage.Reading) }
    var doc by remember { mutableStateOf<DocWork?>(null) }
    var report by remember { mutableStateOf<Report?>(null) }
    var name by rememberSaveable { mutableStateOf("") }
    var progress by remember { mutableFloatStateOf(0f) }
    var working by remember { mutableStateOf<Job?>(null) }; var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    // What waits for the person to say what happens with the comments.
    var asking by remember { mutableStateOf<((Boolean) -> Unit)?>(null) }

    // Whoever leaves the screen doesn't have to wait: the next step notices and stops, and only then is the file deleted.
    suspend fun <T> heavy(act: (step: (Float) -> Unit) -> T): T = withContext(Dispatchers.Default) {
        progress = 0f
        act { f -> ensureActive(); progress = f }
    }
    LaunchedEffect(uri) {
        try {
            withContext(Dispatchers.IO + NonCancellable) { doc = openDoc(context, uri) }
            val d = doc!!
            val r = heavy { d.scan(it) }
            report = r; if (name.isEmpty()) name = Names.suggest(d.name, r.people)
            stage = Stage.Found
            awaitCancellation()
        } catch (e: NotSafe) {
            ensureActive()
            stage = Stage.Failed(e.message!!)
        } finally {
            withContext(NonCancellable + Dispatchers.IO) { working?.join(); doc?.close() }
        }
    }

    fun make(who: Identity?, then: suspend (Made) -> String?) {
        val d = doc ?: return; val r = report ?: return
        fun start(keep: Boolean) {
            val before = working; problem = null; progress = 0f; busy = true
            working = scope.launch {
                before?.join()
                problem = try {
                    val m = heavy { step -> d.make(who?.let { Documents.author(it, r, state.settings.dates, by = state.settings.shift) }, keep, name, step) }
                    then(m)
                } catch (e: IOException) { ensureActive(); if (e is NotSafe) tr("No copy was made. {0}", e.message) else tr("The copy couldn’t be saved. {0}", e.message ?: "").trim() }
                busy = false
            }
        }
        if (r.ask == null) start(false) else asking = ::start
    }

    fun save(who: Identity?) = make(who) { m ->
        val (at, called) = withContext(Dispatchers.IO) { Library(context).keep(m.file, doc!!.kind.mime) }
        stage = Stage.Done(called, at, who, m.remains); null
    }

    fun send(app: ShareApp, who: Identity?) = if (app.saves) save(who) else make(who) { m ->
        val shared = withContext(Dispatchers.IO) { Library(context).shareable(m.file) }
        try { context.startActivity(send(shared, doc!!.kind.mime).setComponent(ComponentName(app.app, app.activity))); onClose(); null }
        catch (_: ActivityNotFoundException) { tr("{0} can’t take this document.", app.label) } catch (_: SecurityException) { tr("{0} didn’t accept the document.", app.label) }
    }

    val back = { if (busy) { working?.cancel(); busy = false } else if (stage == Stage.Sending) { stage = Stage.Found; problem = null } else onClose() }
    BackHandler(onBack = back)
    val owner = report?.let { Documents.owner(state, it) } ?: state.today()
    Cloak(fading(looks[owner.slot].palette)) { Box(Modifier.fillMaxSize().background(LocalPalette.current.deep)) {
        val s = stage
        when {
            busy -> Waiting(owner.slot, tr("Making the copy and checking it"), progress, back)
            s == Stage.Reading -> Waiting(owner.slot, tr("Looking inside"), progress, back)
            s is Stage.Failed -> Refused(s.why, tr("Your original hasn’t changed."), onClose)
            s is Stage.Done -> Finished(s, doc!!.kind, onClose)
            s == Stage.Sending -> Send(state, doc!!.kind, owner, problem, back, ::send)
            else -> Findings(doc!!, report!!, owner, name, { name = it }, problem, onClose, if (sending) ({ problem = null; stage = Stage.Sending }) else null, ::save)
        }
        asking?.let { go -> Question(report!!.ask!!, { asking = null }) { keep -> asking = null; go(keep) } }
    } }
}

private fun send(uri: Uri, mime: String) = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).apply { clipData = android.content.ClipData.newRawUri(null, uri) }

/** What a document gives away. With [onSend] it's on its way to another app, and otherwise its copy stays on the phone. */
@Composable
private fun Findings(doc: DocWork, r: Report, who: Identity, name: String, onName: (String) -> Unit, problem: String?, onClose: () -> Unit, onSend: (() -> Unit)?, onCopy: (Identity?) -> Unit) {
    val p = LocalPalette.current; var naming by rememberSaveable { mutableStateOf(false) }
    val told = Names.telling(doc.name, r.people).isNotEmpty(); val still = Names.telling(name, r.people)
    Split(.355f, { Page(Modifier.fillMaxSize()); Exit(tr("Close"), Glyph.CLOSE, over = true, onClick = onClose) }, {
        problem?.let { Text(it, Modifier.padding(bottom = 12.dp), color = p.lit, fontWeight = FontWeight.Bold) }
        if (onSend != null) Primary(tr("Share"), onClick = onSend) else Buttons {
            Quiet(tr("No data"), Modifier.weight(1f).fillMaxHeight()) { onCopy(null) }; Primary(tr("As {0}", who.cityName), Modifier.weight(1f).fillMaxHeight()) { onCopy(who) }
        }
    }) {
        Title(givesAway(r.findings.size + if (told) 1 else 0), 36.sp, Modifier.padding(top = 22.dp, bottom = 8.dp), p.lit)
        for (f in r.findings.sortedBy { it.level }) if (f.brief) Says(f.title, f.detail) else Tells(f)
        if (told) Says(tr("Name"), doc.name)
        Line(tr("Name of the copy"), name, last = true) { naming = true }
        if (still.isNotEmpty()) Text(tr("This name still says “{0}”.", still.joinToString(" ")), Modifier.padding(bottom = 12.dp), color = p.lit, fontWeight = FontWeight.Bold)
        if (r.signed) Text(tr("The signature only counts on the original."), Modifier.padding(vertical = 8.dp), color = p.soft)
    }
    if (naming) Sheet(tr("Name of the copy"), { naming = false }) { hide ->
        Entry(name, tr("Name of the copy"), above = false) { onName(it.take(100)) }
        if (still.isNotEmpty()) Text(tr("This name still says “{0}”.", still.joinToString(" ")), Modifier.padding(top = 10.dp), color = p.lit, fontWeight = FontWeight.Bold)
        Primary(tr("Done"), Modifier.padding(top = 18.dp).fillMaxWidth()) { hide { naming = false } }
    }
}

/** Something that takes more than a word to say. Long ones open when touched. */
@Composable
private fun Tells(f: Finding) {
    val p = LocalPalette.current; var all by rememberSaveable { mutableStateOf(false) }; var cut by remember { mutableStateOf(false) }
    Column(Modifier.clickable(cut || all, onClickLabel = if (all) tr("Show less") else tr("Show all")) { all = !all }.fillMaxWidth().padding(vertical = 14.dp)) {
        Text(f.title, fontWeight = FontWeight.Bold)
        Text(f.detail, Modifier.padding(top = 3.dp), color = p.soft, fontSize = 16.sp, maxLines = if (all) Int.MAX_VALUE else 3, overflow = TextOverflow.Ellipsis, onTextLayout = { if (!all) cut = it.hasVisualOverflow })
    }
    HorizontalDivider(color = p.rule)
}

/** The only thing to decide, when the copy is asked for. */
@Composable
private fun Question(a: Ask, onClose: () -> Unit, onKeep: (Boolean) -> Unit) = Sheet(a.question, onClose) { hide ->
    val p = LocalPalette.current
    for ((keep, title, note) in listOf(Triple(false, a.drop, a.dropNote), Triple(true, a.keep, a.keepNote))) {
        Row(Modifier.clickable(role = Role.Button) { hide { onKeep(keep) } }.fillMaxWidth().heightIn(min = 72.dp).padding(vertical = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text(title, color = p.lit, fontWeight = FontWeight.Bold); Text(note, Modifier.padding(top = 2.dp), fontSize = 16.sp) }
            Icon(Glyph.GO, 20.dp, p.soft)
        }
        if (!keep) HorizontalDivider(color = p.ruleUp)
    }
}

/** Picks the app a document goes to, which decides who it's from. */
@Composable
private fun Send(state: AppState, kind: DocKind, owner: Identity, problem: String?, onBack: () -> Unit, onSend: (ShareApp, Identity?) -> Unit) {
    val context = LocalContext.current; val apps = remember { state.byUse(shareApps(context, kind.mime)) { it.app } }; val safe = remember { justCopy() }
    var chosen by remember { mutableStateOf(apps.firstOrNull() ?: safe) }
    val who = when (val slot = state.rules[chosen.app]) { null -> owner; NOTHING -> null; else -> state.identity(slot) }
    Cloak(fading(looks[(who ?: owner).slot].palette)) {
        Split(.355f, { Page(Modifier.fillMaxSize()); Exit(tr("Back"), Glyph.BACK, over = true, onClick = onBack) }, {
            problem?.let { Text(it, Modifier.padding(bottom = 12.dp), color = LocalPalette.current.lit, fontWeight = FontWeight.Bold) }
            Buttons {
                if (who != null) Quiet(tr("No data"), Modifier.weight(1f).fillMaxHeight()) { onSend(chosen, null) }
                Primary(if (who == null) { if (chosen.saves) tr("Save") else tr("Share") } else if (chosen.saves) tr("Save as {0}", who.cityName) else tr("As {0}", who.cityName), Modifier.weight(1f).fillMaxHeight()) { onSend(chosen, who) }
            }
        }) {
            Title(tr("Where is it going?"), 36.sp, Modifier.padding(top = 24.dp))
            if (apps.isEmpty()) Text(tr("No app on this phone accepts {0} files.", kind.label), Modifier.padding(top = 12.dp), color = LocalPalette.current.soft)
            Places(apps, chosen, Modifier.padding(top = 18.dp).bleed(20.dp)) { chosen = it }
            GoesAs(who, who?.name, Modifier.padding(top = 20.dp))
        }
    }
}

@Composable
private fun Finished(s: Stage.Done, kind: DocKind, onClose: () -> Unit) {
    val context = LocalContext.current; val p = LocalPalette.current
    fun start(i: Intent) { Away.leaving(); try { context.startActivity(i) } catch (_: ActivityNotFoundException) { Away.back(); Toast.makeText(context, tr("No app on this phone opens {0} files", kind.label), Toast.LENGTH_LONG).show() } }
    Split(.45f, {
        Page(Modifier.fillMaxSize())
        Box(Modifier.align(Alignment.BottomEnd).padding(end = 32.dp, bottom = 32.dp).size(132.dp).background(p.deep, CircleShape), Alignment.Center) { if (s.who == null) Bare(70.dp) else Mask(s.who.slot, 84.dp, ground = p.deep) }
        Exit(tr("Close"), Glyph.CLOSE, over = true, onClick = onClose)
    }, {
        Buttons {
            Quiet(tr("Open"), Modifier.weight(1f).fillMaxHeight()) { start(Intent(Intent.ACTION_VIEW).setDataAndType(s.uri, kind.mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
            Primary(tr("Share"), Modifier.weight(1f).fillMaxHeight()) {
                start(Intent.createChooser(send(s.uri, kind.mime), null).putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(ComponentName(context, app.careta.share.ShareActivity::class.java))))
            }
        }
    }) {
        Title(tr("Copy ready"), 36.sp, Modifier.padding(top = 24.dp), p.lit)
        Text(s.name, Modifier.padding(top = 6.dp), fontWeight = FontWeight.Bold)
        Text(tr("In Download/Safe"), color = p.soft, fontSize = 16.sp)
        for (r in listOf(tr("What the pages say doesn’t change.")) + s.remains) Text(r, Modifier.padding(top = 14.dp), color = p.soft, fontSize = 16.sp)
    }
}

/** A written page on a table. */
@Composable
private fun Page(modifier: Modifier) = Canvas(modifier.background(Color(0xFFC9935F)).clipToBounds()) {
    val k = maxOf(size.width / 390, size.height / 380)
    withTransform({ translate((size.width - 390 * k) / 2, 0f); scale(k, k, Offset.Zero); rotate(-4f, Offset(195f, 190f)) }) {
        drawPath(Path().apply { moveTo(118f, 62f); lineTo(246f, 62f); lineTo(278f, 94f); lineTo(278f, 460f); lineTo(118f, 460f); close() }, Color.White)
        drawPath(Path().apply { moveTo(246f, 62f); lineTo(246f, 94f); lineTo(278f, 94f); close() }, Color(0xFFC6D2DC))
        drawRoundRect(Color(0xFF14213A), Offset(146f, 112f), Size(84f, 15f), CornerRadius(3f))
        listOf(104, 96, 104, 72, 104, 88, 104, 92, 80).forEachIndexed { i, w -> drawRoundRect(Color(0xFFAEB9C4), Offset(146f, 146f + 20 * i + if (i > 3) 10 else 0), Size(w.toFloat(), 9f), CornerRadius(2f)) }
    }
}
