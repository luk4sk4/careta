package app.careta.ui

import app.careta.core.tr
import app.careta.media.Originals
import android.content.Context
import android.graphics.ImageDecoder
import android.graphics.drawable.Animatable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.util.LruCache
import android.util.Size
import android.widget.ImageView
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import app.careta.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

val Ink = Color(0xFF14213A)
val Ground = Color(0xFFEDF1F5)
val Muted = Color(0xFF4C5A72)
val Line = Color(0xFFCBD4DF)
val Yellow = Color(0xFFF7C02D)
val Blue = Color(0xFF2B5BD7)
val Coral = Color(0xFFF2654A)
val Green = Color(0xFF1A7A4F)
val Pink = Color(0xFFF5A3BE)
val Sky = Color(0xFFA9D3F2)
val Danger = Color(0xFFA32A12)
val Off = Color(0xFF7C899C)

val Gabarito = FontFamily(Font(R.font.gabarito_700, FontWeight.Bold), Font(R.font.gabarito_800, FontWeight.ExtraBold))
val Instrument = FontFamily(
    Font(R.font.instrument_400, FontWeight.Normal), Font(R.font.instrument_600, FontWeight.SemiBold), Font(R.font.instrument_700, FontWeight.Bold),
)

@Composable
fun CaretaTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = lightColorScheme(
        primary = Ink, onPrimary = Color.White, background = Ground, onBackground = Ink, surface = Ground, onSurface = Ink,
        onSurfaceVariant = Muted, outline = Off, error = Danger, surfaceContainerHigh = Color.White, surfaceContainerHighest = Color.White, surfaceContainerLow = Ground,
    ),
    typography = Typography().run {
        copy(bodyLarge = bodyLarge.copy(fontFamily = Instrument), bodySmall = bodySmall.copy(fontFamily = Instrument), bodyMedium = bodyMedium.copy(fontFamily = Instrument, fontSize = 16.sp, lineHeight = 22.sp))
    },
) {
    CompositionLocalProvider(
        LocalContentColor provides Ink,
        LocalTextStyle provides TextStyle(fontFamily = Instrument, fontSize = 16.sp, lineHeight = 22.sp, color = Ink),
        content = content,
    )
}

/** The twelve masks: a face, its colours and the colour behind it. */
class MaskLook(val back: Color, val face: Int, val eyes: Int, val mouth: Int, val detail: Int, val main: Color, val half: Color, val accent: Color) {
    val text get() = if (back == Green || back == Blue) Color.White else Ink
}

private val W = Color.White
val looks = listOf( // January first
    MaskLook(Sky, 1, 2, 2, 1, Coral, W, Yellow), MaskLook(Pink, 2, 3, 1, 2, Green, Yellow, W), MaskLook(Green, 1, 0, 2, 0, Yellow, W, Coral),
    MaskLook(Coral, 0, 1, 1, 3, Sky, W, Yellow), MaskLook(Blue, 2, 2, 0, 1, Pink, W, Yellow), MaskLook(W, 0, 3, 2, 2, Coral, Pink, Yellow),
    MaskLook(Yellow, 1, 1, 0, 2, Green, Sky, W), MaskLook(Sky, 2, 0, 1, 0, W, Coral, Blue), MaskLook(Pink, 0, 2, 0, 1, Blue, W, Yellow),
    MaskLook(Green, 2, 1, 2, 3, Pink, W, Coral), MaskLook(Coral, 1, 3, 1, 0, Yellow, W, Blue), MaskLook(Yellow, 0, 0, 0, 0, W, Blue, Coral),
)

private val faces = listOf(
    "M14 22 Q60 4 106 22 Q112 84 60 134 Q8 84 14 22Z", "M20 40 Q20 8 60 8 Q100 8 100 40 L100 84 Q100 132 60 132 Q20 132 20 84Z",
    "M12 10 L40 26 Q60 20 80 26 L108 10 Q116 90 60 132 Q4 90 12 10Z",
).map(::path)
private val halves = listOf(
    "M60 13 Q86 13 106 22 Q112 84 60 134Z", "M60 8 Q100 8 100 40 L100 84 Q100 132 60 132Z", "M60 23 Q70 23 80 26 L108 10 Q116 90 60 132Z",
).map(::path)
private val eyes = listOf(
    "M26 56 Q40 42 54 58 Q40 68 26 56Z M94 56 Q80 42 66 58 Q80 68 94 56Z",
    "M31 58 a10 10 0 1 0 20 0 a10 10 0 1 0 -20 0Z M69 58 a10 10 0 1 0 20 0 a10 10 0 1 0 -20 0Z",
    "M27 62 A13 13 0 0 1 53 62Z M67 62 A13 13 0 0 1 93 62Z", "M40 45 L52 58 L40 71 L28 58Z M80 45 L92 58 L80 71 L68 58Z",
).map(::path)
private val mouths = listOf(
    "M40 100 Q60 120 80 100 Q60 107 40 100Z", "M52 106 a8 8 0 1 0 16 0 a8 8 0 1 0 -16 0Z", "M43 104 L60 97 L77 104 L60 112Z",
).map(::path)
private val nose = path("M60 58 L68 86 L52 86Z")
private val gem = path("M60 22 L68 33 L60 44 L52 33Z")
private val cheeks = path("M26 84 a7 7 0 1 0 14 0 a7 7 0 1 0 -14 0Z M80 84 a7 7 0 1 0 14 0 a7 7 0 1 0 -14 0Z")

private fun path(d: String): Path = PathParser().parsePathString(d).toPath()

@Composable
fun Mask(slot: Int, width: Dp, modifier: Modifier = Modifier, grey: Boolean = false) {
    val look = looks[slot]
    fun c(color: Color) = if (!grey) color else (0.3f * color.red + 0.59f * color.green + 0.11f * color.blue).let { Color(it, it, it) }
    Canvas(modifier.size(width, width * 140 / 120)) {
        scale(size.width / 120f, pivot = androidx.compose.ui.geometry.Offset.Zero) {
            drawPath(faces[look.face], c(look.main))
            if (look.detail % 2 == 0) drawPath(halves[look.face], c(look.half))
            if (look.detail == 1 || look.detail == 2) drawPath(cheeks, c(look.accent))
            if (look.detail == 0 || look.detail == 3) drawPath(gem, c(look.accent))
            drawPath(eyes[look.eyes], Ink); drawPath(nose, c(look.accent)); drawPath(mouths[look.mouth], Ink)
        }
    }
}

/** The same mask on a picture that will be saved. [width] is in pixels and the middle is at [x], [y]. */
fun paintMask(canvas: android.graphics.Canvas, slot: Int, x: Float, y: Float, width: Float) {
    val look = looks[slot]; val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    canvas.save(); canvas.translate(x - width / 2, y - width * 70 / 120); canvas.scale(width / 120, width / 120)
    fun draw(p: Path, c: Color) { paint.color = c.toArgb(); canvas.drawPath(p.asAndroidPath(), paint) }
    draw(faces[look.face], look.main)
    if (look.detail % 2 == 0) draw(halves[look.face], look.half)
    if (look.detail == 1 || look.detail == 2) draw(cheeks, look.accent)
    if (look.detail == 0 || look.detail == 3) draw(gem, look.accent)
    draw(eyes[look.eyes], Ink); draw(nose, look.accent); draw(mouths[look.mouth], Ink)
    canvas.restore()
}

enum class Glyph(d: String) {
    HOME("M4 11 L12 4 L20 11 V20 H4Z"), MASK("M5 5 Q12 2 19 5 Q20 15 12 21 Q4 15 5 5Z M8.5 10h2 M13.5 10h2"),
    PHOTOS("M4 5h16v14H4z M4 16l5-5 4 4 3-3 4 4"), BACK("M15 5 L8 12 L15 19"), TUNE("M4 7h10 M18 7h2 M4 17h2 M10 17h10 M16 5v4 M8 15v4"),
    CHECK("M5 12.5 L10 17.5 L19 7"), GO("M9 5 L16 12 L9 19"), SEARCH("M10.5 4a6.5 6.5 0 1 0 0 13a6.5 6.5 0 1 0 0-13 M15.5 15.5 L20 20"),
    CLOSE("M6 6 L18 18 M18 6 L6 18"), WARN("M12 4 L21 20 H3Z M12 10v4 M12 17v.5"), SWAP("M5 8h14l-3-3 M19 16H5l3 3"),
    PIN("M12 21 Q5 13 5 9.5 a7 7 0 0 1 14 0 Q19 13 12 21Z M12 7.5v4"), PHONE("M7 3h10v18H7z M11 18h2"),
    CLOCK("M12 4a8 8 0 1 0 0 16a8 8 0 1 0 0-16 M12 8v4l3 2"), CROP("M7 3v14h14 M3 7h14v14"), PEN("M4 20l1-5L16 4l4 4L9 19z"), MIC("M12 3a3 3 0 0 0-3 3v5a3 3 0 0 0 6 0V6a3 3 0 0 0-3-3z M5.5 11a6.5 6.5 0 0 0 13 0 M12 17.5V21"),
    FILE("M6 3h8l5 5v13H6z M14 3v5h5 M9 13h7 M9 17h5"), EYE("M2.5 12 Q12 2 21.5 12 Q12 22 2.5 12Z M12 9.5a2.5 2.5 0 1 0 0 5a2.5 2.5 0 1 0 0-5"),
    PLAY("M8 5 L19 12 L8 19Z"), SAVE("M12 4v11 M7.5 11 L12 15.5 L16.5 11 M5 20h14"),
    UNDO("M9 5 L4.5 9.5 L9 14 M5 9.5h9a5 5 0 0 1 0 10h-4"), REDO("M15 5 L19.5 9.5 L15 14 M19 9.5h-9a5 5 0 0 0 0 10h4"),
    BOX("M4 6h16v12H4z"), OVAL("M12 5.5c5 0 8.5 3 8.5 6.5s-3.5 6.5-8.5 6.5s-8.5-3-8.5-6.5s3.5-6.5 8.5-6.5z"),
    BRUSH("M3.5 17 C7 4 10.5 6 11 11 S14 20 20.5 7"), BLUR("M12 3.5 C16.5 9 18.5 12 18.5 14.5 a6.5 6.5 0 0 1-13 0 C5.5 12 7.5 9 12 3.5Z"),
    PERSON("M12 4a4 4 0 1 0 0 8a4 4 0 1 0 0-8 M4.5 20.5 Q5 15 12 15 Q19 15 19.5 20.5"), PLUS("M12 5v14 M5 12h14"), INFO("M12 4a8 8 0 1 0 0 16a8 8 0 1 0 0-16 M12 11v5 M12 8v.5");

    val path by lazy { path(d) }
}

@Composable
fun Icon(glyph: Glyph, size: Dp = 24.dp, color: Color = LocalContentColor.current, modifier: Modifier = Modifier) = Canvas(modifier.size(size)) {
    scale(this.size.width / 24f, pivot = androidx.compose.ui.geometry.Offset.Zero) {
        drawPath(glyph.path, color, style = Stroke(2f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/** With [least], it stays on one line and gets smaller to fit, down to that size. */
@Composable
fun Title(text: String, size: TextUnit, modifier: Modifier = Modifier, weight: FontWeight = FontWeight.ExtraBold, color: Color = LocalContentColor.current, least: TextUnit? = null) = Text(
    text, modifier.semantics { heading() }, fontFamily = Gabarito, fontSize = size, lineHeight = size * 1.05f, fontWeight = weight, color = color,
    autoSize = least?.let { TextAutoSize.StepBased(it, size, 1.sp) }, maxLines = if (least == null) Int.MAX_VALUE else 1,
)

@Composable
fun Section(text: String, modifier: Modifier = Modifier) = Title(text, 20.sp, modifier, FontWeight.Bold)

@Composable
fun Note(text: String, modifier: Modifier = Modifier, align: TextAlign? = null) =
    Text(text, modifier, fontSize = 15.sp, lineHeight = 21.sp, color = Muted, textAlign = align)

@Composable
fun IconButton(glyph: Glyph, label: String, back: Color = Color.Transparent, color: Color = LocalContentColor.current, enabled: Boolean = true, onClick: () -> Unit) = Box(
    Modifier.size(48.dp).clip(CircleShape).background(back).clickable(enabled, role = Role.Button, onClick = onClick).semantics { contentDescription = label },
    Alignment.Center,
) { Icon(glyph, color = if (enabled) color else color.copy(alpha = 0.35f)) }

@Composable
fun Bar(title: String, onBack: () -> Unit, end: @Composable () -> Unit = {}) = Row(
    Modifier.fillMaxWidth().statusBarsPadding().padding(start = 8.dp, end = 20.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically,
) {
    IconButton(Glyph.BACK, tr("Back"), onClick = onBack)
    Title(title, 28.sp, Modifier.weight(1f), FontWeight.Bold)
    end()
}

@Composable
fun BigButton(text: String, modifier: Modifier = Modifier, light: Boolean = false, color: Color = if (light) Ink else Color.White, back: Color = if (light) Color.White else Ink, enabled: Boolean = true, onClick: () -> Unit) = Box(
    modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(28.dp)).background(if (enabled) back else Off)
        .clickable(enabled, role = Role.Button, onClick = onClick).padding(horizontal = 20.dp, vertical = 14.dp),
    Alignment.Center,
) { Text(text, color = if (enabled) color else Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center) }

@Composable
fun SmallButton(text: String, modifier: Modifier = Modifier, glyph: Glyph? = null, light: Boolean = false, onClick: () -> Unit) = Row(
    modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).background(if (light) Color.White else Ink)
        .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 18.dp),
    Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
) {
    val color = if (light) Ink else Color.White
    if (glyph != null) Icon(glyph, 20.dp, color)
    Text(text, color = color, fontSize = 15.sp, fontWeight = FontWeight.Bold)
}

@Composable
fun TextButton(text: String, onClick: () -> Unit) = TextButton(text, Blue, onClick)

@Composable
fun TextButton(text: String, color: Color, onClick: () -> Unit) = Box(
    Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 6.dp), Alignment.Center,
) { Text(text, color = color, fontSize = 15.sp, fontWeight = FontWeight.Bold) }

@Composable
fun Switch(on: Boolean, back: Color = Green, knob: Color = Color.White) {
    val x by animateDpAsState(if (on) 30.dp else 4.dp, label = "switch")
    Box(Modifier.size(60.dp, 34.dp).clip(CircleShape).background(if (on) back else Off)) {
        Box(Modifier.offset(x, 4.dp).size(26.dp).background(if (on) knob else Color.White, CircleShape))
    }
}

/** A row with a title and note, and a [glyph] before them. Pass [onToggle] for a switch, [onClick] for a link, or [end] for anything else. */
@Composable
fun Item(
    title: String, note: String, modifier: Modifier = Modifier, checked: Boolean? = null, onToggle: (Boolean) -> Unit = {},
    onClick: (() -> Unit)? = null, line: Boolean = true, glyph: Glyph? = null, end: @Composable (() -> Unit)? = null,
) = Column(modifier) {
    val action = when {
        checked != null -> Modifier.toggleable(checked, role = Role.Switch, onValueChange = onToggle)
        onClick != null -> Modifier.clickable(role = Role.Button, onClick = onClick)
        else -> Modifier
    }
    Row(action.fillMaxWidth().heightIn(min = 56.dp).padding(vertical = 10.dp), Arrangement.spacedBy(if (glyph == null) 12.dp else 16.dp), Alignment.CenterVertically) {
        if (glyph != null) Icon(glyph, 26.dp)
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Text(note, fontSize = 14.sp, lineHeight = 19.sp, color = Muted)
        }
        if (checked != null) Switch(checked) else if (end != null) end() else if (onClick != null) Icon(Glyph.GO, 22.dp, Muted)
    }
    if (line) HorizontalDivider(color = Line)
}

@Composable
fun <T> Choices(options: List<Pair<T, String>>, chosen: T, onChoose: (T) -> Unit) = Row(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Color(0xFFDCE3EB)).padding(4.dp).selectableGroup(), Arrangement.spacedBy(4.dp),
) {
    for ((value, label) in options) Box(
        Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(22.dp)).background(if (value == chosen) Color.White else Color.Transparent)
            .selectable(value == chosen, role = Role.RadioButton) { onChoose(value) },
        Alignment.Center,
    ) { Text(label, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) }
}

@Composable
fun Field(value: String, label: String, hint: String = "", modifier: Modifier = Modifier, numbers: Boolean = false, lines: Int = 1, onChange: (String) -> Unit) = OutlinedTextField(
    value, onChange, modifier.fillMaxWidth().semantics { contentDescription = label }, singleLine = lines == 1, minLines = lines, maxLines = lines * 2, keyboardOptions = if (numbers) KeyboardOptions(keyboardType = KeyboardType.Number) else KeyboardOptions.Default,
    placeholder = { Text(hint, color = Muted) }, shape = RoundedCornerShape(16.dp), textStyle = TextStyle(fontFamily = Instrument, fontSize = 16.sp),
)

/** A pill naming an identity, or "Nothing" for no metadata. */
@Composable
fun WhoPill(slot: Int?, name: String) = Row(
    Modifier.heightIn(min = 44.dp).clip(CircleShape).background(slot?.let { looks[it].back } ?: Color.White).padding(start = 8.dp, end = 14.dp),
    Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
) {
    if (slot != null) Mask(slot, 24.dp) else Icon(Glyph.CLOSE, 20.dp)
    Text(name, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = slot?.let { looks[it].text } ?: Ink)
}

private val thumbs = object : LruCache<String, ImageBitmap>(48 * 1024 * 1024) {
    override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
}

/** Replaced in tests, where there is no photo collection. */
var loadThumb: (Context, Uri, Int) -> ImageBitmap? = { context, uri, side ->
    runCatching { if (Originals(context).showable(uri)) context.contentResolver.loadThumbnail(uri, Size(side, side), null).asImageBitmap() else null }.getOrNull()
}

@Composable
fun Photo(uri: Uri?, modifier: Modifier, description: String?, side: Int = 384) {
    val context = LocalContext.current
    val key = "$uri@$side"
    val picture by produceState(thumbs[key], key) {
        value = thumbs[key] // when this place in a row gets another photo, the last one mustn't stay
        if (uri != null && value == null) value = withContext(Dispatchers.IO) { loadThumb(context, uri, side) }?.also { thumbs.put(key, it) }
    }
    val p = picture
    if (p != null) Image(p, description, modifier, contentScale = ContentScale.Crop) else Box(modifier.background(Line))
}

/** A GIF or another picture that moves, playing. Shows nothing until it can. */
@Composable
fun Playing(uri: Uri, modifier: Modifier) {
    val context = LocalContext.current
    val film by produceState<Drawable?>(null, uri) {
        value = withContext(Dispatchers.IO) { runCatching { ImageDecoder.decodeDrawable(ImageDecoder.createSource(context.contentResolver, uri)) }.getOrNull() }
    }
    AndroidView({ ImageView(it).apply { scaleType = ImageView.ScaleType.CENTER_CROP } }, modifier) { v -> v.setImageDrawable(film); (film as? Animatable)?.start() }
}

@Composable
fun Card(back: Color, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(back).padding(18.dp), content = content)

/** What to call [all] things when [videos] of them are videos. */
fun things(all: Int, videos: Int): String {
    val one = when (videos) { 0 -> "photo"; all -> "video"; else -> "file" }
    return if (all == 1) one else tr("{0}s", one)
}

/** Marks a picture that stands for a video. */
@Composable
fun VideoMark(modifier: Modifier = Modifier) = Box(modifier.size(34.dp).background(Ink.copy(alpha = 0.78f), CircleShape), Alignment.Center) { Icon(Glyph.PLAY, 20.dp, Color.White) }

/** Light clock and battery while a dark screen is open. */
@Composable
fun LightBars() {
    val window = LocalActivity.current?.window ?: return
    DisposableEffect(window) {
        val bars = WindowCompat.getInsetsController(window, window.decorView); val before = bars.isAppearanceLightStatusBars
        bars.isAppearanceLightStatusBars = false
        onDispose { bars.isAppearanceLightStatusBars = before }
    }
}

fun Modifier.ring(on: Boolean, radius: Dp) = if (on) border(3.dp, Ink, RoundedCornerShape(radius)).padding(6.dp) else padding(6.dp)
