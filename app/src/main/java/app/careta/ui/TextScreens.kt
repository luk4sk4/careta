package app.careta.ui

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.PersistableBundle
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.careta.core.Habit
import app.careta.core.Style
import app.careta.core.Swap
import app.careta.core.Swapper
import app.careta.core.listed
import app.careta.core.tr
import app.careta.data.Draft
import app.careta.data.Drafts
import app.careta.data.Manner
import app.careta.data.Store
import app.careta.data.Swaps
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A text on its way out: [all] that can be changed, and the [swaps] that were. */
private class Outgoing(val sent: String, val all: List<Swap>, val swaps: List<Swap>, val habits: List<Habit>)

private const val LONGEST = 200_000

/**
 * For what is pasted into an AI. First it goes out with made-up data, then the answer comes here to get the real data back.
 * [first] is what another app sent, and [onReplace] puts the result where it was chosen. With [drafts], what is written is still there
 * next time. Not for other apps: they could show it without going through the lock.
 */
@Composable
fun TextScreen(store: Store, first: String, onReplace: ((String) -> Unit)?, drafts: Drafts? = null, onClose: () -> Unit) {
    val context = LocalContext.current; val state by store.state.collectAsStateWithLifecycle()
    val swaps = remember { Swaps(context) }; val days = state.settings.keepDays; val words = state.settings.words
    var known by remember { mutableStateOf(swaps.all(days)) }
    // A text with made-up data of ours in it is an answer.
    val left = remember { drafts?.read(days) ?: first.take(LONGEST).let { if (Swapper.fakes(it, known).isEmpty()) Draft(it) else Draft(answer = it, back = true) } }
    var back by remember { mutableStateOf(left.back) }
    var mine by remember { mutableStateOf(left.text) }; var theirs by remember { mutableStateOf(left.answer) }
    val text = if (back) theirs else mine
    var off by remember { mutableStateOf(left.off) }
    var manner by remember { mutableStateOf(left.manner) }
    var word by rememberSaveable { mutableStateOf("") }
    var deleting by remember { mutableStateOf(false) }
    var out by remember { mutableStateOf<Outgoing?>(null) }
    // While the text is being written, each person keeps the same made-up name.
    val session = remember { LinkedHashMap<String, Swap>().apply { left.swaps.forEach { put(it.key, it) } } }

    fun keep() { drafts?.keep(Draft(mine, theirs, back, off, manner, synchronized(session) { session.values.filter { it.real in mine } })) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { keep() }
    DisposableEffect(Unit) { onDispose { keep() } }

    LaunchedEffect(text, off, words, manner, back, known) {
        if (back || text.isBlank()) { out = null; return@LaunchedEffect }
        out = withContext(Dispatchers.Default) {
            val found = Swapper.find(text, words); val before = (known + session.values).associateBy { it.key }.values.toList()
            val (_, all) = Swapper.swap(text, found, before); val (new, used) = Swapper.swap(text, found, all, off = off)
            synchronized(session) { all.forEach { session[it.key] = it } }
            val (sent, habits) = if (manner == Manner.PLAIN) Style.plain(new) else new to emptyList()
            Outgoing(if (manner == Manner.ASK) tr("Rewrite this text in a neutral, simple style without changing what it says. Leave names, numbers, emails and addresses exactly as they are. Answer with the text only.") + "\n\n" + sent else sent, all, used, habits)
        }
    }
    val answer = remember(text, back, known) { if (back && text.isNotBlank()) Swapper.restore(text, known) else null }

    fun remembered(o: Outgoing) { swaps.keep(o.swaps, days); known = swaps.all(days) }

    Column(Modifier.fillMaxSize().background(Ground).imePadding()) {
        Bar(tr("Text for an AI"), onClose) { if (mine.isNotEmpty() || theirs.isNotEmpty()) TextButton(tr("Delete")) { deleting = true } }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
            Choices(listOf(false to tr("Before sending"), true to tr("Its answer")), back) { back = it }
            Note(if (back) tr("Paste the answer and your real data goes back in its place.") else tr("Your data is changed for made-up data of the same kind, so the AI understands the text but not whose it is."), Modifier.padding(vertical = 14.dp))
            Field(text, if (back) tr("The AI’s answer") else tr("Your text"), if (back) tr("The AI’s answer") else tr("Your text"), lines = 4) { new -> new.take(LONGEST).let { if (back) theirs = it else mine = it } }
            Row(Modifier.padding(top = 10.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                // What was written stays above. An answer is pasted whole, so the next one takes its place.
                SmallButton(tr("Paste"), light = true) { pasted(context)?.let { new -> if (back) theirs = new.take(LONGEST) else mine = (if (mine.isBlank()) new else mine.trimEnd() + "\n" + new).take(LONGEST) } }
                if (drafts != null && text.isNotBlank()) Note(tr("Kept on this phone when you leave"), Modifier.weight(1f))
            }

            answer?.let { a ->
                Section(if (a.marks.isEmpty()) tr("Nothing to put back") else tr("With your data"), Modifier.padding(top = 24.dp, bottom = 10.dp))
                if (a.marks.isEmpty()) Note(tr("There is no made-up data from Careta in this text. It’s forgotten after {0} days.", days)) else Preview(a.text, a.marks)
            }
            out?.let { o ->
                Section(tr("What the AI gets"), Modifier.padding(top = 24.dp, bottom = 10.dp))
                Preview(o.sent, remember(o) { Swapper.fakes(o.sent, o.swaps).map { it.first } })
                if (o.habits.isNotEmpty()) Note(tr("Changed in how you write: {0}.", listed(o.habits.map { "${it.name.lowercase()} (${it.times})" })), Modifier.padding(top = 10.dp))
                Section(if (o.all.isEmpty()) tr("No personal data found") else tr("What changes"), Modifier.padding(top = 24.dp))
                if (o.all.isEmpty()) Note(tr("Look for yourself too. Careta can’t tell who you mean by “my neighbour the florist”."), Modifier.padding(top = 6.dp))
                for (s in o.all) Item(s.real, if (s.key in off) tr("{0}, stays as it is", s.kind.label) else tr("{0}, becomes {1}", s.kind.label, s.fake), checked = s.key !in off, onToggle = { on -> off = if (on) off - s.key else off + s.key })
            }
            if (!back) {
                Section(tr("Your own words"), Modifier.padding(top = 24.dp, bottom = 6.dp))
                Note(tr("Names of people, companies or projects that should always change."), Modifier.padding(bottom = 10.dp))
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                    Field(word, tr("A name or word"), tr("A name or word"), Modifier.weight(1f)) { word = it.take(60) }
                    SmallButton(tr("Add")) { word.trim().takeIf { it.length > 1 }?.let { w -> store.update { it.copy(settings = it.settings.copy(words = it.settings.words + w)) }; word = "" } }
                }
                for (w in words.sortedBy { it.lowercase() }) Item(w, tr("Always changes")) { IconButton(Glyph.CLOSE, tr("Stop changing {0}", w)) { store.update { it.copy(settings = it.settings.copy(words = it.settings.words - w)) } } }
                Section(tr("How you write"), Modifier.padding(top = 24.dp, bottom = 10.dp))
                Choices(listOf(Manner.SAME to tr("As it is"), Manner.PLAIN to tr("Plainer"), Manner.ASK to tr("Ask the AI")), manner) { manner = it }
                Note(when (manner) {
                    Manner.SAME -> tr("Your habits stay: emojis, shortened words, accents you skip, favourite connectors.")
                    Manner.PLAIN -> tr("Removes the habits a program can count. It makes texts harder to link, but what you say and in which order is still yours.")
                    Manner.ASK -> tr("Adds a line asking the AI to write it in its own way. It hides you better from whoever reads the result, but the AI sees how you write.")
                }, Modifier.padding(top = 10.dp))
            }
            if (known.isNotEmpty()) {
                Note(tr("Careta remembers what it changed for {0} days, only on this phone, to understand the answers.", days), Modifier.padding(top = 24.dp))
                TextButton(tr("Forget it now")) { swaps.forget(); known = emptyList(); synchronized(session) { session.clear() } }
            }
            Spacer(Modifier.height(20.dp))
        }
        val done = answer?.takeIf { it.marks.isNotEmpty() }?.text ?: out?.sent
        if (done != null) Row(Modifier.fillMaxWidth().background(Color.White).navigationBarsPadding().padding(horizontal = 20.dp, vertical = 12.dp), Arrangement.spacedBy(10.dp)) {
            BigButton(tr("Copy it"), Modifier.weight(1f), light = true, back = Ground) { out?.let(::remembered); copied(context, done, secret = back) }
            if (onReplace != null) BigButton(tr("Put it in"), Modifier.weight(1f)) { out?.let(::remembered); onReplace(done) }
            else if (!back) BigButton(tr("Share"), Modifier.weight(1f)) {
                out?.let(::remembered); Away.leaving()
                context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, done), null))
            }
        }
    }
    if (deleting) Ask(tr("Delete this text?"), tr("What you wrote and its answer are deleted from this phone."), tr("Delete"), { deleting = false }) {
        deleting = false; mine = ""; theirs = ""; off = emptySet(); synchronized(session) { session.clear() }; drafts?.forget()
    }
}

@Composable
private fun Preview(text: String, marks: List<IntRange>) = Card(Color.White) {
    SelectionContainer { Text(remember(text, marks) { marked(text, marks) }, fontSize = 16.sp, lineHeight = 24.sp) }
}

private fun marked(text: String, marks: List<IntRange>): AnnotatedString = buildAnnotatedString {
    append(text); for (r in marks) addStyle(SpanStyle(background = Yellow, fontWeight = FontWeight.SemiBold), r.first, r.last + 1)
}

private fun pasted(context: Context) = context.getSystemService(ClipboardManager::class.java).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()

/** A [secret] text isn't shown by the keyboard or the little preview of what was copied. */
private fun copied(context: Context, text: String, secret: Boolean) {
    val clip = ClipData.newPlainText("Careta", text)
    if (secret) clip.description.extras = PersistableBundle().apply { putBoolean(if (android.os.Build.VERSION.SDK_INT >= 33) ClipDescription.EXTRA_IS_SENSITIVE else "android.content.extra.IS_SENSITIVE", true) }
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
    Toast.makeText(context, tr("Copied"), Toast.LENGTH_SHORT).show()
}
