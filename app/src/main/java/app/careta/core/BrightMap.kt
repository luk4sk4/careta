package app.careta.core

import java.util.Locale
import kotlin.math.roundToInt

/**
 * The second, small grey picture of an HDR photo ("Ultra HDR", or a gain map). It says which parts a good screen may show
 * brighter than white: a lamp, the sky, a reflection. White in the map means [stops] times twice as bright, black means as it is.
 *
 * It is written byte for byte as Google's and Samsung's cameras do, going by real photos of a Pixel 8 and a Galaxy S24.
 */
class BrightMap(val width: Int, val height: Int, val grey: ByteArray, val stops: Double) {
    init { require(grey.size == width * height && stops > 0 && stops < 10) }

    companion object {
        /** Samsung's camera always lets the brightest spot be this much brighter. */
        const val SAMSUNG_STOPS = 2.3
        private const val XMP = "http://ns.adobe.com/xap/1.0/\u0000"
        private const val SPACE = "http://ns.adobe.com/hdr-gain-map/1.0/"
        private val JFIF = byteArrayOf(0x4A, 0x46, 0x49, 0x46, 0, 1, 2, 0, 0, 1, 0, 1, 0, 0)

        private fun block(marker: Int, body: ByteArray): ByteArray {
            val n = body.size + 2; require(n <= 0xFFFF)
            return byteArrayOf(-1, marker.toByte(), (n shr 8).toByte(), n.toByte()) + body
        }

        /** Tells that a map of [length] bytes follows. */
        private fun contents(samsung: Boolean, length: Int) = XMP + if (samsung) """<x:xmpmeta
  xmlns:x="adobe:ns:meta/"
  x:xmptk="Adobe XMP Core 5.1.2">
  <rdf:RDF
    xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
    <rdf:Description
      xmlns:Container="http://ns.google.com/photos/1.0/container/"
      xmlns:Item="http://ns.google.com/photos/1.0/container/item/"
      xmlns:hdrgm="$SPACE"
      hdrgm:Version="1.0">
      <Container:Directory>
        <rdf:Seq>
          <rdf:li
            rdf:parseType="Resource">
            <Container:Item
              Item:Semantic="Primary"
              Item:Mime="image/jpeg"/>
          </rdf:li>
          <rdf:li
            rdf:parseType="Resource">
            <Container:Item
              Item:Semantic="GainMap"
              Item:Mime="image/jpeg"
              Item:Length="$length"/>
          </rdf:li>
        </rdf:Seq>
      </Container:Directory>
    </rdf:Description>
  </rdf:RDF>
</x:xmpmeta>
""" + " ".repeat(1024) else """<x:xmpmeta xmlns:x="adobe:ns:meta/" x:xmptk="Adobe XMP Core 5.1.0-jc003">
  <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
    <rdf:Description rdf:about=""
        xmlns:hdrgm="$SPACE"
        xmlns:Container="http://ns.google.com/photos/1.0/container/"
        xmlns:Item="http://ns.google.com/photos/1.0/container/item/"
      hdrgm:Version="1.0">
      <Container:Directory>
        <rdf:Seq>
          <rdf:li rdf:parseType="Resource">
            <Container:Item
              Item:Semantic="Primary"
              Item:Mime="image/jpeg"/>
          </rdf:li>
          <rdf:li rdf:parseType="Resource">
            <Container:Item
              Item:Semantic="GainMap"
              Item:Mime="image/jpeg"
              Item:Length="$length"/>
          </rdf:li>
        </rdf:Seq>
      </Container:Directory>
    </rdf:Description>
  </rdf:RDF>
</x:xmpmeta>
"""

        private fun number(v: Double) = "%.6f".format(Locale.ROOT, v)

        /** How to read the map. */
        private fun reading(samsung: Boolean, stops: String) = XMP + if (samsung) """<x:xmpmeta
  xmlns:x="adobe:ns:meta/"
  x:xmptk="Adobe XMP Core 5.5.0">
  <rdf:RDF
    xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
    <rdf:Description
      rdf:about=""
      xmlns:hdrgm="$SPACE"
      hdrgm:Version="1.0"
      hdrgm:GainMapMin="0.000000"
      hdrgm:GainMapMax="$stops"
      hdrgm:Gamma="1.000000"
      hdrgm:OffsetSDR="0.000000"
      hdrgm:OffsetHDR="0.000000"
      hdrgm:HDRCapacityMin="0.000000"
      hdrgm:HDRCapacityMax="$stops"
      hdrgm:BaseRenditionIsHDR="False"/>
  </rdf:RDF>
</x:xmpmeta>
""" else """<?xpacket begin="${'\uFEFF'}" id="W5M0MpCehiHzreSzNTczkc9d"?>
<x:xmpmeta xmlns:x="adobe:ns:meta/" x:xmptk="XMP Core 5.5.0">
 <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
  <rdf:Description rdf:about=""
    xmlns:hdrgm="$SPACE"
   hdrgm:Version="1.0"
   hdrgm:GainMapMin="0.000000"
   hdrgm:GainMapMax="$stops"
   hdrgm:HDRCapacityMin="0.000000"
   hdrgm:HDRCapacityMax="$stops"
   hdrgm:OffsetHDR="0.000000"
   hdrgm:OffsetSDR="0.000000"/>
 </rdf:RDF>
</x:xmpmeta>
       
<?xpacket end="w"?>"""

        /** The index of all pictures in the file, in the CIPA format cameras use. Places count from its byte order mark on. */
        private fun index(first: Int, second: Int, away: Int): ByteArray {
            fun int(v: Int) = byteArrayOf(v.toByte(), (v shr 8).toByte(), (v shr 16).toByte(), (v shr 24).toByte())
            fun entry(tag: Int, kind: Int, count: Int, value: ByteArray) = byteArrayOf(tag.toByte(), (tag shr 8).toByte(), kind.toByte(), 0) + int(count) + value
            return "MPF\u0000II*\u0000".toByteArray() + int(8) + byteArrayOf(3, 0) +
                entry(0xB000, 7, 4, "0100".toByteArray()) + entry(0xB001, 4, 1, int(2)) + entry(0xB002, 7, 32, int(50)) + int(0) +
                int(0x030000) + int(first) + int(0) + int(0) + int(0) + int(second) + int(away) + int(0)
        }

        /** Where the map's own notes go: after the marks of the camera, which come first in every phone we know. */
        private fun after(jpeg: ByteArray) = Jpeg.segments(jpeg).takeWhile { it.marker in 0xE0..0xE2 }.last().end

        private fun join(plain: ByteArray, map: ByteArray, stops: String, samsung: Boolean): ByteArray {
            val notes = block(0xE1, reading(samsung, stops).toByteArray()); val mark = block(0xE0, JFIF)
            val second = map.copyOf(2) + (if (samsung) notes + mark else mark + notes) + map.copyOfRange(2, map.size)
            val at = after(plain); val what = block(0xE1, contents(samsung, second.size).toByteArray())
            val first = plain.size + what.size + 90
            return plain.copyOf(at) + what + block(0xE2, index(first, second.size, first - at - what.size - 8)) + plain.copyOfRange(at, plain.size) + second
        }

        /** A photo with its map. */
        fun join(plain: ByteArray, map: BrightMap, samsung: Boolean): ByteArray {
            val style = JpegStyle.quality(if (samsung) 94 else 90).copy(grey = true, order = if (samsung) "QFHHR" else "QFHH", restart = if (samsung) JpegStyle.ROW else 0)
            val bytes = JpegWriter.write(style, map.width, map.height) { y, count, into -> for (i in 0 until count * map.width) { val v = map.grey[y * map.width + i].toInt() and 0xFF; into[i] = v * 0x010101 } }
            return join(plain, bytes, number(map.stops), samsung)
        }

        /**
         * The photo without its map, or null when it has none. Putting both together again must give the same file to the last
         * byte, which proves that nothing else is in there.
         */
        fun split(jpeg: ByteArray): ByteArray? {
            val parts = Jpeg.segments(jpeg); val end = parts.last().end
            val index = parts.firstOrNull { it.marker == 0xE2 && jpeg[it.start + 4] == 'M'.code.toByte() }; if (index == null && end == jpeg.size) return null
            val what = parts.getOrNull(parts.indexOf(index) - 1); require(index != null && what != null && what.marker == 0xE1) { "Something unknown after the picture" }
            val plain = jpeg.copyOf(what.start) + jpeg.copyOfRange(index.end, end)
            val second = jpeg.copyOfRange(end, jpeg.size)
            val own = Jpeg.segments(second); require(own.last().end == second.size) { "Data after the map" }
            val stops = own.firstOrNull { it.marker == 0xE1 }?.let { Regex("GainMapMax=\"(\\d\\.\\d{6})\"").find(String(second, it.start, it.end - it.start, Charsets.UTF_8)) }?.groupValues?.get(1)
            val map = Jpeg.rebuild(second, null)
            require(stops != null && listOf(true, false).any { join(plain, map, stops, it).contentEquals(jpeg) }) { "Something unknown around the map" }
            return plain
        }

        /** Notes that say nothing but "this is an HDR photo". */
        fun harmless(xmp: String) = "HasExtendedXMP" !in xmp && Regex("xmlns:\\w+=[\"']([^\"']+)[\"']").findAll(xmp).map { it.groupValues[1] }.toList().let { all ->
            SPACE in all && all.all { it in setOf(SPACE, "adobe:ns:meta/", "http://www.w3.org/1999/02/22-rdf-syntax-ns#", "http://ns.google.com/photos/1.0/container/", "http://ns.google.com/photos/1.0/container/item/") }
        }

        /** Makes [grey] fit [stops], when its white meant [white] stops, its black [black], and its middle was bent by [gamma]. */
        fun rescaled(grey: ByteArray, black: Double, white: Double, gamma: Double, stops: Double) {
            val table = ByteArray(256) { v -> ((black + (white - black) * Math.pow(v / 255.0, 1 / gamma)) / stops * 255).roundToInt().coerceIn(0, 255).toByte() }
            for (i in grey.indices) grey[i] = table[grey[i].toInt() and 0xFF]
        }
    }
}
