package app.careta.ui

import androidx.compose.runtime.saveable.rememberSaveable
import app.careta.core.spoken
import app.careta.core.tr
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.careta.data.AppState
import app.careta.data.Drafts
import app.careta.data.NOTHING
import app.careta.data.Store
import app.careta.docs.Documents
import app.careta.media.Access
import app.careta.media.Library
import app.careta.media.Processor
import app.careta.work.Copier
import app.careta.work.Watcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

val dayMonth: DateTimeFormatter get() = spoken("d MMMM")
fun day(millis: Long): LocalDate = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).toLocalDate()

/** Photo access, checked again each time the person comes back from Android's settings. */
@Composable
fun rememberAccess(): State<Access> {
    val context = LocalContext.current
    val access = remember { mutableStateOf(Library(context).access()) }
    LifecycleResumeEffect(Unit) { access.value = Library(context).access(); onPauseOrDispose { } }
    return access
}

/** Who you are this month, and everything that can be sent with Careta. */
@Composable
fun Home(store: Store, state: AppState, nav: Navigator) {
    val context = LocalContext.current
    val today = LocalDate.now(); val who = state.today(today)
    val on = state.settings.auto; val p = looks[who.slot].palette
    val access by rememberAccess()
    val made = state.copies.count { day(it.made) == today }
    val drafts = remember { Drafts(context) }
    var left by remember { mutableStateOf(false) }; var deleting by remember { mutableStateOf(false) }
    // Later than the text's own screen, which keeps it as it closes.
    LaunchedEffect(Unit) { left = !drafts.read(state.settings.keepDays).empty }
    val blind = access != Access.ALL && on

    val doc = rememberLauncherForActivityResult(OpenDocument()) { uri -> if (uri != null) nav.open(Screen.Doc(uri)) }
    val card = rememberLauncherForActivityResult(OpenMultipleDocuments()) { uris -> if (uris.isNotEmpty()) context.startActivity(shareIntent(context, uris, video = false, mark = true)) }
    val film = rememberLauncherForActivityResult(OpenDocument()) { uri -> if (uri != null) nav.open(Screen.Video(uri)) }
    val sound = rememberLauncherForActivityResult(OpenDocument()) { uri -> if (uri != null) nav.open(Screen.Voice(uri)) }

    BoxWithConstraints(Modifier.fillMaxSize().background(p.deep)) {
        val rows = 65.dp + (if (left) 56.dp else 0.dp) + if (blind) 56.dp else 0.dp
        // On a small phone the mask gives way, so that the six are in sight without scrolling.
        val tall = (maxHeight - rows - 290.dp).coerceIn(210.dp, 360.dp); val rest = (maxHeight - tall - rows).coerceAtLeast(270.dp)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Hero(who.slot, if (on) who.cityName else tr("Paused"), tall, grey = !on, Modifier.clickable(onClickLabel = tr("Edit this identity")) { nav.open(Screen.Edit(who.slot)) }) { c -> if (on) Text(who.phone.label, Modifier.padding(top = 8.dp), color = c, fontWeight = FontWeight.SemiBold) }
            Column(Modifier.padding(horizontal = 20.dp)) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(on, role = Role.Switch) { turnOn ->
                        if (turnOn) Copier(context).startFromNow()
                        store.update { it.copy(settings = it.settings.copy(auto = turnOn)) }
                        if (turnOn) Watcher.start(context)
                    },
                    Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
                ) {
                    Text(if (state.settings.videos && Library(context).seesVideos()) tr("Change new photos and videos") else tr("Change new photos"), Modifier.weight(1f), fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    if (on && made > 0) Text(tr("{0} today", made), color = p.soft, fontSize = 15.sp)
                    Knob(on)
                }
                if (blind) Notice(Glyph.WARN, tr("Careta can’t see new photos")) { openAppSettings(context) }
                if (left) Row(verticalAlignment = Alignment.CenterVertically) {
                    Notice(Glyph.PEN, tr("Go on with your text"), Modifier.weight(1f)) { nav.open(Screen.Text) }
                    IconButton(Glyph.CLOSE, tr("Delete the text you left")) { deleting = true }
                }
                HorizontalDivider(Modifier.padding(top = 8.dp), color = p.rule)
                Things(who.slot, rest, listOf(
                    Use(Thing.DOCUMENT, tr("Document")) { Away.leaving(); doc.launch(Documents.types.toTypedArray()) },
                    Use(Thing.PHOTO, tr("Photo")) { nav.open(Screen.Inspector) },
                    Use(Thing.CARD, tr("ID card")) { Away.leaving(); card.launch(arrayOf("image/*")) },
                    Use(Thing.TEXT, tr("Text for an AI")) { nav.open(Screen.Text) },
                    Use(Thing.VIDEO, tr("Video")) { Away.leaving(); film.launch(arrayOf("video/*")) },
                    Use(Thing.VOICE, tr("Voice note")) { Away.leaving(); sound.launch(arrayOf("audio/*", "application/ogg")) },
                ))
            }
        }
    }
    if (deleting) Confirm(tr("Delete this text?"), null, tr("Delete"), tr("Cancel"), { deleting = false }) { deleting = false; left = false; drafts.forget() }
}

/** The mask of [slot] worn, as tall as [tall], with a name at its side and what [under] says below it. */
@Composable
fun Hero(slot: Int, name: String, tall: Dp, grey: Boolean = false, modifier: Modifier = Modifier, top: Dp = 30.dp, under: @Composable (Color) -> Unit) {
    val look = looks[slot]; val ink = if (grey) Color(0xFF14213A) else look.text
    BoxWithConstraints(modifier.fillMaxWidth().height(tall).background(if (grey) Color(0xFFC3CCD8) else look.back)) {
        Figure(slot, Modifier.fillMaxSize(), grey)
        // As far as the figure, which grows with the height and not with the width.
        val room = maxWidth - 20.dp - tall * (if (look.profile) 200f else 186f) / 330f
        Column(Modifier.statusBarsPadding().padding(start = 20.dp, top = top).width(room.coerceIn(120.dp, 320.dp))) { CityName(name, 62.sp, color = ink); under(ink) }
    }
}

@Composable
private fun Notice(glyph: Glyph, text: String, modifier: Modifier = Modifier, onClick: () -> Unit) = LocalPalette.current.let { p ->
    Row(modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button, onClick = onClick), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Icon(glyph, 24.dp, p.lit); Text(text, Modifier.weight(1f), color = p.lit, fontSize = 16.sp, fontWeight = FontWeight.Bold); Icon(Glyph.GO, 20.dp, p.lit)
    }
}

private class Use(val thing: Thing, val name: String, val onClick: () -> Unit)

/** Three in each row, spread over a place at least [tall]. */
@Composable
private fun Things(slot: Int, tall: Dp, all: List<Use>) = Column(Modifier.fillMaxWidth().heightIn(min = tall), Arrangement.SpaceEvenly) {
    for (row in all.chunked(3)) Row(Modifier.fillMaxWidth()) {
        for (u in row) Column(Modifier.weight(1f).clip(RoundedCornerShape(20.dp)).clickable(role = Role.Button, onClick = u.onClick).padding(vertical = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
            u.thing.Picture(slot)
            Text(u.name, fontSize = 15.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        }
    }
}

@Composable
fun Setup(store: Store, state: AppState, first: Int = 1) {
    val context = LocalContext.current
    var step by rememberSaveable { mutableIntStateOf(first) }
    var partial by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(RequestMultiplePermissions()) {
        if (Library(context).access() == Access.ALL) step = 2 else partial = true
    }
    val test by produceState<Pair<ImageBitmap?, String?>?>(null, step) {
        if (step == 3) value = withContext(Dispatchers.IO) { tryOne(context, state) }
    }
    val who = state.today(); val p = looks[who.slot].palette
    BoxWithConstraints(Modifier.fillMaxSize().background(p.deep)) {
        val art = (maxHeight * .5f).coerceIn(220.dp, 460.dp)
        Column(Modifier.verticalScroll(rememberScrollState()).heightIn(min = maxHeight), Arrangement.SpaceBetween) {
            Box(Modifier.fillMaxWidth().height(art)) {
                when (step) {
                    1 -> Box(Modifier.fillMaxSize().background(p.back)) { Figure(who.slot, Modifier.fillMaxSize()) }
                    2 -> Column { for (row in 0 until 3) Row(Modifier.weight(1f)) { for (i in row * 4 until row * 4 + 4) Box(Modifier.weight(1f).fillMaxHeight().background(looks[i].back), Alignment.BottomCenter) { Mask(i, 64.dp, Modifier.padding(bottom = 18.dp)) } } }
                    else -> test?.first.let { photo ->
                        if (photo != null) Image(photo, tr("Your newest photo"), Modifier.fillMaxSize(), contentScale = ContentScale.Crop) else Box(Modifier.fillMaxSize().background(p.back)) { Figure(who.slot, Modifier.fillMaxSize()) }
                        if (photo != null) Box(Modifier.align(Alignment.BottomEnd).padding(20.dp).size(112.dp).background(p.back, CircleShape), Alignment.Center) { Mask(who.slot, 62.dp) }
                    }
                }
            }
            Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 26.dp, bottom = 22.dp).navigationBarsPadding()) {
                when (step) {
                    1 -> {
                        Title(tr("Photos talk. Give them a mask."), 40.sp, color = p.lit)
                        Text(
                            if (partial) tr("Careta needs to see all your photos to notice new ones. It has no internet access: they stay on your phone.")
                            else tr("Every photo says which phone you have, the time and often where you live. Your copies will say something else."),
                            Modifier.padding(top = 14.dp, bottom = 26.dp),
                        )
                        Primary(if (partial) tr("Open settings") else tr("Allow access to photos")) {
                            if (Library(context).access() == Access.ALL) step = 2 else if (partial) openAppSettings(context) else ask.launch(Library.permissions)
                        }
                    }
                    2 -> {
                        Title(tr("Meet your next 12 months"), 40.sp, color = p.lit)
                        Text(tr("Each one has its city and its phone."), Modifier.padding(top = 14.dp, bottom = 26.dp))
                        Primary(tr("Use these identities")) { step = 3 }
                    }
                    else -> {
                        val problem = test?.second
                        Title(if (problem == null) tr("This month you’re in {0}", who.cityName) else tr("Ready for your next photo"), 40.sp, color = p.lit)
                        Text(problem ?: tr("New photos get a copy from a {0}. Your originals never change.", who.phone.label), Modifier.padding(top = 14.dp, bottom = 26.dp))
                        Primary(tr("Start using Careta")) {
                            Copier(context).startFromNow()
                            store.update { s -> s.copy(ready = true, toldSlot = s.today().slot, rules = s.rules.ifEmpty { firstRules(context) }) }
                            Watcher.start(context)
                        }
                    }
                }
                Row(Modifier.padding(top = 18.dp).align(Alignment.CenterHorizontally).semantics { contentDescription = tr("Step {0} of 3", step) }, Arrangement.spacedBy(8.dp)) {
                    for (i in 1..3) Box(Modifier.size(if (i == step) 24.dp else 8.dp, 8.dp).background(if (i == step) p.lit else p.rule, CircleShape))
                }
            }
        }
    }
}

/** Runs the newest photo through the whole process, without saving anything. */
private fun tryOne(context: android.content.Context, state: AppState): Pair<ImageBitmap?, String?> {
    val library = Library(context)
    val id = library.recent(1).firstOrNull() ?: return null to tr("There are no photos on this phone to test with. Take one and Careta will copy it.")
    val picture = loadThumb(context, library.uri(id), 640)
    return try {
        Processor(context).make(library.uri(id), id, state.today(), state.settings.dates, state.seed, by = state.settings.shift)
        picture to null
    } catch (e: Exception) {
        picture to tr("Your newest photo couldn’t be tested: {0}", e.message)
    }
}

/** Social accounts look odd if they move every month, and marketplaces need no metadata at all. */
private fun firstRules(context: android.content.Context): Map<String, Int> =
    mapOf("com.instagram.android" to 0, "com.wallapop" to NOTHING).filterKeys { app -> shareApps(context).any { it.app == app } }
