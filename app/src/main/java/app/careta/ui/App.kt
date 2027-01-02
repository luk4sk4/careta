package app.careta.ui

import app.careta.core.tr
import android.net.Uri
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.careta.data.Copy
import app.careta.data.Drafts
import app.careta.data.Store
import app.careta.data.json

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
    data object Scan : Screen
    data object Photos : Screen
    data class Doc(val uri: Uri) : Screen
    data class Video(val uri: Uri) : Screen
    data class Edit(val slot: Int) : Screen
    data class Compare(val copy: Copy) : Screen
    data object Inspector : Screen
    data object Text : Screen
    data class Voice(val uri: Uri) : Screen
    data object Rules : Screen
    data object Settings : Screen

    /** A name for what is remembered about this screen, which also says how to open it again. */
    val key get() = when (this) {
        is Doc -> "Doc $uri"; is Video -> "Video $uri"; is Voice -> "Voice $uri"; is Edit -> "Edit $slot"; is Compare -> "Compare ${json.encodeToString(Copy.serializer(), copy)}"
        else -> toString()
    }

    companion object {
        /** The ones with a button below. They remember where they were even after going to another. */
        val tabs by lazy { listOf(Home, Identities, Scan, Photos) } // not before the screens themselves exist
        private val plain by lazy { tabs + listOf(Inspector, Text, Rules, Settings) }
        fun of(key: String): Screen? {
            val what = key.substringAfter(' ', "")
            return when (key.substringBefore(' ')) {
                "Doc" -> Doc(Uri.parse(what)); "Video" -> Video(Uri.parse(what)); "Voice" -> Voice(Uri.parse(what)); "Edit" -> Edit(what.toInt())
                "Compare" -> Compare(json.decodeFromString(Copy.serializer(), what)); else -> plain.firstOrNull { it.key == key }
            }
        }
    }
}

class Navigator(screens: List<Screen>) {
    constructor(first: Screen = Screen.Home) : this(listOf(first))
    val stack = mutableStateListOf<Screen>().apply { addAll(screens) }
    val top get() = stack.last()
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
    val nav = rememberSaveable(saver = Navigator.Saver) { Navigator() }; val kept = rememberSaveableStateHolder()
    if (open) App(store, nav, kept) else Locked(onUnlock)
}

@Composable
fun App(store: Store, nav: Navigator, kept: SaveableStateHolder = rememberSaveableStateHolder()) {
    val state by store.state.collectAsStateWithLifecycle(); val context = LocalContext.current
    Box(Modifier.fillMaxSize().background(Ground)) {
        if (!state.ready) { Setup(store, state); return@Box }
        BackHandler(nav.stack.size > 1) { nav.back() }
        Column {
            val top = nav.top
            // Closing a screen forgets what it had. Opening another on top, or changing tab, doesn't.
            DisposableEffect(top.key) { onDispose { if (top !in nav.stack && top !in Screen.tabs) kept.removeState(top.key) } }
            Box(Modifier.weight(1f)) { kept.SaveableStateProvider(top.key) {
                when (val s = top) {
                    Screen.Home -> Home(store, state, nav)
                    Screen.Identities -> Identities(store, state, nav)
                    Screen.Scan -> Scan(state, nav)
                    is Screen.Doc -> DocScreen(state, s.uri, sending = false) { nav.back() }
                    is Screen.Video -> VideoReport(s.uri, nav)
                    Screen.Photos -> Photos(store, state, nav)
                    is Screen.Edit -> EditIdentity(store, state, s.slot, nav)
                    is Screen.Compare -> Compare(store, state, s.copy, nav)
                    Screen.Inspector -> Inspector(store, state, nav)
                    is Screen.Voice -> VoiceScreen(s.uri) { nav.back() }
                    Screen.Text -> TextScreen(store, "", null, remember { Drafts(context) }, nav::back)
                    Screen.Rules -> Rules(store, state, nav)
                    Screen.Settings -> SettingsScreen(store, state, nav)
                }
            } }
            if (top in Screen.tabs) Tabs(nav)
        }
    }
}

@Composable
private fun Tabs(nav: Navigator) = Row(
    Modifier.fillMaxWidth().background(Color.White).navigationBarsPadding().padding(horizontal = 14.dp, vertical = 8.dp), Arrangement.spacedBy(6.dp),
) {
    for ((screen, glyph, label) in listOf(Triple(Screen.Home, Glyph.HOME, tr("Home")), Triple(Screen.Identities, Glyph.MASK, tr("Identities")), Triple(Screen.Scan, Glyph.SEARCH, tr("Scan")), Triple(Screen.Photos, Glyph.PHOTOS, tr("Photos")))) {
        val on = nav.top == screen
        Column(
            Modifier.weight(1f).heightIn(min = 52.dp).clip(RoundedCornerShape(16.dp)).background(if (on) Ground else Color.White)
                .selectable(on, role = Role.Tab) { nav.tab(screen) }.padding(vertical = 5.dp),
            Arrangement.Center, Alignment.CenterHorizontally,
        ) {
            Icon(glyph, color = if (on) Ink else Muted)
            Text(label, fontSize = 13.sp, lineHeight = 17.sp, fontWeight = FontWeight.SemiBold, color = if (on) Ink else Muted)
        }
    }
}

@Composable
fun Locked(onUnlock: () -> Unit) = Column(
    Modifier.fillMaxSize().background(Yellow).safeDrawingPadding().padding(24.dp), Arrangement.Center, Alignment.CenterHorizontally,
) {
    Mask(11, 160.dp)
    Spacer(Modifier.height(32.dp))
    Title(tr("Careta is locked"), 32.sp)
    Spacer(Modifier.height(24.dp))
    BigButton(tr("Unlock"), onClick = onUnlock)
}
