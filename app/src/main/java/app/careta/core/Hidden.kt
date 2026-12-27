package app.careta.core

import java.time.Instant
import java.util.Locale

/** A video inside a photo. Phones record a few seconds around the moment and most people never notice. */
data class Film(val seconds: Double, val sound: Boolean)

/** What a photo file holds next to the picture, which the usual metadata readers don't see or don't mention. */
class Hidden(
    /** Only for HEIC and AVIF, which say outside the metadata how to turn the picture: 1 to 8, as in EXIF. */
    val orientation: Int? = null,
    /** Only for HEIC and AVIF: the metadata, from its byte order mark on, or empty when there is none. */
    val exif: ByteArray? = null,
    /** HEIC and AVIF keep the notes of editing apps apart, and so do pictures that move. */
    val notes: Boolean = false,
    val film: Film? = null,
    /** Another whole picture, such as the one from before the background was blurred. */
    val other: Boolean = false,
    /** The country of the mobile network, which Samsung notes even with location turned off. Two letters. */
    val country: String? = null,
    /** The exact time, which Samsung writes a second time at the end of the file. */
    val made: Instant? = null,
) {
    companion object {
        /** Damaged or unknown files hold nothing we can name, and that is no reason to fail. */
        fun read(b: ByteArray): Hidden = runCatching { if (boxed(b)) heif(b) else if (b.size > 3 && b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte()) jpeg(b) else Hidden(notes = Moving.read(b)?.notes == true) }.getOrDefault(Hidden())

        private val BRANDS = setOf("mif1", "msf1", "heic", "heix", "heim", "heis", "hevc", "hevx", "avif", "avis")

        /** Whether this is HEIC, AVIF or another of that family. */
        fun boxed(b: ByteArray): Boolean = b.size > 16 && String(b, 4, 4, Charsets.ISO_8859_1) == "ftyp" &&
            runCatching { Box(b, "", 0, minOf(b.size, 256)).let { f -> (listOf(8) + (16 until f.s32(0) step 4)).any { f.name(it) in BRANDS } } }.getOrDefault(false)

        private fun heif(b: ByteArray): Hidden {
            // A last box that is cut short must not hide the ones before it.
            val top = top(b, 0, b.size)
            val meta = top.firstOrNull { it.type == "meta" } ?: return Hidden(1, ByteArray(0))
            val inside = meta.boxes(4)
            val main = inside.first { it.type == "pitm" }.let { if (it.u8(0) == 0) it.u16(4) else it.s32(4) }
            val kinds = HashMap<Int, String>(); val texts = HashSet<Int>()
            val list = inside.firstOrNull { it.type == "iinf" }
            for (i in list?.boxes(if (list.u8(0) == 0) 6 else 8).orEmpty()) {
                val version = i.u8(0); if (version < 2) continue
                val at = if (version == 2) 6 else 8
                val id = if (version == 2) i.u16(4) else i.s32(4)
                kinds[id] = i.name(at + 2)
                // An empty name, then the type of the content.
                if (kinds[id] == "mime") i.text(at + 6).split('\u0000').let { if ("application/rdf+xml" in it) texts += id }
            }
            val exif = kinds.entries.firstOrNull { it.value == "Exif" }?.let { e -> runCatching { item(b, inside, e.key) }.getOrNull() }?.let(::tiff)
            val end = tail(b)
            return Hidden(
                turn(inside, main), exif ?: ByteArray(0), texts.isNotEmpty(),
                top.firstOrNull { it.type == "mpvd" }?.let { runCatching { film(it.bytes()) }.getOrNull() } ?: end.film, end.other, end.country, end.made,
            )
        }

        private fun top(b: ByteArray, start: Int, end: Int): List<Box> {
            val found = ArrayList<Box>(); val all = Box(b, "", start, end); var i = 0
            while (i + 8 <= all.size) {
                val long = all.u32(i) == 1L
                if (long && i + 16 > all.size) break
                val n = when { long -> all.s64(i + 8); all.u32(i) == 0L -> (all.size - i).toLong(); else -> all.u32(i) }
                val head = if (long) 16 else 8
                if (n < head || n > all.size - i) break
                found += Box(b, all.name(i + 4), start + i + head, start + i + n.toInt()); i += n.toInt()
            }
            return found
        }

        /** The content of one item, which can lie in several pieces, in the file or in the index itself. */
        private fun item(b: ByteArray, meta: List<Box>, wanted: Int): ByteArray? {
            val t = meta.first { it.type == "iloc" }; val version = t.u8(0)
            val offsets = t.u8(4) shr 4; val lengths = t.u8(4) and 15; val bases = t.u8(5) shr 4; val indexes = if (version > 0) t.u8(5) and 15 else 0
            var i = 6
            fun next(n: Int): Long { var v = 0L; repeat(n) { v = v shl 8 or t.u8(i++).toLong() }; return v }
            repeat(next(if (version < 2) 2 else 4).toInt()) {
                val id = next(if (version < 2) 2 else 4).toInt()
                val inIndex = version > 0 && next(2).toInt() and 15 == 1
                next(2)
                val base = next(bases)
                val pieces = (0 until next(2).toInt()).map { next(indexes); base + next(offsets) to next(lengths) }
                if (id == wanted) {
                    val from = if (inIndex) meta.first { it.type == "idat" } else Box(b, "", 0, b.size)
                    return pieces.map { (at, n) -> from.bytes(Math.toIntExact(at), if (n == 0L) from.size - Math.toIntExact(at) else Math.toIntExact(n)) }.reduce(ByteArray::plus)
                }
            }
            return null
        }

        /**
         * Before the metadata come four bytes that say where it starts. Most phones put "Exif" and two zeros in between,
         * recent Samsungs don't, and Android's reader then finds nothing at all.
         */
        private fun tiff(item: ByteArray): ByteArray? {
            val x = Box(item, "", 0, item.size)
            return listOf(4L + x.u32(0), 10L, 4L, 0L).firstOrNull { at -> at + 8 <= x.size && x.name(at.toInt()).let { it == "II*\u0000" || it == "MM\u0000*" } }?.let { x.bytes(it.toInt()) }
        }

        /** The turns and mirrorings of the main picture, one after another, as the single number EXIF has for each outcome. */
        private fun turn(meta: List<Box>, main: Int): Int {
            val all = meta.firstOrNull { it.type == "iprp" }?.boxes().orEmpty()
            val kinds = all.firstOrNull { it.type == "ipco" }?.boxes().orEmpty()
            var quarters = 0; var mirrored = false
            for (t in all.filter { it.type == "ipma" }) {
                val wide = t.u8(3) and 1 == 1; var i = 8
                repeat(t.s32(4)) {
                    val id = if (t.u8(0) < 1) t.u16(i).also { i += 2 } else t.s32(i).also { i += 4 }
                    repeat(t.u8(i++)) {
                        val n = if (wide) (t.u16(i) and 0x7FFF).also { i += 2 } else t.u8(i++) and 0x7F
                        val p = if (id == main) kinds.getOrNull(n - 1) else null
                        when (p?.type) {
                            "irot" -> (p.u8(0) and 3).let { quarters += if (mirrored) it else 4 - it }
                            "imir" -> { if (p.u8(0) and 1 == 0) quarters += 2; mirrored = !mirrored }
                        }
                    }
                }
            }
            return (if (mirrored) listOf(2, 5, 4, 7) else listOf(1, 6, 3, 8))[quarters % 4]
        }

        private fun jpeg(b: ByteArray): Hidden {
            val parts = Jpeg.segments(b); val end = parts.last().end
            val (width, height) = size(b, parts) ?: return Hidden()
            val tail = tail(b)
            var at = end; var other = tail.other
            // More pictures follow right after the first. One can be the map that makes an HDR photo brighter, and that says so.
            while (at + 4 < b.size && b[at] == 0xFF.toByte() && b[at + 1] == 0xD8.toByte()) {
                val more = runCatching { Jpeg.segments(b, at) }.getOrNull() ?: break
                val map = more.filter { it.marker in 0xE1..0xE2 }.any { s -> String(b, s.start, s.end - s.start, Charsets.ISO_8859_1).let { "hdrgm" in it || "21496" in it || "HDRGainMap" in it || "hdrgainmap" in it } }
                if (!map) size(b, more)?.let { (w, h) -> if (w * 2 > width && h * 2 > height) other = true }
                at = more.last().end
            }
            return Hidden(film = tail.film ?: search(b, at)?.let { runCatching { film(b.copyOfRange(it, b.size)) }.getOrNull() }, other = other, country = tail.country, made = tail.made)
        }

        private fun size(b: ByteArray, parts: List<Jpeg.Segment>): Pair<Int, Int>? {
            val frame = parts.firstOrNull { it.marker in 0xC0..0xCF && it.marker !in listOf(0xC4, 0xC8, 0xCC) } ?: return null
            fun two(i: Int) = (b[frame.start + i].toInt() and 0xFF shl 8) or (b[frame.start + i + 1].toInt() and 0xFF)
            return two(7) to two(5)
        }

        /** Where a video starts, from [from] on. */
        private fun search(b: ByteArray, from: Int): Int? = (from + 4..b.size - 8).firstOrNull { b[it] == 'f'.code.toByte() && b[it + 1] == 't'.code.toByte() && b[it + 2] == 'y'.code.toByte() && b[it + 3] == 'p'.code.toByte() }?.minus(4)

        private fun film(video: ByteArray): Film? {
            val start = search(video, 0) ?: return null
            val index = top(video, start, video.size).firstOrNull { it.type == "moov" } ?: return null
            val head = index.need("mvhd")
            val (scale, length) = if (head.u8(0) == 1) head.u32(20) to head.s64(24) else head.u32(12) to head.u32(16)
            return Film(if (scale > 0) length.toDouble() / scale else 0.0, index.boxes().any { t -> t.type == "trak" && t.find("mdia", "hdlr")?.name(8) == "soun" })
        }

        private class Tail(val film: Film? = null, val other: Boolean = false, val country: String? = null, val made: Instant? = null)

        /** Samsung ends its photos with a list of named blocks. The list is at the very end and says how far back each block is. */
        private fun tail(b: ByteArray): Tail = runCatching {
            fun int(i: Int) = (3 downTo 0).fold(0) { v, k -> v shl 8 or (b[i + k].toInt() and 0xFF) }
            fun word(i: Int, n: Int) = String(b, i, n, Charsets.ISO_8859_1)
            if (b.size < 20 || word(b.size - 4, 4) != "SEFT") return Tail()
            val list = b.size - 8 - int(b.size - 8)
            if (word(list, 4) != "SEFH") return Tail()
            val blocks = (0 until int(list + 8).coerceIn(0, 200)).associate { k ->
                val at = list - int(list + 16 + 12 * k); val size = int(list + 20 + 12 * k); val name = int(at + 4)
                word(at + 8, name) to (at + 8 + name until at + size)
            }
            fun text(name: String) = blocks[name]?.takeIf { it.count() in 1..40 }?.let { word(it.first, it.count()).trim('\u0000', ' ') }
            Tail(
                blocks["MotionPhoto_Data"]?.let { r -> runCatching { film(b.copyOfRange(r.first, r.last + 1)) }.getOrNull() },
                blocks.any { (name, r) -> !r.isEmpty() && r.count() > 1000 && b[r.first] == 0xFF.toByte() && b[r.first + 1] == 0xD8.toByte() && !name.contains("Depth", true) },
                text("MCC_Data")?.toIntOrNull()?.let(Networks::country), text("Image_UTC_Data")?.toLongOrNull()?.takeIf { it > 0 }?.let(Instant::ofEpochMilli),
            )
        }.getOrDefault(Tail())
    }
}

/** Which country a mobile network is in, by the three digits its number starts with. From Android's own table, "MccTable". */
object Networks {
    private val codes = (
        "202gr 204nl 206be 208fr 212mc 213ad 214es 216hu 218ba 219hr 220rs 221xk 222it 225va 226ro 228ch 230cz 231sk 232at 234gb 235gb 238dk 240se 242no 244fi 246lt 247lv 248ee " +
        "250ru 255ua 257by 259md 260pl 262de 266gi 268pt 270lu 272ie 274is 276al 278mt 280cy 282ge 283am 284bg 286tr 288fo 289ge 290gl 292sm 293si 294mk 295li 297me 302ca 308pm " +
        "310us 311us 312us 313us 314us 315us 316us 330pr 332vi 334mx 338jm 340gp 342bb 344ag 346ky 348vg 350bm 352gd 354ms 356kn 358lc 360vc 362cw 363aw 364bs 365ai 366dm 368cu " +
        "370do 372ht 374tt 376tc 400az 401kz 402bt 404in 405in 406in 410pk 412af 413lk 414mm 415lb 416jo 417sy 418iq 419kw 420sa 421ye 422om 423ps 424ae 425il 426bh 427qa 428mn " +
        "429np 430ae 431ae 432ir 434uz 436tj 437kg 438tm 440jp 441jp 450kr 452vn 454hk 455mo 456kh 457la 460cn 461cn 466tw 467kp 470bd 472mv 502my 505au 510id 514tl 515ph 520th " +
        "525sg 528bn 530nz 534mp 535gu 536nr 537pg 539to 540sb 541vu 542fj 543wf 544as 545ki 546nc 547pf 548ck 549ws 550fm 551mh 552pw 553tv 554tk 555nu 602eg 603dz 604ma 605tn " +
        "606ly 607gm 608sn 609mr 610ml 611gn 612ci 613bf 614ne 615tg 616bj 617mu 618lr 619sl 620gh 621ng 622td 623cf 624cm 625cv 626st 627gq 628ga 629cg 630cd 631ao 632gw 633sc " +
        "634sd 635rw 636et 637so 638dj 639ke 640tz 641ug 642bi 643mz 645zm 646mg 647re 648zw 649na 650mw 651ls 652bw 653sz 654km 655za 657er 658sh 659ss 702bz 704gt 706sv 708hn " +
        "710ni 712cr 714pa 716pe 722ar 724br 730cl 732co 734ve 736bo 738gy 740ec 742gf 744py 746sr 748uy 750fk"
    ).split(' ').associate { it.take(3).toInt() to it.drop(3).uppercase(Locale.ROOT) }
    fun country(code: Int): String? = codes[code]
}
