package app.careta.ui

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.careta.core.Identity
import app.careta.data.AppState
import app.careta.data.NOTHING
import app.careta.docs.*
import app.careta.media.Library
import app.careta.media.NotSafe
import app.careta.share.AppChoice
import app.careta.share.WhoCard
import kotlinx.coroutines.*
import java.io.IOException

@Composable
fun Scan(state: AppState, nav: Navigator) {
    val pick = rememberLauncherForActivityResult(OpenDocument()) { uri -> if (uri != null) nav.open(Screen.Doc(uri)) }
    val film = rememberLauncherForActivityResult(OpenDocument()) { uri -> if (uri != null) nav.open(Screen.Video(uri)) }
    Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp)) {
        Title("Scan a file", 34.sp)
        Note("See what it gives away about you before you share it.", Modifier.padding(top = 6.dp, bottom = 20.dp))
        Card(Color.White) {
            Icon(Glyph.FILE, 40.dp)
            Section("Documents", Modifier.padding(top = 12.dp))
            Text("PDF, Word, Excel and PowerPoint. Careta finds covered text, comments, names and dates, then makes a clean or a fake copy.", Modifier.padding(top = 6.dp, bottom = 16.dp), fontSize = 15.sp, lineHeight = 21.sp)
            BigButton("Choose a document") { Away.leaving(); pick.launch(Documents.types.toTypedArray()) }
        }
        Spacer(Modifier.height(14.dp))
        Card(Color.White) {
            Icon(Glyph.PHOTOS, 40.dp)
            Section("Photos", Modifier.padding(top = 12.dp))
            Text("New photos already get a safe copy. Look inside any photo to see what the original says.", Modifier.padding(top = 6.dp, bottom = 16.dp), fontSize = 15.sp, lineHeight = 21.sp)
            BigButton("Choose a photo", light = true, back = Ground) { nav.open(Screen.Inspector) }
        }
        Spacer(Modifier.height(14.dp))
        Card(Color.White) {
            Icon(Glyph.PLAY, 40.dp)
            Section("Videos", Modifier.padding(top = 12.dp))
            Text("They carry the place, the time and your phone too, and sometimes the part you trimmed off.", Modifier.padding(top = 6.dp, bottom = 16.dp), fontSize = 15.sp, lineHeight = 21.sp)
            BigButton("Choose a video", light = true, back = Ground) { Away.leaving(); film.launch(arrayOf("video/*")) }
        }
        Note("You can also share a video or a document to Careta from another app. Your original is never changed.", Modifier.padding(vertical = 18.dp))
    }
}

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
    var keep by remember { mutableStateOf<Boolean?>(null) }
    var name by remember { mutableStateOf("") }
    var progress by remember { mutableFloatStateOf(0f) }
    var working by remember { mutableStateOf<Job?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }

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
            report = r; name = Names.suggest(d.name, r.people); if (r.ask == null) keep = false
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
        problem = null
        working = scope.launch {
            problem = try {
                val m = heavy { step -> d.make(who?.let { Documents.author(it, r, state.settings.dates, state.seed) }, keep == true, name, step) }
                then(m)
            } catch (e: IOException) { ensureActive(); if (e is NotSafe) "No copy was made. ${e.message}" else "The copy couldn’t be saved. ${e.message ?: ""}".trim() }
            working = null
        }
    }

    val back = { if (stage == Stage.Sending) { stage = Stage.Found; problem = null } else onClose() }
    BackHandler(onBack = back)
    Column(Modifier.fillMaxSize().background(Ground)) {
        Bar(when (stage) { is Stage.Done -> "Copy ready"; Stage.Sending -> "Where is it going?"; else -> "Scan" }, back)
        when (val s = stage) {
            Stage.Reading -> Waiting(doc?.name, "Looking inside…", progress)
            is Stage.Failed -> Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
                Card(Color(0xFFFBDDD6)) { Section("No copy of this one"); Text(s.why, Modifier.padding(top = 6.dp)) }
                Note("Your original hasn’t changed.", Modifier.padding(vertical = 14.dp))
                Spacer(Modifier.weight(1f))
                BigButton("Close", Modifier.padding(vertical = 12.dp).navigationBarsPadding(), onClick = onClose)
            }
            Stage.Found -> if (working != null) Waiting(doc?.name, "Making the copy and checking it…", progress) else Findings(
                state, doc!!, report!!, keep, { keep = it }, name, { name = it }, problem, sending,
                onCopy = { who -> make(who) { m ->
                    val (at, called) = withContext(Dispatchers.IO) { Library(context).keep(m.file, doc!!.kind.mime) }
                    stage = Stage.Done(called, at, who, m.remains); null
                } },
                onSend = { problem = null; stage = Stage.Sending },
            )
            Stage.Sending -> if (working != null) Waiting(doc?.name, "Making the copy and checking it…", progress) else Send(state, doc!!.kind, Documents.owner(state, report!!), problem) { app, who -> make(who) { m ->
                val shared = withContext(Dispatchers.IO) { Library(context).shareable(m.file) }
                try { context.startActivity(send(shared, doc!!.kind.mime).setComponent(ComponentName(app.app, app.activity))); if (sending) onClose() else stage = Stage.Found; null }
                catch (_: ActivityNotFoundException) { "${app.label} can’t take this document." } catch (_: SecurityException) { "${app.label} didn’t accept the document." }
            } }
            is Stage.Done -> Finished(s, doc!!.kind, onClose)
        }
    }
}

private fun send(uri: Uri, mime: String) = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).apply { clipData = android.content.ClipData.newRawUri(null, uri) }

@Composable
private fun Waiting(name: String?, what: String, progress: Float) = Column(Modifier.fillMaxSize().padding(horizontal = 40.dp), Arrangement.Center, Alignment.CenterHorizontally) {
    Icon(Glyph.FILE, 72.dp)
    Section(what, Modifier.padding(top = 20.dp))
    Note(name ?: "", Modifier.padding(top = 4.dp, bottom = 20.dp))
    Box(Modifier.fillMaxWidth().height(10.dp).clip(CircleShape).background(Line).clearAndSetSemantics { }) { Box(Modifier.fillMaxWidth(progress.coerceIn(0.02f, 1f)).fillMaxHeight().clip(CircleShape).background(Ink)) }
    Note("Long documents can take a minute.", Modifier.padding(top = 14.dp, bottom = 80.dp))
}

@Composable
private fun Findings(
    state: AppState, doc: DocWork, r: Report, keep: Boolean?, onKeep: (Boolean) -> Unit, name: String, onName: (String) -> Unit, problem: String?, sending: Boolean,
    onCopy: (Identity?) -> Unit, onSend: () -> Unit,
) {
    val who = Documents.owner(state, r)
    val ready = keep != null
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
            val n = r.findings.size
            Title(when (n) { 0 -> "This file gives nothing away"; 1 -> "This file gives away 1 thing"; else -> "This file gives away $n things" }, 28.sp)
            Note("${doc.kind.label}: ${doc.name}", Modifier.padding(top = 6.dp, bottom = 8.dp))
            for (level in Level.entries) {
                val some = r.findings.filter { it.level == level }
                if (some.isEmpty()) continue
                Section(level.label, Modifier.padding(top = 16.dp, bottom = 2.dp))
                some.forEach { FindingRow(it) }
            }
            if (r.signed) Card(Yellow, Modifier.padding(top = 18.dp)) {
                Text("This document is signed", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Text("The signature only counts on the original. The copy won’t have it.", fontSize = 15.sp, lineHeight = 20.sp)
            }
            r.ask?.let { a ->
                Section(a.question, Modifier.padding(top = 24.dp, bottom = 8.dp))
                Column(Modifier.selectableGroup(), Arrangement.spacedBy(8.dp)) {
                    Option(a.drop, a.dropNote, keep == false) { onKeep(false) }
                    Option(a.keep, a.keepNote, keep == true) { onKeep(true) }
                }
            }
            Section("Name of the copy", Modifier.padding(top = 24.dp, bottom = 8.dp))
            Field(name, "Name of the copy") { onName(it.take(100)) }
            val telling = Names.telling(name, r.people)
            if (telling.isNotEmpty()) Text("This name still says “${telling.joinToString(" ")}”.", Modifier.padding(top = 6.dp), color = Danger, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            else if (name != Names.tidy(Names.base(doc.name))) Note("The original is called ${doc.name}", Modifier.padding(top = 6.dp))
            Note("Careta can’t change what you wrote. Names, places and pictures you can see on the pages stay.", Modifier.padding(vertical = 20.dp))
        }
        Column(Modifier.background(Ground).padding(horizontal = 20.dp, vertical = 12.dp).navigationBarsPadding(), Arrangement.spacedBy(10.dp)) {
            problem?.let { Text(it, color = Danger, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, lineHeight = 20.sp) }
            if (!ready) Note("First choose what to do with ${if (r.ask!!.question.contains("comments")) "the comments" else "it"} above.")
            if (sending) BigButton("Choose where to send it", enabled = ready, onClick = onSend)
            BigButton("Copy as ${who.cityKey}", light = sending, enabled = ready) { onCopy(who) }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                BigButton("Copy with nothing", Modifier.weight(1.3f), light = true, enabled = ready) { onCopy(null) }
                if (!sending) BigButton("Share", Modifier.weight(1f), light = true, enabled = ready, onClick = onSend)
            }
        }
    }
}

@Composable
private fun FindingRow(f: Finding) {
    Row(Modifier.padding(vertical = 12.dp), Arrangement.spacedBy(14.dp)) {
        Icon(when (f.level) { Level.CRITICAL -> Glyph.EYE; Level.WHO -> Glyph.PERSON; Level.MINOR -> Glyph.INFO }, 26.dp, if (f.level == Level.MINOR) Muted else Danger)
        Column {
            Text(f.title, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Text(f.detail, fontSize = 15.sp, lineHeight = 20.sp, color = Muted, maxLines = 14, overflow = TextOverflow.Ellipsis)
        }
    }
    HorizontalDivider(color = Line)
}

@Composable
private fun Option(title: String, note: String, on: Boolean, onPick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Color.White).selectable(on, role = Role.RadioButton, onClick = onPick).padding(16.dp),
    Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
) {
    Box(Modifier.size(26.dp).background(if (on) Ink else Line, CircleShape), Alignment.Center) { if (on) Icon(Glyph.CHECK, 18.dp, Color.White) }
    Column { Text(title, fontSize = 17.sp, fontWeight = FontWeight.Bold); Text(note, fontSize = 14.sp, lineHeight = 19.sp, color = Muted) }
}

/** Picks the app a document goes to, which decides who it's from. */
@Composable
private fun Send(state: AppState, kind: DocKind, owner: Identity, problem: String?, onSend: (ShareApp, Identity?) -> Unit) {
    val context = LocalContext.current
    val apps = remember { shareApps(context, kind.mime).sortedByDescending { it.app in state.rules } }
    var app by remember { mutableStateOf(apps.firstOrNull()) }
    Column(Modifier.fillMaxSize()) {
        LazyRow(contentPadding = PaddingValues(horizontal = 14.dp)) { items(apps, key = { it.app + it.activity }) { a -> AppChoice(a, a == app) { app = a } } }
        Column(Modifier.padding(20.dp).navigationBarsPadding(), Arrangement.spacedBy(12.dp)) {
            val chosen = app
            if (chosen == null) Text("No app on this phone accepts ${kind.label} files.") else {
                val who = when (val slot = state.rules[chosen.app]) { null -> owner; NOTHING -> null; else -> state.identity(slot) }
                WhoCard(who, when {
                    who == null -> "All metadata is removed"
                    chosen.app in state.rules -> "${appName(context, chosen.app)} always gets ${who.cityKey}"
                    who == state.today() -> "${who.name}, this month’s identity"
                    else -> "${who.name}, your identity when this was made"
                })
                problem?.let { Text(it, color = Danger, fontWeight = FontWeight.SemiBold, fontSize = 15.sp) }
                BigButton(if (who == null) "Share with nothing" else "Share as ${who.cityKey}") { onSend(chosen, who) }
                if (who != null) BigButton("Share with nothing", light = true) { onSend(chosen, null) }
            }
        }
    }
}

@Composable
private fun Finished(s: Stage.Done, kind: DocKind, onClose: () -> Unit) {
    val context = LocalContext.current
    fun start(i: Intent) = try { context.startActivity(i) } catch (_: ActivityNotFoundException) { Toast.makeText(context, "No app on this phone opens ${kind.label} files", Toast.LENGTH_LONG).show() }
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            WhoCard(s.who, s.who?.let { "By ${it.name}" } ?: "No author, dates or program")
            Section(s.name, Modifier.padding(top = 20.dp))
            Note("It’s in the Safe folder, inside Download. Careta checked it and won’t delete it.", Modifier.padding(top = 4.dp))
            Section("What can remain", Modifier.padding(top = 26.dp, bottom = 6.dp))
            for (r in s.remains + listOf("What you wrote: names in the text, your language and your style.", "An expert could tell that the file was rebuilt, but not what was in it before.")) Row(Modifier.padding(vertical = 7.dp), Arrangement.spacedBy(12.dp)) {
                Icon(Glyph.INFO, 22.dp, Muted); Text(r, fontSize = 15.sp, lineHeight = 21.sp)
            }
            Spacer(Modifier.height(20.dp))
        }
        Column(Modifier.padding(vertical = 12.dp).navigationBarsPadding(), Arrangement.spacedBy(10.dp)) {
            BigButton("Share the copy") {
                start(Intent.createChooser(send(s.uri, kind.mime), null).putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(ComponentName(context, app.careta.share.ShareActivity::class.java))))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                BigButton("Open it", Modifier.weight(1f), light = true) { start(Intent(Intent.ACTION_VIEW).setDataAndType(s.uri, kind.mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
                BigButton("Done", Modifier.weight(1f), light = true, onClick = onClose)
            }
        }
    }
}
