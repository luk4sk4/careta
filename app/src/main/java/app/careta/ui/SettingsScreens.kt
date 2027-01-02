package app.careta.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.DocumentsContract
import android.provider.Settings as Phone
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.lifecycleScope
import app.careta.core.DateMode
import app.careta.core.Faker
import app.careta.core.listed
import app.careta.core.spoken
import app.careta.core.tr
import app.careta.data.AppState
import app.careta.data.Backup
import app.careta.data.Folder
import app.careta.data.NOTHING
import app.careta.data.Settings
import app.careta.data.Store
import app.careta.docs.DocKind
import app.careta.media.Library
import app.careta.work.Copier
import app.careta.work.Watcher
import java.time.LocalDateTime
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

fun openAppSettings(context: Context) =
    context.startActivity(Intent(Phone.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))

/** An app that accepts photos, videos or documents. One app can offer several targets, such as Instagram's feed and stories. */
data class ShareApp(val app: String, val activity: String, val label: String) {
    /** Not an app: the copy stays on this phone. */
    val saves get() = app.isEmpty()
}

fun justCopy() = ShareApp("", "", tr("Just copy"))

fun shareApps(context: Context, mime: String = "image/jpeg"): List<ShareApp> {
    val pm = context.packageManager
    return pm.queryIntentActivities(Intent(Intent.ACTION_SEND).setType(mime), 0)
        .filter { it.activityInfo.packageName != context.packageName && it.activityInfo.exported }
        .map { ShareApp(it.activityInfo.packageName, it.activityInfo.name, it.loadLabel(pm).toString()) }
        .sortedBy { it.label.lowercase() }
}

fun appName(context: Context, app: String): String = runCatching {
    context.packageManager.run { getApplicationLabel(getApplicationInfo(app, 0)).toString() }
}.getOrDefault(app)

private fun Store.settings(change: (Settings) -> Settings) = update { it.copy(settings = change(it.settings)) }

/** The apps with somebody of their own, and who the rest see. */
@Composable
fun Apps(store: Store, state: AppState, nav: Navigator) {
    val context = LocalContext.current; val p = LocalPalette.current; val now = state.today()
    var adding by rememberSaveable { mutableStateOf(false) }; var app by rememberSaveable { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize().background(p.deep)) {
        Exit(tr("Back"), Glyph.BACK, onClick = nav::back)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, top = 10.dp)) {
            Title(tr("What each app sees"), 36.sp, Modifier.padding(bottom = 16.dp), p.lit)
            val names = remember(state.rules.keys) { state.rules.keys.associateWith { appName(context, it) } }
            for ((name, slot) in state.rules.toList().sortedBy { names.getValue(it.first).lowercase() }) Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { app = name }) { Sees(names.getValue(name), slot, state) }
            Sees(if (state.rules.isEmpty()) tr("All of them") else tr("The rest"), now.slot, state, tr("{0}, this month", now.cityName), last = true)
        }
        Quiet(tr("Add an app"), Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 22.dp).navigationBarsPadding().fillMaxWidth(), Glyph.PLUS) { adding = true }
    }
    if (adding) Sheet(tr("Add an app"), { adding = false }) { hide ->
        val all by produceState<List<ShareApp>?>(null) {
            value = withContext(Dispatchers.IO) { (listOf("image/jpeg", "video/mp4") + DocKind.entries.map { it.mime }).flatMap { shareApps(context, it) }.distinctBy { it.app }.map { it.copy(label = appName(context, it.app)) }.filter { it.app !in state.rules }.sortedBy { it.label.lowercase() } }
        }
        all?.let { Choose(it, ShareApp::app, { false }, ShareApp::label) { chosen -> hide { adding = false; app = chosen.app } } }
    }
    app?.let { name ->
        Sheet(appName(context, name), { app = null }) { hide ->
            val has = state.rules[name]
            fun title(slot: Int?) = when (slot) { null -> tr("This month’s"); NOTHING -> tr("No data"); else -> state.identity(slot).cityName }
            Choose(listOf(null, NOTHING) + (0..11), { "$it" }, { it == has }, ::title, { it?.takeIf { s -> s >= 0 }?.let(::monthName) }, end = { Face(it ?: now.slot) }) { slot ->
                store.update { s -> s.copy(rules = if (slot == null) s.rules - name else s.rules + (name to slot)) }; hide { app = null }
            }
        }
    }
}

@Composable
private fun Sees(app: String, slot: Int, state: AppState, who: String = if (slot == NOTHING) tr("No data") else state.identity(slot).cityName, last: Boolean = false) = Column {
    Row(Modifier.fillMaxWidth().heightIn(min = 72.dp).padding(vertical = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Text(app, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
        Text(who, Modifier.widthIn(max = 180.dp), color = if (slot == NOTHING) LocalPalette.current.soft else looks[slot].palette.lit, fontSize = 16.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.End); Face(slot)
    }
    if (!last) HorizontalDivider(color = LocalPalette.current.rule)
}

@Composable
private fun Face(slot: Int) = Box(Modifier.width(34.dp), Alignment.Center) { if (slot == NOTHING) Bare(30.dp) else Mask(slot, 30.dp, ground = LocalPalette.current.deep) }

private fun folderName(path: String) = path.trimEnd('/').substringAfterLast('/')

/** The folder a person chose in Android's own screen, as the photo collection writes it, or null when it can't be watched. */
internal fun folderPath(tree: Uri): String? = runCatching { DocumentsContract.getTreeDocumentId(tree) }.getOrNull()
    ?.takeIf { tree.authority == "com.android.externalstorage.documents" }?.substringAfter(':', "")?.trim('/')?.takeIf { it.isNotEmpty() }?.let { "$it/" }
    ?.takeIf { !it.startsWith(Library.ALBUM) && !it.startsWith(Library.FILMS) }

/** The folders of always, those the person added, and the way to add more: the ones that hold something, or any in Android's own screen. */
@Composable
private fun Folders(s: Settings, onClose: () -> Unit, onChange: ((Settings) -> Settings) -> Unit) {
    val context = LocalContext.current; val p = LocalPalette.current
    var more by rememberSaveable { mutableStateOf(false) }
    val other = rememberLauncherForActivityResult(OpenDocumentTree()) { tree ->
        val path = tree?.let(::folderPath)
        if (path != null) { onChange { it.copy(own = it.own + path) }; more = false } else if (tree != null) Toast.makeText(context, tr("Careta can’t watch that folder. Choose one with photos of this phone."), Toast.LENGTH_LONG).show()
    }
    Sheet(if (more) tr("Another folder") else tr("Folders"), onClose) {
        if (!more) Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            for (f in Folder.entries) Line(f.label, checked = f in s.folders, up = true) { onChange { it.copy(folders = if (f in it.folders) it.folders - f else it.folders + f) } }
            for (path in s.own.sorted()) Line(folderName(path), checked = true, up = true) { onChange { it.copy(own = it.own - path) } }
            Link(tr("Another folder"), Modifier.fillMaxWidth().heightIn(min = 60.dp), p.lit, Glyph.PLUS) { more = true }
        } else {
            BackHandler { more = false }
            val found by produceState<List<Pair<String, Int>>?>(null) { value = withContext(Dispatchers.IO) { runCatching { Library(context).folders() }.getOrDefault(emptyList()).filter { !Library.watched(it.first, s) } } }
            found?.takeIf { it.isNotEmpty() }?.let { all -> Choose(all, { it.first }, { false }, { folderName(it.first) }, { "${it.second}" }) { (path, _) -> onChange { it.copy(own = it.own + path) }; more = false } }
            Link(tr("Look for it on the phone"), Modifier.fillMaxWidth().heightIn(min = 60.dp), p.lit, Glyph.PHOTOS) { Away.leaving(); other.launch(null) }
        }
    }
}

/** "3 days earlier", or with everything, "3 days, 1 hour and 27 minutes earlier". */
internal fun shiftText(minutes: Int, short: Boolean = false): String {
    val all = abs(minutes); val days = all / 1440; val hours = all / 60 % 24; val rest = all % 60
    val parts = listOfNotNull(
        if (days == 0) null else if (days == 1) tr("1 day") else tr("{0} days", days), if (hours == 0) null else if (hours == 1) tr("1 hour") else tr("{0} hours", hours),
        if (rest == 0) null else if (rest == 1) tr("1 minute") else tr("{0} minutes", rest),
    )
    val said = if (short) parts.first() else listed(parts)
    return if (minutes < 0) tr("{0} earlier", said) else tr("{0} later", said)
}

/** What copies say about when they were made, with what would happen to a photo of now. */
@Composable
private fun Dates(s: Settings, now: LocalDateTime, onChange: ((Settings) -> Settings) -> Unit) = Column(Modifier.verticalScroll(rememberScrollState()).padding(top = 4.dp), Arrangement.spacedBy(20.dp)) {
    val p = LocalPalette.current
    Segments(listOf(DateMode.KEEP to tr("Real"), DateMode.SHIFT to tr("Moved"), DateMode.REMOVE to tr("No date")), s.dates) { d -> onChange { it.copy(dates = d) } }
    if (s.dates == DateMode.SHIFT) Move(s.shift) { by -> onChange { it.copy(shift = by) } }
    // Moving later can't be shown with a photo of now: nobody has one from tomorrow.
    val real = if (s.dates == DateMode.SHIFT && s.shift > 0) now.minusMinutes(s.shift.toLong()) else now; val whole = spoken("d MMM, H:mm")
    HorizontalDivider(color = p.ruleUp)
    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { }, Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Text(real.format(whole), color = p.soft); Icon(Glyph.GO, 20.dp, p.soft)
        Text(if (s.dates == DateMode.REMOVE) tr("no date") else Faker.moved(real, s.dates, s.shift, now).format(whole), color = p.lit, fontWeight = FontWeight.Bold)
    }
    if (s.dates == DateMode.SHIFT && s.shift > 0) Text(tr("If it would be in the future: {0}.", shiftText(Faker.USUAL, short = true)), color = p.soft, fontSize = 15.sp)
    if (s.dates == DateMode.SHIFT && s.shift < -300 * 1440) Text(tr("If that phone wasn’t sold yet: no date."), color = p.soft, fontSize = 15.sp)
}

/** Days, hours and minutes, earlier or later. [onChange] gets them in minutes. Nothing at all means the usual amount: for the real time there is "Real". */
@Composable
private fun Move(now: Int, onChange: (Int) -> Unit) {
    fun text(n: Int) = if (n == 0) "" else "$n"
    val start = remember { abs(now) }; val p = LocalPalette.current
    var later by rememberSaveable { mutableStateOf(now > 0) }
    var days by rememberSaveable { mutableStateOf(text(start / 1440)) }; var hours by rememberSaveable { mutableStateOf(text(start / 60 % 24)) }; var minutes by rememberSaveable { mutableStateOf(text(start % 60)) }
    // Up to four digits each, so the sum always fits.
    fun save() = onChange((((days.toIntOrNull() ?: 0) * 1440 + (hours.toIntOrNull() ?: 0) * 60 + (minutes.toIntOrNull() ?: 0)) * if (later) 1 else -1).takeIf { it != 0 } ?: Faker.USUAL)
    @Composable fun RowScope.Box(value: String, one: String, many: String, set: (String) -> Unit) = Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
        Entry(value, many, hint = "0", above = false, numbers = true, size = 34.sp, align = TextAlign.Center) { v -> set(v.filter(Char::isDigit).take(4)); save() }
        Text(if (value.toIntOrNull() == 1) one else many, Modifier.padding(top = 6.dp).clearAndSetSemantics { }, color = p.soft, fontSize = 15.sp)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { Box(days, tr("day"), tr("days")) { days = it }; Box(hours, tr("hour"), tr("hours")) { hours = it }; Box(minutes, tr("minute"), tr("minutes")) { minutes = it } }
    Segments(listOf(false to tr("Earlier"), true to tr("Later")), later) { later = it; save() }
}

/** Videos recorded until now are left alone, but photos still waiting for their copy aren't. */
private suspend fun watchVideos(context: Context, store: Store) = withContext(NonCancellable) {
    // Leaving the screen doesn't stop it: the person already asked for it.
    withContext(Dispatchers.Default) { while (Copier(context).catchUp()) Unit }
    store.settings { it.copy(videos = true) }
    Watcher.start(context)
}

@SuppressLint("BatteryLife") // Missing photos defeats the purpose, and the person decides.
private fun askToKeepRunning(context: Context) = try {
    context.startActivity(Intent(Phone.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.fromParts("package", context.packageName, null)))
} catch (_: ActivityNotFoundException) {
    openAppSettings(context)
}

/** What opens Careta when it is locked. */
const val UNLOCKS = BIOMETRIC_WEAK or DEVICE_CREDENTIAL

/** Without a lock on the phone there is nothing to open Careta with: it would stay closed forever. */
fun canLock(context: Context) = BiometricManager.from(context).canAuthenticate(UNLOCKS) == BiometricManager.BIOMETRIC_SUCCESS

private enum class Asking { DATE, FOLDERS, DAYS, BACKUP }

/** Everything in one list, each line with what it is now. */
@Composable
fun SettingsScreen(store: Store, state: AppState, nav: Navigator) {
    val context = LocalContext.current; val scope = rememberCoroutineScope(); val s = state.settings; val p = LocalPalette.current
    fun restricted() = !context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)
    var limited by remember { mutableStateOf(restricted()) }; var films by remember { mutableStateOf(Library(context).seesVideos()) }
    LifecycleResumeEffect(Unit) { limited = restricted(); films = Library(context).seesVideos(); onPauseOrDispose { } }
    var asking by rememberSaveable { mutableStateOf<Asking?>(null) }; var turning by remember { mutableStateOf(false) }
    fun watch() { turning = true; scope.launch { try { watchVideos(context, store) } finally { turning = false } } }
    fun say(text: String) = Toast.makeText(context, text, Toast.LENGTH_LONG).show()
    val ask = rememberLauncherForActivityResult(RequestPermission()) { yes -> films = yes; if (yes) watch() else say(tr("Careta needs access to all videos to notice new ones")) }

    Column(Modifier.fillMaxSize().background(p.deep)) {
        Head(tr("Settings"))
        Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 20.dp)) {
            if (limited) Row(Modifier.padding(top = 20.dp).fillMaxWidth().background(p.lit, RoundedCornerShape(20.dp)).padding(horizontal = 18.dp, vertical = 16.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                Text(tr("Your phone may stop Careta"), Modifier.weight(1f), color = p.deep, lineHeight = 1.25.em, fontWeight = FontWeight.Bold)
                Box(Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).background(p.deep).clickable(role = Role.Button) { askToKeepRunning(context) }.padding(horizontal = 18.dp), Alignment.Center) { Text(tr("Prevent it"), fontSize = 16.sp, fontWeight = FontWeight.Bold) }
            }
            Part(tr("Copies"))
            Line(tr("What each app sees"), when (val n = state.rules.size) { 0 -> state.today().cityName; 1 -> tr("1 app"); else -> tr("{0} apps", n) }) { nav.open(Screen.Apps) }
            Line(tr("Date"), when (s.dates) { DateMode.KEEP -> tr("Real"); DateMode.SHIFT -> shiftText(s.shift, short = true); DateMode.REMOVE -> tr("No date") }) { asking = Asking.DATE }
            Line(tr("Folders"), (s.folders.sorted().map { it.label } + s.own.sorted().map(::folderName)).joinToString(", ").ifEmpty { tr("None") }) { asking = Asking.FOLDERS }
            Line(tr("Videos"), checked = (s.videos || turning) && films) {
                if (s.videos && films) store.settings { it.copy(videos = false) } else if (turning) Unit else if (films) watch() else ask.launch(Manifest.permission.READ_MEDIA_VIDEO)
            }
            Line(tr("Deleted after"), if (s.keepDays == 1) tr("1 day") else tr("{0} days", s.keepDays), last = true) { asking = Asking.DAYS }
            Part("Careta")
            Line(tr("Say when my identity changes"), checked = s.tell) { store.settings { it.copy(tell = !it.tell) } }
            val locks = s.lock && canLock(context)
            Line(tr("Fingerprint lock"), checked = locks) { if (!locks && !canLock(context)) say(tr("Set up a screen lock on your phone first")) else store.settings { it.copy(lock = !locks) } }
            Line(tr("Backup"), last = true) { asking = Asking.BACKUP }
        }
    }
    val close = { asking = null }
    when (asking) {
        Asking.DATE -> Sheet(tr("Date"), close) { Dates(s, remember { LocalDateTime.now() }) { store.settings(it) } }
        Asking.FOLDERS -> Folders(s, close) { store.settings(it) }
        Asking.DAYS -> Sheet(tr("Deleted after"), close) { hide -> Choose(listOf(1, 7, 30), { "$it" }, { it == s.keepDays }, { if (it == 1) tr("1 day") else tr("{0} days", it) }) { d -> store.settings { it.copy(keepDays = d) }; hide(close) } }
        Asking.BACKUP -> Sheet(tr("Backup"), close) { hide -> BackupFile(store) { done -> say(done); hide { if (asking == Asking.BACKUP) close() } } }
        null -> {}
    }
}

@Composable
private fun Part(title: String) = Title(title, 21.sp, Modifier.padding(top = 26.dp, bottom = 6.dp), LocalPalette.current.lit)

/** Saves the identities and the settings in a file, or brings them back. [onDone] says how it went. */
@Composable
private fun BackupFile(store: Store, onDone: (String) -> Unit) = Column(Modifier.padding(top = 4.dp), Arrangement.spacedBy(18.dp)) {
    val context = LocalContext.current; // Not the one of the sheet: closing it halfway must not leave half a file, nor hide how it went.
    val scope = LocalLifecycleOwner.current.lifecycleScope
    var back by rememberSaveable { mutableStateOf(false) }; var working by remember { mutableStateOf(false) }
    // It isn't kept anywhere, so if Android closes Careta behind the file picker, it has to be written again.
    var password by remember { mutableStateOf("") }
    fun work(good: String, bad: String, what: (String) -> Unit) { val secret = password; working = true; scope.launch { val ok = secret.length >= LEAST && withContext(Dispatchers.IO) { runCatching { what(secret) }.isSuccess }; working = false; onDone(if (ok) good else bad) } }
    val save = rememberLauncherForActivityResult(CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) work(tr("Backup saved"), tr("The backup couldn’t be saved")) { secret -> context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(Backup.write(store.now, secret)) } }
    }
    val load = rememberLauncherForActivityResult(OpenDocument()) { uri ->
        if (uri != null) work(tr("Identities restored"), tr("Wrong password, or this isn’t a Careta backup")) { secret ->
            val restored = Backup.read(context.contentResolver.openInputStream(uri)!!.use { it.readBytes() }, secret, store.now)
            store.update { restored.copy(copies = it.copies, problems = it.problems, cursor = it.cursor, seen = it.seen) }
        }
    }
    Segments(listOf(false to tr("Save"), true to tr("Restore")), back) { back = it }
    Column {
        Entry(password, tr("Password"), hint = tr("Password"), above = false, secret = true) { password = it }
        Text(if (back) tr("Your identities and settings of now are replaced.") else tr("8 letters or more. If you lose it, the file can’t be opened."), Modifier.padding(top = 8.dp), color = LocalPalette.current.soft, fontSize = 15.sp)
    }
    Primary(if (back) tr("Choose file") else tr("Save file"), enabled = password.length >= LEAST && !working) { Away.leaving(); if (back) load.launch(arrayOf("*/*")) else save.launch("careta-backup.bin") }
}

private const val LEAST = 8
