package app.careta.ui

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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.careta.core.Sight
import app.careta.core.Spot
import app.careta.core.Stamp
import app.careta.core.listed
import app.careta.core.tr
import app.careta.media.Cover
import app.careta.media.Covers
import app.careta.media.Fill
import app.careta.media.Looker
import app.careta.media.Processor
import app.careta.media.Stamps
import app.careta.media.Tool
import java.time.LocalDate
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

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
    /** Everything found has to be covered as soon as the search ends. */
    var hideAll = false
        private set

    /** As it was before Careta was closed. */
    fun bringBack(covers: List<Cover>, mark: Stamp?, all: Boolean) { covered = covers; stamp = mark; hideAll = all }

    /** Marking a copy for one use first covers everything the app finds, also what it is still looking for: what stays in sight is then a choice. */
    fun mark(next: Stamp?) { if (stamp == null && next != null) hideAll = true; stamp = next; if (!looking) hideFound() }
    private fun hideFound() { if (hideAll) { hideAll = false; cover((covered + found.map(Cover::Found)).distinct()) } }

    /** The person is on this photo or next to it. A picture takes several megabytes, so the others don't keep theirs. */
    private var near = true

    suspend fun look(context: Context, uri: Uri) {
        withContext(Dispatchers.Default) {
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
        }
        looking = false
        hideFound()
        if (!near) picture = null
    }

    fun rest() { near = false; if (!looking) picture = null }

    suspend fun show(context: Context, uri: Uri) {
        near = true
        if (picture == null && !looking && !failed) picture = withContext(Dispatchers.Default) { loadUpright(context, uri) }.takeIf { near }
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
    val p = LocalPalette.current
    val picture = s.picture
    if (picture == null) {
        // A photo that can't be opened has nothing to cover. Whoever tries to share it is told why.
        LaunchedEffect(s.looking) { if (!s.looking) onDone() }
        Box(Modifier.fillMaxSize().background(p.deep), Alignment.Center) { Text(tr("Opening the photo…")) }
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

    Column(Modifier.fillMaxSize().background(p.deep).statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(Glyph.CLOSE, tr("Close"), onClick = onDone); Spacer(Modifier.weight(1f))
            if (s.stamp == null) IconButton(Glyph.PERSON, tr("Mark who it’s for (ID, payslip)")) { marking = true }
            IconButton(Glyph.UNDO, tr("Undo"), enabled = s.canUndo, onClick = s::undo); IconButton(Glyph.REDO, tr("Redo the change"), enabled = s.canRedo, onClick = s::redo)
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
            val area = Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
            val fit = min(area.width / picture.width, area.height / picture.height)
            val w = picture.width * fit * zoom; val h = picture.height * fit * zoom
            val corner = Offset((area.width - w) / 2, (area.height - h) / 2) + shift
            val at by rememberUpdatedState { p: Offset -> Offset((p.x - corner.x) / w, (p.y - corner.y) / h) }
            val scale by rememberUpdatedState(fit)
            Canvas(
                Modifier.fillMaxSize().semantics {
                    contentDescription = tr("The photo, with {0} covered and {1} more found", s.covered.size, open.size)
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
            // For whoever uses a screen reader, each thing found is where it is, and can be touched there. Fingers go through to the photo.
            s.found.map(Cover::Found).forEachIndexed { i, f ->
                val r = Covers.reach(f, w, h); val face = f.spot.kind == Sight.FACE
                Box(
                    Modifier.offset { IntOffset((r.left + corner.x).roundToInt(), (r.top + corner.y).roundToInt()) }.size(with(LocalDensity.current) { DpSize(r.width().toDp(), r.height().toDp()) }).semantics {
                        role = Role.Button
                        contentDescription = if (f in s.covered) { if (face) tr("Uncover face {0}", i + 1) else tr("Uncover text {0}", i + 1) } else if (face) tr("Cover face {0}", i + 1) else tr("Cover text {0}", i + 1)
                        onClick { toggle(f); true }
                    },
                )
            }
        }
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 22.dp), Arrangement.spacedBy(14.dp)) {
            val blurred = faces == Fill.BLUR && s.covered.any { it is Cover.Found && it.spot.kind == Sight.FACE }
            when {
                s.keepsMoving -> tr("It moves. Covered, only its first moment stays.")
                // Done before this ends, whatever it finds later goes out.
                s.looking -> tr("Looking for faces and writing…")
                tool == Tool.BLUR || blurred -> tr("For names and numbers, a box is safer.")
                s.stamp != null && s.covered.any { it is Cover.Found } -> tr("Tap what they ask you for to show it")
                s.found.isEmpty() && s.covered.isEmpty() -> tr("Draw over what you want to hide")
                else -> null
            }?.let { Text(it, Modifier.fillMaxWidth(), fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center) }
            Row(Modifier.fillMaxWidth().selectableGroup(), Arrangement.SpaceBetween) {
                for (t in Tool.entries) {
                    val color = if (t == tool) p.lit else Color.White
                    Column(Modifier.weight(1f).heightIn(min = 60.dp).clip(RoundedCornerShape(16.dp)).selectable(t == tool, role = Role.RadioButton) { tool = t }, Arrangement.spacedBy(3.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
                        Icon(t.glyph, 26.dp, color)
                        Text(t.label, color = if (t == tool) p.lit else p.soft, lineHeight = 17.sp, fontWeight = if (t == tool) FontWeight.Bold else FontWeight.Normal, maxLines = 1, autoSize = TextAutoSize.StepBased(8.sp, 13.sp, .5.sp))
                    }
                }
            }
            if (s.stamp == null && s.covered.any { it is Cover.Found && it.spot.kind == Sight.FACE }) Segments(listOf(Fill.MASK to tr("With a mask"), Fill.PLAIN to tr("Plain"), Fill.BLUR to tr("Blurred")), faces, quiet = true, onFaces)
            Buttons {
                val half = Modifier.weight(1f).fillMaxHeight(); val seen = sightsText(open.count { it.spot.kind == Sight.FACE }, open.count { it.spot.kind == Sight.TEXT })
                when {
                    s.stamp != null -> { Quiet(tr("Change"), half) { marking = true }; Primary(tr("Done"), half, onClick = onDone) }
                    seen != null -> { Quiet(tr("Done"), half, onClick = onDone); Primary(tr("Cover {0}", seen), half) { s.cover(s.covered + open) } }
                    s.covered.isNotEmpty() -> { Quiet(tr("Uncover"), half) { s.cover(emptyList()) }; Primary(tr("Done"), half, onClick = onDone) }
                    else -> Primary(tr("Done"), half, onClick = onDone)
                }
            }
        }
    }
    // Whoever came only to say who it's for, and doesn't, goes back to where they were.
    if (marking) Mark(s.stamp, { marking = false; if (mark && s.stamp == null && s.covered.isEmpty()) onDone() }) { onMark(it); marking = false }
}

/** Asks who a copy is for. It is written across the whole picture, so it can't be passed off as made for something else. */
@Composable
private fun Mark(now: Stamp?, onClose: () -> Unit, onMark: (Stamp?) -> Unit) = Sheet(tr("Who is it for?"), onClose) { hide ->
    var who by rememberSaveable { mutableStateOf(now?.who.orEmpty()) }; var why by rememberSaveable { mutableStateOf(now?.why.orEmpty()) }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(top = 4.dp), Arrangement.spacedBy(16.dp)) {
        Entry(who, tr("Who asks for it")) { who = it.take(Stamp.LONGEST) }
        Entry(why, tr("What for")) { why = it.take(Stamp.LONGEST) }
        Text(tr("Cover the signature and the CAN too."))
        Buttons {
            if (now != null) Quiet(tr("Remove the mark"), Modifier.weight(1f).fillMaxHeight()) { hide { onMark(null) } }
            Primary(tr("Mark"), Modifier.weight(1f).fillMaxHeight(), enabled = who.isNotBlank()) { hide { onMark(Stamp.of(who, why, LocalDate.now())) } }
        }
    }
}

/** The button on a photo that says what can be seen and opens [CoverScreen]. */
@Composable
fun CoverPill(s: Sights, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val more = s.found.count { Cover.Found(it) !in s.covered }
    val seen = sightsText(s.faces, s.texts); val p = LocalPalette.current; val done = s.covered.isNotEmpty() || s.stamp != null
    Row(
        modifier.heightIn(min = 48.dp).clip(CircleShape).background(p.deep).clickable(enabled = enabled && s.picture != null, role = Role.Button, onClick = onClick).padding(start = 14.dp, end = 18.dp),
        Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
    ) {
        Icon(if (done) Glyph.CHECK else Glyph.EYE, 22.dp, if (done) p.lit else Color.White)
        Text(s.stamp?.let { tr("Only for {0}", it.who) } ?: if (s.covered.isNotEmpty()) tr("{0} covered", s.covered.size) + (if (s.looking) " · " + tr("Looking…") else if (more > 0) " · " + tr("{0} in sight", more) else "") else if (seen != null) tr("Cover {0}", seen) else if (s.looking) tr("Looking…") else tr("Cover"), fontSize = 15.sp, fontWeight = FontWeight.Bold)
    }
}
