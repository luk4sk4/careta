package app.careta

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.os.Bundle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.careta.core.Voice
import app.careta.media.Audios
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln

/** Recordings need the codecs of a real Android: ./gradlew :app:connectedDebugAndroidTest */
@RunWith(AndroidJUnit4::class)
class VoiceNotesTest {
    private val test = InstrumentationRegistry.getInstrumentation()
    private val app = test.targetContext
    private val note = File(app.cacheDir, "recording.m4a")
    private val folder = File(app.cacheDir, "voice")
    // Somebody may have left a note open on this phone.
    @Before @After fun clean() { note.delete(); folder.deleteRecursively() }

    /** Something like a voice of [hz], in syllables, as a phone records it: stereo, 44,100 a second, with the place where it was. */
    private fun record(seconds: Int, hz: Float) {
        val rate = 44_100; val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, 2).apply { setInteger(MediaFormat.KEY_BIT_RATE, 96_000); setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC) }
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC); val to = MediaMuxer(note.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4).apply { setLocation(40.4168f, -3.7038f) }
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE); codec.start()
        val info = MediaCodec.BufferInfo(); val all = rate * seconds; var n = 0; var track = -1; var beat = 0f; val y = FloatArray(6); var sent = false
        val mouth = listOf(600f to 80f, 1300f to 100f, 2500f to 150f).map { (f, wide) -> val r = exp(-PI * wide / rate).toFloat(); 2 * r * cos(2 * PI * f / rate).toFloat() to -r * r }
        while (true) {
            if (!sent) codec.dequeueInputBuffer(0).takeIf { it >= 0 }?.let { i ->
                val b = codec.getInputBuffer(i)!!.order(ByteOrder.nativeOrder()); b.clear(); val time = n * 1_000_000L / rate; var size = 0
                while (b.remaining() >= 4 && n < all) {
                    beat += hz * (1 + 0.06f * cos(2 * PI * n / rate * 0.7).toFloat()) / rate; var v = 0f; if (beat >= 1) { beat -= 1; v = 1f }
                    for ((k, m) in mouth.withIndex()) { val out = v + m.first * y[2 * k] + m.second * y[2 * k + 1]; y[2 * k + 1] = y[2 * k]; y[2 * k] = out; v = out * 0.3f }
                    val s = (v * 9_000 * (if (n % (rate / 2) < rate * 0.4) 1f else 0f)).toInt().coerceIn(-32_000, 32_000).toShort(); b.putShort(s); b.putShort(s); n++; size += 4
                }
                sent = n >= all; codec.queueInputBuffer(i, 0, size, time, if (sent) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
            }
            val o = codec.dequeueOutputBuffer(info, 10_000)
            if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { track = to.addTrack(codec.outputFormat); to.start() }
            if (o < 0) continue
            if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) to.writeSampleData(track, codec.getOutputBuffer(o)!!, info)
            codec.releaseOutputBuffer(o, false); if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
        }
        codec.release(); to.stop(); to.release()
    }

    private fun says(f: File, key: Int) = MediaMetadataRetriever().run { try { setDataSource(f.path); extractMetadata(key) } finally { release() } }

    @Test fun aNoteComesOutWithAnotherVoiceAndNothingElse() {
        record(6, 120f); assertNotNull("the recording should say where", says(note, MediaMetadataRetriever.METADATA_KEY_LOCATION))
        val work = Audios(app, Uri.fromFile(note)); work.read {}; assertEquals(6f, work.sound.size / 16_000f, 0.2f); assertEquals(120f, Voice.middle(Voice.pitches(work.sound)), 8f)
        val first = work.make {}.file; val second = work.make {}.file
        for (f in listOf(first, second)) {
            for (key in listOf(MediaMetadataRetriever.METADATA_KEY_LOCATION, MediaMetadataRetriever.METADATA_KEY_DATE, MediaMetadataRetriever.METADATA_KEY_TITLE)) assertNull(says(f, key))
            val e = MediaExtractor().apply { setDataSource(f.path) }; assertEquals(1, e.trackCount); assertEquals("audio/opus", e.getTrackFormat(0).getString(MediaFormat.KEY_MIME)); e.release()
            val bytes = String(f.readBytes(), Charsets.ISO_8859_1); assertTrue(bytes.startsWith("OggS")); assertFalse("encoder" in bytes.lowercase())
        }
        val again = Audios(app, Uri.fromFile(second.copyTo(File(app.cacheDir, "again.ogg"), true))); again.read {}
        val now = Voice.middle(Voice.pitches(again.sound)); File(app.cacheDir, "again.ogg").delete()
        assertTrue("$now Hz", now > 0 && abs(12 * ln(now / 120f) / ln(2f)) > 2)
        again.close(); work.close(); assertFalse(folder.exists())
    }

    @Test fun leavingHalfwayLeavesNothing() {
        record(20, 180f); val work = Audios(app, Uri.fromFile(note)); work.read {}
        val leave = Thread { Thread.sleep(50); work.close() }.apply { start() }
        assertThrows(IllegalStateException::class.java) { work.make { if (it > 0.4f) error("left") } }; leave.join(); assertFalse(folder.exists())
    }

    @Test fun whatIsNotARecordingSaysSo() {
        note.writeBytes(ByteArray(5_000) { (it * 31).toByte() }); assertThrows(Exception::class.java) { Audios(app, Uri.fromFile(note)).read {} }
        record(1, 150f); note.writeBytes(note.readBytes().copyOf(200)); assertThrows(Exception::class.java) { Audios(app, Uri.fromFile(note)).read {} }
    }

    /** How long it takes: am instrument -e minutes 5 -e class app.careta.VoiceNotesTest#aLongOne … */
    @Test fun aLongOne() {
        val minutes = InstrumentationRegistry.getArguments().getString("minutes")?.toIntOrNull() ?: 0; assumeTrue(minutes > 0)
        record(minutes * 60 - 1, 130f); fun tell(what: String) = test.sendStatus(0, Bundle().apply { putString("stream", "\n$what") })
        val work = Audios(app, Uri.fromFile(note)); var t = System.nanoTime(); fun took() = ((System.nanoTime() - t) / 1e9).also { t = System.nanoTime() }
        var most = 0L; fun look() { most = maxOf(most, Runtime.getRuntime().run { totalMemory() - freeMemory() }) }
        work.read { look() }; tell("$minutes min: read in %.1f s".format(took())); val parts = ArrayList<String>(); val from = t
        val f = work.make { look(); parts += "%.0f%% %.1f".format(it * 100, (System.nanoTime() - from) / 1e9) }.file
        tell("$minutes min: seconds at each step: " + parts.filterIndexed { i, _ -> i % maxOf(1, parts.size / 14) == 0 || i > parts.size - 6 }.joinToString())
        tell("$minutes min: new voice in %.1f s, ${f.length() / 1024} KB, at most ${most shr 20} MB in use of ${Runtime.getRuntime().maxMemory() shr 20}".format(took()))
        assertEquals(minutes * 60f, says(f, MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong() / 1000f, minutes * 60 * 0.08f); work.close()
    }
}
