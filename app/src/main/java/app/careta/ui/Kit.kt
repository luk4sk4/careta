package app.careta.ui

import android.content.Context
import android.graphics.ImageDecoder
import android.graphics.drawable.Animatable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.util.LruCache
import android.util.Size
import android.widget.ImageView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import app.careta.R
import app.careta.core.tr
import app.careta.media.Originals
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

val Ink = Color(0xFF14213A)
val Coral = Color(0xFFF2654A)

/** For names and titles, always in its heaviest weight. */
val Platypi = FontFamily(Font(R.font.platypi_800, FontWeight.ExtraBold))
/** For everything to read. */
val Host = FontFamily(Font(R.font.host_400, FontWeight.Normal), Font(R.font.host_600, FontWeight.SemiBold), Font(R.font.host_700, FontWeight.Bold))

private fun path(d: String): Path = PathParser().parsePathString(d).toPath()

enum class Glyph(d: String) {
    HOME("M4 11 L12 4 L20 11 V20 H4Z"), MASK("M5 5 Q12 2 19 5 Q20 15 12 21 Q4 15 5 5Z M8.5 10h2 M13.5 10h2"),
    PHOTOS("M4 5h16v14H4z M4 16l5-5 4 4 3-3 4 4"), BACK("M15 5 L8 12 L15 19"), TUNE("M4 7h10 M18 7h2 M4 17h2 M10 17h10 M16 5v4 M8 15v4"),
    CHECK("M5 12.5 L10 17.5 L19 7"), GO("M9 5 L16 12 L9 19"), SEARCH("M10.5 4a6.5 6.5 0 1 0 0 13a6.5 6.5 0 1 0 0-13 M15.5 15.5 L20 20"),
    CLOSE("M6 6 L18 18 M18 6 L6 18"), WARN("M12 4 L21 20 H3Z M12 10v4 M12 17v.5"), SWAP("M5 8h14l-3-3 M19 16H5l3 3"),
    PIN("M12 21 Q5 13 5 9.5 a7 7 0 0 1 14 0 Q19 13 12 21Z M12 7.5v4"), PHONE("M7 3h10v18H7z M11 18h2"),
    CLOCK("M12 4a8 8 0 1 0 0 16a8 8 0 1 0 0-16 M12 8v4l3 2"), CROP("M7 3v14h14 M3 7h14v14"), PEN("M4 20l1-5L16 4l4 4L9 19z"), MIC("M12 3a3 3 0 0 0-3 3v5a3 3 0 0 0 6 0V6a3 3 0 0 0-3-3z M5.5 11a6.5 6.5 0 0 0 13 0 M12 17.5V21"),
    FILE("M6 3h8l5 5v13H6z M14 3v5h5 M9 13h7 M9 17h5"), EYE("M2.5 12 Q12 2 21.5 12 Q12 22 2.5 12Z M12 9.5a2.5 2.5 0 1 0 0 5a2.5 2.5 0 1 0 0-5"),
    PLAY("M8 5 L19 12 L8 19Z"), STOP("M7 7h10v10H7z"), SAVE("M12 4v11 M7.5 11 L12 15.5 L16.5 11 M5 20h14"),
    AGAIN("M19 12a7 7 0 1 1-2.2-5.1 M19.5 3.5v4.5h-4.5"), UNDO("M9 5 L4.5 9.5 L9 14 M5 9.5h9a5 5 0 0 1 0 10h-4"), REDO("M15 5 L19.5 9.5 L15 14 M19 9.5h-9a5 5 0 0 0 0 10h4"),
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
fun Title(text: String, size: TextUnit, modifier: Modifier = Modifier, color: Color = LocalContentColor.current, least: TextUnit? = null, align: TextAlign? = null) = Text(
    text, modifier.semantics { heading() }, fontFamily = Platypi, fontSize = size, lineHeight = size * 1.06f, fontWeight = FontWeight.ExtraBold, color = color, letterSpacing = if (size.value > 24) (-0.025).em else (-0.012).em,
    textAlign = align, autoSize = least?.let { TextAutoSize.StepBased(it, size, 1.sp) }, maxLines = if (least == null) Int.MAX_VALUE else 1,
)

@Composable
fun IconButton(glyph: Glyph, label: String, back: Color = Color.Transparent, color: Color = LocalContentColor.current, enabled: Boolean = true, onClick: () -> Unit) = Box(
    Modifier.size(48.dp).clip(CircleShape).background(back).clickable(enabled, role = Role.Button, onClick = onClick).semantics { contentDescription = label },
    Alignment.Center,
) { Icon(glyph, color = if (enabled) color else color.copy(alpha = 0.35f)) }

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
    if (p != null) Image(p, description, modifier, contentScale = ContentScale.Crop) else Box(modifier.background(LocalPalette.current.rule))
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

/** What to call [all] things when [videos] of them are videos. */
fun things(all: Int, videos: Int): String {
    val one = when (videos) { 0 -> "photo"; all -> "video"; else -> "file" }
    return if (all == 1) one else tr("{0}s", one)
}
