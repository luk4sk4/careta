package app.careta.media

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import app.careta.core.NewVoice
import app.careta.core.Voice
import app.careta.core.tr
import java.io.File
import java.io.IOException
import java.nio.ByteOrder
import java.security.SecureRandom
import java.util.UUID
import kotlin.random.asKotlinRandom

/** A recording in a [file], and how loud each piece of it is, from 0 to 1. */
class Spoken(val file: File, val levels: List<Float>)

/** What a voice screen works with, so tests can use their own. */
interface VoiceWork {
    /** Reads the recording, and says how loud it is along the way. Throws when it can't. */
    fun read(step: (Float) -> Unit): List<Float>
    /** The same words with a voice that is new each time, in a file without anything else in it. */
    fun make(step: (Float) -> Unit): Spoken
    fun close()
}

/**
 * Opens recordings and writes them again with another voice. Only the sound goes through: the new file is a voice note like those of messaging
 * apps (Opus in Ogg, 16,000 samples a second), without the name, date or phone of the first one.
 */
class Audios(private val context: Context, private val uri: Uri) : VoiceWork {
    internal var sound = FloatArray(0)
        private set
    /** Each screen has its own, as another app can open a second one. Those of screens that Android closed are deleted after a day. */
    private val folder = clean(context).let { File(all(context), UUID.randomUUID().toString()).apply { mkdirs() } }
    private val random = SecureRandom().asKotlinRandom()

    /** Waits for what is being done, which stops at its next step: otherwise it would leave a file behind. */
    @Synchronized override fun close() { sound = FloatArray(0); folder.deleteRecursively(); folder.parentFile?.delete() }

    @Synchronized override fun read(step: (Float) -> Unit): List<Float> {
        val from = MediaExtractor()
        try {
            (context.contentResolver.openFileDescriptor(uri, "r") ?: throw IOException(tr("Can’t open the recording"))).use { from.setDataSource(it.fileDescriptor) }
            val track = (0 until from.trackCount).firstOrNull { from.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true } ?: throw NotSafe(tr("There is no sound in it."))
            val format = from.getTrackFormat(track); val length = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0
            if (length > LONGEST * 1_000_000L) throw NotSafe(tr("It’s longer than {0} minutes.", LONGEST / 60))
            from.selectTrack(track)
            sound = decode(from, format) { if (length > 0) step((it / length.toFloat()).coerceIn(0f, 1f)) }
            if (sound.size < Voice.RATE / 2) throw NotSafe(tr("It’s too short."))
            return Voice.levels(sound, BARS)
        } catch (e: OutOfMemoryError) { throw NotSafe(tr("This recording is too long for your phone’s free memory."), e)
        } finally { from.release() }
    }

    private fun decode(from: MediaExtractor, format: MediaFormat, step: (Long) -> Unit): FloatArray {
        val codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!); var out: Voice.Pieces? = null; var n = 0L
        var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE); var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT); var float = false
        try {
            codec.configure(format, null, null, 0); codec.start()
            val info = MediaCodec.BufferInfo(); var sent = false; var idle = 0; var shorts = ShortArray(0); var floats = FloatArray(0)
            while (true) {
                // Every free place is filled before waiting: a voice note is made of thousands of pieces of a fiftieth of a second.
                while (!sent) {
                    val i = codec.dequeueInputBuffer(0); if (i < 0) break
                    val size = from.readSampleData(codec.getInputBuffer(i)!!, 0)
                    if (size < 0) { codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); sent = true } else { codec.queueInputBuffer(i, 0, size, from.sampleTime, 0); step(from.sampleTime); from.advance() }
                }
                val o = codec.dequeueOutputBuffer(info, WAIT)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) codec.outputFormat.let { f ->
                    rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE); channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    float = f.containsKey(MediaFormat.KEY_PCM_ENCODING) && f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                }
                if (o < 0) { if (sent && ++idle > 500) throw IOException(tr("Can’t open the recording")); continue }
                idle = 0
                val b = codec.getOutputBuffer(o)!!.order(ByteOrder.nativeOrder()); b.position(info.offset); b.limit(info.offset + info.size)
                val count = info.size / (if (float) 4 else 2) / channels
                // A file can say it is short and not be.
                n += count; if (n > (LONGEST + 1L) * rate) throw NotSafe(tr("It’s longer than {0} minutes.", LONGEST / 60))
                val to = out ?: Voice.Pieces(rate).also { out = it }
                val all = count * channels
                if (float) { if (floats.size < all) floats = FloatArray(all); b.asFloatBuffer().get(floats, 0, all) } else { if (shorts.size < all) shorts = ShortArray(all); b.asShortBuffer().get(shorts, 0, all) }
                for (i in 0 until count) { var s = 0f; for (c in i * channels until (i + 1) * channels) s += if (float) floats[c] else shorts[c] / 32768f; to.add(s / channels) }
                codec.releaseOutputBuffer(o, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return out?.end() ?: FloatArray(0)
            }
        } finally { codec.release() }
    }

    @Synchronized override fun make(step: (Float) -> Unit): Spoken = try { another(step) } catch (e: OutOfMemoryError) { throw NotSafe(tr("This recording is too long for your phone’s free memory."), e) }

    private fun another(step: (Float) -> Unit): Spoken {
        val voice: NewVoice = Voice.other(sound, random); val new = Voice.change(sound, voice) { step(it * SAVING) }
        // Each one has its own place, because the last one may still be playing.
        val file = File(File(folder, "${System.nanoTime()}").apply { mkdirs() }, NAME)
        encode(new, file) { step(SAVING + it * (0.99f - SAVING)) }; check(file, new.size / Voice.RATE.toFloat()); step(1f)
        return Spoken(file, Voice.levels(new, BARS))
    }

    private fun encode(x: FloatArray, file: File, step: (Float) -> Unit) {
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_OPUS, Voice.RATE, 1).apply {
            setInteger(MediaFormat.KEY_BIT_RATE, 32_000); setInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT); setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16_384)
            setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
        }
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS); val to = MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_OGG); var track = -1
        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE); codec.start()
            val info = MediaCodec.BufferInfo(); var at = 0; var sent = false; var idle = 0
            while (true) {
                // Without waiting here: what is ready to be written comes out meanwhile, and there is a piece every fiftieth of a second.
                while (!sent) {
                    val i = codec.dequeueInputBuffer(0); if (i < 0) break
                    val b = codec.getInputBuffer(i)!!.order(ByteOrder.nativeOrder()); b.clear(); val count = minOf(b.capacity() / 2, x.size - at); val time = at * 1_000_000L / Voice.RATE
                    repeat(count) { b.putShort((x[at++].coerceIn(-1f, 1f) * 32767).toInt().toShort()) }
                    sent = at >= x.size; step(at / x.size.toFloat()); codec.queueInputBuffer(i, 0, count * 2, time, if (sent) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                }
                val o = codec.dequeueOutputBuffer(info, WAIT)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { track = to.addTrack(codec.outputFormat); to.start() }
                if (o < 0) { if (sent && ++idle > 500) throw IOException(tr("The new voice couldn’t be saved")); continue }
                idle = 0
                if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) to.writeSampleData(track, codec.getOutputBuffer(o)!!, info)
                codec.releaseOutputBuffer(o, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
            to.stop()
        } finally { codec.release(); runCatching { to.release() } }
    }

    /** Nothing but the sound, and all of it. */
    private fun check(file: File, seconds: Float) {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(file.path)
            val said = listOf(MediaMetadataRetriever.METADATA_KEY_TITLE, MediaMetadataRetriever.METADATA_KEY_ARTIST, MediaMetadataRetriever.METADATA_KEY_AUTHOR, MediaMetadataRetriever.METADATA_KEY_WRITER, MediaMetadataRetriever.METADATA_KEY_ALBUM, MediaMetadataRetriever.METADATA_KEY_DATE, MediaMetadataRetriever.METADATA_KEY_LOCATION).mapNotNull(r::extractMetadata)
            val long = (r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0) / 1000f
            if (said.isNotEmpty() || kotlin.math.abs(long - seconds) > 0.5f) throw IOException(tr("The new voice couldn’t be saved"))
        } finally { r.release() }
    }

    companion object {
        const val MIME = "audio/ogg"
        private fun all(context: Context) = File(context.cacheDir, "voice")
        /** Deletes the voices that screens left when Android closed them, if they are more than a day old. */
        fun clean(context: Context, now: Long = System.currentTimeMillis()) { all(context).listFiles()?.filter { it.lastModified() < now - 86_400_000L }?.forEach(File::deleteRecursively) }
        private const val BARS = 27
        private const val NAME = "audio.ogg"
        private const val LONGEST = 600
        private const val WAIT = 10_000L
        /** Saving starts here: on a phone it takes four times as long as the change itself. */
        private const val SAVING = 0.2f
    }
}
