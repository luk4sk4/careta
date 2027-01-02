package app.careta

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.careta.core.DateMode
import app.careta.core.Generator
import app.careta.media.Library
import app.careta.media.Looker
import app.careta.media.Processor
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** How long the slow parts take with the newest photo on the phone: am instrument -e speed 5 -e class app.careta.SpeedTest …, and the times are in the log. */
@RunWith(AndroidJUnit4::class)
class SpeedTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun howLong() {
        val times = InstrumentationRegistry.getArguments().getString("speed")?.toIntOrNull() ?: 0; assumeTrue(times > 0)
        val uri = Library(app).let { it.uri(it.recent(1).first()) }; val processor = Processor(app); val who = Generator.year(4)[0]
        fun time(what: String, act: () -> Unit) { val all = List(times) { val t = System.nanoTime(); act(); (System.nanoTime() - t) / 1_000_000 }; Log.i("speed", "$what $all median ${all.sorted()[times / 2]} ms") }
        time("facts") { processor.facts(uri) }
        time("upright") { processor.upright(uri, Looker.PREVIEW).recycle() }
        val b = processor.upright(uri, Looker.PREVIEW); var first = 0L
        time("look") { val t = System.nanoTime(); first = 0; Looker(app).look(b) { if (first == 0L) first = (System.nanoTime() - t) / 1_000_000 } }
        Log.i("speed", "first faces after $first ms, ${b.width}x${b.height}")
        time("copy") { assertTrue(processor.make(uri, 5, who, DateMode.KEEP, 9).bytes.isNotEmpty()) }
    }
}
