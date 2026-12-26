package app.careta.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorSpace
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.exifinterface.media.ExifInterface
import app.careta.core.DateMode
import app.careta.core.Fake
import app.careta.core.Faker
import app.careta.core.Generator
import app.careta.core.Geo
import app.careta.core.Identity
import app.careta.core.Jpeg
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/** A finished file that passed its check. [identity] is null when metadata was only removed. */
class Output(val bytes: ByteArray, val name: String, val mime: String, val identity: Identity?, val taken: Instant?)

/** Why a photo has no copy, in words for the person. */
class NotSafe(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * Turns a photo into a copy. The picture is always drawn again from its pixels, so nothing hidden in the original
 * file can come along, and the result is read back and checked before anyone gets it.
 */
class Processor(private val context: Context) {
    private val resolver = context.contentResolver

    /** The unredacted original where Android allows it, otherwise whatever we may read. */
    private fun open(uri: Uri): InputStream {
        if (uri.authority == MediaStore.AUTHORITY) {
            try {
                resolver.openInputStream(MediaStore.setRequireOriginal(uri))?.let { return it }
            } catch (_: SecurityException) {
            } catch (_: UnsupportedOperationException) {
            } catch (_: IOException) {
            }
        }
        return resolver.openInputStream(uri) ?: throw IOException("Can't open the photo")
    }

    // Buffered on purpose: given a plain file stream, ExifInterface reads the thumbnail later, after the file is closed.
    private fun exif(uri: Uri) = open(uri).use { ExifInterface(it.buffered()) }

    private fun bounds(uri: Uri): BitmapFactory.Options = BitmapFactory.Options().apply {
        inJustDecodeBounds = true
        open(uri).use { BitmapFactory.decodeStream(it, null, this) }
        if (outWidth <= 0 || outHeight <= 0) throw NotSafe("This file isn’t a picture Careta can read.")
    }

    fun facts(uri: Uri): Facts = bounds(uri).let { FactsReader.read(exif(uri), it.outWidth, it.outHeight, displayName(uri)) }

    private fun displayName(uri: Uri) =
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } ?: ""

    /**
     * [identity] null means remove everything. With [onlyCameraPhotos], pictures that never had camera data
     * (screenshots, downloads) are cleaned instead of disguised, because camera data on a screenshot looks fake.
     */
    fun make(uri: Uri, key: Long, identity: Identity?, dates: DateMode, seed: Long, onlyCameraPhotos: Boolean = false, now: Instant = Instant.now()): Output = try {
        val size = bounds(uri)
        val exif = exif(uri)
        val fallback = LocalDateTime.ofInstant(added(uri) ?: now, ZoneId.systemDefault())
        val source = FactsReader.source(exif, size.outWidth, size.outHeight, key, fallback)
        if (identity == null || (onlyCameraPhotos && !source.fromCamera)) remove(uri, source.orientation, size, key, seed)
        else disguise(uri, size, Faker.plan(source, identity, dates, seed, now), identity)
    } catch (e: NotSafe) {
        throw e
    } catch (e: OutOfMemoryError) {
        throw NotSafe("This photo is too large for your phone’s free memory.", e)
    } catch (e: SecurityException) {
        throw NotSafe("Careta isn’t allowed to open this photo.", e)
    } catch (e: IOException) {
        throw NotSafe("The photo couldn’t be read. It may have been moved or deleted.", e)
    } catch (e: IllegalArgumentException) {
        throw NotSafe("The copy didn’t pass its check, so it was thrown away.", e)
    }

    private fun added(uri: Uri): Instant? = runCatching {
        resolver.query(uri, arrayOf(MediaStore.MediaColumns.DATE_ADDED), null, null, null)?.use {
            if (it.moveToFirst()) it.getLong(0).takeIf { s -> s > 0 }?.let(Instant::ofEpochSecond) else null
        }
    }.getOrNull()

    private fun disguise(uri: Uri, size: BitmapFactory.Options, fake: Fake, identity: Identity): Output {
        val picture = fill(decode(uri, size, max(fake.width, fake.height)), fake.width, fake.height)
        val small = 512.0 / max(fake.width, fake.height)
        val thumb = if (small < 1) fill(picture, (fake.width * small).toInt(), (fake.height * small).toInt(), keep = true) else null
        val thumbnail = thumb?.let { t -> listOf(80, 55, 30).map { jpeg(t, it) }.firstOrNull { it.size < 50_000 } }?.let { Jpeg.rebuild(it, null) }
        val bytes = Jpeg.rebuild(jpeg(picture, 95), fake.exif(thumbnail))
        picture.recycle(); thumb?.recycle()
        checkDisguise(bytes, fake, identity)
        return Output(bytes, fake.name, "image/jpeg", identity, fake.taken)
    }

    private fun remove(uri: Uri, orientation: Int, size: BitmapFactory.Options, key: Long, seed: Long): Output {
        val upright = turn(decode(uri, size, MAX_SIDE), orientation)
        val png = size.outMimeType == "image/png"
        val bytes = if (png) ByteArrayOutputStream().also { upright.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        else Jpeg.rebuild(jpeg(upright, 95), null)
        upright.recycle()
        checkClean(bytes, png)
        val number = 1 + Math.floorMod(app.careta.core.mix(seed, key, 99), 999_999)
        return Output(bytes, "image_%06d.%s".format(Locale.ROOT, number, if (png) "png" else "jpg"), if (png) "image/png" else "image/jpeg", null, null)
    }

    /** Decodes to plain sRGB, already close to the wanted size, so large photos don't exhaust memory. */
    private fun decode(uri: Uri, size: BitmapFactory.Options, longSide: Int): Bitmap {
        val options = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inPreferredColorSpace = ColorSpace.get(ColorSpace.Named.SRGB)
            inSampleSize = 1
            while (max(size.outWidth, size.outHeight) / (inSampleSize * 2) >= longSide) inSampleSize *= 2
        }
        return open(uri).use { BitmapFactory.decodeStream(it, null, options) } ?: throw NotSafe("This file isn’t a picture Careta can read.")
    }

    /** Scales to cover the target and trims the sliver that doesn't fit. */
    private fun fill(from: Bitmap, w: Int, h: Int, keep: Boolean = false): Bitmap {
        val scale = min(from.width / w.toDouble(), from.height / h.toDouble())
        val cw = (w * scale).toInt().coerceIn(1, from.width); val ch = (h * scale).toInt().coerceIn(1, from.height)
        val x = (from.width - cw) / 2; val y = (from.height - ch) / 2
        val to = Bitmap.createBitmap(max(1, w), max(1, h), Bitmap.Config.ARGB_8888)
        Canvas(to).drawBitmap(from, Rect(x, y, x + cw, y + ch), Rect(0, 0, to.width, to.height), Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG))
        if (!keep) from.recycle()
        return to
    }

    private fun turn(from: Bitmap, orientation: Int): Bitmap {
        val m = Matrix()
        when (orientation) {
            2 -> m.setScale(-1f, 1f); 3 -> m.setRotate(180f); 4 -> m.setScale(1f, -1f)
            5 -> { m.setRotate(90f); m.postScale(-1f, 1f) }
            6 -> m.setRotate(90f)
            7 -> { m.setRotate(-90f); m.postScale(-1f, 1f) }
            8 -> m.setRotate(-90f)
            else -> return from
        }
        return Bitmap.createBitmap(from, 0, 0, from.width, from.height, m, true).also { if (it !== from) from.recycle() }
    }

    private fun jpeg(b: Bitmap, quality: Int) = ByteArrayOutputStream().also {
        if (!b.compress(Bitmap.CompressFormat.JPEG, quality, it)) throw IOException("Can't write the copy")
    }.toByteArray()

    companion object {
        private const val MAX_SIDE = 4096

        fun checkDisguise(bytes: ByteArray, fake: Fake, id: Identity) {
            require(Jpeg.metadataMarkers(bytes) == listOf(0xE1)) { "Unexpected metadata" }
            require(!Jpeg.hasTrailingData(bytes)) { "Data after the picture" }
            val e = ExifInterface(ByteArrayInputStream(bytes))
            require(e.getAttribute(ExifInterface.TAG_MAKE) == id.phone.make && e.getAttribute(ExifInterface.TAG_MODEL) == id.phone.model) { "Wrong phone" }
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
