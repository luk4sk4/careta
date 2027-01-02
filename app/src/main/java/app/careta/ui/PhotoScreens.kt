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

fun shareIntent(context: Context, vararg ids: Long, video: Boolean = false): Intent = shareIntent(context, ids.map { Library(context).uri(it, video) }, video)

/** With [cover], it starts with hiding what can be seen, and with [mark] by asking who the copy is for. */
fun shareIntent(context: Context, uris: List<Uri>, video: Boolean, cover: Boolean = false, mark: Boolean = false): Intent = Intent(context, ShareActivity::class.java).putExtra(COVER, cover).putExtra(MARK, mark)
    .setAction(Intent.ACTION_SEND_MULTIPLE).setType(if (video) "video/*" else "image/*")
    .putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))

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
