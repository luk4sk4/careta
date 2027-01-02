package app.careta.share

import app.careta.core.tr
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ComponentName
import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.IntentCompat
import androidx.core.graphics.drawable.toBitmap
import app.careta.core.Identity
import app.careta.core.Stamp
import app.careta.data.AppState
import app.careta.data.Store
import app.careta.media.Cover
import app.careta.media.Covers
import app.careta.media.Fill
import app.careta.media.Library
import app.careta.media.Originals
import app.careta.media.Output
import app.careta.media.Processor
import app.careta.media.Videos
import app.careta.ui.*
import app.careta.work.Copier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

/** Asks [ShareActivity] to start with what can be seen. Any app may say so: the person still decides everything. */
const val COVER = "app.careta.COVER"

/** The same, but asking first who the copy is for. */
const val MARK = "app.careta.MARK"

/** Sits between two apps: photos, videos and documents go in as they are and come out with a new identity. */
class ShareActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val photos = photos(intent)
        val videos = photos.filterTo(HashSet()) { Originals(this).isVideo(it) || intent.type?.startsWith("video/") == true }
        if (photos.size == 1 && (intent.type ?: contentResolver.getType(photos[0]) ?: "").let { it.startsWith("audio/") || it == "application/ogg" }) {
            setContent { CaretaTheme { VoiceScreen(photos[0], ::finish) } }
            return
        }
        if (photos.size == 1 && videos.isEmpty() && intent.type?.startsWith("image/") != true && contentResolver.getType(photos[0])?.startsWith("image/") != true) {
            setContent { CaretaTheme { DocScreen(Store.get(this).now, photos[0], sending = true, onClose = ::finish) } }
            return
        }
        if (photos.isEmpty()) {
            say(tr("Careta can’t open that. Try sharing a photo, a video, a recording or a document."))
            finish(); return
        }
        val state = Store.get(this).now
        setContent {
            CaretaTheme {
                // With photos and videos together, only apps that take both.
                val apps = remember {
                    listOfNotNull("image/jpeg".takeIf { videos.size < photos.size }, "video/mp4".takeIf { videos.isNotEmpty() })
                        .map { shareApps(this, it) }.reduce { a, b -> a.filter(b::contains) }.let { all -> state.byUse(all) { it.app } }
                }
                var progress by remember { mutableFloatStateOf(0f) }
                val days by produceState<List<LocalDate>?>(null) { value = withContext(Dispatchers.IO) { photos.map { dayOf(it, it in videos) } } }
                val sights = remember { photos.map { if (it in videos) null else Sights() } }
                // One at a time, in the order they are shown. Sharing doesn't wait for it.
                LaunchedEffect(Unit) { sights.forEachIndexed { i, s -> s?.look(this@ShareActivity, photos[i]) } }
                var faces by remember { mutableStateOf(state.settings.faces) }
                ShareSheet(
                    state, photos, days, apps, onClose = ::finish, videos.size, { progress }, sights, faces,
                    { f -> faces = f; Store.get(this).update { it.copy(settings = it.settings.copy(faces = f)) } }, intent.getBooleanExtra(COVER, false), intent.getBooleanExtra(MARK, false),
                ) { app, nothing -> send(state, photos.zip(days!!), videos, sights.map { it?.covered.orEmpty() }, faces, sights.stamp, app, nothing) { progress = it } }
            }
        }
    }

    private fun say(text: String) = runOnUiThread { Toast.makeText(this, text, Toast.LENGTH_LONG).show() }

    /** Other apps can start this screen, so only files they could hand over are accepted, never Careta's own files. */
    private fun photos(intent: Intent): List<Uri> {
        val many = IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
        val one = if (many == null) IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java) else null
        return (many ?: listOfNotNull(one)).filter { it.scheme == ContentResolver.SCHEME_CONTENT && it.authority?.substringAfterLast('@') != "$packageName.files" }.take(30)
    }

    private fun dayOf(uri: Uri, video: Boolean): LocalDate = runCatching { (if (video) Videos(this).facts(uri) else Processor(this).facts(uri)).taken?.toLocalDate() }.getOrNull() ?: LocalDate.now()

    /** Nothing leaves, and nothing is saved, unless every photo and video passed its check. Returns what went wrong, or null. */
    private suspend fun send(state: AppState, photos: List<Pair<Uri, LocalDate>>, videos: Set<Uri>, covers: List<List<Cover>>, faces: Fill, stamp: Stamp?, app: ShareApp, nothing: Boolean, step: (Float) -> Unit): String? {
        var lost = 0.0
        val uris = try {
            withContext(Dispatchers.Default) {
                val processor = Processor(this@ShareActivity); val films = Videos(this@ShareActivity); val library = Library(this@ShareActivity)
                fun make(i: Int): Output {
                    // The same key as the Safe album, so a photo tells the same story wherever it goes.
                    val (uri, day) = photos[i]; val key = Originals.key(uri); val who = if (nothing || stamp != null) null else state.ruleFor(app.app, day); val s = state.settings
                    ensureActive(); step(i / photos.size.toFloat())
                    // Leaving the screen stops a long video halfway.
                    return if (uri in videos) films.make(uri, key, who, s.dates, state.seed, by = s.shift) { ensureActive(); step((i + it) / photos.size) }.also { lost = maxOf(lost, it.lost) }
                    else processor.make(uri, key, who, s.dates, state.seed, covers = Covers(covers[i], faces, (who ?: state.today()).slot, stamp), by = s.shift)
                }
                if (app.saves) { Copier(this@ShareActivity).keep(photos.map { it.first }, ::make); emptyList() }
                else photos.indices.map { i -> make(i).let { library.shareable(it) to it.mime } }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return (if (app.saves) tr("Nothing was saved. {0}", e.message ?: "") else tr("Nothing was shared. {0}", e.message ?: "")).trim()
        }
        fun trimmed() { if (lost >= 0.1) say(tr("The copy starts %.1f s later, to leave out what you had trimmed off.").format(java.util.Locale.ROOT, lost)) }
        if (app.saves) {
            say(if (photos.size == 1) tr("Copy saved in the Safe album") else tr("{0} copies saved in the Safe album", photos.size))
            trimmed(); finish(); return null
        }
        val list = ArrayList(uris.map { it.first })
        val intent = (if (list.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, list[0])
        else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, list))
            .setType(uris.map { it.second }.distinct().singleOrNull() ?: if (videos.isEmpty()) "image/*" else "*/*")
            .setComponent(ComponentName(app.app, app.activity)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        intent.clipData = ClipData.newRawUri(null, list[0]).apply { list.drop(1).forEach { addItem(ClipData.Item(it)) } }
        return try {
            startActivity(intent)
            Store.get(this).update { it.sharedTo(app.app) }
            trimmed(); finish(); null
        } catch (_: ActivityNotFoundException) {
            tr("{0} can’t take {1}.", app.label, if (list.size == 1) tr("this {0}", things(1, videos.size)) else tr("several {0} at once", things(list.size, videos.size)))
        } catch (_: SecurityException) {
            tr("{0} didn’t accept the {1}.", app.label, things(list.size, videos.size))
        }
    }
}

/**
 * [days] are when the photos were taken, null while still reading them, and [videos] how many aren't photos but videos. With [cover]
 * the first thing to do is hiding what can be seen, and with [mark] saying who the copy is for. [onSend] gets true to share without any metadata.
 */
@Composable
fun ShareSheet(state: AppState, photos: List<Uri>, days: List<LocalDate>?, apps: List<ShareApp>, onClose: () -> Unit, videos: Int = 0, progress: () -> Float = { 0f },
    sights: List<Sights?> = photos.map { null }, faces: Fill = Fill.MASK, onFaces: (Fill) -> Unit = {}, cover: Boolean = false, mark: Boolean = false, onSend: suspend (ShareApp, Boolean) -> String?,
) {
    val safe = remember { justCopy() }
    var app by remember { mutableStateOf(apps.firstOrNull() ?: safe) }
    var working by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val day = days?.firstOrNull() ?: LocalDate.now()
    // No camera makes pictures that move, so nobody could have taken them.
    val moving = sights.count { it?.keepsMoving == true }
    // A copy for one use says who it is for. A made-up camera and city next to that would only look like a trick.
    val stamp = sights.stamp
    val who = if (moving == photos.size || stamp != null) null else state.ruleFor(app.app, day)
    val mixed = days.orEmpty().map { state.today(it).slot }.distinct().size > 1
    // What is still being looked for has to be covered before a copy for one use leaves.
    val waiting = stamp != null && sights.any { it?.looking == true }
    val ready = days != null && !working && !waiting
    val many = when (videos) { 0 -> "photos"; photos.size -> "videos"; else -> "files" }
    val pages = rememberPagerState { photos.size }
    var covering by remember { mutableStateOf(cover || mark) }
    val maskSlot = (who ?: state.today()).slot
    if (covering) { sights[pages.currentPage]?.let { CoverScreen(it, maskSlot, faces, onFaces, mark && stamp == null, { new -> sights.forEach { s -> s?.mark(new) } }) { covering = false } }; return }
    var leaving by remember { mutableStateOf(false) }
    val hidden = sights.sumOf { it?.covered?.size ?: 0 }
    val leave = { if (hidden > 0 || stamp != null) leaving = true else onClose() }
    BackHandler(hidden > 0 || stamp != null, leave)
    if (leaving) Leave(tr("Leave without sending?"), if (hidden == 1) tr("You’ve covered 1 part. If you leave, you’ll have to do it again.") else if (hidden > 0) tr("You’ve covered {0} parts. If you leave, you’ll have to do it again.", hidden) else tr("You’ll have to say again who it’s for."), { leaving = false }, onClose)
    fun go(nothing: Boolean) {
        working = true; problem = null
        scope.launch { problem = onSend(app, nothing); working = false }
    }
    Box(Modifier.fillMaxSize().background(Ink)) {
      Column(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxWidth().weight(1f)) {
            HorizontalPager(pages, Modifier.fillMaxSize()) { i ->
                val what = if (photos.size == 1) tr("The {0} to share", things(1, videos)) else tr("{0} of {1} {2}", i + 1, photos.size, things(photos.size, videos))
                val seen = sights[i]?.let { covered(it, faces, maskSlot) }
                Box(Modifier.fillMaxSize().clipToBounds()) {
                    if (seen != null) Image(seen, what, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) else Photo(photos[i], Modifier.fillMaxSize(), what, 1024)
                    if (sights[i]?.keepsMoving == true) Playing(photos[i], Modifier.fillMaxSize())
                }
            }
            Row(Modifier.fillMaxWidth().statusBarsPadding().padding(20.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                IconButton(Glyph.CLOSE, tr("Close"), Color.White, onClick = leave)
                if (photos.size > 1) Text("${pages.currentPage + 1} / ${photos.size}", Modifier.clip(CircleShape).background(Ink.copy(alpha = 0.78f)).padding(horizontal = 14.dp, vertical = 6.dp), color = Color.White, fontWeight = FontWeight.Bold)
            }
            sights[pages.currentPage]?.let { CoverPill(it, Modifier.align(Alignment.BottomStart).padding(16.dp)) { covering = true } }
        }
        Column(
            Modifier.fillMaxWidth().heightIn(max = 620.dp).clip(RoundedCornerShape(topStart = 36.dp, topEnd = 36.dp)).background(Ground)
                .navigationBarsPadding().verticalScroll(rememberScrollState()).padding(vertical = 24.dp),
            Arrangement.spacedBy(18.dp),
        ) {
            Title(if (photos.size == 1) tr("Where is it going?") else tr("Where are these {0} going?", photos.size), 28.sp, Modifier.padding(horizontal = 20.dp), FontWeight.Bold)
            LazyRow(contentPadding = PaddingValues(horizontal = 14.dp)) {
                item { AppChoice(safe, app == safe) { app = safe; problem = null } }
                items(apps, key = { it.app + it.activity }) { a -> AppChoice(a, a == app) { app = a; problem = null } }
            }
            Column(Modifier.padding(horizontal = 20.dp), Arrangement.spacedBy(12.dp)) {
                val chosen = app; val each = mixed && chosen.app !in state.rules && stamp == null
                if (apps.isEmpty()) Text(tr("No app on this phone accepts {0}.", many))
                WhoCard(who, when {
                    stamp != null -> tr("It says who it’s for, so it goes without a made-up identity")
                    moving == photos.size -> tr("Pictures that move don’t come from a camera, so the copy only loses its metadata")
                    each -> tr("{0} from other months get that month’s identity", many.replaceFirstChar(Char::uppercase))
                    chosen.app !in state.rules -> if (who == state.today()) tr("This month’s identity") else tr("Your identity when this was taken")
                    who == null -> tr("All metadata is removed")
                    else -> tr("{0} always gets {1}", appName(LocalContext.current, chosen.app), who.cityName)
                })
                if (moving in 1 until photos.size) Text(tr("Pictures that move only lose their metadata."), fontSize = 15.sp)
                problem?.let { Text(it, color = Danger, fontWeight = FontWeight.SemiBold, fontSize = 15.sp) }
                BigButton(when {
                    waiting -> tr("Looking for faces and writing…")
                    working -> progress().let { if (videos > 0 && it > 0.01f) tr("Working… {0}%", (it * 100).toInt()) else tr("Working…") }
                    who == null -> if (chosen.saves) tr("Save with nothing") else tr("Share with nothing")
                    chosen.saves -> if (each) tr("Save as each month") else tr("Save as {0}", who.cityName)
                    else -> if (each) tr("Share as each month") else tr("Share as {0}", who.cityName)
                }, enabled = ready) { go(who == null) }
                if (who != null) BigButton(if (chosen.saves) tr("Save with nothing") else tr("Share with nothing"), light = true, enabled = ready) { go(true) }
                Note(if (chosen.saves) tr("It goes to the Safe album and stays there until you delete it. Your original doesn’t change.") else tr("Your original stays on this phone."), Modifier.fillMaxWidth(), TextAlign.Center)
            }
        }
      }
    }
}

/** Who the copies are for. All photos shared together go to the same place, such as both sides of a card. */
private val List<Sights?>.stamp get() = firstNotNullOfOrNull { it?.stamp }

@Composable
internal fun WhoCard(who: Identity?, why: String) {
    val look = who?.let { looks[it.slot] }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 124.dp).clip(RoundedCornerShape(28.dp)).background(look?.back ?: Color.White).padding(horizontal = 20.dp, vertical = 16.dp),
        Arrangement.spacedBy(18.dp), Alignment.CenterVertically,
    ) {
        if (who != null) Mask(who.slot, 78.dp)
        Column {
            Title(who?.cityName ?: tr("Nothing"), 32.sp, color = look?.text ?: Ink)
            Text(why, Modifier.padding(top = 4.dp), fontSize = 15.sp, color = look?.text ?: Ink)
        }
    }
}

@Composable
internal fun AppChoice(a: ShareApp, on: Boolean, onPick: () -> Unit) {
    val context = LocalContext.current
    val picture by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, a) {
        value = withContext(Dispatchers.IO) { runCatching { context.packageManager.getActivityIcon(ComponentName(a.app, a.activity)).toBitmap(144, 144).asImageBitmap() }.getOrNull() }
    }
    Column(Modifier.width(86.dp).selectable(on, role = Role.RadioButton, onClick = onPick), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.ring(on, 26.dp).size(58.dp).clip(RoundedCornerShape(20.dp)).background(Color.White), Alignment.Center) {
            if (a.saves) Icon(Glyph.SAVE, 30.dp) else picture?.let { Image(it, null, Modifier.size(46.dp)) } ?: Title(a.label.take(1), 24.sp)
        }
        Text(a.label, fontSize = 13.sp, lineHeight = 17.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}
