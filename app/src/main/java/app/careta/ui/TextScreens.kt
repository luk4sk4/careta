package app.careta.ui

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.PersistableBundle
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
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

/** A text on its way out: [all] that can be changed, and the [swaps] that were. [of] is what it was made from. */
private class Outgoing(val of: List<Any>, val sent: String, val all: List<Swap>, val swaps: List<Swap>, val habits: List<Habit>)

private const val LONGEST = 200_000

/**
 * For what is pasted into an AI. First it goes out with made-up data, then the answer comes here to get the real data back.
 * [first] is what another app sent, and [onReplace] puts the result where it was chosen. With [drafts], what is written is still there
 * next time. Not for other apps: they could show it without going through the lock.
 */
@OptIn(ExperimentalLayoutApi::class)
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
    var deleting by remember { mutableStateOf(false) }
    var out by remember { mutableStateOf<Outgoing?>(null) }
    // While the text is being written, each person keeps the same made-up name.
    val session = remember { LinkedHashMap<String, Swap>().apply { left.swaps.forEach { put(it.key, it) } } }

    fun keep() { drafts?.keep(Draft(mine, theirs, back, off, manner, synchronized(session) { session.values.filter { it.real in mine } })) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { keep() }
    DisposableEffect(Unit) { onDispose { keep() } }

    val now = listOf(text, off, words, manner, known)
    LaunchedEffect(now, back) {
        if (back || text.isBlank()) { out = null; return@LaunchedEffect }
        out = withContext(Dispatchers.Default) {
            val found = Swapper.find(text, words); val before = (known + session.values).associateBy { it.key }.values.toList()
            val (_, all) = Swapper.swap(text, found, before); val (new, used) = Swapper.swap(text, found, all, off = off)
            synchronized(session) { all.forEach { session[it.key] = it } }
            val (sent, habits) = if (manner == Manner.PLAIN) Style.plain(new) else new to emptyList()
            Outgoing(now, if (manner == Manner.ASK) tr("Rewrite this text in a neutral, simple style without changing what it says. Leave names, numbers, emails and addresses exactly as they are. Answer with the text only.") + "\n\n" + sent else sent, all, used, habits)
        }
    }
    val answer = remember(text, back, known) { if (back && text.isNotBlank()) Swapper.restore(text, known) else null }

    fun remembered(o: Outgoing) { swaps.keep(o.swaps, days); known = swaps.all(days) }
    fun write(new: String) = new.take(LONGEST).let { if (back) theirs = it else mine = it }
    // What was written stays above. An answer is pasted whole, so the next one takes its place.
    fun paste() { pasted(context)?.let { new -> write(if (back || mine.isBlank()) new else mine.trimEnd() + "\n" + new) } }
    // The answer is behind the text, unless it came alone from another app.
    val leave = { if (back && !(drafts == null && left.back)) back = false else onClose() }
    BackHandler(back && !(drafts == null && left.back), leave)
    var changing by rememberSaveable { mutableStateOf(false) }
    val p = LocalPalette.current; val writing = WindowInsets.isImeVisible; val done = if (back) answer?.takeIf { it.marks.isNotEmpty() }?.text else out?.sent
    // While the last change is being worked out, what there is still has what was there before.
    val fresh = back || out?.of == now
    val field = remember { FocusRequester() }; val keyboard = LocalSoftwareKeyboardController.current

    Column(Modifier.fillMaxSize().background(p.deep).imePadding()) {
        // What is above the cloak is the person's, on paper, and what is under it is what goes out.
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().background(Color.White)) {
            val room = maxHeight > 250.dp * LocalDensity.current.fontScale
            Column(Modifier.fillMaxSize().statusBarsPadding()) {
                Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 20.dp, top = 6.dp), Arrangement.spacedBy(20.dp), Alignment.CenterVertically) {
                    IconButton(Glyph.BACK, tr("Back"), color = p.deep, onClick = leave); Spacer(Modifier.weight(1f))
                    if (text.isNotEmpty()) { Link(tr("Paste"), color = p.deep, onClick = ::paste); Link(tr("Delete"), color = p.deep) { deleting = true } }
                    else if (!back) Link(tr("I have its answer"), color = p.deep) { back = true }
                }
                val name = if (back) tr("Its answer") else tr("Your text"); val style = TextStyle(fontFamily = Host, fontSize = 18.sp, lineHeight = 1.5.em, color = p.deep)
                Title(name, 38.sp, Modifier.padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 14.dp), p.deep)
                BasicTextField(
                    text, ::write, Modifier.weight(1f).fillMaxWidth().padding(horizontal = 20.dp).focusRequester(field).semantics { contentDescription = name }, textStyle = style, cursorBrush = SolidColor(p.deep),
                    decorationBox = { field -> Box { if (text.isEmpty()) Text(if (back) tr("Paste here what it answered") else tr("Write or paste here"), style = style.copy(color = p.deep.copy(alpha = .62f))); field() } },
                )
                // The paper goes on beside the mask, so touching it there is also to write.
                if (!writing && room) Figure(state.today().slot, Modifier.fillMaxWidth().height(132.dp).pointerInput(Unit) { detectTapGestures { field.requestFocus(); keyboard?.show() } })
            }
        }
        if (!writing) Column(Modifier.weight(1f).fillMaxWidth()) {
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
                answer?.let { a ->
                    Title(if (a.marks.isEmpty()) tr("Nothing to put back") else tr("With your data"), 28.sp, Modifier.padding(bottom = 14.dp))
                    if (a.marks.isEmpty()) Text(tr("Careta didn’t change anything in this text, or it was more than {0} days ago.", days), color = p.soft) else Shown(a.text, a.marks)
                }
                out?.let { o -> Title(tr("What the AI reads"), 28.sp, Modifier.padding(bottom = 14.dp)); Shown(o.sent, remember(o) { Swapper.fakes(o.sent, o.swaps).map { it.first } }) }
            }
            out?.let { o ->
                HorizontalDivider(Modifier.padding(horizontal = 20.dp), color = p.rule)
                FlowRow(Modifier.fillMaxWidth().padding(horizontal = 20.dp), Arrangement.SpaceBetween) {
                    val n = o.swaps.size + o.habits.size
                    Link(if (n == 0) tr("No personal data found") else if (n == 1) tr("1 change") else tr("{0} changes", n), color = p.lit) { changing = true }
                    if (!back) Link(tr("I have its answer")) { back = true }
                }
            }
        }
        Buttons(Modifier.navigationBarsPadding().padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = if (writing) 10.dp else 22.dp)) {
            val half = Modifier.weight(1f).fillMaxHeight()
            fun copy() { out?.let(::remembered); copied(context, done!!, secret = back) }
            when {
                text.isEmpty() -> Primary(tr("Paste"), half, onClick = ::paste)
                done == null -> {}
                onReplace != null -> { Quiet(tr("Copy text"), half, enabled = fresh, onClick = ::copy); Primary(tr("Put it in"), half, enabled = fresh) { out?.let(::remembered); onReplace(done) } }
                back -> Primary(tr("Copy text"), half, onClick = ::copy)
                else -> {
                    Quiet(tr("Share"), half, enabled = fresh) {
                        out?.let(::remembered); Away.leaving()
                        context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, done), null))
                    }
                    Primary(tr("Copy text"), half, enabled = fresh, onClick = ::copy)
                }
            }
        }
    }
    if (changing) Sheet(tr("What changes"), { changing = false }) { hide ->
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            for (s in out?.all.orEmpty()) Change(s, s.key !in off) { off = if (s.key in off) off - s.key else off + s.key }
            Own(words, { w -> store.update { it.copy(settings = it.settings.copy(words = it.settings.words + w)) } }) { w -> store.update { it.copy(settings = it.settings.copy(words = it.settings.words - w)) } }
            Text(tr("The way you write"), Modifier.padding(top = 12.dp, bottom = 8.dp), color = p.soft, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Segments(listOf(Manner.SAME to tr("The same"), Manner.PLAIN to tr("Plainer"), Manner.ASK to tr("The AI changes it")), manner, quiet = true) { manner = it }
            out?.habits?.takeIf { it.isNotEmpty() }?.let { h -> Text(listed(h.map { "${it.name.lowercase()} (${it.times})" }).replaceFirstChar(Char::uppercase), Modifier.padding(top = 10.dp), color = p.soft, fontSize = 15.sp) }
            // Those of this text are needed to read its answer.
            val (ours, others) = out?.swaps.orEmpty().mapTo(HashSet()) { it.key }.let { used -> known.partition { it.key in used } }
            if (others.isNotEmpty()) Link(tr("Forget the changes of other texts"), Modifier.padding(top = 10.dp), p.soft) { swaps.forget(); swaps.keep(ours, days); known = swaps.all(days) }
        }
        Primary(tr("Done"), Modifier.padding(top = 16.dp).fillMaxWidth()) { hide { changing = false } }
    }
    if (deleting) Confirm(if (back) tr("Delete this answer?") else tr("Delete this text?"), if (!back && theirs.isNotBlank()) tr("The answer you pasted goes too.") else null, tr("Delete"), tr("Cancel"), { deleting = false }) {
        deleting = false; theirs = ""
        if (!back) { mine = ""; off = emptySet(); synchronized(session) { session.clear() }; drafts?.forget() }
    }
}

/** Something that changes, with what it becomes, and whether it should. */
@Composable
private fun Change(s: Swap, on: Boolean, onToggle: () -> Unit) = LocalPalette.current.let { p ->
    Row(Modifier.toggleable(on, role = Role.Checkbox) { onToggle() }.fillMaxWidth().heightIn(min = 64.dp).padding(vertical = 6.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text(s.real, fontWeight = FontWeight.Bold); Text(if (on) s.fake else tr("Stays as it is"), color = if (on) p.lit else p.soft, fontSize = 15.sp) }
        val shape = RoundedCornerShape(9.dp)
        Box(Modifier.size(28.dp).then(if (on) Modifier.background(p.lit, shape) else Modifier.border(2.dp, p.soft, shape)), Alignment.Center) { if (on) Icon(Glyph.CHECK, 20.dp, p.deep) }
    }
    HorizontalDivider(color = p.ruleUp)
}

/** The person's own words, which change in every text. */
@Composable
private fun Own(words: Set<String>, onAdd: (String) -> Unit, onRemove: (String) -> Unit) {
    var adding by rememberSaveable { mutableStateOf(false) }; var word by rememberSaveable { mutableStateOf("") }; val p = LocalPalette.current
    if (!adding) { Link(tr("Always change another word"), Modifier.fillMaxWidth().heightIn(min = 60.dp), p.lit, Glyph.PLUS) { adding = true }; return }
    Row(Modifier.padding(top = 14.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Entry(word, tr("A name or word"), Modifier.weight(1f), hint = tr("A name or word"), above = false) { word = it.take(60) }
        Link(tr("Add"), Modifier.padding(horizontal = 6.dp), p.lit, enabled = word.trim().length > 1) { onAdd(word.trim()); word = "" }
    }
    for (w in words.sortedBy { it.lowercase() }) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Text(w, Modifier.weight(1f), fontWeight = FontWeight.SemiBold); IconButton(Glyph.CLOSE, tr("Stop changing {0}", w), color = p.soft) { onRemove(w) } }
}

/** A text with what changed in the colour of the month. */
@Composable
private fun Shown(text: String, marks: List<IntRange>) {
    val color = LocalPalette.current.lit
    SelectionContainer { Text(remember(text, marks, color) { buildAnnotatedString { append(text); for (r in marks) addStyle(SpanStyle(color = color, fontWeight = FontWeight.Bold), r.first, r.last + 1) } }, fontSize = 18.sp, lineHeight = 1.5.em) }
    Spacer(Modifier.height(16.dp))
}

private fun pasted(context: Context) = context.getSystemService(ClipboardManager::class.java).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()

/** A [secret] text isn't shown by the keyboard or the little preview of what was copied. */
private fun copied(context: Context, text: String, secret: Boolean) {
    val clip = ClipData.newPlainText("Careta", text)
    if (secret) clip.description.extras = PersistableBundle().apply { putBoolean(if (android.os.Build.VERSION.SDK_INT >= 33) ClipDescription.EXTRA_IS_SENSITIVE else "android.content.extra.IS_SENSITIVE", true) }
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
    Toast.makeText(context, tr("Copied"), Toast.LENGTH_SHORT).show()
}
