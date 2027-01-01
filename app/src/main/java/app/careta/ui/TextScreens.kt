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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.careta.core.Habit
import app.careta.core.Style
import app.careta.core.Swap
import app.careta.core.Swapper
import app.careta.core.listed
import app.careta.core.tr
import app.careta.data.Store
import app.careta.data.Swaps
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What happens to the way a text is written. [ASK] leaves it to the AI that gets it, which does it best. */
private enum class Voice { SAME, PLAIN, ASK }

/** A text on its way out: [all] that can be changed, and the [swaps] that were. */
private class Outgoing(val sent: String, val all: List<Swap>, val swaps: List<Swap>, val habits: List<Habit>)

private const val LONGEST = 200_000

/**
 * For what is pasted into an AI. First it goes out with made-up data, then the answer comes here to get the real data back.
 * [first] is what another app sent, and [onReplace] puts the result where it was chosen.
 */
@Composable
fun TextScreen(store: Store, first: String, onReplace: ((String) -> Unit)?, onClose: () -> Unit) {
    val context = LocalContext.current; val state by store.state.collectAsStateWithLifecycle()
    val swaps = remember { Swaps(context) }; val days = state.settings.keepDays; val words = state.settings.words
    var known by remember { mutableStateOf(swaps.all(days)) }
    // A text with made-up data of ours in it is an answer.
    var back by remember { mutableStateOf(Swapper.fakes(first.take(LONGEST), known).isNotEmpty()) }
    var text by remember { mutableStateOf(first.take(LONGEST)) }
    var off by remember { mutableStateOf(emptySet<String>()) }
    var voice by remember { mutableStateOf(Voice.SAME) }
    var word by remember { mutableStateOf("") }
    var out by remember { mutableStateOf<Outgoing?>(null) }
    // While the text is being written, each person keeps the same made-up name.
    val session = remember { LinkedHashMap<String, Swap>() }

    LaunchedEffect(text, off, words, voice, back, known) {
        if (back || text.isBlank()) { out = null; return@LaunchedEffect }
        out = withContext(Dispatchers.Default) {
            val found = Swapper.find(text, words); val before = (known + session.values).associateBy { it.key }.values.toList()
            val (_, all) = Swapper.swap(text, found, before); val (new, used) = Swapper.swap(text, found, all, off = off)
            synchronized(session) { all.forEach { session[it.key] = it } }
            val (sent, habits) = if (voice == Voice.PLAIN) Style.plain(new) else new to emptyList()
            Outgoing(if (voice == Voice.ASK) tr("Rewrite this text in a neutral, simple style without changing what it says. Leave names, numbers, emails and addresses exactly as they are. Answer with the text only.") + "\n\n" + sent else sent, all, used, habits)
        }
    }
    val answer = remember(text, back, known) { if (back && text.isNotBlank()) Swapper.restore(text, known) else null }

    fun remembered(o: Outgoing) { swaps.keep(o.swaps, days); known = swaps.all(days) }

    Column(Modifier.fillMaxSize().background(Ground).imePadding()) {
        Bar(tr("Text for an AI"), onClose)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
            Choices(listOf(false to tr("Before sending"), true to tr("Its answer")), back) { back = it; text = "" }
            Note(if (back) tr("Paste the answer and your real data goes back in its place.") else tr("Your data is changed for made-up data of the same kind, so the AI understands the text but not whose it is."), Modifier.padding(vertical = 14.dp))
            Field(text, if (back) tr("The AI’s answer") else tr("Your text"), if (back) tr("The AI’s answer") else tr("Your text"), lines = 4) { text = it.take(LONGEST) }
            SmallButton(tr("Paste"), Modifier.padding(top = 10.dp), light = true) { pasted(context)?.let { text = it.take(LONGEST) } }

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
                Choices(listOf(Voice.SAME to tr("As it is"), Voice.PLAIN to tr("Plainer"), Voice.ASK to tr("Ask the AI")), voice) { voice = it }
                Note(when (voice) {
                    Voice.SAME -> tr("Your habits stay: emojis, shortened words, accents you skip, favourite connectors.")
                    Voice.PLAIN -> tr("Removes the habits a program can count. It makes texts harder to link, but what you say and in which order is still yours.")
                    Voice.ASK -> tr("Adds a line asking the AI to write it in its own way. It hides you better from whoever reads the result, but the AI sees how you write.")
                }, Modifier.padding(top = 10.dp))
            }
            if (known.isNotEmpty()) {
                Note(tr("Careta remembers what it changed for {0} days, only on this phone, to understand the answers.", days), Modifier.padding(top = 24.dp))
                TextButton(tr("Forget it now")) { swaps.forget(); known = emptyList() }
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
