package app.careta.share

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ComponentName
import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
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
import app.careta.data.AppState
import app.careta.data.Store
import app.careta.media.Library
import app.careta.media.Output
import app.careta.media.Processor
import app.careta.ui.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

/** Sits between two apps: photos and documents go in as they are and come out with a new identity. */
class ShareActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val photos = photos(intent)
        if (photos.size == 1 && intent.type?.startsWith("image/") != true && contentResolver.getType(photos[0])?.startsWith("image/") != true) {
            setContent { CaretaTheme { DocScreen(Store.get(this).now, photos[0], sending = true, onClose = ::finish) } }
            return
        }
        if (photos.isEmpty()) {
            Toast.makeText(this, "Careta can’t open that. Try sharing a photo or a document.", Toast.LENGTH_LONG).show()
            finish(); return
        }
        val state = Store.get(this).now
        setContent {
            CaretaTheme {
                val apps = remember { shareApps(this).sortedByDescending { it.app in state.rules } }
                val days by produceState<List<LocalDate>?>(null) { value = withContext(Dispatchers.IO) { photos.map(::dayOf) } }
                ShareSheet(state, photos, days, apps, onClose = ::finish) { app, nothing -> send(state, photos.zip(days!!), app, nothing) }
            }
        }
    }

    /** Other apps can start this screen, so only photos they could hand over are accepted, never Careta's own files. */
    private fun photos(intent: Intent): List<Uri> {
        val many = IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
        val one = if (many == null) IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java) else null
        return (many ?: listOfNotNull(one)).filter { it.scheme == ContentResolver.SCHEME_CONTENT && it.authority?.substringAfterLast('@') != "$packageName.files" }.take(30)
    }

    private fun dayOf(uri: Uri): LocalDate = runCatching { Processor(this).facts(uri).taken?.toLocalDate() }.getOrNull() ?: LocalDate.now()

    /** Nothing leaves unless every photo passed its check. Returns what went wrong, or null. */
    private suspend fun send(state: AppState, photos: List<Pair<Uri, LocalDate>>, app: ShareApp, nothing: Boolean): String? {
        val uris = try {
            withContext(Dispatchers.Default) {
                val processor = Processor(this@ShareActivity); val library = Library(this@ShareActivity)
                photos.map { (uri, day) ->
                    // The same key as the Safe album, so a photo tells the same story wherever it goes.
                    val key = uri.lastPathSegment?.toLongOrNull() ?: uri.toString().hashCode().toLong()
                    val o = processor.make(uri, key, if (nothing) null else state.ruleFor(app.app, day), state.settings.dates, state.seed)
                    library.shareable(o) to o.mime
                }
            }
        } catch (e: Exception) {
            return "Nothing was shared. ${e.message ?: ""}".trim()
        }
        val list = ArrayList(uris.map { it.first })
        val intent = (if (list.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, list[0])
        else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, list))
            .setType(uris.map { it.second }.distinct().singleOrNull() ?: "image/*")
            .setComponent(ComponentName(app.app, app.activity)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        intent.clipData = ClipData.newRawUri(null, list[0]).apply { list.drop(1).forEach { addItem(ClipData.Item(it)) } }
        return try {
            startActivity(intent); finish(); null
        } catch (_: ActivityNotFoundException) {
            "${app.label} can’t take ${if (list.size == 1) "this photo" else "several photos at once"}."
        } catch (_: SecurityException) {
            "${app.label} didn’t accept the photo."
        }
    }
}

/** [days] are when the photos were taken, null while still reading them. [onSend] gets true to share without any metadata. */
@Composable
fun ShareSheet(state: AppState, photos: List<Uri>, days: List<LocalDate>?, apps: List<ShareApp>, onClose: () -> Unit, onSend: suspend (ShareApp, Boolean) -> String?) {
    var app by remember { mutableStateOf(apps.firstOrNull()) }
    var working by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val day = days?.firstOrNull() ?: LocalDate.now()
    val who = app?.let { state.ruleFor(it.app, day) }
    val mixed = days.orEmpty().map { state.today(it).slot }.distinct().size > 1
    val ready = days != null && !working
    fun go(nothing: Boolean) {
        val to = app ?: return
        working = true; problem = null
        scope.launch { problem = onSend(to, nothing); working = false }
    }
    Box(Modifier.fillMaxSize().background(Ink)) {
        Photo(photos.first(), Modifier.fillMaxWidth().fillMaxHeight(0.55f), if (photos.size == 1) "The photo to share" else "First of ${photos.size} photos", 1024)
        Box(Modifier.statusBarsPadding().padding(20.dp)) { IconButton(Glyph.CLOSE, "Close", Color.White, onClose) }
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().heightIn(max = 620.dp).clip(RoundedCornerShape(topStart = 36.dp, topEnd = 36.dp)).background(Ground)
                .navigationBarsPadding().verticalScroll(rememberScrollState()).padding(vertical = 24.dp),
            Arrangement.spacedBy(18.dp),
        ) {
            Title(if (photos.size == 1) "Where is it going?" else "Where are these ${photos.size} going?", 28.sp, Modifier.padding(horizontal = 20.dp), FontWeight.Bold)
            LazyRow(contentPadding = PaddingValues(horizontal = 14.dp)) {
                items(apps, key = { it.app + it.activity }) { a -> AppChoice(a, a == app) { app = a; problem = null } }
            }
            Column(Modifier.padding(horizontal = 20.dp), Arrangement.spacedBy(12.dp)) {
                val chosen = app
                if (chosen == null) Text("No app on this phone accepts photos.") else {
                    WhoCard(who, when {
                        chosen.app !in state.rules && mixed -> "Photos from other months get that month’s identity"
                        chosen.app !in state.rules -> if (who == state.today()) "This month’s identity" else "Your identity when this was taken"
                        who == null -> "All metadata is removed"
                        else -> "${appName(LocalContext.current, chosen.app)} always gets ${who.cityKey}"
                    })
                    problem?.let { Text(it, color = Danger, fontWeight = FontWeight.SemiBold, fontSize = 15.sp) }
                    BigButton(if (working) "Working…" else if (who == null) "Share with nothing" else if (mixed && chosen.app !in state.rules) "Share as each month" else "Share as ${who.cityKey}", enabled = ready) { go(who == null) }
                    if (who != null) BigButton("Share with nothing", light = true, enabled = ready) { go(true) }
                }
                Note("Your original stays on this phone.", Modifier.fillMaxWidth(), TextAlign.Center)
            }
        }
    }
}

@Composable
internal fun WhoCard(who: Identity?, why: String) {
    val look = who?.let { looks[it.slot] }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 124.dp).clip(RoundedCornerShape(28.dp)).background(look?.back ?: Color.White).padding(horizontal = 20.dp, vertical = 16.dp),
        Arrangement.spacedBy(18.dp), Alignment.CenterVertically,
    ) {
        if (who != null) Mask(who.slot, 78.dp)
        Column {
            Title(who?.cityKey ?: "Nothing", 32.sp, color = look?.text ?: Ink)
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
            picture?.let { Image(it, null, Modifier.size(46.dp)) } ?: Title(a.label.take(1), 24.sp)
        }
        Text(a.label, fontSize = 13.sp, lineHeight = 17.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}
