package app.careta.ui

import app.careta.core.spoken
import app.careta.core.tr
import android.content.ClipData
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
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
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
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
import app.careta.share.COVER
import app.careta.share.MARK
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

private fun dayName(d: LocalDate, today: LocalDate) = when (d) { today -> tr("Today"); today.minusDays(1) -> tr("Yesterday"); else -> d.format(dayMonth) }

fun shareIntent(context: Context, vararg ids: Long, video: Boolean = false): Intent = shareIntent(context, ids.map { Library(context).uri(it, video) }, video)

/** With [cover], it starts with hiding what can be seen, and with [mark] by asking who the copy is for. */
fun shareIntent(context: Context, uris: List<Uri>, video: Boolean, cover: Boolean = false, mark: Boolean = false): Intent = Intent(context, ShareActivity::class.java).putExtra(COVER, cover).putExtra(MARK, mark)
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
                Title(tr("Safe copies"), 34.sp)
                val days = state.settings.keepDays
                Note(tr("Share these instead of your originals. Copies are deleted after {0}, except the ones you saved yourself. Originals are never touched.", if (days == 1) tr("1 day") else tr("{0} days", days)), Modifier.padding(top = 6.dp, bottom = 10.dp))
            }
        }
        items(state.problems, span = { full(it) }, key = { "p${it.sourceId}" }) { p ->
            ProblemCard(p, onRetry = { scope.launch(Dispatchers.Default) { Copier(context).redo(p.sourceId, p.video) } }) {
                store.update { s -> s.copy(problems = s.problems - p) }
            }
        }
        for ((d, copies) in state.copies.sortedByDescending { it.made }.groupBy { day(it.made) }) {
            item(span = { full(null) }, key = tr("{0}", d)) { Section(dayName(d, today), Modifier.padding(top = 14.dp, bottom = 2.dp)) }
            items(copies, key = { it.id }) { c -> CopyTile(state, c) { nav.open(Screen.Compare(c)) } }
        }
        if (state.copies.isEmpty()) item(span = { full(null) }) {
            Column(Modifier.fillMaxWidth().padding(top = 60.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Mask(state.today().slot, 110.dp)
                Section(tr("Take a photo"), Modifier.padding(top = 24.dp, bottom = 6.dp))
                Note(tr("Its copy appears here a few seconds later, and in the Safe album in your gallery."), align = TextAlign.Center)
            }
        }
    }
}

@Composable
private fun CopyTile(state: AppState, c: Copy, onClick: () -> Unit) {
    val who = if (c.slot == NOTHING) tr("no metadata") else state.identity(c.slot).cityName
    Box(Modifier.aspectRatio(1f).clip(RoundedCornerShape(18.dp)).clickable(onClickLabel = tr("Compare with the original"), onClick = onClick)) {
        Photo(Library(LocalContext.current).uri(c.id, c.video), Modifier.fillMaxSize(), "${if (c.video) tr("Video copy") else tr("Copy")}, $who")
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
    Photo(Library(LocalContext.current).uri(p.sourceId, p.video), Modifier.size(64.dp).clip(RoundedCornerShape(14.dp)), if (p.video) tr("Video without a copy") else tr("Photo without a copy"))
    Column(Modifier.weight(1f)) {
        Text(tr("This {0} has no copy", things(1, if (p.video) 1 else 0)), fontWeight = FontWeight.Bold)
        Text(p.reason, fontSize = 14.sp, lineHeight = 19.sp)
        Row(Modifier.padding(top = 8.dp), Arrangement.spacedBy(8.dp)) {
            SmallButton(tr("Try again"), onClick = onRetry); SmallButton(tr("Dismiss"), light = true, onClick = onDismiss)
        }
    }
}

private val short get() = spoken("d MMM, HH:mm")

@Composable
fun Compare(store: Store, state: AppState, copy: Copy, nav: Navigator) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val library = remember { Library(context) }
    // Redoing a copy replaces it, so follow the original rather than the copy.
    val c = if (copy.kept) copy else state.copies.firstOrNull { it.sourceId == copy.sourceId && !it.kept } ?: copy
    var deleting by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    val facts by produceState<Pair<Facts?, Facts?>?>(null, c.id) {
        value = withContext(Dispatchers.IO) { loadFacts(context, library.uri(c.sourceId, c.video)) to loadFacts(context, library.uri(c.id, c.video)) }
    }
    val who = if (c.slot == NOTHING) null else state.identity(c.slot)
    Column(Modifier.fillMaxSize()) {
        Bar(tr("Real and fake"), nav::back)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
            Box(Modifier.fillMaxWidth().height(262.dp)) {
                Photo(library.uri(c.id, c.video), Modifier.fillMaxWidth().height(240.dp).clip(RoundedCornerShape(24.dp)), tr("The copy"), 1024)
                if (c.video) VideoMark(Modifier.padding(14.dp))
                Box(Modifier.align(Alignment.BottomEnd).padding(end = 14.dp).size(84.dp).background(Ground, CircleShape).padding(5.dp).background(who?.let { looks[it.slot].back } ?: Color.White, CircleShape), Alignment.Center) {
                    if (who == null) Icon(Glyph.CLOSE, 36.dp) else Mask(who.slot, 48.dp)
                }
            }
            Note(if (c.kept) tr("You saved this copy, so Careta won’t delete it.") else tr("The picture looks the same. This is what changed underneath."), Modifier.padding(top = 4.dp, end = 110.dp, bottom = 12.dp))
            val (real, fake) = facts ?: (null to null)
            Line3("", tr("Original"), if (who == null) tr("Copy") else tr("As {0}", who.cityName), head = true)
            if (facts != null && real == null) Note(tr("The original was moved or deleted, so only the copy is shown."), Modifier.padding(vertical = 10.dp))
            fun place(f: Facts?) = f?.lat?.let { "%.4f, %.4f".format(Locale.ROOT, it, f.lon) }
            Line3(tr("Phone"), real?.phone, fake?.phone)
            Line3(tr("Place"), place(real), if (who != null && fake?.lat != null) "${who.city.area}, ${who.cityName}" else place(fake))
            Line3(tr("Taken"), real?.taken?.format(short), fake?.taken?.format(short))
            fun length(f: Facts?) = f?.seconds?.let { "%d:%04.1f".format(Locale.ROOT, (it / 60).toInt(), it % 60) }
            if (c.video) Line3(tr("Length"), length(real), length(fake)) else Line3(tr("Lens"), real?.lens, fake?.lens)
            Line3(tr("Size"), real?.let { "${it.width} × ${it.height}" }, fake?.let { "${it.width} × ${it.height}" })
            Line3(tr("Filename"), real?.name?.replace("_", "_\u200B"), fake?.name?.replace("_", "_\u200B"))
            if (!c.video) Line3(tr("Hidden thumbnail"), real?.let { if (it.thumbnail) tr("Made by your camera") else null }, fake?.let { if (it.thumbnail) tr("Rebuilt from the copy") else null })
            Spacer(Modifier.height(20.dp))
        }
        Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp).navigationBarsPadding(), Arrangement.spacedBy(10.dp)) {
            BigButton(if (working && c.kept) tr("Working…") else tr("Share"), enabled = !working) {
                // One the person saved may have covers the original doesn't, so it goes out as it is.
                if (!c.kept) context.startActivity(shareIntent(context, if (library.exists(c.sourceId, c.video)) c.sourceId else c.id, video = c.video))
                else { working = true; scope.launch { shareAsIs(context, library, c); working = false } }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (!c.kept) BigButton(if (working) tr("Working…") else tr("Redo"), Modifier.weight(1f), light = true, enabled = !working) {
                    working = true
                    scope.launch { withContext(Dispatchers.Default) { Copier(context).redo(c.sourceId, c.video) }; working = false }
                }
                BigButton(tr("Delete copy"), Modifier.weight(1f), light = true, color = Danger) { deleting = true }
            }
        }
    }
    if (deleting) Ask(tr("Delete this copy?"), tr("Your original {0} stays where it is.", things(1, if (c.video) 1 else 0)), tr("Delete"), { deleting = false }) { Copier(context).delete(c); nav.back() }
}

private suspend fun shareAsIs(context: Context, library: Library, c: Copy) {
    val uri = withContext(Dispatchers.IO) { runCatching { library.again(c.id, c.video, c.name) }.getOrNull() }
    if (uri == null) { Toast.makeText(context, tr("This copy can’t be opened. It may have been deleted."), Toast.LENGTH_LONG).show(); return }
    val send = Intent(Intent.ACTION_SEND).setType(if (c.video) "video/mp4" else context.contentResolver.getType(uri) ?: "image/jpeg").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        .apply { clipData = ClipData.newRawUri(null, uri) }
    context.startActivity(Intent.createChooser(send, null).putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(ComponentName(context, ShareActivity::class.java))))
}

@Composable
private fun Line3(label: String, a: String?, b: String?, head: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), Arrangement.spacedBy(8.dp)) {
        Text(label, Modifier.weight(0.27f), fontSize = 15.sp, lineHeight = 20.sp, color = Muted)
        if (head) { Title(a.orEmpty(), 18.sp, Modifier.weight(0.37f), FontWeight.Bold); Title(b.orEmpty(), 18.sp, Modifier.weight(0.36f), FontWeight.Bold) }
        else {
            Text(a ?: tr("No data"), Modifier.weight(0.37f), fontSize = 15.sp, lineHeight = 20.sp)
            Text(b ?: tr("No data"), Modifier.weight(0.36f), fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold)
        }
    }
    HorizontalDivider(color = Line)
}

@Composable
fun Inspector(nav: Navigator) {
    val context = LocalContext.current
    val library = remember { Library(context) }
    val recent by produceState<List<Long>?>(null) { value = withContext(Dispatchers.IO) { runCatching { library.recent(120) }.getOrDefault(emptyList()) } }
    Column(Modifier.fillMaxSize()) {
        Bar(tr("Choose a photo"), nav::back)
        // Not before there are photos, or the place where the person was is lost.
        recent?.let { all ->
            LazyVerticalGrid(GridCells.Fixed(3), Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp, 0.dp, 20.dp, 40.dp), verticalArrangement = Arrangement.spacedBy(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(all, key = { it }) { p -> Photo(library.uri(p), Modifier.aspectRatio(1f).clip(RoundedCornerShape(18.dp)).clickable(onClickLabel = tr("Choose")) { nav.open(Screen.Picked(listOf(library.uri(p)))) }, tr("Photo")) }
            }
        }
    }
}

/** What can be done with the photos in [uris]. */
@Composable
fun Picked(uris: List<Uri>, nav: Navigator) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val context = LocalContext.current; val tall = (maxHeight * 0.46f).coerceAtLeast(200.dp)
    fun go(cover: Boolean = false, mark: Boolean = false) = context.startActivity(shareIntent(context, uris, video = false, cover, mark))
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Box(Modifier.fillMaxWidth().height(tall)) {
                Row(Modifier.fillMaxSize(), Arrangement.spacedBy(2.dp)) { for (u in uris.take(3)) Photo(u, Modifier.weight(1f).fillMaxHeight(), null, 1024) }
                Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(36.dp).background(Ground, RoundedCornerShape(topStart = 36.dp, topEnd = 36.dp)))
                Box(Modifier.statusBarsPadding().padding(12.dp)) { IconButton(Glyph.CLOSE, tr("Close"), Ink, Color.White, onClick = nav::back) }
            }
            Column(Modifier.padding(horizontal = 20.dp)) {
                Title(if (uris.size == 1) tr("It’s a photo") else tr("They’re {0} photos", uris.size), 32.sp, Modifier.padding(bottom = 6.dp))
                Item(tr("Cover faces and text"), tr("You choose what can be seen"), glyph = Glyph.EYE, onClick = { go(cover = true) })
                Item(tr("It’s an ID or a payslip"), tr("Marked with the name of whoever asks for it"), glyph = Glyph.PERSON, line = uris.size == 1, onClick = { go(mark = true) })
                if (uris.size == 1) Item(tr("See what it says about you"), tr("Place, time and phone"), glyph = Glyph.INFO, line = false, onClick = { nav.open(Screen.Look(uris[0])) })
            }
        }
        Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 16.dp).navigationBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
            BigButton(tr("Share it safely")) { go() }
            Note(tr("Your original doesn’t change."), Modifier.padding(top = 12.dp))
        }
    }
}

/** What one photo gives away. */
@Composable
fun PhotoReport(uri: Uri, nav: Navigator) = Column(Modifier.fillMaxSize()) {
    Bar(tr("Scan a photo"), nav::back)
    Report(uri, video = false)
}

/** What a chosen video gives away. */
@Composable
fun VideoReport(uri: Uri, nav: Navigator) = Column(Modifier.fillMaxSize()) {
    val other = rememberLauncherForActivityResult(OpenDocument()) { new -> if (new != null) { nav.back(); nav.open(Screen.Video(new)) } }
    Bar(tr("Scan a video"), nav::back)
    Report(uri, video = true) { Away.leaving(); other.launch(arrayOf("video/*")) }
}

@Composable
private fun Report(uri: Uri, video: Boolean, onOther: (() -> Unit)? = null) {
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
                Photo(uri, Modifier.size(128.dp, 160.dp).clip(RoundedCornerShape(24.dp)), tr("The {0} you picked", what))
                Column {
                    Title(
                        when {
                            result == null -> tr("Reading…")
                            leaks == null -> tr("This {0} can’t be read", what)
                            count == 0 -> if (sights?.looking == true) tr("Nothing hidden inside") else tr("This {0} gives nothing away", what)
                            count == 1 -> tr("This {0} gives away 1 thing", what)
                            else -> tr("This {0} gives away {1} things", what, count)
                        }, 28.sp,
                    )
                    if (onOther != null) TextButton(tr("Choose another {0}", what), onOther)
                }
            }
            Spacer(Modifier.height(12.dp))
            leaks?.forEach { LeakRow(it) }
            if (leaks != null && sights != null) sightsText(sights.faces, sights.texts)?.let { LeakRow(Leak(LeakKind.SEEN, tr("What can be seen"), tr("{0}. You can cover them before you share.", it))) }
            Text(if (video) tr("Careta can’t hide what’s visible or can be heard. Check for faces, street signs and voices yourself.") else if (sights?.looking == true) tr("Looking for faces and writing…") else tr("Careta looks for faces and writing, but it can miss some and it doesn’t recognise places. Have a look yourself too."), Modifier.padding(vertical = 16.dp), fontSize = 15.sp)
        }
        if (leaks != null) Column(Modifier.padding(vertical = 12.dp).navigationBarsPadding(), Arrangement.spacedBy(10.dp)) {
            BigButton(tr("Share it safely")) { context.startActivity(shareIntent(context, listOf(uri), video)) }
            if (!video) BigButton(tr("Cover sensitive parts"), light = true) { context.startActivity(shareIntent(context, listOf(uri), video = false, cover = true)) }
        }
    }
}

@Composable
private fun LeakRow(l: Leak) {
    Row(Modifier.padding(vertical = 13.dp), Arrangement.spacedBy(14.dp)) {
        Icon(when (l.kind) { LeakKind.PLACE -> Glyph.PIN; LeakKind.TIME -> Glyph.CLOCK; LeakKind.PHONE -> Glyph.PHONE; LeakKind.THUMBNAIL -> Glyph.CROP; LeakKind.FILM -> Glyph.PLAY; LeakKind.NAME, LeakKind.EDITS -> Glyph.PEN; LeakKind.SEEN -> Glyph.EYE }, 26.dp, Danger)
        Column {
            Text(l.title, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Text(l.detail, fontSize = 15.sp, lineHeight = 20.sp, color = Muted)
        }
    }
    HorizontalDivider(color = Line)
}
