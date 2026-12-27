package app.careta.media

import app.careta.core.tr
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorSpace
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import app.careta.core.BrightMap
import app.careta.core.Camera
import app.careta.core.DateMode
import app.careta.core.Fake
import app.careta.core.Faker
import app.careta.core.Generator
import app.careta.core.Geo
import app.careta.core.Hidden
import app.careta.core.Identity
import app.careta.core.Jpeg
import app.careta.core.JpegStyle
import app.careta.core.JpegWriter
import app.careta.core.Moving
import app.careta.core.NameStyle
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

/** A finished file that passed its check. [identity] is null when metadata was only removed. */
sealed class Output(val name: String, val mime: String, val identity: Identity?, val taken: Instant?) {
    abstract fun write(to: OutputStream)
}

class PhotoOutput(val bytes: ByteArray, name: String, mime: String, identity: Identity?, taken: Instant?) : Output(name, mime, identity, taken) {
    override fun write(to: OutputStream) = to.write(bytes)
}

/** Why a photo or video has no copy, in words for the person. */
class NotSafe(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * Turns a photo into a copy. The picture is always drawn again from its pixels, so nothing hidden in the original
 * file can come along, and the result is read back and checked before anyone gets it. Only pictures that move keep
 * their frames as they are, see [Moving].
 */
class Processor(context: Context) {
    private val resolver = context.contentResolver
    private val originals = Originals(context)

    /** A photo read into memory once, so everything after that looks at the same bytes. */
    private class Photo(val bytes: ByteArray) {
        val hidden = Hidden.read(bytes)
        // Android's reader misses the metadata and the turn of some HEIC photos, so there it only gets the block Careta found.
        val exif = hidden.exif?.let { ExifInterface(ByteArrayInputStream("Exif\u0000\u0000".toByteArray() + it.ifEmpty()), ExifInterface.STREAM_TYPE_EXIF_DATA_ONLY) } ?: ExifInterface(ByteArrayInputStream(bytes))
        val orientation = hidden.orientation ?: exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, 1).takeIf { it in 1..8 } ?: 1
        val size = BitmapFactory.Options().apply {
            inJustDecodeBounds = true
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, this)
            if (outWidth <= 0 || outHeight <= 0) throw NotSafe(tr("This file isn’t a picture Careta can read."))
        }

        /** What a copy that still moves would be, or null for a picture that stands still. A damaged one stands still too. */
        fun moving() = runCatching { Moving.read(bytes) }.getOrNull()

        private fun ByteArray.ifEmpty() = if (isEmpty()) byteArrayOf(0x49, 0x49, 0x2A, 0, 8, 0, 0, 0, 0, 0, 0, 0, 0, 0) else this
    }

    private fun open(uri: Uri) = Photo((originals.first(uri, resolver::openInputStream) ?: throw IOException("Can't open the photo")).use(InputStream::readBytes))

    fun facts(uri: Uri): Facts = open(uri).let { FactsReader.read(it.exif, it.hidden, it.size.outWidth, it.size.outHeight, originals.name(uri), ZoneId.systemDefault()) }

    /**
     * [identity] null means remove everything. With [onlyCameraPhotos], pictures that never had camera data
     * (screenshots, downloads) are cleaned instead of disguised, because camera data on a screenshot looks fake. No camera
     * makes GIFs either, so pictures that move are always only cleaned. With [covers] they become a photo that stands still.
     * [by] is how many minutes to move the time, earlier when negative. [covers] are painted over before anything else, so what was there never reaches the copy or its thumbnail.
     */
    fun make(uri: Uri, key: Long, identity: Identity?, dates: DateMode, seed: Long, onlyCameraPhotos: Boolean = false, now: Instant = Instant.now(), covers: Covers = Covers.NONE, by: Int = Faker.USUAL): PhotoOutput = try {
        val photo = open(uri)
        val moving = if (covers.covers.isEmpty()) photo.moving() else null
        val fallback = LocalDateTime.ofInstant(originals.added(uri) ?: now, ZoneId.systemDefault())
        val source = FactsReader.source(photo.exif, photo.orientation, photo.size.outWidth, photo.size.outHeight, key, fallback)
        if (moving != null) keep(moving, photo, key, seed)
        else if (identity == null || (onlyCameraPhotos && !source.fromCamera)) remove(photo, key, seed, covers)
        else disguise(photo, Faker.plan(source, identity, dates, seed, now, by), identity, covers)
    } catch (e: NotSafe) {
        throw e
    } catch (e: OutOfMemoryError) {
        throw NotSafe(tr("This photo is too large for your phone’s free memory."), e)
    } catch (e: SecurityException) {
        throw NotSafe(tr("Careta isn’t allowed to open this photo."), e)
    } catch (e: IOException) {
        throw NotSafe(tr("The photo couldn’t be read. It may have been moved or deleted."), e)
    } catch (e: IllegalArgumentException) {
        throw NotSafe(tr("The copy didn’t pass its check, so it was thrown away."), e)
    }

    /** Whether the picture moves. */
    fun moves(uri: Uri) = open(uri).moving() != null

    /** The photo the right way up, with its long side between [long] and twice that. */
    fun upright(uri: Uri, long: Int): Bitmap = open(uri).let { turn(decode(it, long), it.orientation) }

    private fun disguise(photo: Photo, fake: Fake, identity: Identity, covers: Covers): PhotoOutput {
        val vivid = fake.whole && fake.look.vivid
        val seen = decode(photo, max(fake.width, fake.height), if (vivid) ColorSpace.Named.DISPLAY_P3 else ColorSpace.Named.SRGB)
        val map = if (fake.bright) bright(seen, photo, fake, covers) else null
        val decoded = covers.paint(seen, photo.orientation)
        val picture = fill(if (fake.upright) turn(decoded, photo.orientation) else decoded, fake.width, fake.height)
        // The numbers stay as they are for wide colours. Without this, Android would turn them into ordinary ones when they are read.
        if (vivid) picture.setColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
        val (tw, th) = Camera.small(fake.phone, fake.width, fake.height)
        val thumb = if (tw < fake.width) fill(picture, tw, th, keep = true) else null
        val saved = Camera.resaved(fake.phone)
        // The metadata block can't hold more than 64 KB. Few small pictures come near.
        val thumbnail = thumb?.let { t -> fake.look.small.asSequence().map { Jpeg.rebuild(jpeg(t, it), null, if (fake.look.vivid && !vivid) saved else fake.look.smallMarks) }.firstOrNull { it.size < fake.look.room } }
        val plain = if (fake.whole) Jpeg.rebuild(jpeg(picture, fake.look.style), fake.exif(thumbnail), fake.look.marks, fake.look.late) else Jpeg.rebuild(jpeg(picture, 95), fake.exif(thumbnail), saved)
        val bytes = map?.let { BrightMap.join(plain, it, samsung = fake.phone.names == NameStyle.SAMSUNG) } ?: plain
        picture.recycle(); thumb?.recycle()
        checkDisguise(bytes, fake, identity)
        return PhotoOutput(bytes, fake.name, "image/jpeg", identity, fake.taken)
    }

    /** What an HDR screen may show brighter, drawn again like the picture itself. Null when the photo has no such map or Android can't read it. */
    private fun bright(from: Bitmap, photo: Photo, fake: Fake, covers: Covers): BrightMap? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return null
        val gain = from.gainmap ?: return null
        fun same(v: FloatArray) = v.all { abs(it - v[0]) < 0.01f }
        // Maps with a different brightness per colour are rare and neither phone writes them.
        if (!same(gain.ratioMin) || !same(gain.ratioMax) || !same(gain.gamma)) return null
        val white = ln(gain.ratioMax[0].toDouble()) / ln(2.0); val black = ln(gain.ratioMin[0].toDouble()) / ln(2.0)
        val stops = if (fake.phone.names == NameStyle.SAMSUNG) BrightMap.SAMSUNG_STOPS else white
        if (!(stops > 0.01 && stops < 10 && black.isFinite()) || gain.gamma[0] <= 0) return null
        val raw = gain.gainmapContents.let { m -> val px = IntArray(m.width * m.height); m.copy(Bitmap.Config.ARGB_8888, false).run { getPixels(px, 0, width, 0, 0, width, height); recycle() }
            // Maps without colour come as see-through black.
            val shift = if (m.config == Bitmap.Config.ALPHA_8) 24 else 8
            for (i in px.indices) px[i] = Color.BLACK or (px[i] ushr shift and 0xFF) * 0x010101
            Bitmap.createBitmap(m.width, m.height, Bitmap.Config.ARGB_8888).apply { setPixels(px, 0, width, 0, 0, width, height) } }
        val hidden = covers.black(raw, photo.orientation)
        val small = fill(if (fake.upright) turn(hidden, photo.orientation) else hidden, (fake.width + 2) / 4, (fake.height + 2) / 4)
        val px = IntArray(small.width * small.height).also { small.getPixels(it, 0, small.width, 0, 0, small.width, small.height) }
        val grey = ByteArray(px.size) { px[it].toByte() }
        BrightMap.rescaled(grey, black, white, gain.gamma[0].toDouble(), stops)
        return BrightMap(small.width, small.height, grey, stops).also { small.recycle() }
    }

    private fun keep(m: Moving, photo: Photo, key: Long, seed: Long): PhotoOutput {
        require(Moving.read(m.bytes)?.run { !notes && bytes.contentEquals(m.bytes) } == true) { "Leftover notes" }
        checkClean(m.bytes, png = true)
        val seen = Photo(m.bytes).size; require(seen.outWidth == photo.size.outWidth && seen.outHeight == photo.size.outHeight) { "Another size" }
        return PhotoOutput(m.bytes, name(seed, key, m.ending), m.mime, null, null)
    }

    private fun name(seed: Long, key: Long, ending: String) = "image_%06d.%s".format(Locale.ROOT, originals.number(seed, key), ending)

    private fun remove(photo: Photo, key: Long, seed: Long, covers: Covers): PhotoOutput {
        val upright = turn(covers.paint(decode(photo, MAX_SIDE), photo.orientation), photo.orientation)
        val png = photo.size.outMimeType == "image/png"
        val bytes = if (png) ByteArrayOutputStream().also { upright.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        else Jpeg.rebuild(jpeg(upright, 95), null)
        upright.recycle()
        checkClean(bytes, png)
        return PhotoOutput(bytes, name(seed, key, if (png) "png" else "jpg"), if (png) "image/png" else "image/jpeg", null, null)
    }

    /** Decodes to [colours], already close to the wanted size, so large photos don't exhaust memory. */
    private fun decode(photo: Photo, longSide: Int, colours: ColorSpace.Named = ColorSpace.Named.SRGB): Bitmap {
        val options = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inPreferredColorSpace = ColorSpace.get(colours)
            inSampleSize = 1
            inMutable = true
            while (max(photo.size.outWidth, photo.size.outHeight) / (inSampleSize * 2) >= longSide) inSampleSize *= 2
        }
        return BitmapFactory.decodeByteArray(photo.bytes, 0, photo.bytes.size, options) ?: throw NotSafe(tr("This file isn’t a picture Careta can read."))
    }

    /** Scales to cover the target and trims the sliver that doesn't fit. */
    private fun fill(from: Bitmap, w: Int, h: Int, keep: Boolean = false): Bitmap {
        val scale = min(from.width / w.toDouble(), from.height / h.toDouble())
        val cw = (w * scale).toInt().coerceIn(1, from.width); val ch = (h * scale).toInt().coerceIn(1, from.height)
        val x = (from.width - cw) / 2; val y = (from.height - ch) / 2
        val to = Bitmap.createBitmap(max(1, w), max(1, h), Bitmap.Config.ARGB_8888, true, from.colorSpace ?: ColorSpace.get(ColorSpace.Named.SRGB))
        Canvas(to).drawBitmap(from, Rect(x, y, x + cw, y + ch), Rect(0, 0, to.width, to.height), Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG))
        if (!keep) from.recycle()
        return to
    }

    private fun turn(from: Bitmap, orientation: Int): Bitmap {
        val m = upright(orientation) ?: return from
        return Bitmap.createBitmap(from, 0, 0, from.width, from.height, m, true).also { if (it !== from) from.recycle() }
    }

    private fun jpeg(b: Bitmap, style: JpegStyle) = JpegWriter.write(style, b.width, b.height) { y, count, into -> b.getPixels(into, 0, b.width, 0, y, b.width, count) }

    private fun jpeg(b: Bitmap, quality: Int) = ByteArrayOutputStream().also {
        if (!b.compress(Bitmap.CompressFormat.JPEG, quality, it)) throw IOException("Can't write the copy")
    }.toByteArray()

    companion object {
        private const val MAX_SIDE = 4096

        /** How a camera that was held in [orientation] has to turn its picture, or null when it is fine as it is. */
        internal fun upright(orientation: Int): Matrix? = Matrix().apply {
            when (orientation) {
                2 -> setScale(-1f, 1f); 3 -> setRotate(180f); 4 -> setScale(1f, -1f)
                5 -> { setRotate(90f); postScale(-1f, 1f) }
                6 -> setRotate(90f)
                7 -> { setRotate(-90f); postScale(-1f, 1f) }
                8 -> setRotate(-90f)
                else -> return null
            }
        }

        fun checkDisguise(whole: ByteArray, fake: Fake, id: Identity) {
            val bytes = BrightMap.split(whole)?.also { require(fake.bright) { "Unexpected map" } } ?: whole
            require(Jpeg.metadataMarkers(bytes).firstOrNull() == 0xE1 && Jpeg.onlyMarksAfterFirst(bytes)) { "Unexpected metadata" }
            require(!Jpeg.hasTrailingData(bytes)) { "Data after the picture" }
            val e = ExifInterface(ByteArrayInputStream(bytes))
            require(e.getAttribute(ExifInterface.TAG_MAKE) == fake.phone.make && e.getAttribute(ExifInterface.TAG_MODEL) == fake.phone.written) { "Wrong phone" }
            val at = requireNotNull(e.latLong) { "No place" }
            require(Geo.metres(at[0], at[1], id.city.lat, id.city.lon) < Generator.AREA_METRES + 100) { "Wrong place" }
            require((FactsReader.taken(e) != null) == (fake.taken != null)) { "Wrong date" }
            require(e.getAttribute(ExifInterface.TAG_MAKER_NOTE) == null && e.getAttribute(ExifInterface.TAG_XMP) == null) { "Leftover notes" }
        }

        fun checkClean(bytes: ByteArray, png: Boolean) {
            if (!png) {
                require(Jpeg.metadataMarkers(bytes).isEmpty() && !Jpeg.hasTrailingData(bytes)) { "Leftover metadata" }
            }
            val e = ExifInterface(ByteArrayInputStream(bytes))
            require(e.latLong == null && e.getAttribute(ExifInterface.TAG_MODEL) == null && FactsReader.taken(e) == null) { "Leftover metadata" }
        }
    }
}
