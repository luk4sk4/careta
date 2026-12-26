package app.careta.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.careta.data.AppState
import app.careta.data.Copy
import app.careta.data.NOTHING
import app.careta.data.Problem
import app.careta.data.Store
import app.careta.media.Facts
import app.careta.media.Leak
import app.careta.media.LeakKind
import app.careta.media.Library
import app.careta.media.Originals
import app.careta.media.Processor
import app.careta.media.Videos
import app.careta.share.ShareActivity
import app.careta.work.Copier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Replaced in tests, where there are no photos to read. */
var loadFacts: (Context, Uri) -> Facts? = { context, uri -> runCatching { if (Originals(context).isVideo(uri)) Videos(context).facts(uri) else Processor(context).facts(uri) }.getOrNull() }

private fun dayName(d: LocalDate, today: LocalDate) = when (d) { today -> "Today"; today.minusDays(1) -> "Yesterday"; else -> d.format(dayMonth) }

fun shareIntent(context: Context, vararg ids: Long, video: Boolean = false): Intent = shareIntent(context, ids.map { Library(context).uri(it, video) }, video)

fun shareIntent(context: Context, uris: List<Uri>, video: Boolean): Intent = Intent(context, ShareActivity::class.java)
    .setAction(Intent.ACTION_SEND_MULTIPLE).setType(if (video) "video/*" else "image/*")
    .putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))

@Composable
fun Photos(store: Store, state: AppState, nav: Navigator) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val today = LocalDate.now()
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { Copier(context).tidy() } }
    val full = { _: Any? -> GridItemSpan(3) }
    LazyVerticalGrid(
        GridCells.Fixed(3), Modifier.fillMaxSize().statusBarsPadding(), contentPadding = PaddingValues(20.dp, 12.dp, 20.dp, 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item(span = { full(null) }) {
            Column {
                Title("Safe copies", 34.sp)
                val days = state.settings.keepDays
                Note("Share these instead of your originals. Copies are deleted after ${if (days == 1) "1 day" else "$days days"}. Originals are never touched.", Modifier.padding(top = 6.dp, bottom = 10.dp))
            }
        }
        items(state.problems, span = { full(it) }, key = { "p${it.sourceId}" }) { p ->
            ProblemCard(p, onRetry = { scope.launch(Dispatchers.Default) { Copier(context).redo(p.sourceId, p.video) } }) {
                store.update { s -> s.copy(problems = s.problems - p) }
            }
        }
        for ((d, copies) in state.copies.sortedByDescending { it.made }.groupBy { day(it.made) }) {
            item(span = { full(null) }, key = "$d") { Section(dayName(d, today), Modifier.padding(top = 14.dp, bottom = 2.dp)) }
            items(copies, key = { it.id }) { c -> CopyTile(state, c) { nav.open(Screen.Compare(c)) } }
        }
        if (state.copies.isEmpty()) item(span = { full(null) }) {
            Column(Modifier.fillMaxWidth().padding(top = 60.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Mask(state.today().slot, 110.dp)
                Section("Take a photo", Modifier.padding(top = 24.dp, bottom = 6.dp))
                Note("Its copy appears here a few seconds later, and in the Safe album in your gallery.", align = TextAlign.Center)
            }
        }
    }
}

@Composable
private fun CopyTile(state: AppState, c: Copy, onClick: () -> Unit) {
    val who = if (c.slot == NOTHING) "no metadata" else state.identity(c.slot).cityKey
    Box(Modifier.aspectRatio(1f).clip(RoundedCornerShape(18.dp)).clickable(onClickLabel = "Compare with the original", onClick = onClick)) {
        Photo(Library(LocalContext.current).uri(c.id, c.video), Modifier.fillMaxSize(), "${if (c.video) "Video copy" else "Copy"}, $who")
        if (c.video) VideoMark(Modifier.align(Alignment.TopStart).padding(8.dp))
        Box(Modifier.align(Alignment.BottomEnd).padding(8.dp).size(38.dp).background(if (c.slot == NOTHING) Color.White else looks[c.slot].back, CircleShape), Alignment.Center) {
            if (c.slot == NOTHING) Icon(Glyph.CLOSE, 20.dp) else Mask(c.slot, 23.dp)
        }
    }
}

@Composable
private fun ProblemCard(p: Problem, onRetry: () -> Unit, onDismiss: () -> Unit) = Row(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Color(0xFFFBDDD6)).padding(14.dp), Arrangement.spacedBy(14.dp),
) {
    Photo(Library(LocalContext.current).uri(p.sourceId, p.video), Modifier.size(64.dp).clip(RoundedCornerShape(14.dp)), if (p.video) "Video without a copy" else "Photo without a copy")
    Column(Modifier.weight(1f)) {
        Text("This ${things(1, if (p.video) 1 else 0)} has no copy", fontWeight = FontWeight.Bold)
        Text(p.reason, fontSize = 14.sp, lineHeight = 19.sp)
        Row(Modifier.padding(top = 8.dp), Arrangement.spacedBy(8.dp)) {
            SmallButton("Try again", onClick = onRetry); SmallButton("Dismiss", light = true, onClick = onDismiss)
        }
    }
}

private val short = DateTimeFormatter.ofPattern("d MMM, HH:mm", Locale.ENGLISH)

@Composable
fun Compare(store: Store, state: AppState, copy: Copy, nav: Navigator) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val library = remember { Library(context) }
    // Redoing a copy replaces it, so follow the original rather than the copy.
    val c = state.copies.firstOrNull { it.sourceId == copy.sourceId } ?: copy
    var deleting by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    val facts by produceState<Pair<Facts?, Facts?>?>(null, c.id) {
        value = withContext(Dispatchers.IO) { loadFacts(context, library.uri(c.sourceId, c.video)) to loadFacts(context, library.uri(c.id, c.video)) }
    }
    val who = if (c.slot == NOTHING) null else state.identity(c.slot)
    Column(Modifier.fillMaxSize()) {
        Bar("Real and fake", nav::back)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
            Box(Modifier.fillMaxWidth().height(262.dp)) {
                Photo(library.uri(c.id, c.video), Modifier.fillMaxWidth().height(240.dp).clip(RoundedCornerShape(24.dp)), "The copy", 1024)
                if (c.video) VideoMark(Modifier.padding(14.dp))
                Box(Modifier.align(Alignment.BottomEnd).padding(end = 14.dp).size(84.dp).background(Ground, CircleShape).padding(5.dp).background(who?.let { looks[it.slot].back } ?: Color.White, CircleShape), Alignment.Center) {
                    if (who == null) Icon(Glyph.CLOSE, 36.dp) else Mask(who.slot, 48.dp)
                }
            }
            Note("The picture looks the same. This is what changed underneath.", Modifier.padding(top = 4.dp, end = 110.dp, bottom = 12.dp))
            val (real, fake) = facts ?: (null to null)
            Line3("", "Original", if (who == null) "Copy" else "As ${who.cityKey}", head = true)
            if (facts != null && real == null) Note("The original was moved or deleted, so only the copy is shown.", Modifier.padding(vertical = 10.dp))
            fun place(f: Facts?) = f?.lat?.let { "%.4f, %.4f".format(Locale.ROOT, it, f.lon) }
            Line3("Phone", real?.phone, fake?.phone)
            Line3("Place", place(real), if (who != null && fake?.lat != null) "${who.city.area}, ${who.cityKey}" else place(fake))
            Line3("Taken", real?.taken?.format(short), fake?.taken?.format(short))
            fun length(f: Facts?) = f?.seconds?.let { "%d:%04.1f".format(Locale.ROOT, (it / 60).toInt(), it % 60) }
            if (c.video) Line3("Length", length(real), length(fake)) else Line3("Lens", real?.lens, fake?.lens)
            Line3("Size", real?.let { "${it.width} × ${it.height}" }, fake?.let { "${it.width} × ${it.height}" })
            Line3("Filename", real?.name?.replace("_", "_\u200B"), fake?.name?.replace("_", "_\u200B"))
            if (!c.video) Line3("Hidden thumbnail", real?.let { if (it.thumbnail) "Made by your camera" else null }, fake?.let { if (it.thumbnail) "Rebuilt from the copy" else null })
            Spacer(Modifier.height(20.dp))
        }
        Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp).navigationBarsPadding(), Arrangement.spacedBy(10.dp)) {
            BigButton("Share") { context.startActivity(shareIntent(context, if (library.exists(c.sourceId, c.video)) c.sourceId else c.id, video = c.video)) }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                BigButton(if (working) "Working…" else "Redo", Modifier.weight(1f), light = true, enabled = !working) {
                    working = true
                    scope.launch { withContext(Dispatchers.Default) { Copier(context).redo(c.sourceId, c.video) }; working = false }
                }
                BigButton("Delete copy", Modifier.weight(1f), light = true, color = Danger) { deleting = true }
            }
        }
    }
    if (deleting) Ask("Delete this copy?", "Your original ${things(1, if (c.video) 1 else 0)} stays where it is.", "Delete", { deleting = false }) { Copier(context).delete(c); nav.back() }
}

@Composable
private fun Line3(label: String, a: String?, b: String?, head: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), Arrangement.spacedBy(8.dp)) {
        Text(label, Modifier.weight(0.27f), fontSize = 15.sp, lineHeight = 20.sp, color = Muted)
        if (head) { Title(a.orEmpty(), 18.sp, Modifier.weight(0.37f), FontWeight.Bold); Title(b.orEmpty(), 18.sp, Modifier.weight(0.36f), FontWeight.Bold) }
        else {
            Text(a ?: "None", Modifier.weight(0.37f), fontSize = 15.sp, lineHeight = 20.sp)
            Text(b ?: "None", Modifier.weight(0.36f), fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold)
        }
    }
    HorizontalDivider(color = Line)
}

@Composable
fun Inspector(store: Store, state: AppState, nav: Navigator, chosen: Long? = null) {
    val context = LocalContext.current
    val library = remember { Library(context) }
    var id by remember { mutableStateOf(chosen) }
    val recent by produceState(emptyList<Long>()) { value = withContext(Dispatchers.IO) { runCatching { library.recent(120) }.getOrDefault(emptyList()) } }
    val current = id
    Column(Modifier.fillMaxSize()) {
        Bar("Scan a photo", { if (id != null && chosen == null) id = null else nav.back() })
        if (current == null) {
            Note("Pick a photo to see what it gives away.", Modifier.padding(horizontal = 20.dp).padding(bottom = 12.dp))
            LazyVerticalGrid(GridCells.Fixed(3), Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp, 0.dp, 20.dp, 40.dp), verticalArrangement = Arrangement.spacedBy(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(recent, key = { it }) { p -> Photo(library.uri(p), Modifier.aspectRatio(1f).clip(RoundedCornerShape(18.dp)).clickable(onClickLabel = "Inspect") { id = p }, "Photo") }
            }
        } else Report(library.uri(current), video = false) { id = null }
    }
    androidx.activity.compose.BackHandler(id != null && chosen == null) { id = null }
}

/** What a video chosen in the Scan tab gives away. */
@Composable
fun VideoReport(uri: Uri, nav: Navigator) = Column(Modifier.fillMaxSize()) {
    Bar("Scan a video", nav::back)
    Report(uri, video = true, onOther = nav::back)
}

@Composable
private fun Report(uri: Uri, video: Boolean, onOther: () -> Unit) {
    val what = things(1, if (video) 1 else 0)
    val context = LocalContext.current
    val result by produceState<Result<Facts>?>(null, uri) {
        value = withContext(Dispatchers.IO) { loadFacts(context, uri)?.let { Result.success(it) } ?: Result.failure(Exception()) }
    }
    val leaks = result?.getOrNull()?.leaks
    val sights = remember(uri) { if (video) null else Sights() }
    LaunchedEffect(sights) { sights?.look(context, uri) }
    val count = (leaks?.size ?: 0) + if (sights?.found.isNullOrEmpty()) 0 else 1
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Row(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.CenterVertically) {
                Photo(uri, Modifier.size(128.dp, 160.dp).clip(RoundedCornerShape(24.dp)), "The $what you picked")
                Column {
                    Title(
                        when {
                            result == null -> "Reading…"
                            leaks == null -> "This $what can’t be read"
                            count == 0 -> if (sights?.looking == true) "Nothing hidden inside" else "This $what gives nothing away"
                            count == 1 -> "This $what gives away 1 thing"
                            else -> "This $what gives away $count things"
                        }, 28.sp,
                    )
                    TextButton("Choose another $what", onOther)
                }
            }
            Spacer(Modifier.height(12.dp))
            leaks?.forEach { LeakRow(it) }
            if (leaks != null && sights != null) sightsText(sights.faces, sights.texts)?.let { LeakRow(Leak(LeakKind.SEEN, "What can be seen", "$it. You can cover them before you share.")) }
            Text(if (video) "Careta can’t hide what’s visible or can be heard. Check for faces, street signs and voices yourself." else if (sights?.looking == true) "Looking for faces and writing…" else "Careta looks for faces and writing, but it can miss some and it doesn’t recognise places. Have a look yourself too.", Modifier.padding(vertical = 16.dp), fontSize = 15.sp)
        }
        if (leaks != null) BigButton("Share it safely", Modifier.padding(vertical = 12.dp).navigationBarsPadding()) { context.startActivity(shareIntent(context, listOf(uri), video)) }
    }
}

@Composable
private fun LeakRow(l: Leak) {
    Row(Modifier.padding(vertical = 13.dp), Arrangement.spacedBy(14.dp)) {
        Icon(when (l.kind) { LeakKind.PLACE -> Glyph.PIN; LeakKind.TIME -> Glyph.CLOCK; LeakKind.PHONE -> Glyph.PHONE; LeakKind.THUMBNAIL -> Glyph.CROP; LeakKind.NAME, LeakKind.EDITS -> Glyph.PEN; LeakKind.SEEN -> Glyph.EYE }, 26.dp, Danger)
        Column {
            Text(l.title, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Text(l.detail, fontSize = 15.sp, lineHeight = 20.sp, color = Muted)
        }
    }
    HorizontalDivider(color = Line)
}
