package app.careta.ui

import app.careta.core.language
import app.careta.core.tr
import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.careta.core.Catalog
import app.careta.core.Editor
import app.careta.core.Generator
import app.careta.core.Identity
import app.careta.core.Rotation
import app.careta.data.AppState
import app.careta.data.Store
import app.careta.data.json
import java.time.LocalDate
import java.time.Month
import java.time.format.TextStyle as MonthStyle
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.random.Random

fun monthName(slot: Int): String = Month.of(slot + 1).getDisplayName(MonthStyle.SHORT, language)

@Composable
fun Identities(store: Store, state: AppState, nav: Navigator) {
    var asking by remember { mutableStateOf(false) }
    val now = state.today().slot
    Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Title(tr("Identities"), 34.sp, Modifier.weight(1f))
            IconButton(Glyph.SWAP, tr("Make 11 new identities"), Color.White) { asking = true }
        }
        Note(tr("One a month, changing on a random day. Each photo uses the identity of the month it was taken."), Modifier.padding(top = 4.dp, bottom = 12.dp))
        for (row in 0 until 4) Row(Modifier.padding(horizontal = 0.dp)) {
            for (col in 0 until 3) {
                val slot = (now + row * 3 + col) % 12
                val who = state.identity(slot)
                val look = looks[slot]
                Column(
                    Modifier.weight(1f).border(3.dp, if (slot == now) Ink else Color.Transparent, RoundedCornerShape(26.dp)).padding(6.dp).height(146.dp)
                        .clip(RoundedCornerShape(20.dp)).background(look.back).clickable(role = Role.Button) { nav.open(Screen.Edit(slot)) }.padding(vertical = 10.dp),
                    Arrangement.SpaceBetween, Alignment.CenterHorizontally,
                ) {
                    Mask(slot, 60.dp)
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(who.cityName, fontFamily = Gabarito, fontSize = 16.sp, lineHeight = 19.sp, fontWeight = FontWeight.Bold, color = look.text, maxLines = 1)
                        Text(if (slot == now) tr("Now") else monthName(slot), fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold, color = look.text)
                    }
                }
            }
        }
    }
    if (asking) Ask(
        tr("Make 11 new identities?"), tr("Everyone except {0} is replaced. Apps that always get one of them will see the new one.", state.today().cityName), tr("Make new ones"),
        onDismiss = { asking = false },
    ) {
        asking = false
        store.update { s ->
            val keep = s.today()
            val fresh = Generator.year(Store.newSeed(), Build.MODEL)
            // The kept city must not appear twice, so whoever drew it takes the city the kept month would have had.
            val spare = fresh.first { it.slot == keep.slot }
            s.copy(identities = fresh.map { if (it.slot == keep.slot) keep else if (it.cityKey == keep.cityKey) it.copy(cityKey = spare.cityKey, places = spare.places, name = spare.name) else it })
        }
    }
}

/** Before leaving something that would be lost. [save] is what keeps it, when it can be kept, and touching outside stays. */
@Composable
fun Leave(title: String, text: String, onStay: () -> Unit, onLeave: () -> Unit, save: String? = null, onSave: () -> Unit = {}) = AlertDialog(
    onDismissRequest = onStay, containerColor = Color.White, title = { Title(title, 24.sp) }, text = { Text(text) },
    confirmButton = {
        Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
            if (save != null) BigButton(save, onClick = onSave)
            BigButton(tr("Stay here"), light = save != null, back = if (save != null) Ground else Ink, onClick = onStay)
            TextButton(tr("Leave and lose it"), Danger, onLeave)
        }
    },
)

@Composable
fun Ask(title: String, text: String, yes: String, onDismiss: () -> Unit, onYes: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss, containerColor = Color.White,
    title = { Title(title, 24.sp) }, text = { Text(text) },
    confirmButton = { TextButton(yes, onYes) }, dismissButton = { TextButton(tr("Cancel"), onDismiss) },
)

@Composable
fun <T> Pick(title: String, options: List<T>, onDismiss: () -> Unit, onPick: (T) -> Unit, row: @Composable (T) -> Unit) = AlertDialog(
    onDismissRequest = onDismiss, containerColor = Color.White, title = { Title(title, 24.sp) },
    text = {
        // Eight rows and a half, so that it shows there are more.
        LazyColumn(Modifier.heightIn(max = 442.dp)) {
            items(options) { o -> Box(Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(role = Role.Button) { onPick(o) }.padding(vertical = 6.dp), Alignment.CenterStart) { row(o) } }
        }
    },
    confirmButton = { TextButton(tr("Cancel"), onDismiss) },
)

@Composable
fun EditIdentity(store: Store, state: AppState, slot: Int, nav: Navigator) {
    val saved = state.identity(slot)
    var draft by rememberSaveable(slot, stateSaver = Saver({ json.encodeToString(Identity.serializer(), it) }, { json.decodeFromString(Identity.serializer(), it) })) { mutableStateOf(saved) }
    var leaving by remember { mutableStateOf(false) }
    val leave = { if (draft == saved) nav.back() else leaving = true }
    BackHandler(draft != saved, leave)
    val save = {
        val done = draft.copy(name = draft.name.trim().ifEmpty { if (draft.cityKey == saved.cityKey) saved.name else Catalog.name(draft.city, Random(Store.newSeed())) })
        store.update { s -> s.copy(identities = s.identities.map { if (it.slot == slot) done else it }) }
        nav.back()
    }
    var picking by remember { mutableStateOf("") }
    val look = looks[slot]
    val today = LocalDate.now()
    val current = state.today(today).slot == slot
    val year = if (slot >= today.monthValue - 1) today.year else today.year + 1
    val from = if (current) Rotation.start(today, state.seed) else Rotation.changeDay(year, slot + 1, state.seed)
    val until = Rotation.next(from, state.seed).minusDays(1)

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(bottomStart = 36.dp, bottomEnd = 36.dp)).background(look.back).statusBarsPadding().padding(bottom = 22.dp)) {
            Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 24.dp, top = 12.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(48.dp).clip(RoundedCornerShape(24.dp)).clickable(role = Role.Button, onClick = leave).semantics { contentDescription = tr("Back") }, Alignment.Center) { Icon(Glyph.BACK, color = look.text) }
                Text(tr("{0} to {1}", from.format(dayMonth), until.format(dayMonth)), Modifier.weight(1f), color = look.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End)
            }
            Row(Modifier.padding(horizontal = 24.dp), Arrangement.spacedBy(18.dp), Alignment.CenterVertically) {
                Mask(slot, 100.dp)
                Column {
                    Title(draft.cityName, if (draft.cityName.length > 9) 34.sp else 44.sp, color = look.text)
                    SmallButton(tr("Generate another"), Modifier.padding(top = 12.dp), Glyph.SWAP) {
                        draft = Generator.another(draft, state.identities + draft, Store.newSeed(), Build.MODEL).copy(author = draft.author, editor = draft.editor)
                    }
                }
            }
        }
        Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp).navigationBarsPadding().imePadding()) {
            val p = draft.phone
            Item(tr("Phone: {0}", p.label), tr("{0} mm lens, f/{1}, {2} × {3}", p.focal35, p.fNumber, p.width, p.height)) { TextButton(tr("Change")) { picking = "phone" } }
            Item(tr("Home area: {0}", draft.city.area), tr("Photos land within 1 km, near usual places")) { TextButton(tr("Change")) { picking = "city" } }
            Places(draft, look.back, Modifier.padding(vertical = 14.dp))
            Text(tr("Editing app"), Modifier.padding(bottom = 10.dp), fontWeight = FontWeight.Bold)
            Choices(Editor.entries.map { it to if (it == Editor.NONE) tr("None") else it.label }, draft.editor) { draft = draft.copy(editor = it) }
            Text(tr("Name in documents"), Modifier.padding(top = 20.dp, bottom = 8.dp), fontWeight = FontWeight.Bold)
            Field(draft.name, tr("Name in documents"), state.identity(slot).name) { draft = draft.copy(name = it.take(60)) }
            Text(tr("Author name in photos"), Modifier.padding(top = 20.dp, bottom = 8.dp), fontWeight = FontWeight.Bold)
            Field(draft.author, tr("Author name in photos"), tr("Leave empty for no author")) { draft = draft.copy(author = it.take(60)) }
            Spacer(Modifier.height(20.dp))
            BigButton(tr("Save {0}", draft.cityName), onClick = save)
            Note(tr("Copies you’ve already made don’t change."), Modifier.fillMaxWidth().padding(vertical = 12.dp), TextAlign.Center)
        }
    }
    if (leaving) Leave(tr("Save the changes?"), tr("You’ve changed this identity but haven’t saved it."), { leaving = false }, nav::back, tr("Save {0}", draft.cityName), save)
    when (picking) {
        "phone" -> Pick(tr("Phone"), Catalog.phones.filter { it.model != Build.MODEL }, { picking = "" }, { draft = draft.copy(phoneKey = it.key); picking = "" }) { Text(it.label, fontWeight = FontWeight.SemiBold) }
        "city" -> Pick(
            tr("City"), Catalog.cities.filter { c -> c.key == draft.cityKey || c.given && state.identities.none { it.cityKey == c.key && it.slot != slot } }.sortedWith(compareBy(java.text.Collator.getInstance()) { tr(it.key) }), { picking = "" },
            {
                val random = Random(Store.newSeed())
                // Someone from Lyon who moves to Turin needs an Italian name.
                val name = if (it.french == draft.city.french) draft.name else Catalog.name(it, random, state.identities.map { o -> o.name })
                draft = draft.copy(cityKey = it.key, places = Generator.places(it.key, random), name = name); picking = ""
            },
        ) { Text("${tr(it.key)}, ${it.area}", fontWeight = FontWeight.SemiBold) }
    }
}

/** Identities keep the English word, because they are saved. */
private fun placeName(name: String) = when (name) { "Home" -> tr("House"); "Work" -> tr("Work"); else -> tr("Café") }

/** Where the usual places sit around the middle of the area. Not a street map: Careta can't download one. */
@Composable
private fun Places(who: Identity, tint: Color, modifier: Modifier) {
    val measure = rememberTextMeasurer()
    val style = TextStyle(fontFamily = Instrument, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Ink)
    Canvas(modifier.fillMaxWidth().height(190.dp).clip(RoundedCornerShape(20.dp)).background(Color(0xFFDDE5D9)).semantics { contentDescription = tr("Usual places around {0}", who.city.area) }) {
        val radius = size.height / 2 - 14.dp.toPx()
        val perMetre = radius / 1000f
        drawCircle(tint.copy(alpha = 0.55f), radius); drawCircle(Ink, radius, style = Stroke(2.dp.toPx()))
        val taken = mutableListOf<Rect>()
        val spots = who.places.map { p ->
            val x = ((p.lon - who.city.lon) * 111_320 * cos(who.city.lat * PI / 180)).toFloat() * perMetre
            val y = -((p.lat - who.city.lat) * 111_320).toFloat() * perMetre
            (center + Offset(x, y)).also { taken += Rect(it, 8.dp.toPx()) }
        }
        who.places.zip(spots).forEach { (p, at) ->
            drawCircle(Ink, 6.dp.toPx(), at)
            val label = measure.measure(placeName(p.name), style)
            val w = label.size.width.toFloat(); val h = label.size.height.toFloat(); val gap = 10.dp.toPx()
            val left = Offset(-w - gap, -h / 2); val right = Offset(gap, -h / 2)
            // Labels point inwards, to stay clear of the edge of the circle, unless something is already there.
            val tries = (if (at.x > center.x) listOf(left, right) else listOf(right, left)) + Offset(-w / 2, -h - gap) + Offset(-w / 2, gap)
            val box = tries.map { Rect(at + it, Size(w, h)) }.let { all -> all.firstOrNull { b -> taken.none(b::overlaps) } ?: all[0] }
            taken += box
            drawText(label, topLeft = box.topLeft)
        }
        drawText(measure.measure("1 km", style.copy(fontWeight = FontWeight.SemiBold)), topLeft = Offset(center.x + radius + 10.dp.toPx(), center.y - 9.dp.toPx()))
    }
}
