package app.careta.ui

import app.careta.core.tr
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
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
    val sound = rememberLauncherForActivityResult(OpenDocument()) { uri -> if (uri != null) nav.open(Screen.Voice(uri)) }
    val context = LocalContext.current
    val card = rememberLauncherForActivityResult(OpenMultipleDocuments()) { uris -> if (uris.isNotEmpty()) context.startActivity(shareIntent(context, uris, video = false, mark = true)) }
    Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp)) {
        Title(tr("Scan a file"), 34.sp)
        Note(tr("See what it gives away about you before you share it."), Modifier.padding(top = 6.dp, bottom = 20.dp))
        Card(Color.White) {
            Icon(Glyph.FILE, 40.dp)
            Section(tr("Documents"), Modifier.padding(top = 12.dp))
            Text(tr("PDF, Word, Excel and PowerPoint. Careta finds covered text, comments, names and dates, then makes a clean or a fake copy."), Modifier.padding(top = 6.dp, bottom = 16.dp), fontSize = 15.sp, lineHeight = 21.sp)
            BigButton(tr("Choose a document")) { Away.leaving(); pick.launch(Documents.types.toTypedArray()) }
        }
        Spacer(Modifier.height(14.dp))
        Card(Color.White) {
            Icon(Glyph.PHOTOS, 40.dp)
            Section(tr("Photos"), Modifier.padding(top = 12.dp))
            Text(tr("New photos already get a safe copy. Look inside any photo to see what the original says, and cover what nobody should see."), Modifier.padding(top = 6.dp, bottom = 16.dp), fontSize = 15.sp, lineHeight = 21.sp)
            BigButton(tr("Choose a photo"), light = true, back = Ground) { nav.open(Screen.Inspector) }
        }
        Spacer(Modifier.height(14.dp))
        Card(Color.White) {
            Icon(Glyph.PERSON, 40.dp)
            Section(tr("ID cards"), Modifier.padding(top = 12.dp))
            Text(tr("When someone asks for a photo of your ID, send a copy marked for them: their name goes across it and only what they need stays in sight."), Modifier.padding(top = 6.dp, bottom = 16.dp), fontSize = 15.sp, lineHeight = 21.sp)
            BigButton(tr("Choose both sides"), light = true, back = Ground) { Away.leaving(); card.launch(arrayOf("image/*")) }
        }
        Spacer(Modifier.height(14.dp))
        Card(Color.White) {
            Icon(Glyph.PEN, 40.dp)
            Section(tr("Text for an AI"), Modifier.padding(top = 12.dp))
            Text(tr("Changes names, IDs, accounts and addresses for made-up ones before you paste it, and puts yours back in the answer."), Modifier.padding(top = 6.dp, bottom = 16.dp), fontSize = 15.sp, lineHeight = 21.sp)
            BigButton(tr("Write or paste"), light = true, back = Ground) { nav.open(Screen.Text) }
        }
        Spacer(Modifier.height(14.dp))
        Card(Color.White) {
            Icon(Glyph.PLAY, 40.dp)
            Section(tr("Videos"), Modifier.padding(top = 12.dp))
            Text(tr("They carry the place, the time and your phone too, and sometimes the part you trimmed off."), Modifier.padding(top = 6.dp, bottom = 16.dp), fontSize = 15.sp, lineHeight = 21.sp)
            BigButton(tr("Choose a video"), light = true, back = Ground) { Away.leaving(); film.launch(arrayOf("video/*")) }
        }
        Spacer(Modifier.height(14.dp))
        Card(Color.White) {
            Icon(Glyph.MIC, 40.dp)
            Section(tr("Voice notes"), Modifier.padding(top = 12.dp))
            Text(tr("Says the same with another voice, for when you don’t want to be recognised."), Modifier.padding(top = 6.dp, bottom = 16.dp), fontSize = 15.sp, lineHeight = 21.sp)
            BigButton(tr("Choose a recording"), light = true, back = Ground) { Away.leaving(); sound.launch(arrayOf("audio/*", "application/ogg")) }
        }
        Note(tr("You can also share a video, a recording or a document to Careta from another app. Your original is never changed."), Modifier.padding(vertical = 18.dp))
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
    var keep by rememberSaveable { mutableStateOf<Boolean?>(null) }
    var name by rememberSaveable { mutableStateOf("") }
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
            report = r; if (name.isEmpty()) name = Names.suggest(d.name, r.people); if (r.ask == null) keep = false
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
                val m = heavy { step -> d.make(who?.let { Documents.author(it, r, state.settings.dates, by = state.settings.shift) }, keep == true, name, step) }
                then(m)
            } catch (e: IOException) { ensureActive(); if (e is NotSafe) tr("No copy was made. {0}", e.message) else tr("The copy couldn’t be saved. {0}", e.message ?: "").trim() }
            working = null
        }
    }

    fun save(who: Identity?) = make(who) { m ->
        val (at, called) = withContext(Dispatchers.IO) { Library(context).keep(m.file, doc!!.kind.mime) }
        stage = Stage.Done(called, at, who, m.remains); null
    }

    val back = { if (stage == Stage.Sending) { stage = Stage.Found; problem = null } else onClose() }
    BackHandler(onBack = back)
    Column(Modifier.fillMaxSize().background(Ground)) {
        Bar(when (stage) { is Stage.Done -> tr("Copy ready"); Stage.Sending -> tr("Where is it going?"); else -> tr("Scan") }, back)
        when (val s = stage) {
            Stage.Reading -> Waiting(doc?.name, tr("Looking inside…"), progress)
            is Stage.Failed -> Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
                Card(Color(0xFFFBDDD6)) { Section(tr("No copy of this one")); Text(s.why, Modifier.padding(top = 6.dp)) }
                Note(tr("Your original hasn’t changed."), Modifier.padding(vertical = 14.dp))
                Spacer(Modifier.weight(1f))
                BigButton(tr("Close"), Modifier.padding(vertical = 12.dp).navigationBarsPadding(), onClick = onClose)
            }
            Stage.Found -> if (working != null) Waiting(doc?.name, tr("Making the copy and checking it…"), progress) else Findings(
                state, doc!!, report!!, keep, { keep = it }, name, { name = it }, problem, sending,
                onCopy = ::save,
                onSend = { problem = null; stage = Stage.Sending },
            )
            Stage.Sending -> if (working != null) Waiting(doc?.name, tr("Making the copy and checking it…"), progress) else Send(state, doc!!.kind, Documents.owner(state, report!!), problem) { app, who -> if (app.saves) save(who) else make(who) { m ->
                val shared = withContext(Dispatchers.IO) { Library(context).shareable(m.file) }
                try { context.startActivity(send(shared, doc!!.kind.mime).setComponent(ComponentName(app.app, app.activity))); if (sending) onClose() else stage = Stage.Found; null }
                catch (_: ActivityNotFoundException) { tr("{0} can’t take this document.", app.label) } catch (_: SecurityException) { tr("{0} didn’t accept the document.", app.label) }
            } }
            is Stage.Done -> Finished(s, doc!!.kind, onClose)
        }
    }
}

private fun send(uri: Uri, mime: String) = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).apply { clipData = android.content.ClipData.newRawUri(null, uri) }

@Composable
internal fun Waiting(name: String?, what: String, progress: Float, glyph: Glyph = Glyph.FILE, note: String = tr("Long documents can take a minute.")) = Column(Modifier.fillMaxSize().padding(horizontal = 40.dp), Arrangement.Center, Alignment.CenterHorizontally) {
    Icon(glyph, 72.dp)
    Section(what, Modifier.padding(top = 20.dp))
    Note(name ?: "", Modifier.padding(top = 4.dp, bottom = 20.dp))
    Box(Modifier.fillMaxWidth().height(10.dp).clip(CircleShape).background(Line).clearAndSetSemantics { }) { Box(Modifier.fillMaxWidth(progress.coerceIn(0.02f, 1f)).fillMaxHeight().clip(CircleShape).background(Ink)) }
    Note(note, Modifier.padding(top = 14.dp, bottom = 80.dp))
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
            Title(when (n) { 0 -> tr("This file gives nothing away"); 1 -> tr("This file gives away 1 thing"); else -> tr("This file gives away {0} things", n) }, 28.sp)
            Note("${doc.kind.label}: ${doc.name}", Modifier.padding(top = 6.dp, bottom = 8.dp))
            // The only thing to decide goes first: the buttons wait for it.
            r.ask?.let { a ->
                Section(a.question, Modifier.padding(top = 14.dp, bottom = 8.dp))
                Column(Modifier.selectableGroup(), Arrangement.spacedBy(8.dp)) {
                    Option(a.drop, a.dropNote, keep == false) { onKeep(false) }
                    Option(a.keep, a.keepNote, keep == true) { onKeep(true) }
                }
            }
            for (level in Level.entries) {
                val some = r.findings.filter { it.level == level }
                if (some.isEmpty()) continue
                Section(level.label, Modifier.padding(top = 16.dp, bottom = 2.dp))
                some.forEach { FindingRow(it) }
            }
            if (r.signed) Card(Yellow, Modifier.padding(top = 18.dp)) {
                Text(tr("This document is signed"), fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Text(tr("The signature only counts on the original. The copy won’t have it."), fontSize = 15.sp, lineHeight = 20.sp)
            }
            Section(tr("Name of the copy"), Modifier.padding(top = 24.dp, bottom = 8.dp))
            Field(name, tr("Name of the copy")) { onName(it.take(100)) }
            val telling = Names.telling(name, r.people)
            if (telling.isNotEmpty()) Text(tr("This name still says “{0}”.", telling.joinToString(" ")), Modifier.padding(top = 6.dp), color = Danger, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            else if (name != Names.tidy(Names.base(doc.name))) Note(tr("The original is called {0}", doc.name), Modifier.padding(top = 6.dp))
            Note(tr("Careta can’t change what you wrote. Names, places and pictures you can see on the pages stay."), Modifier.padding(vertical = 20.dp))
        }
        Column(Modifier.background(Ground).padding(horizontal = 20.dp, vertical = 12.dp).navigationBarsPadding(), Arrangement.spacedBy(10.dp)) {
            problem?.let { Text(it, color = Danger, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, lineHeight = 20.sp) }
            if (!ready) Note(if (tr("comments") in r.ask!!.question) tr("First choose what to do with the comments above.") else tr("First choose what to do with it above."))
            if (sending) BigButton(tr("Choose where to send it"), enabled = ready, onClick = onSend)
            BigButton(tr("Copy as {0}", who.cityName), light = sending, enabled = ready) { onCopy(who) }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                BigButton(tr("Copy with nothing"), Modifier.weight(1.3f), light = true, enabled = ready) { onCopy(null) }
                if (!sending) BigButton(tr("Share"), Modifier.weight(1f), light = true, enabled = ready, onClick = onSend)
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
    val apps = remember { state.byUse(shareApps(context, kind.mime)) { it.app } }
    val safe = remember { justCopy() }
    var app by remember { mutableStateOf(apps.firstOrNull() ?: safe) }
    Column(Modifier.fillMaxSize()) {
        LazyRow(contentPadding = PaddingValues(horizontal = 14.dp)) { item { AppChoice(safe, app == safe) { app = safe } }; items(apps, key = { it.app + it.activity }) { a -> AppChoice(a, a == app) { app = a } } }
        Column(Modifier.padding(20.dp).navigationBarsPadding(), Arrangement.spacedBy(12.dp)) {
            val chosen = app
            if (apps.isEmpty()) Text(tr("No app on this phone accepts {0} files.", kind.label))
            val who = when (val slot = state.rules[chosen.app]) { null -> owner; NOTHING -> null; else -> state.identity(slot) }
            WhoCard(who, when {
                who == null -> tr("All metadata is removed")
                chosen.app in state.rules -> tr("{0} always gets {1}", appName(context, chosen.app), who.cityName)
                who == state.today() -> tr("{0}, this month’s identity", who.name)
                else -> tr("{0}, your identity when this was made", who.name)
            })
            problem?.let { Text(it, color = Danger, fontWeight = FontWeight.SemiBold, fontSize = 15.sp) }
            BigButton(if (chosen.saves) tr("Save as {0}", who!!.cityName) else if (who == null) tr("Share with nothing") else tr("Share as {0}", who.cityName)) { onSend(chosen, who) }
            if (who != null) BigButton(if (chosen.saves) tr("Save with nothing") else tr("Share with nothing"), light = true) { onSend(chosen, null) }
            if (chosen.saves) Note(tr("It goes to the Safe folder, inside Download."), Modifier.fillMaxWidth(), TextAlign.Center)
        }
    }
}

@Composable
private fun Finished(s: Stage.Done, kind: DocKind, onClose: () -> Unit) {
    val context = LocalContext.current
    fun start(i: Intent) = try { context.startActivity(i) } catch (_: ActivityNotFoundException) { Toast.makeText(context, tr("No app on this phone opens {0} files", kind.label), Toast.LENGTH_LONG).show() }
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            WhoCard(s.who, s.who?.let { tr("By {0}", it.name) } ?: tr("No author, dates or program"))
            Section(s.name, Modifier.padding(top = 20.dp))
            Note(tr("It’s in the Safe folder, inside Download. Careta checked it and won’t delete it."), Modifier.padding(top = 4.dp))
            Section(tr("What can remain"), Modifier.padding(top = 26.dp, bottom = 6.dp))
            for (r in s.remains + listOf(tr("What you wrote: names in the text, your language and your style."), tr("An expert could tell that the file was rebuilt, but not what was in it before."))) Row(Modifier.padding(vertical = 7.dp), Arrangement.spacedBy(12.dp)) {
                Icon(Glyph.INFO, 22.dp, Muted); Text(r, fontSize = 15.sp, lineHeight = 21.sp)
            }
            Spacer(Modifier.height(20.dp))
        }
        Column(Modifier.padding(vertical = 12.dp).navigationBarsPadding(), Arrangement.spacedBy(10.dp)) {
            BigButton(tr("Share the copy")) {
                start(Intent.createChooser(send(s.uri, kind.mime), null).putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(ComponentName(context, app.careta.share.ShareActivity::class.java))))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                BigButton(tr("Open it"), Modifier.weight(1f), light = true) { start(Intent(Intent.ACTION_VIEW).setDataAndType(s.uri, kind.mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
                BigButton(tr("Done"), Modifier.weight(1f), light = true, onClick = onClose)
            }
        }
    }
}
