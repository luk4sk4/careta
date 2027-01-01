package app.careta.media

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import app.careta.core.Stamp
import app.careta.core.mix
import java.security.SecureRandom
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * Writes a [Stamp] across a whole picture, see-through enough to read what is below. A mark that is the same everywhere can be
 * worked out and taken off again, and bending it a little already prevents that (Dekel and others, "On the Effectiveness of
 * Visible Watermarks", 2017). So each letter here has its own place, turn, size and strength. It can still be painted over with
 * care: a mark says what a copy is for, it doesn't lock it.
 */
object Stamps {
    /** Nobody else knows it. The same while the app runs, or the preview would flicker. */
    private val salt = SecureRandom().nextLong()
    private const val TILT = -22f
    private const val GAP = "     "

    fun draw(canvas: Canvas, w: Float, h: Float, stamp: Stamp) {
        val letters = (stamp.text + GAP).codePoints().toArray().map { String(Character.toChars(it)) }
        val size = min(w, h) / 19; val far = hypot(w, h) / 2
        val random = Random(mix(salt, stamp.text.hashCode().toLong()))
        val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size; typeface = Typeface.DEFAULT_BOLD }
        // A light edge keeps it readable on dark pictures.
        val edge = Paint(ink).apply { style = Paint.Style.STROKE; strokeWidth = size * 0.12f; strokeJoin = Paint.Join.ROUND }
        val wide = letters.map(ink::measureText)
        canvas.save(); canvas.clipRect(0f, 0f, w, h); canvas.translate(w / 2, h / 2); canvas.rotate(TILT)
        var y = -far
        while (y < far + size) {
            val phase = random.nextFloat() * 6.28f; val length = 5 + random.nextFloat() * 5
            var x = -far - random.nextFloat() * wide.sum(); var i = 0
            while (x < far) {
                fun some(most: Float) = (random.nextFloat() * 2 - 1) * most
                val dy = sin(x / size / length * 6.28f + phase) * size * 0.14f + some(0.05f) * size; val turn = some(4f); val grow = 1 + some(0.07f); val strong = random.nextInt(85, 140)
                if (letters[i].isNotBlank() && x + wide[i] > -far) {
                    canvas.save(); canvas.translate(x, y + dy); canvas.rotate(turn); canvas.scale(grow, grow)
                    edge.color = Color.argb(strong * 2 / 3, 255, 255, 255); ink.color = Color.argb(strong, 20 + random.nextInt(25), 33 + random.nextInt(25), 58 + random.nextInt(40))
                    canvas.drawText(letters[i], 0f, 0f, edge); canvas.drawText(letters[i], 0f, 0f, ink)
                    canvas.restore()
                }
                x += wide[i]; i = (i + 1) % letters.size
            }
            y += size * 2.5f
        }
        canvas.restore()
    }
}
