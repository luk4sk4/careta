package app.careta.ui

import app.careta.core.listed
import app.careta.core.tr
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.careta.core.Sight
import app.careta.core.Spot
import app.careta.core.Stamp
import app.careta.media.Cover
import app.careta.media.Covers
import app.careta.media.Fill
import app.careta.media.Looker
import app.careta.media.Processor
import app.careta.media.Stamps
import app.careta.media.Tool
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import kotlin.math.max
import kotlin.math.min

/** Replaced in tests, where there is no photo to look at. */
var loadUpright: (Context, Uri) -> Bitmap? = { context, uri -> runCatching { Processor(context).upright(uri, Looker.PREVIEW) }.getOrNull() }
var findSpots: (Context, Bitmap, () -> Unit, (List<Spot>) -> Unit) -> List<Spot> = { context, b, check, onFound -> Looker(context).look(b, check, onFound) }

/** Replaced in tests, like the one above. */
var isMoving: (Context, Uri) -> Boolean = { context, uri -> runCatching { Processor(context).moves(uri) }.getOrDefault(false) }

/** What is known about what one photo shows, and what the person decided to hide. */
class Sights {
    var picture by mutableStateOf<Bitmap?>(null)
    var found by mutableStateOf<List<Spot>>(emptyList())
    var covered by mutableStateOf<List<Cover>>(emptyList())
        private set
    private var before by mutableStateOf<List<List<Cover>>>(emptyList())
    private var after by mutableStateOf<List<List<Cover>>>(emptyList())
    var looking by mutableStateOf(true)
    /** The search failed, which is not the same as finding nothing. */
    var failed by mutableStateOf(false)
    /** A GIF or another picture that moves. */
    var moves by mutableStateOf(false)
    /** The copy will move too. With something covered it can't: that would have to follow what it hides. */
    val keepsMoving get() = moves && covered.isEmpty() && stamp == null
    val faces get() = found.count { it.kind == Sight.FACE }
    val texts get() = found.count { it.kind == Sight.TEXT }

    val canUndo get() = before.isNotEmpty()
    val canRedo get() = after.isNotEmpty()

    fun cover(next: List<Cover>) { if (next != covered) { before = before + listOf(covered); after = emptyList(); covered = next } }
    fun undo() { if (canUndo) { after = after + listOf(covered); covered = before.last(); before = before.dropLast(1) } }
    fun redo() { if (canRedo) { before = before + listOf(covered); covered = after.last(); after = after.dropLast(1) } }

    /** Who the copy is for, when it is meant for one use. */
    var stamp by mutableStateOf<Stamp?>(null)
        private set
    private var hideAll = false

    /** Marking a copy for one use first covers everything the app finds, also what it is still looking for: what stays in sight is then a choice. */
    fun mark(next: Stamp?) { if (stamp == null && next != null) hideAll = true; stamp = next; if (!looking) hideFound() }
    private fun hideFound() { if (hideAll) { hideAll = false; cover((covered + found.map(Cover::Found)).distinct()) } }

    suspend fun look(context: Context, uri: Uri) = withContext(Dispatchers.Default) {
        val scope: CoroutineScope = this
        try {
            moves = isMoving(context, uri)
            val b = loadUpright(context, uri) ?: throw IllegalStateException("No picture")
            picture = b
            found = findSpots(context, b, { scope.ensureActive() }) { found = it }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) { // also when memory runs out: the photo can still be shared
            failed = true
        }
        looking = false
        hideFound()
    }
}

/** "3 faces and 1 text", or null when there is nothing. */
fun sightsText(faces: Int, texts: Int): String? = listed(listOfNotNull(
    if (faces == 0) null else if (faces == 1) tr("1 face") else tr("{0} faces", faces), if (texts == 0) null else if (texts == 1) tr("1 text") else tr("{0} texts", texts),
)).ifEmpty { null }

/** A photo with its covers on, for a preview. */
@Composable
fun covered(s: Sights, faces: Fill, slot: Int): ImageBitmap? {
    val b = s.picture ?: return null
    return remember(b, s.covered, faces, slot, s.stamp) {
        val covers = Covers(s.covered, faces, slot, s.stamp)
        if (covers.none) b.asImageBitmap() else b.copy(Bitmap.Config.ARGB_8888, true).also { covers.paint(it, 1) }.asImageBitmap()
    }
}

private val Tool.label get() = when (this) { Tool.BOX -> tr("Box"); Tool.OVAL -> tr("Oval"); Tool.BRUSH -> tr("Brush"); Tool.MASK -> tr("Mask"); Tool.BLUR -> tr("Blur") }
private val Tool.glyph get() = when (this) { Tool.BOX -> Glyph.BOX; Tool.OVAL -> Glyph.OVAL; Tool.BRUSH -> Glyph.BRUSH; Tool.MASK -> Glyph.MASK; Tool.BLUR -> Glyph.BLUR }

/** How wide a line is on the screen. Zooming in makes it finer on the photo. */
private val THICK = 34.dp

/**
 * Where the person decides what to hide: a tap covers or uncovers what was found, a finger draws a new cover with the chosen
 * [Tool], and two fingers zoom. [slot] says whose mask it is. With [mark] it starts by asking who the copy is for.
 */
@Composable
fun CoverScreen(s: Sights, slot: Int, faces: Fill, onFaces: (Fill) -> Unit, mark: Boolean = false, onMark: (Stamp?) -> Unit = s::mark, onDone: () -> Unit) {
    BackHandler(onBack = onDone)
    LightBars()
    val picture = s.picture
    if (picture == null) {
        // A photo that can't be opened has nothing to cover. Whoever tries to share it is told why.
        LaunchedEffect(s.looking) { if (!s.looking) onDone() }
        Box(Modifier.fillMaxSize().background(Ink), Alignment.Center) { Text(tr("Opening the photo…"), color = Color.White) }
        return
    }
    var tool by rememberSaveable { mutableStateOf(Tool.BOX) }
    var marking by rememberSaveable { mutableStateOf(mark) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var shift by remember { mutableStateOf(Offset.Zero) }
    var drawing by remember { mutableStateOf<Cover.Drawn?>(null) }
    val open = s.found.map(Cover::Found).filter { it !in s.covered }
    fun toggle(c: Cover) = s.cover(if (c in s.covered) s.covered - c else s.covered + c)
    fun ready(covers: List<Cover>) = Covers(covers, faces, slot).ready(picture.width.toFloat(), picture.height.toFloat()) { x, y -> picture.getPixel(x.toInt().coerceIn(0, picture.width - 1), y.toInt().coerceIn(0, picture.height - 1)) }
    val done = remember(picture, s.covered, faces, slot) { ready(s.covered) }

    Column(Modifier.fillMaxSize().background(Ink).statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Title(tr("Cover"), 28.sp, Modifier.weight(1f), FontWeight.Bold, Color.White)
            IconButton(Glyph.UNDO, tr("Undo"), color = Color.White, enabled = s.canUndo, onClick = s::undo)
            IconButton(Glyph.REDO, tr("Redo the change"), color = Color.White, enabled = s.canRedo, onClick = s::redo)
        }
        Text(
            when {
                s.keepsMoving -> tr("This picture moves. If you cover something, only its first moment stays.")
                tool == Tool.BLUR || faces == Fill.BLUR && s.covered.any { it is Cover.Found && it.spot.kind == Sight.FACE } -> tr("A blur leaves rough colours. Use a box for names and numbers.")
                s.stamp != null && !s.looking && s.covered.any { it is Cover.Found } -> tr("Tap what they asked you for to show it. The rest stays covered.")
                s.looking && (s.found.isEmpty() || s.stamp != null) -> tr("Looking for faces and writing…")
                s.found.isEmpty() -> tr("Draw with a finger over what you want to hide")
                else -> tr("Tap to cover. Draw over anything else.")
            }, Modifier.padding(start = 20.dp, end = 20.dp, bottom = 12.dp).heightIn(min = 40.dp), color = Color.White, fontSize = 15.sp, lineHeight = 20.sp,
        )
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(0.dp))) {
            val area = Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
            val fit = min(area.width / picture.width, area.height / picture.height)
            val w = picture.width * fit * zoom; val h = picture.height * fit * zoom
            val corner = Offset((area.width - w) / 2, (area.height - h) / 2) + shift
            val at by rememberUpdatedState { p: Offset -> Offset((p.x - corner.x) / w, (p.y - corner.y) / h) }
            val scale by rememberUpdatedState(fit)
            Canvas(
                Modifier.fillMaxSize().semantics {
                    contentDescription = tr("The photo, with {0} covered and {1} more found", s.covered.size, open.size)
                    customActions = s.found.map(Cover::Found).mapIndexed { i, f ->
                        val face = f.spot.kind == Sight.FACE
                        CustomAccessibilityAction(if (f in s.covered) { if (face) tr("Uncover face {0}", i + 1) else tr("Uncover text {0}", i + 1) } else if (face) tr("Cover face {0}", i + 1) else tr("Cover text {0}", i + 1)) { toggle(f); true }
                    }
                }.pointerInput(picture) {
                    awaitEachGesture {
                        val start = awaitFirstDown().position
                        var pinched = false
                        // The size of the photo on the screen.
                        fun wide() = picture.width * scale * zoom
                        fun high() = picture.height * scale * zoom
                        fun begin(p: Offset) = p.x.coerceIn(0f, 1f).let { x -> val y = p.y.coerceIn(0f, 1f); Cover.Drawn(tool, x, y, x, y, if (tool.line) listOf(x, y) else emptyList(), if (tool.line) THICK.toPx() / wide() else 0f) }
                        while (true) {
                            val e = awaitPointerEvent()
                            if (e.changes.count { it.pressed } > 1) {
                                pinched = true; drawing = null
                                val old = zoom; zoom = (zoom * e.calculateZoom()).coerceIn(1f, 8f)
                                // What is between the fingers stays there.
                                val middle = e.calculateCentroid() - Offset(size.width / 2f, size.height / 2f)
                                val moved = middle - (middle - shift) * (zoom / old) + e.calculatePan()
                                val roomX = max(0f, wide() - size.width) / 2; val roomY = max(0f, high() - size.height) / 2
                                shift = Offset(moved.x.coerceIn(-roomX, roomX), moved.y.coerceIn(-roomY, roomY))
                                e.changes.forEach { if (it.positionChanged()) it.consume() }
                                continue
                            }
                            val c = e.changes.first()
                            if (!c.pressed) {
                                val new = drawing; drawing = null
                                if (new != null) { if (tool.line || new.right - new.left > 0.004f && new.bottom - new.top > 0.004f) s.cover(s.covered + new) }
                                else if (!pinched) {
                                    val p = at(start); val slack = 24.dp.toPx()
                                    fun Cover.hit(): Boolean {
                                        if (this is Cover.Drawn && this.tool.line) return line.chunked(2).any { (x, y) -> Offset((x - p.x) * wide(), (y - p.y) * high()).getDistance() < max(slack, thick * wide() / 2) }
                                        val mx = max(0f, slack / wide() - (right - left) / 2); val my = max(0f, slack / high() - (bottom - top) / 2)
                                        return p.x in left - mx..right + mx && p.y in top - my..bottom + my
                                    }
                                    // The smallest one under the finger, so a face inside a drawn cover can still be reached. While painting with
                                    // a brush, a short touch on what is already painted is one more dot and doesn't take it away.
                                    val under = (s.covered + s.found.map(Cover::Found)).distinct().filter { (it is Cover.Found || !tool.line) && it.hit() }.minByOrNull { (it.right - it.left) * (it.bottom - it.top) }
                                    if (under != null) toggle(under)
                                    else if (p.x in 0f..1f && p.y in 0f..1f) when {
                                        tool.line -> s.cover(s.covered + begin(p))
                                        tool == Tool.MASK -> (44.dp.toPx() / wide() to 52.dp.toPx() / high()).let { (dx, dy) -> s.cover(s.covered + Cover.Drawn(tool, p.x - dx, p.y - dy, p.x + dx, p.y + dy)) }
                                    }
                                }
                                break
                            }
                            if (pinched) continue
                            if (drawing != null || (c.position - start).getDistance() > viewConfiguration.touchSlop) {
                                val b = at(c.position); val x = b.x.coerceIn(0f, 1f); val y = b.y.coerceIn(0f, 1f)
                                val from = drawing ?: begin(at(start)); val a = at(start)
                                drawing = if (tool.line) from.to(x, y) else from.copy(left = min(a.x, x).coerceIn(0f, 1f), top = min(a.y, y).coerceIn(0f, 1f), right = max(a.x, x).coerceIn(0f, 1f), bottom = max(a.y, y).coerceIn(0f, 1f))
                                c.consume()
                            }
                        }
                    }
                },
            ) {
                drawContext.canvas.nativeCanvas.apply {
                    save(); translate(corner.x, corner.y); clipRect(0f, 0f, w, h)
                    drawBitmap(picture, null, android.graphics.RectF(0f, 0f, w, h), android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
                    // Blurs below the rest, as in the copy.
                    val new = drawing?.let { ready(listOf(it)) }.orEmpty()
                    Covers(emptyList(), faces, slot).draw(this, w, h, (done + new).sortedBy { it.fill != Fill.BLUR })
                    s.stamp?.let { Stamps.draw(this, w, h, it) }
                    restore()
                }
                // A plain cover looks like the card itself. In a copy for one use the person has to find what to show.
                if (s.stamp != null) for (f in s.covered.filterIsInstance<Cover.Found>()) {
                    val r = Covers.reach(f, w, h); val o = Offset(r.left, r.top) + corner; val size = Size(r.width(), r.height()); val round = CornerRadius(6.dp.toPx())
                    drawRoundRect(Color.White.copy(alpha = 0.9f), o, size, round, Stroke(3.dp.toPx())); drawRoundRect(Ink, o, size, round, Stroke(1.5.dp.toPx()))
                }
                for (f in open + listOfNotNull(drawing?.takeIf { !it.tool.line })) {
                    val r = Covers.reach(f, w, h); val o = Offset(r.left, r.top) + corner; val size = Size(r.width(), r.height()); val round = CornerRadius(10.dp.toPx())
                    drawRoundRect(Ink.copy(alpha = 0.6f), o, size, round, Stroke(5.dp.toPx()))
                    drawRoundRect(Color.White, o, size, round, Stroke(2.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(8.dp.toPx(), 5.dp.toPx()))))
                }
            }
        }
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).background(Ground).navigationBarsPadding().imePadding().padding(horizontal = 20.dp, vertical = 14.dp), Arrangement.spacedBy(12.dp)) {
            if (marking) { MarkForm(s.stamp, { marking = false }) { onMark(it); marking = false }; return@Column }
            Row(Modifier.fillMaxWidth().selectableGroup(), Arrangement.spacedBy(4.dp)) {
                for (t in Tool.entries) Column(
                    Modifier.weight(1f).heightIn(min = 56.dp).clip(RoundedCornerShape(16.dp)).background(if (t == tool) Ink else Color.Transparent).selectable(t == tool, role = Role.RadioButton) { tool = t }.padding(vertical = 6.dp),
                    Arrangement.Center, Alignment.CenterHorizontally,
                ) {
                    val color = if (t == tool) Color.White else Ink
                    Icon(t.glyph, 24.dp, color)
                    Text(t.label, fontSize = 13.sp, lineHeight = 17.sp, fontWeight = FontWeight.SemiBold, color = color, maxLines = 1)
                }
            }
            if (s.faces > 0) Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tr("Faces"), Modifier.padding(end = 12.dp), fontWeight = FontWeight.Bold)
                Choices(listOf(Fill.MASK to tr("Masks"), Fill.PLAIN to tr("Plain"), Fill.BLUR to tr("Blurred")), faces, onFaces)
            }
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(16.dp)).clickable(role = Role.Button) { marking = true }, Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                Icon(if (s.stamp != null) Glyph.CHECK else Glyph.PEN, 22.dp)
                Text(s.stamp?.let { tr("Only for {0}. Change", it.who) } ?: tr("Make it a copy for one use"), Modifier.weight(1f), fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Icon(Glyph.GO, 20.dp, Muted)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (open.isNotEmpty()) BigButton(tr("Cover all"), Modifier.weight(1f), light = true) { s.cover(s.covered + open) }
                else if (s.covered.isNotEmpty()) BigButton(tr("Uncover all"), Modifier.weight(1f), light = true) { s.cover(emptyList()) }
                BigButton(tr("Done"), Modifier.weight(1f), onClick = onDone)
            }
        }
    }
}

/** Asks who a copy is for. It is written across the whole picture, so it can't be passed off as made for something else. */
@Composable
private fun MarkForm(now: Stamp?, onCancel: () -> Unit, onMark: (Stamp?) -> Unit) {
    BackHandler(onBack = onCancel)
    var who by rememberSaveable { mutableStateOf(now?.who.orEmpty()) }
    var why by rememberSaveable { mutableStateOf(now?.why.orEmpty()) }
    Section(tr("A copy for one use"))
    Note(tr("For an ID, a payslip or anything you’re asked for once. Who it’s for goes across the picture, and the faces and writing Careta finds start covered."))
    Field(who, tr("Who is it for?"), tr("Who is it for?")) { who = it.take(Stamp.LONGEST) }
    Field(why, tr("What for? You can leave it empty"), tr("What for? You can leave it empty")) { why = it.take(Stamp.LONGEST) }
    Note(tr("On a Spanish ID, check that the support number, the CAN, the issuing team and the signature stay covered. You may have to draw a box over the signature."))
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (now != null) BigButton(tr("Remove the mark"), Modifier.weight(1f), light = true) { onMark(null) } else BigButton(tr("Cancel"), Modifier.weight(1f), light = true, onClick = onCancel)
        BigButton(tr("Mark the copy"), Modifier.weight(1f), enabled = who.isNotBlank()) { onMark(Stamp.of(who, why, LocalDate.now())) }
    }
}

/** The button on a photo that says what can be seen and opens [CoverScreen]. */
@Composable
fun CoverPill(s: Sights, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val seen = sightsText(s.faces, s.texts)
    val text = when {
        s.stamp != null -> tr("Only for {0}. Change", s.stamp!!.who)
        s.covered.isNotEmpty() -> tr("{0} covered. Change", s.covered.size)
        seen != null -> tr("Cover {0}", seen)
        s.looking -> tr("Looking for faces…")
        else -> tr("Cover sensitive parts")
    }
    Row(
        modifier.heightIn(min = 48.dp).clip(CircleShape).background(if (seen != null && s.covered.isEmpty() && s.stamp == null) Yellow else Color.White)
            .clickable(enabled = s.picture != null, role = Role.Button, onClick = onClick).padding(start = 14.dp, end = 18.dp),
        Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
    ) {
        Icon(if (s.covered.isNotEmpty() || s.stamp != null) Glyph.CHECK else Glyph.EYE, 22.dp)
        Text(text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
    }
}
