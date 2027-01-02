package app.careta.ui

import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.careta.core.Catalog
import app.careta.core.City
import app.careta.core.Editor
import app.careta.core.Generator
import app.careta.core.Identity
import app.careta.core.Rotation
import app.careta.core.language
import app.careta.core.spoken
import app.careta.core.tr
import app.careta.data.AppState
import app.careta.data.Store
import app.careta.data.json
import java.time.LocalDate
import java.time.Month
import java.time.format.TextStyle as MonthStyle
import kotlin.math.PI
import kotlin.math.cos
import kotlin.random.Random

fun monthName(slot: Int): String = Month.of(slot + 1).getDisplayName(MonthStyle.SHORT, language)

/** The twelve masks sewn together, in the order they come, so it is the calendar too. The one of now takes four places. */
@Composable
fun Identities(store: Store, state: AppState, nav: Navigator) {
    var asking by remember { mutableStateOf(false) }
    val now = state.today(); val until = Rotation.next(LocalDate.now(), state.seed).minusDays(1).format(dayMonth)
    Column(Modifier.fillMaxSize().background(LocalPalette.current.deep)) {
        Head(tr("Identities")) { Link(tr("Renew")) { asking = true } }
        BoxWithConstraints(Modifier.weight(1f).padding(top = 22.dp)) {
            val tall = (maxHeight / 5).coerceAtLeast(104.dp * LocalDensity.current.fontScale.coerceIn(1f, 1.4f))
            @Composable fun RowScope.one(i: Int) = Patch(state.identity((now.slot + i) % 12), Modifier.weight(1f)) { nav.open(Screen.Edit(it)) }
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Row(Modifier.height(tall * 2)) {
                    Column(
                        Modifier.weight(2f).fillMaxHeight().background(looks[now.slot].back).clickable(role = Role.Button) { nav.open(Screen.Edit(now.slot)) }.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 12.dp), horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        val ink = looks[now.slot].text
                        BoxWithConstraints(Modifier.weight(1f), Alignment.Center) { Mask(now.slot, minOf(150.dp, maxHeight * .84f)) }
                        Title(now.cityName, 30.sp, Modifier.fillMaxWidth(), ink, least = 18.sp); Text(tr("until {0}", until), Modifier.fillMaxWidth(), color = ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Column(Modifier.weight(1f)) { for (i in 1..2) Row(Modifier.weight(1f)) { one(i) } }
                }
                for (row in 1..3) Row(Modifier.height(tall)) { for (i in row * 3..row * 3 + 2) one(i) }
            }
        }
    }
    if (asking) Confirm(tr("Renew the other 11?"), tr("{0} stays until {1}.", now.cityName, until), tr("Renew"), tr("Cancel"), { asking = false }) {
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

@Composable
private fun Patch(who: Identity, modifier: Modifier, onClick: (Int) -> Unit) = looks[who.slot].let { look ->
    Box(modifier.fillMaxHeight().background(look.back).clickable(role = Role.Button) { onClick(who.slot) }) {
        Text(monthName(who.slot), Modifier.padding(start = 9.dp, top = 6.dp), color = look.text, fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold)
        Column(Modifier.fillMaxSize().padding(start = 4.dp, end = 4.dp, top = 10.dp * LocalDensity.current.fontScale, bottom = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            BoxWithConstraints(Modifier.weight(1f), Alignment.Center) { Mask(who.slot, minOf(if (look.profile) 62.dp else 70.dp, maxHeight * .82f)) }
            Text(who.cityName, color = look.text, fontWeight = FontWeight.Bold, maxLines = 1, lineHeight = 17.sp, autoSize = TextAutoSize.StepBased(8.sp, 13.sp, .5.sp))
        }
    }
}

/** One after another, so that each can be undone. */
private val steps = listSaver<MutableList<Identity>, String>({ it.map { i -> json.encodeToString(Identity.serializer(), i) } }, { it.map { i -> json.decodeFromString(Identity.serializer(), i) }.toMutableStateList() })

private enum class Ask { PHONE, CITY, EDITOR, NAME, AUTHOR }

/** Who the person is for a month. What changes is saved at once, and can be undone while the screen is open. */
@Composable
fun EditIdentity(store: Store, state: AppState, slot: Int, nav: Navigator) {
    val who = state.identity(slot); val p = LocalPalette.current; val look = looks[slot]
    val before = rememberSaveable(slot, saver = steps) { mutableStateListOf() }
    var asking by rememberSaveable { mutableStateOf<Ask?>(null) }
    fun put(i: Identity) = store.update { s -> s.copy(identities = s.identities.map { if (it.slot == slot) i else it }) }
    fun change(i: Identity) { if (i != who) { before.add(who); put(i) } }
    val today = LocalDate.now(); val current = state.today(today).slot == slot
    val year = if (slot >= today.monthValue - 1) today.year else today.year + 1
    val from = if (current) Rotation.start(today, state.seed) else Rotation.changeDay(year, slot + 1, state.seed)
    val until = Rotation.next(from, state.seed).minusDays(1); val short = spoken("d MMM")

    BoxWithConstraints(Modifier.fillMaxSize().background(p.deep)) {
        val tall = (maxHeight * .43f).coerceIn(230.dp, 360.dp)
        Column {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                Box {
                    Hero(slot, who.cityName, tall, top = 58.dp) { c -> Text("${from.format(short)} – ${until.format(short)}", Modifier.padding(top = 8.dp), color = c, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
                    Exit(tr("Back"), Glyph.BACK, color = look.text, onClick = nav::back)
                }
                Column(Modifier.padding(horizontal = 20.dp)) {
                    Fact(tr("Phone"), who.phone.label) { asking = Ask.PHONE }; Fact(tr("Area"), who.city.area) { asking = Ask.CITY }
                    Fact(tr("Edits with"), if (who.editor == Editor.NONE) tr("Nothing") else who.editor.label) { asking = Ask.EDITOR }
                    Fact(tr("Documents"), who.name) { asking = Ask.NAME }; Fact(tr("Author in photos"), who.author.ifEmpty { tr("Nobody") }, last = true) { asking = Ask.AUTHOR }
                }
            }
            Buttons(Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 22.dp).navigationBarsPadding()) {
                Quiet(tr("Somebody else"), Modifier.weight(1.45f).fillMaxHeight(), Glyph.SWAP) { change(Generator.another(who, state.identities, Store.newSeed(), Build.MODEL).copy(author = who.author, editor = who.editor)) }
                if (before.isNotEmpty()) Primary(tr("Undo"), Modifier.weight(1f).fillMaxHeight()) { put(before.removeAt(before.lastIndex)) }
            }
        }
    }
    val close = { asking = null }
    when (asking) {
        Ask.PHONE -> Sheet(tr("Phone"), close) { hide -> Choose(Catalog.phones.filter { it.model != Build.MODEL }, { it.key }, { it.key == who.phoneKey }, { it.label }) { change(who.copy(phoneKey = it.key)); hide(close) } }
        Ask.CITY -> Sheet(tr("Area"), close) { hide ->
            val names = remember { java.text.Collator.getInstance() }
            val free = Catalog.cities.filter { c -> c.key == who.cityKey || c.given && state.identities.none { it.cityKey == c.key } }.sortedWith(compareBy<City> { it.key != who.cityKey }.thenBy(names) { tr(it.key) })
            Choose(free, { it.key }, { it.key == who.cityKey }, { tr(it.key) }, { it.area }, { Places(who) }) {
                val random = Random(Store.newSeed())
                // Someone from Lyon who moves to Turin needs an Italian name.
                val name = if (it.french == who.city.french) who.name else Catalog.name(it, random, state.identities.map { o -> o.name })
                if (it.key != who.cityKey) change(who.copy(cityKey = it.key, places = Generator.places(it.key, random), name = name)); hide(close)
            }
        }
        Ask.EDITOR -> Sheet(tr("Edits with"), close) { hide -> Choose(Editor.entries, { it.name }, { it == who.editor }, { if (it == Editor.NONE) tr("Nothing") else it.label }) { change(who.copy(editor = it)); hide(close) } }
        // Without a name in its documents, it goes on with the one it had.
        Ask.NAME -> Write(tr("Name in documents"), who.name, who.name, close) { change(who.copy(name = it.ifEmpty { who.name })) }
        Ask.AUTHOR -> Write(tr("Author in photos"), who.author, tr("Nobody"), close) { change(who.copy(author = it)) }
        null -> {}
    }
}

/** A line with what an identity has: the words on the left always take the same room. */
@Composable
private fun Fact(what: String, value: String, last: Boolean = false, onClick: () -> Unit) = LocalPalette.current.let { p ->
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 60.dp).padding(vertical = 8.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Text(what, Modifier.width(118.dp), color = p.soft, fontSize = 16.sp, lineHeight = 20.sp); Text(value, Modifier.weight(1f), fontWeight = FontWeight.Bold); Icon(Glyph.GO, 22.dp, p.soft)
    }
    if (!last) HorizontalDivider(color = p.rule)
}

/** A list in a sheet, with the one it has in sight. */
@Composable
private fun <T> ColumnScope.Choose(all: List<T>, key: (T) -> String, on: (T) -> Boolean, name: (T) -> String, note: (T) -> String? = { null }, above: (@Composable () -> Unit)? = null, onPick: (T) -> Unit) = LazyColumn(
    Modifier.weight(1f, fill = false).heightIn(max = 480.dp).selectableGroup(), rememberLazyListState(if (above == null) (all.indexOfFirst(on) - 2).coerceAtLeast(0) else 0),
) {
    if (above != null) item(key = "above") { above() }
    items(all, key = key) { Option(name(it), on(it), note(it), it == all.last()) { onPick(it) } }
}

/** Something to write, saved when the sheet closes, however that is. */
@Composable
private fun Write(title: String, now: String, hint: String, onClose: () -> Unit, onDone: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf(now) }
    val done = { onDone(text.trim()); onClose() }
    Sheet(title, done) { hide -> Entry(text, title, hint = hint, above = false) { text = it.take(60) }; Primary(tr("Done"), Modifier.padding(top = 20.dp).fillMaxWidth()) { hide(done) } }
}

/** Identities keep the English word, because they are saved. */
private fun placeName(name: String) = when (name) { "Home" -> tr("House"); "Work" -> tr("Work"); else -> tr("Café") }

/** Where the photos fall: within a kilometre, near the places this person goes to. Not a street map: Careta can't download one. */
@Composable
private fun Places(who: Identity) {
    val measure = rememberTextMeasurer(); val palette = LocalPalette.current; val said = tr("Usual places around {0}", who.city.area)
    val style = TextStyle(fontFamily = Host, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = palette.on)
    Canvas(Modifier.fillMaxWidth().padding(bottom = 6.dp).height(176.dp).semantics { contentDescription = said }) {
        val radius = size.height / 2 - 4.dp.toPx(); val perMetre = radius / 1000f
        drawCircle(palette.back, radius); drawCircle(palette.lit, radius, style = Stroke(2.dp.toPx()))
        val taken = mutableListOf<Rect>()
        val spots = who.places.map { p ->
            val x = ((p.lon - who.city.lon) * 111_320 * cos(who.city.lat * PI / 180)).toFloat() * perMetre
            val y = -((p.lat - who.city.lat) * 111_320).toFloat() * perMetre
            (center + Offset(x, y)).also { taken += Rect(it, 8.dp.toPx()) }
        }
        who.places.zip(spots).forEach { (p, at) ->
            drawCircle(palette.on, 6.dp.toPx(), at)
            val label = measure.measure(placeName(p.name), style)
            val w = label.size.width.toFloat(); val h = label.size.height.toFloat(); val gap = 10.dp.toPx()
            val left = Offset(-w - gap, -h / 2); val right = Offset(gap, -h / 2)
            // Labels point inwards, to stay clear of the edge of the circle, unless something is already there.
            val tries = (if (at.x > center.x) listOf(left, right) else listOf(right, left)) + Offset(-w / 2, -h - gap) + Offset(-w / 2, gap)
            val box = tries.map { Rect(at + it, Size(w, h)) }.let { all -> all.firstOrNull { b -> taken.none(b::overlaps) } ?: all[0] }
            taken += box
            drawText(label, topLeft = box.topLeft)
        }
        drawText(measure.measure("1 km", style.copy(color = palette.soft, fontWeight = FontWeight.Normal)), topLeft = Offset(center.x + radius + 10.dp.toPx(), center.y - 9.dp.toPx()))
    }
}
