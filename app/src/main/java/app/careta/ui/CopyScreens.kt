package app.careta.ui

import android.content.ClipData
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.careta.core.spoken
import app.careta.core.tr
import app.careta.data.AppState
import app.careta.data.Copy
import app.careta.data.NOTHING
import app.careta.data.Problem
import app.careta.data.Store
import app.careta.media.Facts
import app.careta.media.Library
import app.careta.share.ShareActivity
import app.careta.work.Copier
import java.time.LocalDate
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun dayName(d: LocalDate, today: LocalDate) = when (d) { today -> tr("Today"); today.minusDays(1) -> tr("Yesterday"); else -> d.format(dayMonth) }

/** When those of [d] are deleted, if that is soon. */
private fun end(d: LocalDate, copies: List<Copy>, keepDays: Int, today: LocalDate): String? = if (copies.all { it.kept }) null else when (d.plusDays(keepDays.toLong())) { today -> tr("Deleted today"); today.plusDays(1) -> tr("Deleted tomorrow"); else -> null }

private val GAP = 2.dp

/** The copies, in the colours of the cloak they go out under. Holding one, or the button above, starts choosing several. */
@Composable
fun Photos(store: Store, state: AppState, nav: Navigator) {
    val context = LocalContext.current; val scope = rememberCoroutineScope(); val today = LocalDate.now(); val p = LocalPalette.current
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { Copier(context).tidy() } }
    var choosing by rememberSaveable { mutableStateOf(false) }
    val marked = rememberSaveable(saver = listSaver({ it.toList() }, { it.toMutableStateList() })) { mutableStateListOf<Long>() }
    // One may be deleted in the gallery, or by its age, while choosing.
    val picked = if (marked.isEmpty()) emptyList() else state.copies.filter { it.id in marked }
    var deleting by remember { mutableStateOf(false) }; var broken by remember { mutableStateOf<Problem?>(null) }; var working by remember { mutableStateOf(false) }
    val days = remember(state.copies) { state.copies.sortedByDescending { it.made }.groupBy { day(it.made) } }
    fun stop() { choosing = false; marked.clear() }
    fun touch(c: Copy) { if (!choosing) nav.open(Screen.Compare(c)) else if (!marked.remove(c.id)) marked.add(c.id) }
    DisposableEffect(choosing) { nav.busy = choosing; onDispose { nav.busy = false } }
    BackHandler(choosing) { stop() }

    Column(Modifier.fillMaxSize().background(p.deep)) {
        Box(Modifier.weight(1f)) {
            if (state.copies.isEmpty() && state.problems.isEmpty()) Nothing(state.today().slot) else LazyVerticalGrid(
                GridCells.Fixed(3), Modifier.fillMaxSize(), contentPadding = WindowInsets.statusBars.asPaddingValues(), verticalArrangement = Arrangement.spacedBy(GAP), horizontalArrangement = Arrangement.spacedBy(GAP),
            ) {
                val full = GridItemSpan(3)
                item(span = { full }, key = "title") { Top(tr("Copies")) { if (state.copies.isNotEmpty()) Link(tr("Select")) { choosing = true } } }
                if (state.problems.isNotEmpty()) {
                    item(span = { full }, key = "problems") { Day(tr("Without a copy")) }
                    items(state.problems, key = { "p${it.sourceId}" }) { x -> Broken(x) { if (!choosing) broken = x } }
                }
                @Composable fun tile(c: Copy, modifier: Modifier) = Tile(state, c, if (choosing) c.id in marked else null, modifier, { choosing = true; if (c.id !in marked) marked.add(c.id) }) { touch(c) }
                for ((d, copies) in days) {
                    item(span = { full }, key = "$d") { Day(dayName(d, today), end(d, copies, state.settings.keepDays, today)) }
                    // The newest one of all is the largest. Older days start with one twice the size of the rest.
                    val first = when { d == today -> 1; d < today.minusDays(1) && copies.size >= 3 -> 3; else -> 0 }
                    if (first == 1) item(span = { full }, key = copies[0].id) { tile(copies[0], Modifier.aspectRatio(1.56f)) }
                    if (first == 3) item(span = { full }, key = copies[0].id) {
                        BoxWithConstraints { val one = (maxWidth - GAP * 2) / 3; Row(horizontalArrangement = Arrangement.spacedBy(GAP)) { tile(copies[0], Modifier.size(one * 2 + GAP)); Column(verticalArrangement = Arrangement.spacedBy(GAP)) { for (c in copies.subList(1, 3)) tile(c, Modifier.size(one)) } } }
                    }
                    items(copies.drop(first), key = { it.id }) { c -> tile(c, Modifier.aspectRatio(1f)) }
                }
            }
            // Over the list, which stays where it was.
            if (choosing) Box(Modifier.background(p.deep).statusBarsPadding().padding(bottom = 12.dp)) { Top(if (picked.size == 1) tr("1 selected") else tr("{0} selected", picked.size)) { IconButton(Glyph.CLOSE, tr("Cancel"), onClick = ::stop) } }
        }
        if (choosing) Buttons(Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 22.dp).navigationBarsPadding()) {
            Quiet(tr("Delete"), Modifier.weight(1f), enabled = picked.isNotEmpty() && !working) { deleting = true }
            Primary(tr("Share"), Modifier.weight(1f), enabled = picked.isNotEmpty() && !working) { working = true; scope.launch { if (share(context, picked)) stop(); working = false } }
        }
    }
    if (deleting) Confirm(if (picked.size == 1) tr("Delete this copy?") else tr("Delete {0} copies?", picked.size), tr("Your originals stay where they are."), tr("Delete"), tr("Cancel"), { deleting = false }) {
        deleting = false; val gone = picked; stop(); scope.launch(Dispatchers.IO) { Copier(context).delete(gone) }
    }
    broken?.let { x ->
        Confirm(tr("This {0} has no copy", things(1, if (x.video) 1 else 0)), x.reason, tr("Try again"), tr("Dismiss"), { broken = null; store.update { s -> s.copy(problems = s.problems - x) } }, { broken = null }) {
            broken = null; scope.launch(Dispatchers.Default) { Copier(context).redo(x.sourceId, x.video) }
        }
    }
}

@Composable
private fun Top(text: String, end: @Composable () -> Unit) = Row(Modifier.fillMaxWidth().heightIn(min = 62.dp).padding(start = 20.dp, end = 20.dp, top = 14.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) { Title(text, 38.sp, Modifier.weight(1f), LocalPalette.current.lit); end() }

@Composable
private fun Day(name: String, note: String? = null) = Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 24.dp, bottom = 8.dp), Arrangement.SpaceBetween) {
    Title(name, 21.sp, Modifier.alignByBaseline())
    if (note != null) Text(note, Modifier.alignByBaseline(), color = LocalPalette.current.lit, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
}

/** What the screen will look like when there are copies. */
@Composable
private fun Nothing(slot: Int) = Column(Modifier.fillMaxSize()) {
    Head(tr("Copies")); val frame = Modifier.border(2.dp, LocalPalette.current.rule, RoundedCornerShape(4.dp))
    Column(Modifier.weight(1f).padding(start = 20.dp, end = 20.dp, top = 30.dp, bottom = 26.dp), Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(3f).fillMaxWidth().then(frame), Arrangement.Center, Alignment.CenterHorizontally) {
            Mask(slot, 120.dp, ground = LocalPalette.current.deep)
            Title(tr("Take a photo"), 28.sp, Modifier.padding(top = 18.dp)); Text(tr("Its copy appears here"), color = LocalPalette.current.soft, fontSize = 16.sp)
        }
        repeat(2) { Row(Modifier.weight(1f), Arrangement.spacedBy(8.dp)) { repeat(3) { Box(Modifier.weight(1f).fillMaxHeight().then(frame)) } } }
    }
}

/** A copy. Its mask is on it only when it isn't the one of this month. [chosen] is null when not choosing. */
@Composable
private fun Tile(state: AppState, c: Copy, chosen: Boolean?, modifier: Modifier, onHold: () -> Unit, onClick: () -> Unit) {
    val p = LocalPalette.current; val library = Library(LocalContext.current)
    val who = if (c.slot == NOTHING) tr("no data") else state.identity(c.slot).cityName
    Box(
        modifier.background(if (chosen == true) p.rule else Color.Transparent)
            .then(if (chosen != null) Modifier.toggleable(chosen, role = Role.Checkbox) { onClick() } else Modifier.combinedClickable(onClickLabel = tr("Compare with the original"), onLongClickLabel = tr("Select"), onLongClick = onHold, onClick = onClick)),
    ) {
        Photo(library.uri(c.id, c.video), Modifier.fillMaxSize().then(if (chosen == true) Modifier.padding(12.dp).clip(RoundedCornerShape(10.dp)) else Modifier), "${if (c.video) tr("Video copy") else tr("Copy")}, $who")
        if (c.video) Length(c.id, Modifier.align(Alignment.BottomStart).padding(8.dp))
        if (chosen != null) Box(Modifier.padding(7.dp).size(28.dp).background(if (chosen) p.lit else Color(0x5914213A), CircleShape).border(2.dp, if (chosen) p.lit else Color.White, CircleShape), Alignment.Center) { if (chosen) Icon(Glyph.CHECK, 18.dp, p.deep) }
        else if (c.slot != state.today().slot) Box(Modifier.align(Alignment.BottomEnd).padding(8.dp).size(34.dp).background(if (c.slot == NOTHING) Color.White else looks[c.slot].back, CircleShape), Alignment.Center) { if (c.slot == NOTHING) Bare(22.dp, color = p.deep) else Mask(c.slot, 20.dp) }
    }
}

@Composable
private fun Length(id: Long, modifier: Modifier) {
    val library = Library(LocalContext.current); val seconds by produceState<Int?>(null, id) { value = withContext(Dispatchers.IO) { library.seconds(id) } }
    Playable(seconds?.toDouble(), modifier)
}

/** Marks a video, with its length once it's known. */
@Composable
fun Playable(seconds: Double?, modifier: Modifier = Modifier) = Row(modifier.background(LocalPalette.current.deep, CircleShape).padding(horizontal = 8.dp, vertical = 4.dp), Arrangement.spacedBy(3.dp), Alignment.CenterVertically) {
    Icon(Glyph.PLAY, 14.dp); seconds?.toInt()?.let { Text("%d:%02d".format(Locale.ROOT, it / 60, it % 60), fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold) }
}

@Composable
private fun Broken(x: Problem, onClick: () -> Unit) = Box(Modifier.aspectRatio(1f).combinedClickable(role = Role.Button, onClick = onClick), Alignment.Center) {
    Photo(Library(LocalContext.current).uri(x.sourceId, x.video), Modifier.fillMaxSize().alpha(.26f), null)
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) { Icon(Glyph.AGAIN, 28.dp); Text(tr("No copy"), fontSize = 14.sp, fontWeight = FontWeight.Bold) }
}

private val short get() = spoken("d MMM, HH:mm")

/** What the original says and what its copy says instead. */
@Composable
fun Compare(store: Store, state: AppState, copy: Copy, nav: Navigator) {
    val context = LocalContext.current; val scope = rememberCoroutineScope(); val p = LocalPalette.current
    val library = remember { Library(context) }
    // Redoing a copy replaces it, so follow the original rather than the copy.
    val c = if (copy.kept) copy else state.copies.firstOrNull { it.sourceId == copy.sourceId && !it.kept } ?: copy
    var deleting by remember { mutableStateOf(false) }; var working by remember { mutableStateOf(false) }
    val facts by produceState<Pair<Facts?, Facts?>?>(null, c.id) { value = withContext(Dispatchers.IO) { loadFacts(context, library.uri(c.sourceId, c.video)) to loadFacts(context, library.uri(c.id, c.video)) } }
    val who = if (c.slot == NOTHING) null else state.identity(c.slot)
    Split(.52f, {
        Photo(library.uri(c.id, c.video), Modifier.fillMaxSize(), tr("The copy"), 1024)
        if (c.video) Length(c.id, Modifier.align(Alignment.BottomStart).padding(20.dp))
        Exit(tr("Close"), Glyph.CLOSE, over = true, onClick = nav::back)
    }, {
        Primary(tr("Share"), enabled = !working) { working = true; scope.launch { share(context, listOf(c)); working = false } }
    }) {
        val (real, fake) = facts ?: (null to null)
        Row(Modifier.padding(top = 18.dp, bottom = 12.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Spacer(Modifier.width(62.dp)); Title(if (c.video) tr("Your video") else tr("Your photo"), 21.sp, Modifier.weight(1f), p.soft)
            Row(Modifier.weight(1f), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) { if (who == null) Bare(26.dp) else Mask(who.slot, 26.dp, ground = p.deep); Title(who?.cityName ?: tr("No data"), 21.sp, color = p.lit) }
        }
        fun place(f: Facts?) = f?.lat?.let { "%.4f, %.4f".format(Locale.ROOT, it, f.lon) }
        val lost = facts != null && real == null
        Both(tr("Place"), place(real), if (who != null && fake?.lat != null) who.cityName else place(fake), lost)
        Both(tr("Phone"), real?.phone, fake?.phone, lost); Both(tr("Date"), real?.taken?.format(short), fake?.taken?.format(short), lost)
        if (lost) Text(if (c.video) tr("The original video isn’t on this phone any more.") else tr("The original photo isn’t on this phone any more."), Modifier.padding(top = 6.dp), color = p.soft, fontSize = 15.sp)
        if (c.kept) Text(tr("You saved this copy, so it isn’t deleted by itself."), Modifier.padding(top = 6.dp), color = p.soft, fontSize = 15.sp)
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), Arrangement.SpaceBetween) {
            Link(tr("Delete"), enabled = !working) { deleting = true }
            if (!c.kept && !lost) Link(if (working) tr("Working…") else tr("Redo"), enabled = !working) { working = true; scope.launch { withContext(Dispatchers.Default) { Copier(context).redo(c.sourceId, c.video) }; working = false } }
        }
    }
    if (deleting) Confirm(tr("Delete this copy?"), tr("Your originals stay where they are."), tr("Delete"), tr("Cancel"), { deleting = false }) { Copier(context).delete(listOf(c)); nav.back() }
}

@Composable
private fun Both(label: String, a: String?, b: String?, lost: Boolean) {
    val p = LocalPalette.current; HorizontalDivider(color = p.rule)
    Row(Modifier.fillMaxWidth().padding(vertical = 13.dp), Arrangement.spacedBy(10.dp)) {
        Text(label, Modifier.width(62.dp).alignByBaseline(), color = p.soft, fontSize = 15.sp, lineHeight = 20.sp)
        Text(if (lost) "" else a ?: tr("No data"), Modifier.weight(1f).alignByBaseline(), color = p.soft, fontSize = 15.sp, lineHeight = 20.sp)
        Text(b ?: tr("No data"), Modifier.weight(1f).alignByBaseline(), fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold)
    }
}

/** Opens the screen that shares [copies], and says whether it could. */
private suspend fun share(context: Context, copies: List<Copy>): Boolean {
    val library = Library(context)
    // The screen makes them again from the originals, for the app each one goes to.
    if (copies.none { it.kept }) {
        val from = withContext(Dispatchers.IO) { copies.map { library.uri(if (library.exists(it.sourceId, it.video)) it.sourceId else it.id, it.video) } }
        context.startActivity(shareIntent(context, from, video = copies.all { it.video })); return true
    }
    // One the person saved may have covers the original doesn't, so it goes out as it is, and the rest with it.
    val asIs: List<Uri>? = withContext(Dispatchers.IO) { runCatching { copies.map { library.again(it.id, it.video, it.name) } }.getOrNull() }
    if (asIs == null) { Toast.makeText(context, tr("This copy can’t be opened. It may have been deleted."), Toast.LENGTH_LONG).show(); return false }
    val send = Intent(if (asIs.size == 1) Intent.ACTION_SEND else Intent.ACTION_SEND_MULTIPLE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        .setType(when { copies.all { it.video } -> "video/mp4"; copies.any { it.video } -> "*/*"; asIs.size == 1 -> context.contentResolver.getType(asIs[0]) ?: "image/jpeg"; else -> "image/*" })
        .apply { if (asIs.size == 1) putExtra(Intent.EXTRA_STREAM, asIs[0]) else putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(asIs)) }
        .apply { clipData = ClipData.newRawUri(null, asIs[0]).also { d -> asIs.drop(1).forEach { d.addItem(ClipData.Item(it)) } } }
    context.startActivity(Intent.createChooser(send, null).putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(ComponentName(context, ShareActivity::class.java)))); return true
}
