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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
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
import app.careta.media.Covers
import app.careta.media.Looker
import app.careta.media.Processor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min

/** Replaced in tests, where there is no photo to look at. */
var loadUpright: (Context, Uri) -> Bitmap? = { context, uri -> runCatching { Processor(context).upright(uri, Looker.PREVIEW) }.getOrNull() }
var findSpots: (Context, Bitmap, () -> Unit, (List<Spot>) -> Unit) -> List<Spot> = { context, b, check, onFound -> Looker(context).look(b, check, onFound) }

/** What is known about what one photo shows, and what the person decided to hide. */
class Sights {
    var picture by mutableStateOf<Bitmap?>(null)
    var found by mutableStateOf<List<Spot>>(emptyList())
    var covered by mutableStateOf<List<Spot>>(emptyList())
    var looking by mutableStateOf(true)
    /** The search failed, which is not the same as finding nothing. */
    var failed by mutableStateOf(false)
    val faces get() = found.count { it.kind == Sight.FACE }
    val texts get() = found.count { it.kind == Sight.TEXT }

    suspend fun look(context: Context, uri: Uri) = withContext(Dispatchers.Default) {
        val scope: CoroutineScope = this
        try {
            val b = loadUpright(context, uri) ?: throw IllegalStateException("No picture")
            picture = b
            found = findSpots(context, b, { scope.ensureActive() }) { found = it }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) { // also when memory runs out: the photo can still be shared
            failed = true
        }
        looking = false
    }
}

/** "3 faces and 1 text", or null when there is nothing. */
fun sightsText(faces: Int, texts: Int): String? = listed(listOfNotNull(
    if (faces == 0) null else if (faces == 1) tr("1 face") else tr("{0} faces", faces), if (texts == 0) null else if (texts == 1) tr("1 text") else tr("{0} texts", texts),
)).ifEmpty { null }

/** A photo with its covers on, for a preview. */
@Composable
fun covered(s: Sights, mask: Int?): ImageBitmap? {
    val b = s.picture ?: return null
    return remember(b, s.covered, mask) {
        if (s.covered.isEmpty()) b.asImageBitmap()
        else b.copy(Bitmap.Config.ARGB_8888, true).also { Covers(s.covered, mask).paint(it, 1) }.asImageBitmap()
    }
}

/**
 * Where the person decides what to hide: a tap covers or uncovers, a finger draws a new cover, and two fingers zoom.
 * [slot] is the mask to put on faces.
 */
@Composable
fun CoverScreen(s: Sights, slot: Int, masks: Boolean, onMasks: (Boolean) -> Unit, onDone: () -> Unit) {
    val picture = s.picture ?: return
    BackHandler(onBack = onDone)
    LightBars()
    val image = remember(picture) { picture.asImageBitmap() }
    var zoom by remember { mutableFloatStateOf(1f) }
    var shift by remember { mutableStateOf(Offset.Zero) }
    var drawing by remember { mutableStateOf<Spot?>(null) }
    val open = s.found.filter { f -> f !in s.covered }
    fun toggle(spot: Spot) { s.covered = if (spot in s.covered) s.covered - spot else s.covered + spot }

    Column(Modifier.fillMaxSize().background(Ink).statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Title(tr("Cover"), 28.sp, weight = FontWeight.Bold, color = Color.White)
                Text(
                    when {
                        s.looking && s.found.isEmpty() -> tr("Looking for faces and writing…")
                        s.found.isEmpty() -> tr("Draw with a finger over what you want to hide")
                        else -> tr("Tap to cover. Draw over anything else.")
                    }, color = Color.White, fontSize = 15.sp, lineHeight = 20.sp,
                )
            }
        }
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
                    customActions = s.found.mapIndexed { i, f ->
                        CustomAccessibilityAction(if (f in s.covered) { if (f.kind == Sight.FACE) tr("Uncover face {0}", i + 1) else tr("Uncover text {0}", i + 1) } else if (f.kind == Sight.FACE) tr("Cover face {0}", i + 1) else tr("Cover text {0}", i + 1)) { toggle(f); true }
                    }
                }.pointerInput(picture) {
                    awaitEachGesture {
                        val start = awaitFirstDown().position
                        var pinched = false
                        while (true) {
                            val e = awaitPointerEvent()
                            if (e.changes.count { it.pressed } > 1) {
                                pinched = true; drawing = null
                                val old = zoom; zoom = (zoom * e.calculateZoom()).coerceIn(1f, 8f)
                                // What is between the fingers stays there.
                                val middle = e.calculateCentroid() - Offset(size.width / 2f, size.height / 2f)
                                val moved = middle - (middle - shift) * (zoom / old) + e.calculatePan()
                                val roomX = max(0f, picture.width * scale * zoom - size.width) / 2; val roomY = max(0f, picture.height * scale * zoom - size.height) / 2
                                shift = Offset(moved.x.coerceIn(-roomX, roomX), moved.y.coerceIn(-roomY, roomY))
                                e.changes.forEach { if (it.positionChanged()) it.consume() }
                                continue
                            }
                            val c = e.changes.first()
                            if (!c.pressed) {
                                val spot = drawing; drawing = null
                                if (spot != null) { if (spot.width > 0.004f && spot.height > 0.004f) s.covered += spot }
                                else if (!pinched) {
                                    val p = at(start); val slack = 24.dp.toPx()
                                    fun Spot.hit(): Boolean { val mx = max(0f, slack / (picture.width * scale * zoom) - width / 2); val my = max(0f, slack / (picture.height * scale * zoom) - height / 2); return p.x in left - mx..right + mx && p.y in top - my..bottom + my }
                                    // The smallest one under the finger, so a face inside a drawn cover can still be reached.
                                    (s.covered + s.found).distinct().filter { it.hit() }.minByOrNull { it.width * it.height }?.let(::toggle)
                                }
                                break
                            }
                            if (pinched) continue
                            if (drawing != null || (c.position - start).getDistance() > viewConfiguration.touchSlop) {
                                val a = at(start); val b = at(c.position)
                                drawing = Spot(Sight.TEXT, min(a.x, b.x).coerceIn(0f, 1f), min(a.y, b.y).coerceIn(0f, 1f), max(a.x, b.x).coerceIn(0f, 1f), max(a.y, b.y).coerceIn(0f, 1f))
                                c.consume()
                            }
                        }
                    }
                },
            ) {
                drawContext.canvas.nativeCanvas.apply {
                    save(); translate(corner.x, corner.y)
                    drawBitmap(picture, null, android.graphics.RectF(0f, 0f, w, h), android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
                    Covers(s.covered + listOfNotNull(drawing), slot.takeIf { masks }).draw(this, w, h) { x, y ->
                        picture.getPixel((x / w * picture.width).toInt().coerceIn(0, picture.width - 1), (y / h * picture.height).toInt().coerceIn(0, picture.height - 1))
                    }
                    restore()
                }
                for (f in open + listOfNotNull(drawing)) {
                    val r = Covers.reach(f, w, h); val o = Offset(r.left, r.top) + corner; val size = Size(r.width(), r.height()); val round = CornerRadius(10.dp.toPx())
                    drawRoundRect(Ink.copy(alpha = 0.6f), o, size, round, Stroke(5.dp.toPx()))
                    drawRoundRect(Color.White, o, size, round, Stroke(2.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(8.dp.toPx(), 5.dp.toPx()))))
                }
            }
        }
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).background(Ground).navigationBarsPadding().padding(20.dp), Arrangement.spacedBy(12.dp)) {
            if (s.found.any { it.kind == Sight.FACE }) Choices(listOf(true to tr("Masks"), false to tr("Plain shapes")), masks, onMasks)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (open.isNotEmpty()) BigButton(tr("Cover all"), Modifier.weight(1f), light = true) { s.covered += open }
                else if (s.covered.isNotEmpty()) BigButton(tr("Uncover all"), Modifier.weight(1f), light = true) { s.covered = emptyList() }
                BigButton(tr("Done"), Modifier.weight(1f), onClick = onDone)
            }
        }
    }
}

/** The button on a photo that says what can be seen and opens [CoverScreen]. */
@Composable
fun CoverPill(s: Sights, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val seen = sightsText(s.faces, s.texts)
    val text = when {
        s.covered.isNotEmpty() -> tr("{0} covered. Change", s.covered.size)
        seen != null -> tr("Cover {0}", seen)
        s.looking -> tr("Looking for faces…")
        else -> tr("Cover something")
    }
    Row(
        modifier.heightIn(min = 48.dp).clip(CircleShape).background(if (seen != null && s.covered.isEmpty()) Yellow else Color.White)
            .clickable(enabled = s.picture != null, role = Role.Button, onClick = onClick).padding(start = 14.dp, end = 18.dp),
        Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
    ) {
        Icon(if (s.covered.isNotEmpty()) Glyph.CHECK else Glyph.EYE, 22.dp)
        Text(text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
    }
}
