package app.careta.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.careta.core.Identity
import app.careta.core.tr
import app.careta.data.AppState
import app.careta.media.Facts
import app.careta.media.Library
import app.careta.media.Originals
import app.careta.media.Processor
import app.careta.media.Videos
import app.careta.share.COVER
import app.careta.share.MARK
import app.careta.share.ShareActivity
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Replaced in tests, where there are no photos to read. */
var loadFacts: (Context, Uri) -> Facts? = { context, uri -> runCatching { if (Originals(context).isVideo(uri)) Videos(context).facts(uri) else Processor(context).facts(uri) }.getOrNull() }

/** With [cover], it starts with hiding what can be seen, and with [mark] by asking who the copy is for. */
fun shareIntent(context: Context, uris: List<Uri>, video: Boolean, cover: Boolean = false, mark: Boolean = false): Intent = Intent(context, ShareActivity::class.java).putExtra(COVER, cover).putExtra(MARK, mark)
    .setAction(Intent.ACTION_SEND_MULTIPLE).setType(if (video) "video/*" else "image/*")
    .putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))

/** The photos on this phone, the latest first. */
@Composable
fun Inspector(nav: Navigator) {
    val context = LocalContext.current; val library = remember { Library(context) }; val p = LocalPalette.current
    val recent by produceState<List<Long>?>(null) { value = withContext(Dispatchers.IO) { runCatching { library.recent(120) }.getOrDefault(emptyList()) } }
    Column(Modifier.fillMaxSize().background(p.deep)) {
        Exit(tr("Back"), Glyph.BACK, onClick = nav::back)
        Title(tr("Choose a photo"), 36.sp, Modifier.padding(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 18.dp), p.lit)
        // Not before there are photos, or the place where the person was is lost.
        recent?.let { all ->
            if (all.isEmpty()) Text(tr("There are no photos here yet"), Modifier.padding(horizontal = 20.dp), color = p.soft)
            LazyVerticalGrid(GridCells.Fixed(3), Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(2.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                items(all, key = { it }) { one -> Photo(library.uri(one), Modifier.aspectRatio(1f).clickable(onClickLabel = tr("Choose")) { nav.open(Screen.Picked(listOf(library.uri(one)))) }, tr("Photo")) }
            }
        }
    }
}

/** What can be done with the photos in [uris]. */
@Composable
fun Picked(state: AppState, uris: List<Uri>, nav: Navigator) {
    val context = LocalContext.current; val p = LocalPalette.current
    fun go(cover: Boolean = false, mark: Boolean = false) = context.startActivity(shareIntent(context, uris, video = false, cover, mark))
    // Each photo goes as whoever had the month it was taken in.
    val who by produceState<List<Identity>>(emptyList(), uris) { value = withContext(Dispatchers.IO) { uris.map { u -> state.today(loadFacts(context, u)?.taken?.toLocalDate() ?: LocalDate.now()) }.distinct() } }
    Split(.53f, {
        Row(Modifier.fillMaxSize(), Arrangement.spacedBy(2.dp)) { for (u in uris.take(3)) Photo(u, Modifier.weight(1f).fillMaxHeight(), null, 1024) }
        Exit(tr("Close"), Glyph.CLOSE, over = true, onClick = nav::back)
        if (uris.size > 1) Text(tr("{0} photos", uris.size), Modifier.align(Alignment.BottomStart).padding(20.dp).background(p.deep, CircleShape).padding(horizontal = 14.dp, vertical = 6.dp), fontSize = 15.sp, fontWeight = FontWeight.Bold)
    }, {
        who.firstOrNull()?.let { one -> if (who.size == 1) GoesAs(one, one.phone.label, Modifier.padding(bottom = 18.dp), mask = 46.dp) else GoesAs(one, null, Modifier.padding(bottom = 18.dp), tr("Each one as its month"), 46.dp) }
        Primary(tr("Share with a mask")) { go() }
    }) {
        Spacer(Modifier.height(10.dp))
        Line(tr("Cover faces and text"), tall = 66.dp) { go(cover = true) }
        Line(tr("Mark who it’s for (ID, payslip)"), last = uris.size > 1, tall = 66.dp) { go(mark = true) }
        if (uris.size == 1) Line(tr("See what it says about you"), last = true, tall = 66.dp) { nav.open(Screen.Look(uris[0])) }
    }
}

/** What one photo or video gives away. */
@Composable
fun PhotoReport(uri: Uri, nav: Navigator, video: Boolean = false) {
    val context = LocalContext.current; val p = LocalPalette.current
    val result by produceState<Result<Facts>?>(null, uri) { value = withContext(Dispatchers.IO) { loadFacts(context, uri)?.let { Result.success(it) } ?: Result.failure(Exception()) } }
    val facts = result?.getOrNull(); val sights = remember(uri) { if (video) null else Sights() }
    LaunchedEffect(sights) { sights?.look(context, uri) }
    val seen = sights?.let { sightsText(it.faces, it.texts) }
    Split(.355f, {
        Photo(uri, Modifier.fillMaxSize(), if (video) tr("The video you picked") else tr("The photo you picked"), 1024)
        facts?.seconds?.let { Playable(it, Modifier.align(Alignment.BottomStart).padding(20.dp)) }
        Exit(tr("Close"), Glyph.CLOSE, over = true, onClick = nav::back)
    }, {
        if (facts != null) Buttons {
            if (!video) Quiet(tr("Cover"), Modifier.weight(1f).fillMaxHeight()) { context.startActivity(shareIntent(context, listOf(uri), video = false, cover = true)) }
            Primary(tr("Share"), Modifier.weight(1f).fillMaxHeight()) { context.startActivity(shareIntent(context, listOf(uri), video)) }
        }
    }) {
        Title(
            when {
                result == null || facts?.leaks?.isEmpty() == true && seen == null && sights?.looking == true -> tr("Reading…")
                facts == null -> if (video) tr("This video can’t be read") else tr("This photo can’t be read")
                facts.leaks.isEmpty() && sights?.failed == true -> tr("Nothing in its data")
                else -> givesAway(facts.leaks.size + if (seen == null) 0 else 1)
            }, 36.sp, Modifier.padding(top = 22.dp, bottom = 8.dp), p.lit,
        )
        if (facts != null) {
            // What it shows is not inside the file, and nobody else looks for it in a video.
            val rows = facts.leaks.map { it.what to it.value } + listOfNotNull(if (video) tr("You can see") to tr("Careta doesn’t cover faces or voices in a video") else if (seen != null) tr("You can see") to seen else if (sights?.looking == true) tr("You can see") to tr("Looking…") else if (sights?.failed == true) tr("You can see") to tr("Careta couldn’t look for faces and writing") else null)
            rows.forEachIndexed { i, (what, value) -> Says(what, value, i == rows.lastIndex) }
        }
    }
}
