package app.careta.ui

import androidx.activity.compose.LocalActivity
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import kotlinx.coroutines.launch

/** Everything that goes out is under the cloak: dark, in the colours of a month, with light writing. */
@Composable
fun Cloak(palette: Palette, content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = darkColorScheme(
        primary = palette.lit, onPrimary = palette.deep, background = palette.deep, onBackground = Color.White, surface = palette.deep, onSurface = Color.White,
        onSurfaceVariant = palette.soft, outline = palette.soft, outlineVariant = palette.rule, error = palette.lit, surfaceContainerLow = palette.lift, surfaceContainer = palette.lift, surfaceContainerHigh = palette.lift, surfaceContainerHighest = palette.lift,
    ),
    typography = Typography().run { copy(bodyLarge = bodyLarge.copy(fontFamily = Host), bodyMedium = bodyMedium.copy(fontFamily = Host), bodySmall = bodySmall.copy(fontFamily = Host)) },
) {
    CompositionLocalProvider(
        LocalPalette provides palette, LocalContentColor provides Color.White,
        LocalTextStyle provides TextStyle(fontFamily = Host, fontSize = 17.sp, lineHeight = 1.35.em, color = Color.White), content = content,
    )
}

/** Dark clock and battery over light colours, and light ones over the cloak. */
@Composable
fun Bars(dark: Boolean) {
    val window = LocalActivity.current?.window ?: return
    SideEffect { WindowCompat.getInsetsController(window, window.decorView).run { isAppearanceLightStatusBars = dark; isAppearanceLightNavigationBars = false } }
}

/** What to do next. There is one at most on each screen. */
@Composable
fun Primary(text: String, modifier: Modifier = Modifier.fillMaxWidth(), enabled: Boolean = true, onClick: () -> Unit) = LocalPalette.current.let { p ->
    Pill(text, modifier.background(if (enabled) p.lit else p.rule, PillShape), if (enabled) p.deep else p.soft, null, enabled, onClick)
}

/** What can be done instead. */
@Composable
fun Quiet(text: String, modifier: Modifier = Modifier.fillMaxWidth(), glyph: Glyph? = null, enabled: Boolean = true, onClick: () -> Unit) = LocalPalette.current.let { p ->
    Pill(text, modifier.border(2.dp, if (enabled) p.soft else p.rule, PillShape), if (enabled) Color.White else p.soft, glyph, enabled, onClick)
}

private val PillShape = RoundedCornerShape(29.dp)

@Composable
private fun Pill(text: String, modifier: Modifier, color: Color, glyph: Glyph?, enabled: Boolean, onClick: () -> Unit) = Row(
    modifier.heightIn(min = 58.dp).clip(PillShape).clickable(enabled, role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
    Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally), Alignment.CenterVertically,
) {
    if (glyph != null) Icon(glyph, 22.dp, color)
    Text(text, color = color, lineHeight = 1.15.em, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
}

/** Buttons side by side, all as tall as the tallest. */
@Composable
fun Buttons(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) = Row(modifier.fillMaxWidth().height(IntrinsicSize.Min), Arrangement.spacedBy(10.dp), content = content)

/** A few words to touch, in the middle of a screen. */
@Composable
fun Link(text: String, modifier: Modifier = Modifier, color: Color = Color.White, glyph: Glyph? = null, enabled: Boolean = true, onClick: () -> Unit) = Row(
    modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp)).clickable(enabled, role = Role.Button, onClick = onClick), Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
) {
    val c = if (enabled) color else LocalPalette.current.soft
    if (glyph != null) Icon(glyph, 22.dp, c)
    Text(text, color = c, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
}

@Composable
fun Knob(on: Boolean, modifier: Modifier = Modifier) {
    val p = LocalPalette.current; val x by animateDpAsState(if (on) 28.dp else 4.dp, label = "knob")
    Box(modifier.size(56.dp, 32.dp).background(if (on) p.lit else p.rule, CircleShape)) { Box(Modifier.offset(x, 4.dp).size(24.dp).background(if (on) p.deep else p.soft, CircleShape)) }
}

/** The title of a screen, where the tabs are. */
@Composable
fun Head(text: String, end: @Composable () -> Unit = {}) = Row(Modifier.fillMaxWidth().statusBarsPadding().padding(start = 20.dp, end = 20.dp, top = 14.dp), Arrangement.SpaceBetween, Alignment.Bottom) {
    Title(text, 38.sp, Modifier.weight(1f), LocalPalette.current.lit); end()
}

/** The button that leaves a screen, in its corner. Over a photo it brings its own ground. */
@Composable
fun Exit(label: String, glyph: Glyph, modifier: Modifier = Modifier, over: Boolean = false, color: Color = Color.White, onClick: () -> Unit) =
    Box(modifier.statusBarsPadding().padding(start = if (over) 12.dp else 8.dp, top = 6.dp)) { IconButton(glyph, label, if (over) LocalPalette.current.deep else Color.Transparent, color, onClick = onClick) }

/** One line of a list: what it is, what it is now, and whether it goes somewhere or switches. */
@Composable
fun Line(title: String, value: String? = null, last: Boolean = false, checked: Boolean? = null, tall: Dp = 56.dp, up: Boolean = false, onClick: () -> Unit) {
    val p = LocalPalette.current
    Row(
        (if (checked != null) Modifier.toggleable(checked, role = Role.Switch) { onClick() } else Modifier.clickable(role = Role.Button, onClick = onClick)).fillMaxWidth().heightIn(min = tall).padding(vertical = 8.dp),
        Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
    ) {
        Text(title, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
        if (value != null) Text(value, Modifier.widthIn(max = 190.dp), color = p.lit, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End)
        if (checked != null) Knob(checked) else Icon(Glyph.GO, 20.dp, p.soft)
    }
    if (!last) HorizontalDivider(color = if (up) p.ruleUp else p.rule)
}

/** One of a list to choose from. */
@Composable
fun Option(text: String, on: Boolean, note: String? = null, last: Boolean = false, end: @Composable () -> Unit = {}, onClick: () -> Unit) {
    val p = LocalPalette.current
    Row(Modifier.selectable(on, role = Role.RadioButton, onClick = onClick).fillMaxWidth().heightIn(min = 56.dp).padding(vertical = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f), color = if (on) p.lit else Color.White, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal)
        if (note != null) Text(note, color = p.soft, fontSize = 15.sp, textAlign = TextAlign.End)
        end()
        if (on) Icon(Glyph.CHECK, 22.dp, p.lit)
    }
    if (!last) HorizontalDivider(color = p.ruleUp)
}

/** A list to choose from in a sheet, with the one taken in sight. */
@Composable
fun <T> ColumnScope.Choose(all: List<T>, key: (T) -> String, on: (T) -> Boolean, name: (T) -> String, note: (T) -> String? = { null }, above: (@Composable () -> Unit)? = null, end: @Composable (T) -> Unit = {}, onPick: (T) -> Unit) = LazyColumn(
    Modifier.weight(1f, fill = false).heightIn(max = 480.dp).selectableGroup(), rememberLazyListState(if (above == null) (all.indexOfFirst(on) - 2).coerceAtLeast(0) else 0),
) {
    if (above != null) item(key = "above") { above() }
    items(all, key = key) { Option(name(it), on(it), note(it), it == all.last(), { end(it) }) { onPick(it) } }
}

/** A few choices in a row, one of them taken. [quiet] when it isn't the main thing on the screen. */
@Composable
fun <T> Segments(options: List<Pair<T, String>>, chosen: T, quiet: Boolean = false, onChoose: (T) -> Unit) {
    val p = LocalPalette.current; val shape = RoundedCornerShape(26.dp); val back = if (quiet) Color.White else p.lit
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).border(2.dp, p.soft, shape).clip(shape).selectableGroup()) {
        for ((value, label) in options) Box(
            Modifier.weight(if (options.size == 2) 1f else label.length + 4f).fillMaxHeight().heightIn(min = 50.dp).background(if (value == chosen) back else Color.Transparent, shape).selectable(value == chosen, role = Role.RadioButton) { onChoose(value) }.padding(horizontal = 6.dp, vertical = 8.dp),
            Alignment.Center,
        ) { Text(label, color = if (value == chosen) p.deep else Color.White, fontSize = 15.sp, lineHeight = 1.15.em, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center) }
    }
}

/** What is asked comes up from below, with the screen still seen behind it. What it holds can send it back down, and do something once it's gone. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Sheet(title: String, onClose: () -> Unit, content: @Composable ColumnScope.(hide: (then: () -> Unit) -> Unit) -> Unit) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true); val scope = rememberCoroutineScope()
    ModalBottomSheet(
        onClose, sheetState = state, shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = LocalPalette.current.lift, contentColor = Color.White, scrimColor = Color.Black.copy(alpha = .55f), dragHandle = null,
    ) {
        Column(Modifier.fillMaxWidth().imePadding().padding(start = 20.dp, end = 20.dp, top = 26.dp, bottom = 22.dp)) {
            Title(title, 28.sp, Modifier.padding(bottom = 12.dp), Color.White)
            content { then -> scope.launch { state.hide() }.invokeOnCompletion { then() } }
        }
    }
}

/** Something to confirm. [yes] says what will happen. */
@Composable
fun Confirm(title: String, text: String?, yes: String, no: String, onNo: () -> Unit, onClose: () -> Unit = onNo, onYes: () -> Unit) = Sheet(title, onClose) { hide ->
    if (text != null) Text(text)
    Buttons(Modifier.padding(top = 22.dp)) { Quiet(no, Modifier.weight(1f).fillMaxHeight()) { hide(onNo) }; Primary(yes, Modifier.weight(1f).fillMaxHeight()) { hide(onYes) } }
}

/** A place to write, with its name above, or in it when there is no other. */
@Composable
fun Entry(
    value: String, label: String, modifier: Modifier = Modifier, hint: String = "", above: Boolean = true, numbers: Boolean = false, secret: Boolean = false, size: TextUnit = 18.sp, align: TextAlign = TextAlign.Start, onChange: (String) -> Unit,
) = Column(modifier) {
    val p = LocalPalette.current
    if (above) Text(label, Modifier.padding(bottom = 6.dp).clearAndSetSemantics { }, color = p.soft, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    val style = TextStyle(fontFamily = if (numbers) Platypi else Host, fontSize = size, fontWeight = if (numbers) FontWeight.ExtraBold else FontWeight.SemiBold, textAlign = align)
    OutlinedTextField(
        value, onChange, Modifier.fillMaxWidth().semantics { contentDescription = label }, singleLine = true, shape = RoundedCornerShape(16.dp),
        textStyle = style,
        placeholder = if (hint.isEmpty()) null else ({ Text(hint, Modifier.fillMaxWidth(), color = p.soft, style = if (numbers) style else style.copy(fontWeight = FontWeight.Normal)) }), visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = if (numbers) KeyboardOptions(keyboardType = KeyboardType.Number) else if (secret) KeyboardOptions(keyboardType = KeyboardType.Password) else KeyboardOptions.Default,
        colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = p.deep, unfocusedContainerColor = p.deep, focusedBorderColor = p.lit, unfocusedBorderColor = Color.Transparent, cursorColor = p.lit, focusedTextColor = Color.White, unfocusedTextColor = Color.White),
    )
}

/** The name of a city: one line for each word, as large as the widest lets them be. */
@Composable
fun CityName(name: String, size: TextUnit, modifier: Modifier = Modifier, color: Color = LocalContentColor.current) {
    // Aix-en- and Provence, but not Aix-, en- and Provence.
    val lines = name.replace(' ', '\n').replace(Regex("([^\n]{4,}?-)(?=[^\n])"), "$1\n")
    Text(
        lines, modifier.clearAndSetSemantics { text = AnnotatedString(name); heading() }, fontFamily = Platypi, fontWeight = FontWeight.ExtraBold, color = color, letterSpacing = (-0.025).em,
        lineHeight = 1.04.em, autoSize = TextAutoSize.StepBased(18.sp, size, 1.sp), maxLines = lines.count { it == '\n' } + 1,
    )
}

private val shape = HashMap<String, Path>()
private fun path(d: String) = synchronized(shape) { shape.getOrPut(d) { PathParser().parsePathString(d).toPath() } }

/** Somebody with the mask of [slot] on, at the edge of the cloak that goes on below. As tall as its place, and always to the right. */
@Composable
fun Figure(slot: Int, modifier: Modifier = Modifier, grey: Boolean = false) = Canvas(modifier) {
    val look = looks[slot]; val k = size.height / 330
    fun tint(c: Color) = if (!grey) c else (0.3f * c.red + 0.59f * c.green + 0.11f * c.blue).let { Color(it, it, it) }
    withTransform({ translate(size.width - 390 * k, 0f); scale(k, k, Offset.Zero) }) {
        val (a, b) = when { !look.profile -> 206 to 372; look.palette.back == looks[2].back -> 252 to 372; else -> 206 to 322 }
        // It starts far to the left, for screens wider than a phone's.
        drawPath(path("M-2000 332 V312 H0 C96 308 ${a - 38} 290 $a 236 L$b 236 Q${(b + 390) / 2} ${if (b > 350) 250 else 272} 390 ${if (b > 350) 254 else 276} V332Z"), tint(look.palette.deep))
        drawIntoCanvas { it.nativeCanvas.run { save(); translate(208f, 84f); look.draw(this, 120 * 1.24f, worn = true, tint = ::tint); restore() } }
    }
}

/** What can be sent. Each one is cut down the middle as the masks are: one half white, the other in the colour of the month, and a piece in the mask's own. */
enum class Thing(private val draw: Cut.() -> Unit) {
    DOCUMENT({ halves("M24 6 H60 L82 28 V88 a6 6 0 0 1 -6 6 H24 a6 6 0 0 1 -6 -6 V12 a6 6 0 0 1 6 -6Z"); accent("M60 6 L82 28 H66 a6 6 0 0 1 -6 -6Z"); ink("M33 50 H67 M33 64 H67 M33 78 H52") }),
    PHOTO({ halves("M13 14 H87 a7 7 0 0 1 7 7 V79 a7 7 0 0 1 -7 7 H13 a7 7 0 0 1 -7 -7 V21 a7 7 0 0 1 7 -7Z"); accent("M22 37 a9 9 0 1 0 18 0 a9 9 0 1 0 -18 0Z"); deep("M14 78 L38 54 L50 66 L68 44 L86 64 V74 a4 4 0 0 1 -4 4Z") }),
    CARD({ halves("M11 18 H89 a7 7 0 0 1 7 7 V75 a7 7 0 0 1 -7 7 H11 a7 7 0 0 1 -7 -7 V25 a7 7 0 0 1 7 -7Z"); accent("M18 42 a10 10 0 1 0 20 0 a10 10 0 1 0 -20 0Z M12 70 Q12 56 28 56 Q44 56 44 70Z"); ink("M60 40 H82 M60 54 H82 M60 68 H72") }),
    TEXT({ halves("M13 12 H87 a7 7 0 0 1 7 7 V67 a7 7 0 0 1 -7 7 H46 L26 92 V74 H13 a7 7 0 0 1 -7 -7 V19 a7 7 0 0 1 7 -7Z"); ink("M24 34 H40 M24 53 H76"); accent("M56 34 H76", 12f) }),
    VIDEO({ halves("M11 22 H63 a7 7 0 0 1 7 7 V71 a7 7 0 0 1 -7 7 H11 a7 7 0 0 1 -7 -7 V29 a7 7 0 0 1 7 -7Z", 37f); accent("M76 43 L92 31 a3 3 0 0 1 4 3 V66 a3 3 0 0 1 -4 3 L76 57Z"); deep("M29 38 L49 50 L29 62Z") }),
    VOICE({ halves("M50 4 a17 17 0 0 1 17 17 V43 a17 17 0 0 1 -34 0 V21 a17 17 0 0 1 17 -17Z"); left("M50 77 A29 29 0 0 1 21 48"); right("M50 77 A29 29 0 0 0 79 48"); accent("M50 79 V93 M34 93 H66", 7f) });

    private class Cut(val to: DrawScope, val p: Palette, val a: Color) {
        private fun line(d: String, c: Color, w: Float) = to.drawPath(path(d), c, style = Stroke(w, cap = StrokeCap.Round))
        fun halves(d: String, at: Float = 50f) { to.drawPath(path(d), Color.White); to.withTransform({ clipRect(at, 0f, 100f, 100f) }) { drawPath(path(d), p.lit.takeIf { it != Color.White } ?: looks[5].main) } }
        fun accent(d: String, w: Float = 0f) = if (w > 0) line(d, a, w) else to.drawPath(path(d), a)
        fun deep(d: String) = to.drawPath(path(d), p.deep)
        fun ink(d: String) = line(d, p.deep, 6f)
        fun left(d: String) = line(d, Color.White, 7f)
        fun right(d: String) = line(d, p.lit.takeIf { it != Color.White } ?: looks[5].main, 7f)
    }

    @Composable
    fun Picture(slot: Int, size: Dp = 78.dp) = Canvas(Modifier.size(size)) { val look = looks[slot]; scale(this.size.width / 100f, Offset.Zero) { Cut(this, look.palette, look.accent.takeIf { it != look.palette.lit && it != Color.White } ?: look.main.takeIf { it != Color.White && contrast(it, look.palette.deep) > 2 } ?: looks[11].accent).draw() } }
}

/** A mask that isn't there: what goes out without any data. */
@Composable
fun Bare(width: Dp, modifier: Modifier = Modifier, color: Color = LocalPalette.current.soft) = Canvas(modifier.size(width)) {
    scale(size.width / 24f, Offset.Zero) {
        drawPath(path("M5 5 Q12 2 19 5 Q20 15 12 21 Q4 15 5 5Z"), color, style = Stroke(2f, cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(3f, 4f))))
    }
}

/** Goes up to the edges of the screen, past the [side] the rest leaves free. */
fun Modifier.bleed(side: Dp) = layout { what, room ->
    val wide = room.maxWidth + 2 * side.roundToPx(); val it = what.measure(room.copy(minWidth = wide, maxWidth = wide)); layout(room.maxWidth, it.height) { it.place(-side.roundToPx(), 0) }
}

/** A picture up to the edges on the top [part] of the screen, what there is to say of it, and what to do always in sight below. Its top is darker, so that the clock can be read. */
@Composable
fun Split(part: Float, head: @Composable BoxScope.() -> Unit, foot: @Composable ColumnScope.() -> Unit, body: @Composable ColumnScope.() -> Unit) = BoxWithConstraints(Modifier.fillMaxSize().background(LocalPalette.current.deep)) {
    val tall = (maxHeight * part).coerceAtLeast(160.dp)
    Column {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) { Box(Modifier.fillMaxWidth().height(tall).drawWithCache { val end = 52.dp.toPx(); val shade = Brush.verticalGradient(listOf(Color.Black.copy(alpha = .5f), Color.Transparent), endY = end); onDrawWithContent { drawContent(); drawRect(shade, size = Size(size.width, end)) } }, content = head); Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp), content = body) }
        Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 22.dp).navigationBarsPadding(), content = foot)
    }
}
