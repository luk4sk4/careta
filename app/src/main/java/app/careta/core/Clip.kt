package app.careta.core

import java.nio.channels.FileChannel
import java.time.Instant
import kotlin.math.max

/** What a video gives away without anyone seeing it. */
data class Clip(
    val made: Instant?, val seconds: Double, val width: Int, val height: Int, val lat: Double?, val lon: Double?,
    val phone: String?, val software: String?, val owner: String?,
    /** Other labels, by the name they have in the file. */
    val notes: Map<String, String>,
    /** Tracks that are neither picture nor sound, such as motion or a GPS log, by type. */
    val tracks: List<String>,
    /** Seconds that were trimmed off but are still in the file. */
    val trimmed: Double,
    /** Bytes that belong to no track and no label. */
    val loose: Long,
) {
    /** Recorded by a phone's camera, not a screen recording or a download. */
    val fromCamera get() = phone != null || "com.android.capture.fps" in notes

    companion object {
        fun read(file: FileChannel): Clip = Mp4(file).let(::read)

        internal fun read(m: Mp4): Clip {
            val found = LinkedHashMap<String, String>()
            labels(m.moov, found)
            for (p in m.parts) if (p.type in listOf("meta", "udta", "uuid")) runCatching { val b = m.load(p); if (p.type == "uuid") xmp(b, found) else label(b, found) }
            fun first(vararg names: String) = names.firstNotNullOfOrNull { found[it]?.trim()?.takeIf(String::isNotEmpty) }
            fun apple(s: String) = "com.apple.quicktime.$s"
            val place = first(*PLACE, apple("location.ISO6709"))?.let(POINT::find)?.destructured?.let { (a, b) -> a.toDouble() to b.toDouble() }?.takeIf { it.first != 0.0 || it.second != 0.0 }
            val make = first(*MAKE, apple("make")); val model = first(*MODEL, apple("model"))
            val named = PLACE.toList() + MAKE + MODEL + SOFTWARE + OWNER + listOf("location.ISO6709", "make", "model", "software", "author", "artist").map(::apple)
            val video = m.tracks.firstOrNull { it.kind == "vide" }
            // Samples sit in "mdat". Whatever else is in there isn't shown by any player.
            val room = m.parts.filter { it.type !in listOf("ftyp", "moov", "free", "skip", "wide", "meta", "udta", "uuid") }.sumOf { it.end - it.start - if (it.type == "mdat") 8 else 0 }
            val used = m.tracks.sumOf { t -> t.sizes.sumOf { it.toLong() } }
            return Clip(
                m.made, m.seconds, video?.width ?: 0, video?.height ?: 0, place?.first, place?.second,
                listOfNotNull(make?.replaceFirstChar(Char::uppercase)?.takeIf { model?.startsWith(it, true) != true }, model).joinToString(" ").ifEmpty { null },
                first("com.android.version")?.let { "Android $it" } ?: first(apple("software"), *SOFTWARE),
                first(*OWNER, apple("author"), apple("artist")),
                found.filterKeys { it !in named }, m.tracks.filter { it.kind != "vide" && it.kind != "soun" }.map { it.entry.type },
                m.tracks.filter { it.kind == "vide" }.maxOfOrNull(::hidden) ?: 0.0, max(0, room - used).let { if (it <= 8) 0 else it },
            )
        }

        private fun hidden(t: Track) = (0 until t.count).sumOf { i -> if (t.shown[i] + t.lasts(i) <= t.from || t.shown[i] >= t.until) t.lasts(i) else 0L }.toDouble() / t.scale

        private val PLACE = arrayOf("\u00A9xyz", "@xyz", "loci")
        private val MAKE = arrayOf("com.android.manufacturer", "\u00A9mak", "@mak")
        private val MODEL = arrayOf("com.android.model", "mdln", "\u00A9mod", "@mod")
        private val SOFTWARE = arrayOf("\u00A9swr", "@swr", "\u00A9too", "encoder", "com.android.version")
        private val OWNER = arrayOf("auth", "perf", "cprt", "\u00A9ART", "\u00A9aut", "\u00A9cpy")
        private val POINT = Regex("([+-]\\d+(?:\\.\\d+)?)([+-]\\d+(?:\\.\\d+)?)")

        /** Labels can hang from the film or from any of its tracks. A label that can't be read doesn't hide the others. */
        private fun labels(box: Box, found: MutableMap<String, String>) {
            for (b in runCatching { box.boxes() }.getOrDefault(emptyList())) when (b.type) {
                "trak", "mdia" -> labels(b, found)
                "udta", "meta", "uuid" -> runCatching { if (b.type == "uuid") xmp(b, found) else label(b, found) }
            }
        }

        private fun xmp(b: Box, found: MutableMap<String, String>) { found["XMP"] = b.text(minOf(16, b.size)).take(200) }

        private fun label(b: Box, found: MutableMap<String, String>) {
            if (b.type == "meta") {
                // Phones and QuickTime leave out four bytes that the MP4 standard has here.
                val inside = b.boxes(if (b.size >= 8 && b.name(4) == "hdlr") 0 else 4)
                val keys = inside.firstOrNull { it.type == "keys" }?.boxes(8)?.map { it.text(0) }
                for (item in inside.firstOrNull { it.type == "ilst" }?.boxes().orEmpty()) {
                    val name = if (keys == null) item.type else keys.getOrNull(item.type.fold(0) { n, c -> n shl 8 or c.code } - 1) ?: continue
                    val data = item.boxes().firstOrNull { it.type == "data" } ?: continue
                    found.putIfAbsent(name, if (data.s32(0) == 1) data.text(8) else data.bytes(8).joinToString("") { "%02x".format(it) }.take(64))
                }
            } else for (l in b.boxes()) runCatching {
                when {
                    l.type == "meta" -> label(l, found)
                    l.type == "smta" -> l.boxes(4).firstOrNull { it.type == "mdln" }?.let { found.putIfAbsent("mdln", it.text(0)) }
                    l.type == "XMP_" -> found["XMP"] = l.text(0).take(200)
                    l.type == "loci" -> { var i = 6; while (l.u8(i++) != 0) Unit; found["loci"] = "%+.5f%+.5f".format(java.util.Locale.ROOT, l.s32(i + 5) / 65536.0, l.s32(i + 1) / 65536.0) }
                    l.type[0] == '\u00A9' || l.type[0] == '@' -> l.text(4, minOf(l.u16(0), l.size - 4)).let { if (it.isNotEmpty()) found.putIfAbsent(l.type, it) }
                    l.type in listOf("auth", "titl", "dscp", "cprt", "perf", "albm", "gnre") -> found.putIfAbsent(l.type, l.text(6))
                    l.bytes().any { it.toInt() != 0 } -> found.putIfAbsent(l.type, l.text(0, minOf(l.size, 64)).filter { it.code >= 32 })
                }
            }
        }
    }
}
