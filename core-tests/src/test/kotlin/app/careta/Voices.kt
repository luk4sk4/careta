package app.careta

import app.careta.core.Voice
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.random.Random

/**
 * Changes the voice of every WAV in a folder, [times] times each, with the app's own code, for tools/voices.py to measure:
 * `./gradlew -p core-tests voices -Pfrom=folder -Pto=folder`.
 */
fun main(args: Array<String>) {
    val (from, to) = args.take(2).map(::File); val times = args.getOrNull(2)?.toInt() ?: 1; to.mkdirs()
    for (f in from.listFiles { f -> f.extension == "wav" }!!.sorted()) {
        val (x, rate) = wav(f.readBytes()); val s = Voice.resample(x, rate, Voice.RATE)
        File(to, "${f.nameWithoutExtension}.same.wav").writeBytes(wav(s))
        for (n in 1..times) { val new = Voice.other(s, Random(f.name.hashCode() * 31L + n)); File(to, "${f.nameWithoutExtension}.new$n.wav").writeBytes(wav(Voice.change(s, new))); println("${f.name} $n: ${Voice.middle(Voice.pitches(s)).toInt()} Hz -> $new") }
    }
}

private fun wav(b: ByteArray): Pair<FloatArray, Int> {
    val d = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN); var at = 12; var rate = 0; var channels = 1
    while (at + 8 <= b.size) {
        val name = String(b, at, 4); val size = d.getInt(at + 4)
        if (name == "fmt ") { channels = d.getShort(at + 10).toInt(); rate = d.getInt(at + 12); require(d.getShort(at + 22).toInt() == 16) { "Only 16 bits" } }
        if (name == "data") return FloatArray(minOf(size, b.size - at - 8) / 2 / channels) { i -> (0 until channels).sumOf { c -> d.getShort(at + 8 + (i * channels + c) * 2).toInt() } / 32768f / channels } to rate
        at += 8 + size + size % 2
    }
    error("No sound")
}

private fun wav(x: FloatArray): ByteArray = ByteBuffer.allocate(44 + x.size * 2).order(ByteOrder.LITTLE_ENDIAN).apply {
    put("RIFF".toByteArray()); putInt(36 + x.size * 2); put("WAVEfmt ".toByteArray()); putInt(16); putShort(1); putShort(1); putInt(Voice.RATE); putInt(Voice.RATE * 2); putShort(2); putShort(16); put("data".toByteArray()); putInt(x.size * 2)
    for (v in x) putShort((v.coerceIn(-1f, 1f) * 32767).toInt().toShort())
}.array()
