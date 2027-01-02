package app.careta.ui

import android.graphics.Canvas as Paper
import android.graphics.Paint
import android.graphics.Path
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import androidx.core.graphics.ColorUtils

private val W = Color.White
private val Navy = Color(0xFF14213A)
private val YellowM = Color(0xFFF7C02D); private val BlueM = Color(0xFF2B5BD7); private val CoralM = Color(0xFFF2654A)
private val GreenM = Color(0xFF1A7A4F); private val PinkM = Color(0xFFF5A3BE); private val SkyM = Color(0xFFA9D3F2)

/**
 * The colours of a month. [back] is behind its mask, with [on] written on it. [deep] is the cloak, which everything that goes out is under,
 * and [lit] what stands out on it. They are [back] and its dark version, each light or dark enough to be read on the other.
 */
class Palette(val back: Color, val on: Color, val deep: Color, val lit: Color) {
    /** What is said in a lower voice on the cloak. */
    val soft = lerp2(deep, W, .76f)
    /** Lines on the cloak, and the shapes that hold something. */
    val rule = lerp2(deep, W, .18f)
    /** Lines on [lift]. */
    val ruleUp = lerp2(deep, W, .26f)
    /** The cloak a step nearer, for what comes up from below. */
    val lift = FloatArray(3).let { ColorUtils.colorToHSL(deep.toArgb(), it); it[1] *= .9f; it[2] += .085f; Color(ColorUtils.HSLToColor(it)) }

    /** Mixes the numbers of the two colours as they are written, which is how these were chosen. */
    private fun lerp2(a: Color, b: Color, f: Float) = Color(a.red + (b.red - a.red) * f, a.green + (b.green - a.green) * f, a.blue + (b.blue - a.blue) * f)
}

private val yellow = Palette(YellowM, Navy, Navy, YellowM)
private val sky = Palette(SkyM, Color(0xFF0C2A45), Color(0xFF0C2A45), SkyM)
private val pink = Palette(PinkM, Color(0xFF3D0B20), Color(0xFF3D0B20), PinkM)
private val green = Palette(GreenM, W, Color(0xFF082B1B), Color(0xFF7FDCAB))
private val coral = Palette(CoralM, Color(0xFF330C04), Color(0xFF3A1008), Color(0xFFFF9A83))
private val blue = Palette(BlueM, W, Color(0xFF0D1C4D), Color(0xFFA9C0FF))
private val white = Palette(W, Navy, Navy, W)

/** The colours of the month the person is in. */
val LocalPalette = staticCompositionLocalOf { yellow }

/** How light one colour is against another, from 1 (the same) to 21, as web accessibility rules count it. */
fun contrast(a: Color, b: Color): Float { val x = a.luminance() + .05f; val y = b.luminance() + .05f; return if (x > y) x / y else y / x }

/** Which colour of a mask a part of it has. */
private enum class Hue { MAIN, HALF, ACCENT, DEEP, BACK, WHITE, BLUE, LIT }

/** A piece of a drawing. With [stroke] it's a line, and when it is [inside] it can't go past the edge of the face. */
private class Part(d: String, val ink: Hue, val stroke: Float = 0f, val inside: Boolean = false) { val path: Path by lazy { PathParser().parsePathString(d).toPath().asAndroidPath() } }

/**
 * The masks people wear at the Carnival of Venice, on a sheet of 120 by 140. [hood] goes behind when somebody has it on, and [hat] over it.
 * See https://carnevale.venezia.it/en/?p=42740.
 */
private enum class Face(val edge: Part, val parts: List<Part>, val hood: Part = HOOD, val mirrored: Boolean = false) {
    BAUTA(
        Part("M18 24 Q60 8 102 24 L105 64 Q106 82 116 104 L60 136 L4 104 Q14 82 15 64Z", Hue.MAIN), listOf(
            Part("M60 16 Q84 16 102 24 L105 64 Q106 82 116 104 L60 136Z", Hue.HALF),
            Part("M20 52 Q38 32 58 52 L60 94 L62 52 Q82 32 100 52 Q82 42 68 56 L76 92 L60 102 L44 92 L52 56 Q38 42 20 52Z", Hue.ACCENT), ALMONDS,
        ),
    ),
    VOLTO(
        Part("M18 26 Q60 2 102 26 Q112 84 86 118 Q60 146 34 118 Q8 84 18 26Z", Hue.MAIN), listOf(
            Part("M60 14 Q84 14 102 26 Q112 84 86 118 Q73 132 60 132Z", Hue.HALF), Part("M60 20 L70 34 L60 50 L50 34Z M60 62 L68 88 L52 88Z", Hue.ACCENT), ALMONDS,
            Part("M42 106 Q52 98 60 103 Q68 98 78 106 Q60 122 42 106Z", Hue.DEEP),
        ),
    ),
    MORETTA(
        Part("M60 8 C98 8 108 44 106 74 C104 110 82 134 60 134 C38 134 16 110 14 74 C12 44 22 8 60 8Z", Hue.MAIN), listOf(
            Part("M60 8 C98 8 108 44 106 74 C104 110 82 134 60 134Z", Hue.HALF), Part(disc(39f, 60f, 14f) + disc(81f, 60f, 14f), Hue.BACK),
            Part("M60 62 L68 88 L52 88Z" + disc(60f, 108f, 7f), Hue.ACCENT),
        ), Part(HOOD_SHAPE, Hue.WHITE),
    ),
    GNAGA(
        Part("M10 6 L40 28 Q60 20 80 28 L110 6 Q118 88 60 134 Q2 88 10 6Z", Hue.MAIN), listOf(
            Part("M60 24 Q70 24 80 28 L110 6 Q118 88 60 134Z", Hue.HALF), Part("M18 20 L36 33 L22 46Z M102 20 L84 33 L98 46Z", Hue.ACCENT),
            Part("M24 66 Q38 44 54 70 Q38 76 24 66Z M96 66 Q82 44 66 70 Q82 76 96 66Z", Hue.DEEP), Part("M51 84 L69 84 L60 95Z", Hue.ACCENT),
            Part("M60 95 V103 M60 103 Q52 112 44 105 M60 103 Q68 112 76 105", Hue.DEEP, 4f),
        ),
    ),
    COLOMBINA(
        Part("M0 34 Q30 26 60 46 Q90 26 120 34 Q122 92 84 96 Q68 97 60 80 Q52 97 36 96 Q-2 92 0 34Z", Hue.MAIN), listOf(
            Part("M106 66 Q116 100 104 138", Hue.ACCENT, 6f), Part("M0 34 Q30 26 60 46 Q90 26 120 34 Q122 92 84 96 Q68 97 60 80 Q52 97 36 96 Q-2 92 0 34Z", Hue.MAIN),
            Part("M60 46 Q90 26 120 34 Q122 92 84 96 Q68 97 60 80Z", Hue.HALF), Part("M60 8 Q72 26 60 48 Q48 26 60 8Z M36 16 Q52 26 56 46 Q38 38 36 16Z M84 16 Q68 26 64 46 Q82 38 84 16Z", Hue.ACCENT),
            Part("M18 62 Q34 46 50 68 Q34 78 18 62Z M102 62 Q86 46 70 68 Q86 78 102 62Z", Hue.DEEP),
        ),
    ),
    MEDICO(
        Part("M48 26 Q100 14 108 60 Q110 96 84 104 Q66 108 54 96 Q34 106 2 134 Q8 88 36 64 Q36 38 48 26Z", Hue.MAIN), listOf(
            Part("M54 96 Q34 106 2 134 Q8 88 36 64 Q52 74 54 96Z", Hue.HALF), Part(disc(72f, 58f, 17f), Hue.ACCENT), Part(disc(72f, 58f, 10f), Hue.DEEP), Part("M18 112 L40 86", Hue.DEEP, 4f),
            Part("M26 32 L120 14 L120 24 L28 42Z M46 28 Q56 -8 98 2 L106 17Z", Hue.DEEP),
        ), Part("M60 20 Q112 10 118 60 L130 150 L20 150 L48 96Z", Hue.DEEP),
    ),
    ARLECCHINO(
        Part("M18 24 Q60 6 102 24 Q110 84 60 136 Q10 84 18 24Z", Hue.MAIN), List(3) { c ->
            Part(buildString { (6 until 150 step 17).forEachIndexed { j, y -> ((if (j % 2 == 1) 0 else 12) until 132 step 24).forEachIndexed { i, x -> if ((i + j) % 3 == c) append("M$x ${y - 17} L${x + 12} $y L$x ${y + 17} L${x - 12} ${y}Z ") } } }, listOf(Hue.HALF, Hue.ACCENT, Hue.BLUE)[c], inside = true)
        } + listOf(
            Part("M15 44 Q60 30 105 44 Q108 82 78 82 Q66 82 60 72 Q54 82 42 82 Q12 82 15 44Z", Hue.DEEP), Part("M28 62 Q40 50 53 64 Q40 71 28 62Z M92 62 Q80 50 67 64 Q80 71 92 62Z", Hue.WHITE),
            Part("M44 100 Q60 116 76 100 Q60 106 44 100Z", Hue.DEEP),
        ),
    ),
    PANTALONE(
        Part("M16 28 Q60 4 104 28 L104 76 Q100 100 78 98 L60 90 L42 98 Q20 100 16 76Z", Hue.MAIN), listOf(
            Part("M34 92 L86 92 L60 140Z", Hue.HALF), Part("M16 28 Q60 4 104 28 L104 76 Q100 100 78 98 L60 90 L42 98 Q20 100 16 76Z", Hue.MAIN),
            Part("M20 46 L54 58 L52 66 L20 56Z M100 46 L66 58 L68 66 L100 56Z" + disc(38f, 72f, 6f) + disc(82f, 72f, 6f), Hue.DEEP), Part("M52 56 L68 56 Q84 92 60 112 Q48 100 50 84Z", Hue.ACCENT),
        ),
    ),
    ZANNI(
        Part("M48 36 Q68 4 102 18 Q120 42 110 82 Q94 94 76 86 Q64 82 58 90 Q40 98 26 122 Q16 138 0 138 Q2 120 16 98 Q32 74 44 60 Q40 48 48 36Z", Hue.MAIN), listOf(
            Part("M60 70 L108 56 Q114 96 100 122 Q90 138 75 137 Q59 135 60 122 Q65 117 59 113 Q53 109 59 105 Q52 101 58 95 Q63 90 60 70Z", Hue.HALF), Part("M60 105 Q68 106 73 102", Hue.DEEP, 3f),
            Part("M48 36 Q68 4 102 18 Q120 42 110 82 Q94 94 76 86 Q64 82 58 90 Q40 98 26 122 Q16 138 0 138 Q2 120 16 98 Q32 74 44 60 Q40 48 48 36Z", Hue.MAIN),
            Part("M44 60 Q58 70 58 90 Q40 98 26 122 Q16 138 0 138 Q2 120 16 98 Q32 74 44 60Z M52 50 Q66 26 94 42 Q74 40 58 56Z", Hue.ACCENT), Part("M60 62 Q76 44 96 62 Q78 78 60 62Z", Hue.DEEP),
        ), Part("M66 14 Q4 -8 -4 60 L-14 152 L98 152 Q82 138 74 110Z", Hue.DEEP), mirrored = true,
    );
}

// Constants the masks share have to exist before them.
private const val HOOD_SHAPE = "M4 24 Q60 -22 116 24 Q136 92 132 152 L-12 152 Q-16 92 4 24Z"
private val HOOD get() = Part(HOOD_SHAPE, Hue.DEEP)
private val ALMONDS get() = Part("M24 58 Q38 42 55 60 Q38 70 24 58Z M96 58 Q82 42 65 60 Q82 70 96 58Z", Hue.DEEP)
/** The three-cornered hat that goes with a bauta, and its trimming. */
private val hat by lazy {
    listOf(
        Part("M24 2 Q28 -34 60 -34 Q92 -34 96 2Z M-34 36 Q-6 20 8 -16 Q34 2 60 2 Q86 2 112 -16 Q126 20 154 36 Q106 20 60 24 Q14 20 -34 36Z", Hue.DEEP),
        Part("M-26 29 Q0 14 11 -9 Q34 8 60 8 Q86 8 109 -9 Q120 14 146 29", Hue.LIT, 3.5f),
    )
}

private fun disc(x: Float, y: Float, r: Float) = " M${x - r} $y a$r $r 0 1 0 ${2 * r} 0 a$r $r 0 1 0 ${-2 * r} 0Z"

/** A mask in its colours, and those of its month. */
class Look private constructor(val palette: Palette, private val face: Face, val main: Color, private val half: Color, val accent: Color) {
    val back get() = palette.back
    val text get() = palette.on
    /** Seen from the side, so its beak or its nose needs room in front. */
    val profile get() = face == Face.MEDICO || face == Face.ZANNI
    /** A hat that goes past its shoulders. */
    val wide get() = face == Face.BAUTA

    private fun colour(i: Hue) = when (i) { Hue.MAIN -> main; Hue.HALF -> half; Hue.ACCENT -> accent; Hue.DEEP -> palette.deep; Hue.BACK -> palette.back; Hue.WHITE -> W; Hue.BLUE -> BlueM; Hue.LIT -> palette.lit }

    /**
     * Draws it [width] wide with its corner at 0, 0. [worn], it has the hood and the hat on. On something as dark as the mask itself, which [ground]
     * tells, it gets an edge: a moretta is black.
     */
    fun draw(paper: Paper, width: Float, ground: Color? = null, worn: Boolean = false, tint: (Color) -> Color = { it }) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
        fun put(p: Part) {
            paint.color = tint(colour(p.ink)).toArgb(); paint.style = if (p.stroke > 0) Paint.Style.STROKE else Paint.Style.FILL; paint.strokeWidth = p.stroke
            if (p.inside) { paper.save(); paper.clipPath(face.edge.path) }
            paper.drawPath(p.path, paint)
            if (p.inside) paper.restore()
        }
        paper.save(); paper.scale(width / 120, width / 120)
        if (worn) put(face.hood)
        paper.save()
        if (face.mirrored) paper.scale(-1f, 1f, 60f, 0f)
        if (ground != null && contrast(main, ground) < 1.4f) { paint.style = Paint.Style.STROKE; paint.strokeWidth = 8f; paint.color = tint(palette.lit).toArgb(); paper.drawPath(face.edge.path, paint) }
        put(face.edge); face.parts.forEach(::put)
        paper.restore()
        if (worn && face == Face.BAUTA) hat.forEach(::put)
        paper.restore()
    }

    companion object {
        /** One for each month, January first. */
        val all = listOf(
            Look(sky, Face.VOLTO, W, CoralM, YellowM), Look(pink, Face.GNAGA, GreenM, YellowM, W), Look(green, Face.MEDICO, W, YellowM, CoralM), Look(coral, Face.COLOMBINA, SkyM, W, YellowM),
            Look(blue, Face.PANTALONE, PinkM, W, YellowM), Look(white, Face.ARLECCHINO, CoralM, PinkM, YellowM), Look(yellow, Face.MORETTA, Navy, GreenM, CoralM), Look(sky, Face.GNAGA, W, CoralM, BlueM),
            Look(pink, Face.BAUTA, W, BlueM, YellowM), Look(green, Face.COLOMBINA, PinkM, W, CoralM), Look(coral, Face.ZANNI, YellowM, W, BlueM), Look(yellow, Face.BAUTA, W, BlueM, CoralM),
        )
    }
}

val looks get() = Look.all

/** The mask of a month. [ground] is what it is on, when that is the cloak of any month. */
@Composable
fun Mask(slot: Int, width: Dp, modifier: Modifier = Modifier, grey: Boolean = false, ground: Color? = null) = Canvas(modifier.size(width, width * 140 / 120)) {
    drawIntoCanvas { looks[slot].draw(it.nativeCanvas, size.width, ground) { c -> if (!grey) c else (0.3f * c.red + 0.59f * c.green + 0.11f * c.blue).let { v -> Color(v, v, v) } } }
}

/** The same mask on a picture that will be saved. [width] is in pixels and the middle is at [x], [y]. */
fun paintMask(canvas: Paper, slot: Int, x: Float, y: Float, width: Float) {
    canvas.save(); canvas.translate(x - width / 2, y - width * 70 / 120); looks[slot].draw(canvas, width); canvas.restore()
}
