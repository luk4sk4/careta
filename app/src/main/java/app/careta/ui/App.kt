package app.careta.ui

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.careta.core.Kind
import app.careta.core.tr
import app.careta.data.AppState
import app.careta.data.Copy
import app.careta.data.Drafts
import app.careta.data.Store
import app.careta.data.json
import app.careta.docs.Documents
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Remembers that Careta itself opened another screen, such as the file picker, so coming back soon doesn't ask for the fingerprint. */
object Away {
    private const val LIMIT = 5 * 60_000L
    private var since = 0L
    fun leaving() { since = SystemClock.elapsedRealtime() }
    /** Whether the person is still in a screen Careta opened. */
    val out get() = since != 0L && SystemClock.elapsedRealtime() - since < LIMIT
    fun back() { since = 0 }
}

sealed interface Screen {
    data object Home : Screen
    data object Identities : Screen
    /** Photos just chosen, and what to do with them. */
    data class Picked(val uris: List<Uri>) : Screen
    /** What a photo gives away. */
    data class Look(val uri: Uri) : Screen
    data object Photos : Screen
    data class Doc(val uri: Uri) : Screen
    data class Video(val uri: Uri) : Screen
    data class Edit(val slot: Int) : Screen
    data class Compare(val copy: Copy) : Screen
    data object Inspector : Screen
    data object Text : Screen
    data class Voice(val uri: Uri) : Screen
    /** What each app sees. */
    data object Apps : Screen
    data object Settings : Screen

    /** A name for what is remembered about this screen, which also says how to open it again. */
    val key get() = when (this) {
        is Picked -> uris.joinToString("\n", "Picked "); is Look -> "Look $uri"; is Doc -> "Doc $uri"; is Video -> "Video $uri"; is Voice -> "Voice $uri"; is Edit -> "Edit $slot"; is Compare -> "Compare ${json.encodeToString(Copy.serializer(), copy)}"
        else -> toString()
    }

    companion object {
        /** The ones with a button below. They remember where they were even after going to another. */
        val tabs by lazy { listOf(Home, Photos, Identities, Settings) } // not before the screens themselves exist
        private val plain by lazy { tabs + listOf(Inspector, Text, Apps) }
        fun of(key: String): Screen? {
            val what = key.substringAfter(' ', "")
            return when (key.substringBefore(' ')) {
                "Picked" -> Picked(what.split("\n").map(Uri::parse)); "Look" -> Look(Uri.parse(what)); "Doc" -> Doc(Uri.parse(what)); "Video" -> Video(Uri.parse(what)); "Voice" -> Voice(Uri.parse(what)); "Edit" -> Edit(what.toInt())
                "Compare" -> Compare(json.decodeFromString(Copy.serializer(), what)); else -> plain.firstOrNull { it.key == key }
            }
        }
    }
}

class Navigator(screens: List<Screen>) {
    constructor(first: Screen = Screen.Home) : this(listOf(first))
    val stack = mutableStateListOf<Screen>().apply { addAll(screens) }
    val top get() = stack.last()
    /** The screen has its own buttons below, in the place of the tabs. */
    var busy by mutableStateOf(false)
    fun open(s: Screen) { stack.add(s) }
    fun back() { if (stack.size > 1) stack.removeAt(stack.lastIndex) }
    fun tab(s: Screen) { stack.clear(); stack.add(Screen.Home); if (s != Screen.Home) stack.add(s) }

    companion object {
        val Saver = listSaver<Navigator, String>({ it.stack.map(Screen::key) }, { keys -> Navigator(keys.mapNotNull(Screen::of).ifEmpty { listOf(Screen.Home) }) })
    }
}

/** The app, or the lock in front of it. Where the person was stays outside, so unlocking goes back there and not to the start. */
@Composable
fun Gate(store: Store, open: Boolean, onUnlock: () -> Unit) {
    val nav = rememberSaveable(saver = Navigator.Saver) { Navigator() }; val kept = rememberSaveableStateHolder(); val state by store.state.collectAsStateWithLifecycle()
    if (open) App(store, nav, kept) else Locked(state.today().slot, onUnlock)
}

/** Screens still without the new look, which are light. */
private val Screen.old get() = this !in Screen.tabs && this != Screen.Apps && this !is Screen.Compare && this !is Screen.Edit

@Composable
fun App(store: Store, nav: Navigator, kept: SaveableStateHolder = rememberSaveableStateHolder()) {
    val state by store.state.collectAsStateWithLifecycle(); val context = LocalContext.current
    val month = looks[state.today().slot].palette
    Cloak(month) { Box(Modifier.fillMaxSize().background(month.deep)) {
        if (!state.ready) { Bars(month.on != Color.White); Setup(store, state); return@Box }
        BackHandler(nav.stack.size > 1) { nav.back() }
        Column {
            val top = nav.top
            Bars(when (top) { Screen.Home -> !state.settings.auto || month.on != Color.White; is Screen.Edit -> looks[top.slot].text != Color.White; else -> top.old })
            // Closing a screen forgets what it had. Opening another on top, or changing tab, doesn't.
            DisposableEffect(top.key) { onDispose { if (top !in nav.stack && top !in Screen.tabs) kept.removeState(top.key) } }
            Box(Modifier.weight(1f)) { kept.SaveableStateProvider(top.key) {
                if (top.old) CaretaTheme { Box(Modifier.fillMaxSize().background(Ground)) { Show(top, store, state, nav) } } else Show(top, store, state, nav)
            } }
            if (top in Screen.tabs && !nav.busy) Tabs(nav, state.problems.isNotEmpty())
        }
    } }
}

@Composable
private fun Show(s: Screen, store: Store, state: AppState, nav: Navigator) = when (s) {
    Screen.Home -> Home(store, state, nav)
    Screen.Identities -> Identities(store, state, nav)
    is Screen.Picked -> Picked(s.uris, nav)
    is Screen.Look -> PhotoReport(s.uri, nav)
    is Screen.Doc -> DocScreen(state, s.uri, sending = false) { nav.back() }
    is Screen.Video -> VideoReport(s.uri, nav)
    Screen.Photos -> Photos(store, state, nav)
    is Screen.Edit -> Cloak(looks[s.slot].palette) { EditIdentity(store, state, s.slot, nav) }
    is Screen.Compare -> Compare(store, state, s.copy, nav)
    Screen.Inspector -> Inspector(nav)
    is Screen.Voice -> VoiceScreen(s.uri) { nav.back() }
    Screen.Text -> TextScreen(store, "", null, LocalContext.current.let { c -> remember { Drafts(c) } }, nav::back)
    Screen.Apps -> Apps(store, state, nav)
    Screen.Settings -> SettingsScreen(store, state, nav)
}

/** Opens [uris] in the screen for what they are. Returns what to say when there isn't one. */
fun open(context: Context, nav: Navigator, uris: List<Uri>, kinds: List<Kind?>): String? {
    when {
        kinds.all { it == Kind.PHOTO } -> nav.open(Screen.Picked(uris))
        kinds.size == 1 -> nav.open(when (kinds[0]) { Kind.VIDEO -> Screen.Video(uris[0]); Kind.VOICE -> Screen.Voice(uris[0]); Kind.DOCUMENT -> Screen.Doc(uris[0]); else -> return tr("Careta can’t open that. Choose a photo, a video, a recording or a document.") })
        kinds.all { it == Kind.PHOTO || it == Kind.VIDEO } -> context.startActivity(shareIntent(context, uris, video = kinds.all { it == Kind.VIDEO }))
        else -> return tr("Only photos and videos can go together. Choose the rest one at a time.")
    }
    return null
}

private fun kind(context: Context, uri: Uri): Kind? = runCatching {
    Kind.of(context.contentResolver.getType(uri)) { context.contentResolver.openInputStream(uri)!!.use { i -> ByteArray(Kind.HEAD).let { b -> var n = 0; while (n < b.size) { val r = i.read(b, n, b.size - n); if (r < 0) break; n += r }; b.copyOf(n) } } }
}.getOrNull()

/** The edge of a bauta, which the button in the middle has. */
private val BAUTA by lazy { PathParser().parsePathString("M18 24 Q60 8 102 24 L105 64 Q106 82 116 104 L60 136 L4 104 Q14 82 15 64Z").toPath() }

/** The bar below, with the button that takes any file in the middle. There is a dot on the copies when a photo has none. */
@Composable
private fun Tabs(nav: Navigator, missing: Boolean) {
    val context = LocalContext.current; val scope = rememberCoroutineScope(); val p = LocalPalette.current
    val choose = rememberLauncherForActivityResult(OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) scope.launch {
            val kinds = withContext(Dispatchers.IO) { uris.map { kind(context, it) } }
            open(context, nav, uris, kinds)?.let { Toast.makeText(context, it, Toast.LENGTH_LONG).show() }
        }
    }
    HorizontalDivider(color = p.rule)
    Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 8.dp, end = 8.dp, top = 7.dp, bottom = 9.dp).selectableGroup(), verticalAlignment = Alignment.CenterVertically) {
        Tab(nav, Screen.Home, Glyph.HOME, tr("Home")); Tab(nav, Screen.Photos, Glyph.PHOTOS, tr("Copies"), missing)
        Box(Modifier.padding(horizontal = 2.dp).size(62.dp, 54.dp), Alignment.BottomCenter) {
            Canvas(
                Modifier.requiredSize(62.dp, 72.dp).offset(y = (-5).dp).semantics { contentDescription = tr("Choose a file to send") }
                    .clickable(remember { MutableInteractionSource() }, ripple(bounded = false, radius = 36.dp), role = Role.Button) { Away.leaving(); choose.launch((listOf("image/*", "video/*", "audio/*", "application/ogg") + Documents.types).toTypedArray()) },
            ) { scale(size.width / 120, Offset.Zero) { drawPath(BAUTA, p.lit); for ((a, b) in listOf(Offset(60f, 44f) to Offset(60f, 96f), Offset(34f, 70f) to Offset(86f, 70f))) drawLine(p.deep, a, b, 9f, StrokeCap.Round) } }
        }
        Tab(nav, Screen.Identities, Glyph.MASK, tr("Identities")); Tab(nav, Screen.Settings, Glyph.TUNE, tr("Settings"))
    }
}

@Composable
private fun RowScope.Tab(nav: Navigator, screen: Screen, glyph: Glyph, label: String, dot: Boolean = false) {
    val on = nav.top == screen; val p = LocalPalette.current; val color = if (on) p.lit else p.soft
    Column(
        Modifier.weight(1f).heightIn(min = 54.dp).clip(RoundedCornerShape(16.dp)).selectable(on, role = Role.Tab) { nav.tab(screen) }
            .semantics { if (dot) stateDescription = tr("Something has no copy") }.padding(horizontal = 3.dp, vertical = 4.dp),
        Arrangement.spacedBy(3.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
    ) {
        Box { Icon(glyph, color = color); if (dot) Box(Modifier.align(Alignment.TopEnd).offset(4.dp, (-3).dp).size(13.dp).background(p.deep, CircleShape).padding(2.dp).background(Coral, CircleShape)) }
        Text(label, lineHeight = 16.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.SemiBold, color = color, maxLines = 1, autoSize = TextAutoSize.StepBased(7.sp, 12.5.sp, 0.5.sp))
    }
}

@Composable
fun Locked(slot: Int, onUnlock: () -> Unit) = looks[slot].palette.let { p -> Cloak(p) {
    Bars(p.on != Color.White)
    BoxWithConstraints(Modifier.fillMaxSize().background(p.deep)) {
        Column(Modifier.verticalScroll(rememberScrollState()).heightIn(min = maxHeight), Arrangement.SpaceBetween) {
            Box(Modifier.fillMaxWidth().height((this@BoxWithConstraints.maxHeight * .55f).coerceAtMost(480.dp)).background(p.back)) { Figure(slot, Modifier.fillMaxSize()) }
            Title(tr("Careta is locked"), 46.sp, Modifier.padding(20.dp), p.lit)
            Primary(tr("Unlock"), Modifier.padding(start = 20.dp, end = 20.dp, bottom = 22.dp).navigationBarsPadding().fillMaxWidth(), onClick = onUnlock)
        }
    }
} }
