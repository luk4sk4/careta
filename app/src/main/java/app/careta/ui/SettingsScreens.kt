package app.careta.ui

import app.careta.core.listed
import app.careta.core.tr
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
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.careta.core.DateMode
import app.careta.core.Faker
import app.careta.data.AppState
import app.careta.data.Backup
import app.careta.data.Folder
import app.careta.data.NOTHING
import app.careta.data.Settings
import app.careta.data.Store
import app.careta.docs.DocKind
import app.careta.media.Library
import app.careta.share.ShareActivity
import app.careta.work.Copier
import app.careta.work.Watcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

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

@Composable
fun Rules(store: Store, state: AppState, nav: Navigator) {
    val context = LocalContext.current
    var adding by remember { mutableStateOf(false) }
    var app by remember { mutableStateOf<String?>(null) }
    var choosing by remember { mutableStateOf(false) }
    var shifting by remember { mutableStateOf(false) }
    val who = state.today()
    val scope = rememberCoroutineScope()
    val ask = rememberLauncherForActivityResult(RequestPermission()) { yes ->
        if (yes) scope.launch { watchVideos(context, store) } else Toast.makeText(context, tr("Careta needs access to all videos to notice new ones"), Toast.LENGTH_LONG).show()
    }
    Column(Modifier.fillMaxSize()) {
        Bar(tr("Rules"), nav::back)
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).navigationBarsPadding()) {
            Section(tr("Who each app sees"))
            for ((name, slot) in state.rules.toSortedMap()) Item(appName(context, name), if (slot == NOTHING) tr("Metadata removed") else tr("Always the same"), onClick = { app = name }) {
                if (slot == NOTHING) WhoPill(null, tr("Nothing")) else WhoPill(slot, state.identity(slot).cityName)
            }
            Item(tr("Everything else"), tr("Changes monthly")) { WhoPill(who.slot, who.cityName) }
            SmallButton(tr("Add an app"), Modifier.padding(top = 14.dp)) { adding = true }
            Note(tr("These apply when you share photos, videos and documents with Careta’s share menu. The Safe album always uses the monthly identity."), Modifier.padding(top = 12.dp, bottom = 28.dp))

            Section(tr("Folders to watch"))
            for (f in Folder.entries) Item(f.label, f.note, checked = f in state.settings.folders, onToggle = { on ->
                store.settings { it.copy(folders = if (on) it.folders + f else it.folders - f) }
            })
            for (path in state.settings.own.sorted()) Item(folderName(path), path.trimEnd('/')) {
                IconButton(Glyph.CLOSE, tr("Stop watching {0}", folderName(path))) { store.settings { it.copy(own = it.own - path) } }
            }
            SmallButton(tr("Add a folder"), Modifier.padding(vertical = 14.dp)) { choosing = true }
            Item(tr("Videos too"), tr("From the same folders. Each copy takes as much space as the video."), checked = state.settings.videos && Library(context).seesVideos(), onToggle = { on ->
                if (!on) store.settings { it.copy(videos = false) } else if (Library(context).seesVideos()) scope.launch { watchVideos(context, store) } else ask.launch(Manifest.permission.READ_MEDIA_VIDEO)
            })

            Section(tr("Date and time"), Modifier.padding(top = 28.dp, bottom = 12.dp))
            Choices(listOf(DateMode.KEEP to tr("Keep"), DateMode.SHIFT to tr("Shift"), DateMode.REMOVE to tr("Remove")), state.settings.dates) { d -> store.settings { it.copy(dates = d) } }
            val shift = state.settings.shift
            if (state.settings.dates == DateMode.SHIFT) Item(tr("How much"), shiftText(shift), Modifier.padding(top = 8.dp), onClick = { shifting = true }) { Text(tr("Change"), color = Blue, fontSize = 15.sp, fontWeight = FontWeight.Bold) }
            Note(
                when (state.settings.dates) {
                    DateMode.KEEP -> tr("Copies show the exact moment you took the photo or video or made the document.")
                    DateMode.SHIFT -> listOfNotNull(
                        tr("Every copy moves by the same amount."),
                        if (shift > 0) tr("Those that would end up in the future go {0} instead, because nobody has a photo from tomorrow.", shiftText(Faker.USUAL)) else null,
                        if (shift < -300 * 1440) tr("If your fake phone wasn’t sold yet, the copy has no date.") else null,
                    ).joinToString(" ")
                    DateMode.REMOVE -> tr("Copies have no date. Some apps will sort them as new.")
                }, Modifier.padding(top = 12.dp, bottom = 32.dp),
            )
        }
    }
    if (choosing) Folders(state.settings, { choosing = false }) { path -> choosing = false; store.settings { it.copy(own = it.own + path) } }
    if (shifting) ShiftDialog(state.settings.shift, { shifting = false }) { by -> shifting = false; store.settings { it.copy(shift = by) } }
    if (adding) Pick(tr("Which app?"), remember { (shareApps(context) + shareApps(context, "video/mp4") + DocKind.entries.flatMap { shareApps(context, it.mime) }).distinctBy { it.app }.sortedBy { it.label.lowercase() } }.filter { it.app !in state.rules }, { adding = false }, { adding = false; app = it.app }) {
        Text(appName(context, it.app), fontWeight = FontWeight.SemiBold)
    }
    app?.let { name ->
        val monthly = -2
        Pick(tr("What should {0} see?", appName(context, name)), listOf(monthly, NOTHING) + (0..11), { app = null }, { choice ->
            store.update { s -> s.copy(rules = if (choice == monthly) s.rules - name else s.rules + (name to choice)) }
            app = null
        }) {
            when (it) {
                monthly -> Text(tr("This month’s identity"), fontWeight = FontWeight.SemiBold)
                NOTHING -> WhoPill(null, tr("Nothing"))
                else -> WhoPill(it, state.identity(it).cityName)
            }
        }
    }
}

private fun folderName(path: String) = path.trimEnd('/').substringAfterLast('/')

/** The folder a person chose in Android's own screen, as the photo collection writes it, or null when it can't be watched. */
internal fun folderPath(tree: Uri): String? = runCatching { DocumentsContract.getTreeDocumentId(tree) }.getOrNull()
    ?.takeIf { tree.authority == "com.android.externalstorage.documents" }?.substringAfter(':', "")?.trim('/')?.takeIf { it.isNotEmpty() }?.let { "$it/" }
    ?.takeIf { !it.startsWith(Library.ALBUM) && !it.startsWith(Library.FILMS) }

/** Folders that hold something and aren't watched yet. For any other there is Android's own screen. */
@Composable
private fun Folders(s: Settings, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    val context = LocalContext.current
    val found by produceState<List<Pair<String, Int>>?>(null) { value = withContext(Dispatchers.IO) { runCatching { Library(context).folders() }.getOrDefault(emptyList()).filter { !Library.watched(it.first, s) } } }
    val other = rememberLauncherForActivityResult(OpenDocumentTree()) { tree ->
        val path = tree?.let(::folderPath)
        if (path != null) onPick(path) else if (tree != null) Toast.makeText(context, tr("Careta can’t watch that folder. Choose one with photos of this phone."), Toast.LENGTH_LONG).show()
    }
    Pick(tr("Which folder?"), found.orEmpty() + ("" to 0), onDismiss, { (path, _) -> if (path.isNotEmpty()) onPick(path) else { Away.leaving(); other.launch(null) } }) { (path, n) ->
        if (path.isEmpty()) Text(tr("Another folder…"), color = Blue, fontWeight = FontWeight.Bold)
        else Column {
            Text(folderName(path), fontWeight = FontWeight.SemiBold)
            Text("${path.trimEnd('/')} · $n", fontSize = 14.sp, lineHeight = 19.sp, color = Muted)
        }
    }
}

/** "2 days and 3 hours earlier". */
internal fun shiftText(minutes: Int): String {
    val all = abs(minutes); val days = all / 1440; val hours = all / 60 % 24; val rest = all % 60
    val said = listed(listOfNotNull(
        if (days == 0) null else if (days == 1) tr("1 day") else tr("{0} days", days), if (hours == 0) null else if (hours == 1) tr("1 hour") else tr("{0} hours", hours),
        if (rest == 0) null else if (rest == 1) tr("1 minute") else tr("{0} minutes", rest),
    ))
    return if (minutes < 0) tr("{0} earlier", said) else tr("{0} later", said)
}

/** Asks how much to move the time. [onSave] gets minutes. Nothing at all means the usual amount: for the real time there is "Keep". */
@Composable
private fun ShiftDialog(now: Int, onDismiss: () -> Unit, onSave: (Int) -> Unit) {
    var chosen by remember { mutableIntStateOf(now) }
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = Color.White, title = { Title(tr("Move the time"), 24.sp) }, text = { ShiftFields(chosen) { chosen = it } },
        confirmButton = { TextButton(tr("Save")) { onSave(chosen.takeIf { it != 0 } ?: Faker.USUAL) } }, dismissButton = { TextButton(tr("Cancel"), onDismiss) },
    )
}

/** Days, hours and minutes, earlier or later. They start at [now], and [onChange] gets the sum in minutes. */
@Composable
internal fun ShiftFields(now: Int, onChange: (Int) -> Unit) {
    fun text(n: Int) = if (n == 0) "" else "$n"
    val start = remember { abs(now) }
    var later by remember { mutableStateOf(now > 0) }
    var days by remember { mutableStateOf(text(start / 1440)) }; var hours by remember { mutableStateOf(text(start / 60 % 24)) }; var minutes by remember { mutableStateOf(text(start % 60)) }
    // Up to four digits each, so the sum always fits.
    fun sum() = ((days.toIntOrNull() ?: 0) * 1440 + (hours.toIntOrNull() ?: 0) * 60 + (minutes.toIntOrNull() ?: 0)) * if (later) 1 else -1
    Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(14.dp)) {
        Choices(listOf(false to tr("Earlier"), true to tr("Later")), later) { later = it; onChange(sum()) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((label, value, set) in listOf(Triple(tr("Days"), days) { v: String -> days = v }, Triple(tr("Hours"), hours) { v: String -> hours = v }, Triple(tr("Minutes"), minutes) { v: String -> minutes = v })) Column(Modifier.weight(1f)) {
                Text(label, Modifier.padding(bottom = 4.dp), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Field(value, label, "0", numbers = true) { v -> set(v.filter(Char::isDigit).take(4)); onChange(sum()) }
            }
        }
        Text(if (sum() == 0) tr("Copies move {0}, as usual.", shiftText(Faker.USUAL)) else tr("Copies move {0}.", shiftText(sum())))
    }
}

/** Videos recorded until now are left alone, but photos still waiting for their copy aren't. */
private suspend fun watchVideos(context: Context, store: Store) {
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

@Composable
fun SettingsScreen(store: Store, state: AppState, nav: Navigator) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val s = state.settings
    fun restricted() = !context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)
    var limited by remember { mutableStateOf(restricted()) }
    LifecycleResumeEffect(Unit) { limited = restricted(); onPauseOrDispose { } }
    var asking by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    fun say(text: String) = Toast.makeText(context, text, Toast.LENGTH_LONG).show()

    val save = rememberLauncherForActivityResult(CreateDocument("application/octet-stream")) { uri ->
        val secret = password; password = ""
        if (uri != null) scope.launch {
            val ok = withContext(Dispatchers.IO) { runCatching { context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(Backup.write(store.now, secret)) } }.isSuccess }
            say(if (ok) tr("Backup saved") else tr("The backup couldn’t be saved"))
        }
    }
    val load = rememberLauncherForActivityResult(OpenDocument()) { uri ->
        val secret = password; password = ""
        if (uri != null) scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = context.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
                    Backup.read(bytes, secret, store.now)
                }.onSuccess { restored -> store.update { restored.copy(copies = it.copies, problems = it.problems, cursor = it.cursor, seen = it.seen) } }.isSuccess
            }
            say(if (ok) tr("Identities restored") else tr("Wrong password, or this isn’t a Careta backup"))
        }
    }

    Column(Modifier.fillMaxSize()) {
        Column(Modifier.statusBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp)) {
            Title(tr("Settings"), 34.sp, Modifier.padding(bottom = 12.dp))
            if (limited) Card(Yellow, Modifier.padding(bottom = 16.dp)) {
                Text(tr("Your phone may stop Careta"), fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Text(tr("Battery saving can close it, and new photos would be copied late."), fontSize = 15.sp, lineHeight = 20.sp)
                SmallButton(tr("Let it keep running"), Modifier.padding(top = 12.dp)) { askToKeepRunning(context) }
            }
            Item(tr("Rules"), tr("Apps, folders and dates"), onClick = { nav.open(Screen.Rules) })
            Item(tr("Back up identities"), tr("Saves a file locked with a password"), onClick = { asking = "save" })
            Item(tr("Restore a backup"), tr("Replaces your identities and rules"), onClick = { asking = "load" })
            Item(tr("Fingerprint lock"), tr("Ask before opening Careta"), checked = s.lock, onToggle = { on ->
                if (on && BiometricManager.from(context).canAuthenticate(BIOMETRIC_WEAK or DEVICE_CREDENTIAL) != BiometricManager.BIOMETRIC_SUCCESS) say(tr("Set up a screen lock on your phone first"))
                else store.settings { it.copy(lock = on) }
            })
            Item(tr("Tell me when my identity changes"), tr("One notification a month"), checked = s.tell, onToggle = { on -> store.settings { it.copy(tell = on) } })
            Section(tr("Delete copies after"), Modifier.padding(top = 24.dp, bottom = 12.dp))
            Choices(listOf(1 to tr("1 day"), 7 to tr("7 days"), 30 to tr("30 days")), s.keepDays) { d -> store.settings { it.copy(keepDays = d) } }
            Note(tr("Careta has no internet permission. Your photos and identities can’t leave this phone unless you share them."), Modifier.padding(vertical = 28.dp))
        }
    }
    if (asking.isNotEmpty()) {
        val saving = asking == "save"
        AlertDialog(
            onDismissRequest = { asking = ""; password = "" }, containerColor = Color.White,
            title = { Title(if (saving) tr("Choose a password") else tr("Backup password"), 24.sp) },
            text = {
                Column {
                    Text(if (saving) tr("You need it to restore the file. It can’t be recovered. Use at least 8 characters.") else tr("The one you chose when you saved the backup."))
                    OutlinedTextField(password, { password = it }, Modifier.fillMaxWidth().padding(top = 12.dp), singleLine = true, label = { Text(tr("Password")) }, visualTransformation = PasswordVisualTransformation())
                }
            },
            confirmButton = {
                TextButton(if (saving) tr("Save file") else tr("Choose file")) {
                    if (password.length < 8) say(tr("Use at least 8 characters")) else { val a = asking; asking = ""; Away.leaving(); if (a == "save") save.launch("careta-backup.bin") else load.launch(arrayOf("*/*")) }
                }
            },
            dismissButton = { TextButton(tr("Cancel")) { asking = ""; password = "" } },
        )
    }
}
