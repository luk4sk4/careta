package app.careta.ui

import androidx.compose.runtime.saveable.rememberSaveable
import app.careta.core.spoken
import app.careta.core.tr
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.careta.core.Rotation
import app.careta.data.AppState
import app.careta.data.NOTHING
import app.careta.data.Store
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

@Composable
fun Home(store: Store, state: AppState, nav: Navigator) {
    val context = LocalContext.current
    val today = LocalDate.now()
    val who = state.today(today)
    val on = state.settings.auto
    val look = looks[who.slot]
    val back = if (on) look.back else Color(0xFFC3CCD8)
    val ink = if (on) look.text else Ink
    val access by rememberAccess()
    val made = state.copies.filter { day(it.made) == today }

    Column(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(bottomStart = 36.dp, bottomEnd = 36.dp)).background(back).statusBarsPadding().padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Title("Careta", 24.sp, Modifier.weight(1f), color = ink)
                Box(Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button) { nav.open(Screen.Settings) }.semantics { contentDescription = tr("Settings") }, Alignment.Center) {
                    Icon(Glyph.TUNE, 26.dp, ink)
                }
            }
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().clickable(onClickLabel = tr("Edit this identity")) { nav.open(Screen.Edit(who.slot)) }, Alignment.Center) {
                Mask(who.slot, minOf(maxHeight * 0.75f, maxWidth * 0.62f), grey = !on)
            }
            Title(if (on) who.cityName else tr("Paused"), 60.sp, color = ink)
            Spacer(Modifier.height(8.dp))
            Text(
                if (on) tr("{0}, until {1}", who.phone.label, Rotation.next(today, state.seed).minusDays(1).format(dayMonth)) else tr("New photos are left alone"),
                fontSize = 18.sp, color = ink,
            )
        }
        Column(Modifier.padding(horizontal = 20.dp, vertical = 6.dp)) {
            Item(
                if (state.settings.videos && Library(context).seesVideos()) tr("Change new photos and videos") else tr("Change new photos"), if (!on) tr("Turn on to make copies again") else if (made.size == 1) tr("1 copy made today") else tr("{0} copies made today", made.size),
                checked = on, line = false,
                onToggle = { turnOn ->
                    if (turnOn) Copier(context).startFromNow()
                    store.update { it.copy(settings = it.settings.copy(auto = turnOn)) }
                    if (turnOn) Watcher.start(context)
                },
            )
            if (made.isNotEmpty()) Row(
                Modifier.fillMaxWidth().padding(bottom = 6.dp).clickable(onClickLabel = tr("See all copies")) { nav.tab(Screen.Photos) }, Arrangement.spacedBy(8.dp),
            ) {
                val shown = if (made.size > 4) 3 else made.size
                for (c in made.take(shown)) Photo(Library(context).uri(c.id, c.video), Modifier.weight(1f).aspectRatio(1f).clip(RoundedCornerShape(14.dp)), null)
                if (made.size > 4) Box(Modifier.weight(1f).aspectRatio(1f).clip(RoundedCornerShape(14.dp)).background(Color.White), Alignment.Center) { Title("+${made.size - 3}", 22.sp) }
                repeat(4 - minOf(4, made.size)) { Spacer(Modifier.weight(1f)) }
            }
            when {
                access != Access.ALL && on -> Alert(tr("Careta can’t see new photos")) { openAppSettings(context) }
                state.problems.isNotEmpty() -> Alert(tr("{0} {1} couldn’t be changed", state.problems.size, things(state.problems.size, state.problems.count { it.video }))) { nav.tab(Screen.Photos) }
            }
        }
    }
}

@Composable
private fun Alert(text: String, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onClick), Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
) {
    Icon(Glyph.WARN, 22.dp, Danger)
    Text(text, Modifier.weight(1f), color = Danger, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    Icon(Glyph.GO, 20.dp, Danger)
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
    BoxWithConstraints(Modifier.fillMaxSize().background(Sky).safeDrawingPadding()) {
      Column(Modifier.verticalScroll(rememberScrollState()).heightIn(min = maxHeight).padding(horizontal = 24.dp, vertical = 16.dp), Arrangement.SpaceBetween) {
        Row(Modifier.semantics { contentDescription = tr("Step {0} of 3", step) }, Arrangement.spacedBy(6.dp)) {
            for (i in 1..3) Box(Modifier.weight(1f).height(6.dp).background(if (i <= step) Ink else Ink.copy(alpha = 0.22f), CircleShape))
        }
        Box(Modifier.fillMaxWidth().padding(vertical = 40.dp).heightIn(min = 330.dp), Alignment.Center) {
            when (step) {
                1 -> Mask(0, 240.dp)
                2 -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    for (row in 0 until 3) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { for (i in 0 until 4) (row * 4 + i).let { Box(Modifier.size(78.dp, 92.dp).background(looks[it].back.takeIf { c -> c != Sky } ?: Color.White.copy(alpha = 0.55f), RoundedCornerShape(18.dp)), Alignment.Center) { Mask(it, 56.dp) } } }
                }
                else -> state.today().slot.let { slot -> if (test != null && test?.first == null) Mask(slot, 240.dp) else TestPhoto(test?.first, slot) }
            }
        }
        Column { when (step) {
            1 -> {
                Title(tr("Photos talk. Give them a mask."), 40.sp)
                Text(
                    if (partial) tr("Careta needs access to all photos, or it can’t notice new ones. It has no internet access, so they stay on your phone.")
                    else tr("Every photo carries your phone, the time and often your address. Careta makes copies that say something else."),
                    Modifier.padding(top = 14.dp, bottom = 26.dp), fontSize = 17.sp, lineHeight = 24.sp,
                )
                BigButton(if (partial) tr("Open settings") else tr("Allow access to photos")) {
                    if (Library(context).access() == Access.ALL) step = 2 else if (partial) openAppSettings(context) else ask.launch(Library.permissions)
                }
            }
            2 -> {
                Title(tr("Meet your next 12 months"), 40.sp)
                Text(tr("Each one has a phone, a city and daily places that fit together. You can change any of them later."), Modifier.padding(top = 14.dp, bottom = 26.dp), fontSize = 17.sp, lineHeight = 24.sp)
                BigButton(tr("Use these identities")) { step = 3 }
            }
            else -> {
                val who = state.today()
                val problem = test?.second
                Title(if (problem == null) tr("This month you’re in {0}", who.cityName) else tr("Ready for your next photo"), 40.sp)
                Text(
                    problem ?: tr("New photos get a copy that says {0}, {1}. Your originals never change.", who.phone.label, who.cityName),
                    Modifier.padding(top = 14.dp, bottom = 26.dp), fontSize = 17.sp, lineHeight = 24.sp,
                )
                BigButton(tr("Start using Careta")) {
                    Copier(context).startFromNow()
                    store.update { s -> s.copy(ready = true, toldSlot = s.today().slot, rules = s.rules.ifEmpty { firstRules(context) }) }
                    Watcher.start(context)
                }
            }
        } }
      }
    }
}

@Composable
private fun TestPhoto(photo: ImageBitmap?, slot: Int) = Box(Modifier.size(290.dp, 340.dp)) {
    if (photo != null) Image(photo, tr("Your newest photo"), Modifier.size(256.dp, 312.dp).clip(RoundedCornerShape(32.dp)), contentScale = ContentScale.Crop)
    else Box(Modifier.size(256.dp, 312.dp).background(Color.White.copy(alpha = 0.5f), RoundedCornerShape(32.dp)))
    Box(Modifier.align(Alignment.BottomEnd).size(128.dp).background(Sky, CircleShape).padding(6.dp).background(looks[slot].back, CircleShape), Alignment.Center) { Mask(slot, 72.dp) }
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
