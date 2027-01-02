package app.careta

import android.Manifest
import android.app.Application
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.Configuration
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import app.careta.core.*
import app.careta.data.*
import app.careta.media.*
import app.careta.work.Copier
import app.careta.share.ShareActivity
import app.careta.ui.folderPath
import app.careta.ui.shareIntent
import app.careta.work.Watcher
import androidx.compose.ui.test.performClick
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ContentProviderController
import org.robolectric.shadows.ShadowContentResolver
import java.io.ByteArrayInputStream
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime

@RunWith(AndroidJUnit4::class)
class PhotoTest {
    @get:org.junit.Rule val compose = androidx.compose.ui.test.junit4.createEmptyComposeRule()
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private lateinit var media: FakeMedia
    private val now = Instant.parse("2026-12-26T11:00:00Z")
    private val out = File("build/copies").apply { mkdirs() }

    @Before fun setUp() {
        Store.reset(); freshSharing(app)
        media = FakeMedia()
        ContentProviderController.of(media).create("media")
        ShadowContentResolver.registerProviderInternal("media", media)
        shadowOf(app).grantPermissions(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.ACCESS_MEDIA_LOCATION)
    }

    private fun uri(id: Long): Uri = Library(app).uri(id)
    private fun assertNoSecrets(bytes: ByteArray, who: Identity? = null) {
        val text = String(bytes, Charsets.ISO_8859_1)
        // A fake Pixel may say "Google" itself; the real model must still be gone.
        for (s in SECRETS) if (who == null || (s != who.phone.make && !who.phone.model.startsWith(s))) assertFalse("Found $s", text.contains(s))
    }

    @Test fun `every identity turns a nasty photo into a consistent fake`() {
        val id = media.add("PXL_20261224_133207.jpg", "DCIM/Camera/", nastyPhoto())
        // New identities don't get every phone, but older ones may have any.
        val people = Generator.year(77, "Pixel 7").let { all -> all + Catalog.phones.map { all[0].copy(phoneKey = it.key) } }
        out.listFiles { f -> f.name[0].isDigit() }!!.forEach(File::delete)
        for (who in people) {
            val o = Processor(app).make(uri(id), id, who, DateMode.SHIFT, 77, now = now)
            File(out, "${who.slot}-${who.phoneKey}.jpg").writeBytes(o.bytes)
            assertNoSecrets(o.bytes, who); assertFalse(o.name.contains("133207"))
            val e = ExifInterface(ByteArrayInputStream(o.bytes))
            assertEquals(who.phone.written, e.getAttribute("Model"))
            // The photo was taken upright. Samsung notes the turn; the others turn the picture.
            val (w, h) = if (who.phone.turns) who.phone.height to who.phone.width else who.phone.width to who.phone.height
            assertEquals(if (who.phone.turns) 1 else 6, e.getAttributeInt("Orientation", 0))
            assertEquals(w, e.getAttributeInt("PixelXDimension", 0))
            assertTrue(Geo.metres(e.latLong!![0], e.latLong!![1], who.city.lat, who.city.lon) < 1000)
            val small = who.phone.names != NameStyle.ONEPLUS
            assertEquals(small, e.hasThumbnail()); assertEquals(small, e.thumbnailBitmap != null)
            assertEquals("3 days, 1 hour and 27 minutes earlier", LocalDateTime.of(2026, 12, 21, 13, 5, 7), FactsReader.taken(e)!!.withNano(0))
            val b = android.graphics.BitmapFactory.decodeByteArray(o.bytes, 0, o.bytes.size)
            assertEquals(w to h, b.width to b.height)
        }
    }

    @Test fun `Samsungs note what their Android noted then`() {
        fun made(key: String, stamp: String): ExifInterface {
            val id = media.add("PXL_${stamp.filter(Char::isDigit)}.jpg", "DCIM/Camera/", nastyPhoto(stamp = stamp))
            return ExifInterface(ByteArrayInputStream(Processor(app).make(uri(id), id, Generator.year(77)[0].copy(phoneKey = key), DateMode.SHIFT, 77, now = now).bytes))
        }
        // Android 12: no parts of a second, and the speed as a logarithm. Later the speed is a fraction without a sign, which this reader leaves out, also in real photos.
        made("s22", "2022:06:10 12:00:00").let { e -> assertNull(e.getAttribute("SubSecTimeOriginal")); assertTrue(e.getAttribute("ShutterSpeedValue")!!.matches(Regex("\\d{3,4}/100"))) }
        made("s22", "2023:06:10 12:00:00").let { e -> assertEquals(3, e.getAttribute("SubSecTimeOriginal")!!.length); assertNull(e.getAttribute("ShutterSpeedValue")) }
        assertEquals(3, made("s24", "2026:12:20 12:00:00").getAttribute("SubSecTimeOriginal")!!.length)
    }

    @Test fun `a photo that another phone already turned lies down again for a Samsung`() {
        // Red and green above, blue and white below.
        val colours = listOf(android.graphics.Color.RED, android.graphics.Color.GREEN, android.graphics.Color.BLUE, android.graphics.Color.WHITE)
        val seen = android.graphics.Bitmap.createBitmap(3000, 4000, android.graphics.Bitmap.Config.ARGB_8888); val paint = android.graphics.Paint()
        colours.forEachIndexed { n, c -> paint.color = c; val x = n % 2 * 1500f; val y = n / 2 * 2000f; android.graphics.Canvas(seen).drawRect(x, y, x + 1500, y + 2000, paint) }
        val id = media.add("IMG_1.jpg", "DCIM/Camera/", java.io.ByteArrayOutputStream().also { seen.compress(android.graphics.Bitmap.CompressFormat.JPEG, 95, it) }.toByteArray())
        for ((key, turn) in listOf("s24" to 6, "a54" to 6, "p7" to 1)) {
            val bytes = Processor(app).make(uri(id), id, Generator.year(77)[0].copy(phoneKey = key), DateMode.SHIFT, 77, now = now).bytes
            assertEquals(key, turn, ExifInterface(ByteArrayInputStream(bytes)).getAttributeInt("Orientation", 0))
            val kept = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size); assertEquals(key, turn == 6, kept.width > kept.height)
            val shown = Processor.upright(turn)?.let { android.graphics.Bitmap.createBitmap(kept, 0, 0, kept.width, kept.height, it, true) } ?: kept
            colours.forEachIndexed { n, c ->
                val got = shown.getPixel(shown.width * (1 + n % 2 * 2) / 4, shown.height * (1 + n / 2 * 2) / 4)
                assertTrue("$key, quarter $n", listOf(16, 8, 0).all { kotlin.math.abs((got shr it and 255) - (c shr it and 255)) < 12 })
            }
        }
    }

    @Test fun `an old photo is written the way Pixels did then`() {
        val old = String(nastyPhoto(), Charsets.ISO_8859_1).replace("2026:12:24", "2023:05:20").toByteArray(Charsets.ISO_8859_1)
        val id = media.add("PXL_20230520_133207.jpg", "DCIM/Camera/", old)
        fun size(key: String) = Processor(app).make(uri(id), id, Generator.year(77)[0].copy(phoneKey = key), DateMode.SHIFT, 77, now = now)
            .also { File(out, "2023-$key.jpg").writeBytes(it.bytes) }.let { ExifInterface(ByteArrayInputStream(it.bytes)).getAttributeInt("ImageWidth", 0) }
        assertEquals(3072, size("p7")); for (key in listOf("s23", "s22", "s21", "a54", "a34")) size(key)
    }

    @Test fun `removing leaves nothing and turns the picture upright`() {
        val id = media.add("PXL_1.jpg", "DCIM/Camera/", nastyPhoto())
        val o = Processor(app).make(uri(id), id, null, DateMode.SHIFT, 1, now = now)
        File(out, "nothing.jpg").writeBytes(o.bytes)
        assertNoSecrets(o.bytes); assertTrue(Jpeg.metadataMarkers(o.bytes).isEmpty())
        val b = android.graphics.BitmapFactory.decodeByteArray(o.bytes, 0, o.bytes.size)
        assertTrue(b.height > b.width)
    }

    @Test fun `dates can be removed completely`() {
        val id = media.add("PXL_1.jpg", "DCIM/Camera/", nastyPhoto())
        val o = Processor(app).make(uri(id), id, Generator.year(3)[0], DateMode.REMOVE, 3, now = now)
        File(out, "undated.jpg").writeBytes(o.bytes)
        assertNoSecrets(o.bytes, Generator.year(3)[0]); assertFalse(String(o.bytes, Charsets.ISO_8859_1).contains("2026:"))
        assertTrue(o.name.matches(Regex("IMG_\\d{4}\\.jpg"))); assertNull(o.taken)
    }

    @Test fun `the inspector finds what is hidden`() {
        val id = media.add("PXL_1.jpg", "DCIM/Camera/", nastyPhoto())
        val kinds = Processor(app).facts(uri(id)).leaks.map { it.kind }
        assertTrue(kinds.containsAll(listOf(LeakKind.PLACE, LeakKind.TIME, LeakKind.PHONE, LeakKind.THUMBNAIL, LeakKind.NAME, LeakKind.EDITS)))
        assertTrue(Processor(app).facts(uri(id)).leaks.any { it.value == "What you cropped out" })
        val clean = media.add("a.jpg", "Pictures/", scene(800, 600).jpeg())
        assertTrue(Processor(app).facts(uri(clean)).leaks.isEmpty())
    }

    @Test fun `the check rejects a file with anything extra`() {
        val who = Generator.year(9)[0]
        val source = Source(400, 300, 1, LocalDateTime.of(2026, 12, 1, 12, 0), true, null, null, null, null, 1)
        val fake = Faker.plan(source, who, DateMode.KEEP, 9, now)
        val good = Jpeg.rebuild(scene(400, 300).jpeg(), fake.exif(null))
        Processor.checkDisguise(good, fake, who)
        assertThrows(IllegalArgumentException::class.java) { Processor.checkDisguise(good + 1, fake, who) }
        assertThrows(IllegalArgumentException::class.java) { Processor.checkDisguise(good, fake, Generator.year(9)[1]) }
        assertThrows(IllegalArgumentException::class.java) { Processor.checkClean(good, false) }
    }

    private fun readyStore(folders: Set<Folder> = setOf(Folder.CAMERA)) = Store.get(app).also { s -> s.update { it.copy(ready = true, settings = it.settings.copy(folders = folders)) } }

    @Test fun `new camera photos are copied once, others ignored, originals untouched`() = runBlocking {
        val store = readyStore()
        val old = media.add("old.jpg", "DCIM/Camera/", nastyPhoto(1200, 900))
        val copier = Copier(app); copier.startFromNow()
        val before = nastyPhoto(1200, 900)
        val photo = media.add("PXL_2.jpg", "DCIM/Camera/", before)
        media.add("Screenshot_1.png", "DCIM/Screenshots/", scene(300, 600).jpeg())
        media.add("meme.jpg", "Download/", scene(300, 600).jpeg())
        assertFalse(copier.catchUp())
        assertEquals(listOf(photo), store.now.copies.map { it.sourceId })
        repeat(3) { copier.catchUp() } // its own copy must not set it off again
        assertEquals(1, store.now.copies.size); assertEquals(5, media.rows.size)
        assertArrayEquals(before, media.rows[photo]!!.file.readBytes()); assertTrue(media.rows.containsKey(old))
        val copy = media.rows[store.now.copies[0].id]!!
        assertEquals(Library.ALBUM, copy.path); assertFalse(copy.pending); assertNoSecrets(copy.file.readBytes(), store.now.identity(store.now.copies[0].slot))
        assertEquals(Rotation.slot(LocalDate.of(2026, 12, 24), store.now.seed), store.now.copies[0].slot)
    }

    @Test fun `a redone copy keeps a name a camera would give`() = runBlocking {
        val store = readyStore()
        val photo = media.add("PXL_2.jpg", "DCIM/Camera/", nastyPhoto(1200, 900))
        val copier = Copier(app); copier.catchUp()
        val name = media.rows[store.now.copies.single().id]!!.name
        copier.redo(photo)
        assertEquals(name, media.rows[store.now.copies.single().id]!!.name); assertEquals(name, store.now.copies.single().name); assertEquals(2, media.rows.size)
    }

    @Test fun `photos of cameras that save outside DCIM count too`() {
        for (p in listOf("DCIM/Camera/", "DCIM/OpenCamera/", "Pictures/", "Movies/", "Pictures/Camera/")) assertEquals(p, Folder.CAMERA, Library.folderOf(p))
        for (p in listOf(Library.ALBUM, Library.FILMS, "Pictures/Instagram/", "Music/")) assertNull(p, Library.folderOf(p))
    }

    @Test fun `folders the person added are watched with what is inside them, but never Careta's own`() = runBlocking {
        val store = readyStore(emptySet()); store.update { it.copy(settings = it.settings.copy(own = setOf("Pictures/Trips/", "Pictures/"))) }
        val s = store.now.settings.copy(own = setOf("Pictures/Trips/"))
        for (p in listOf("Pictures/Trips/", "Pictures/Trips/Rome/", "pictures/trips/")) assertTrue(p, Library.watched(p, s))
        for (p in listOf("Pictures/", "Pictures/Trips2/", "DCIM/Camera/")) assertFalse(p, Library.watched(p, s))
        val photo = media.add("a.jpg", "Pictures/Trips/Rome/", nastyPhoto(1200, 900)); media.add("b.jpg", "DCIM/Camera/", nastyPhoto(1200, 900))
        repeat(3) { Copier(app).catchUp() } // even with all of Pictures watched, a copy doesn't get a copy
        assertEquals(listOf(photo), store.now.copies.map { it.sourceId }); assertEquals(3, media.rows.size)
        assertEquals(listOf("Pictures/Trips/Rome/" to 1, "DCIM/Camera/" to 1), Library(app).folders())
        fun tree(id: String, by: String = "com.android.externalstorage.documents") = folderPath(android.provider.DocumentsContract.buildTreeDocumentUri(by, id))
        assertEquals("Pictures/Trips/", tree("primary:Pictures/Trips")); assertEquals("DCIM/", tree("1A2B-3C4D:DCIM"))
        for (bad in listOf(tree("primary:"), tree("primary:Pictures/Safe"), tree("downloads", "com.android.providers.downloads.documents"))) assertNull(bad)
    }

    @Test fun `a copy the person saves takes the place of the automatic one and stays`() = runBlocking {
        val store = readyStore(); val photo = media.add("PXL_2.jpg", "DCIM/Camera/", nastyPhoto(1200, 900)); val copier = Copier(app); copier.catchUp()
        val auto = store.now.copies.single(); val who = store.now.identity(auto.slot)
        fun make(o: Long) = Processor(app).make(uri(o), o, who, DateMode.SHIFT, store.now.seed)
        copier.keep(listOf(uri(photo))) { make(photo) }
        val kept = store.now.copies.single(); assertTrue(kept.kept); assertEquals(photo, kept.sourceId); assertNotEquals(auto.id, kept.id)
        assertEquals(setOf(photo, kept.id), media.rows.keys); assertEquals(auto.name, media.rows[kept.id]!!.name); assertEquals(Library.ALBUM, media.rows[kept.id]!!.path)
        copier.tidy(System.currentTimeMillis() + 400 * 86_400_000L); assertEquals(listOf(kept), store.now.copies)
        // An automatic one would show again what was covered in this one.
        copier.redo(photo); store.update { it.copy(cursor = 0, seen = emptySet()) }; copier.catchUp(); assertEquals(listOf(kept), store.now.copies); assertEquals(setOf(photo, kept.id), media.rows.keys)
        // All or nothing.
        val before = media.rows.keys.toSet(); val second = media.add("b.jpg", "DCIM/Camera/", ByteArray(500) { 7 })
        assertThrows(NotSafe::class.java) { runBlocking { copier.keep(listOf(uri(photo), uri(second))) { make(if (it == 0) photo else second) } } }
        assertEquals(before + second, media.rows.keys); assertEquals(listOf(kept), store.now.copies)
        // Other apps number their files too, and that number means something else here.
        assertNull(Originals.id(Uri.parse("content://com.whatsapp.provider.media/item/$photo"))); assertEquals(photo, Originals.id(uri(photo)))
    }

    @Test fun `the choice between masks and plain shapes survives the update`() {
        fun read(s: String) = json.decodeFromString(Settings.serializer(), s)
        assertEquals(Fill.PLAIN, read("""{"masks":false}""").faces); assertEquals(Fill.MASK, read("""{"masks":true}""").faces); assertEquals(Fill.BLUR, read("""{"masks":true,"faces":"BLUR"}""").faces)
    }

    @Test fun `screenshots are cleaned, not disguised`() = runBlocking {
        val store = readyStore(setOf(Folder.SCREENSHOTS))
        media.add("Screenshot_1.jpg", "Pictures/Screenshots/", scene(300, 600).jpeg())
        Copier(app).catchUp()
        assertEquals(NOTHING, store.now.copies.single().slot)
    }

    @Test fun `a broken photo is reported and doesn't stop the next one`() = runBlocking {
        val store = readyStore()
        val bad = media.add("bad.jpg", "DCIM/Camera/", ByteArray(500) { 7 })
        val good = media.add("good.jpg", "DCIM/Camera/", nastyPhoto(1200, 900))
        Copier(app).catchUp()
        assertEquals(listOf(bad), store.now.problems.map { it.sourceId }); assertEquals(listOf(good), store.now.copies.map { it.sourceId })
        assertEquals(3, media.rows.size)
    }

    @Test fun `a RAW photo that says it is a JPEG is never opened`() = runBlocking {
        val store = readyStore()
        val raw = "II*\u0000".toByteArray(Charsets.ISO_8859_1) + byteArrayOf(8, 0, 0, 0) + ByteArray(500)
        val id = media.add("IMG-20250120-WA0005.jpg", "DCIM/Camera/", raw)
        Copier(app).catchUp()
        assertTrue(store.now.copies.isEmpty()); assertTrue(store.now.problems.single().reason, store.now.problems.single().reason.contains("RAW"))
        assertThrows(NotSafe::class.java) { Processor(app).facts(uri(id)) }; assertThrows(NotSafe::class.java) { Processor(app).upright(uri(id), 100) }
        // The preview of what another app shares is drawn inside Careta, so it has to pass the same check.
        fun shared(name: String, bytes: ByteArray) = Uri.parse("content://another.app/$name").also { shadowOf(app.contentResolver).registerInputStreamSupplier(it) { ByteArrayInputStream(bytes) } }
        assertFalse(Originals(app).showable(shared("raw", raw))); assertTrue(Originals(app).showable(shared("good", scene(30, 30).jpeg())))
    }

    @Test fun `pictures that move keep moving, without notes and never as a photo`() = runBlocking {
        val store = readyStore(); store.update { it.copy(settings = it.settings.copy(folders = it.settings.folders + Folder.DOWNLOADS)) }
        fun sample(k: String) = javaClass.getResourceAsStream("/moving/$k")!!.readBytes()
        for ((k, mime) in listOf("gif" to "image/gif", "webp" to "image/webp", "png" to "image/png")) {
            val id = media.add("Lucia.$k", "Download/", sample("dot.$k")); Copier(app).catchUp()
            val copy = store.now.copies.first(); assertEquals(k, id, copy.sourceId); assertEquals(NOTHING, copy.slot); assertTrue(copy.name, Regex("image_\\d{6}\\.$k").matches(copy.name))
            val bytes = media.rows[copy.id]!!.file.readBytes(); assertArrayEquals(Moving.read(sample("dot.$k"))!!.bytes, bytes); for (s in SECRETS) assertFalse("$k: $s", String(bytes, Charsets.ISO_8859_1).contains(s))
            // The same when the person picks an identity: no camera makes these.
            fun make(c: Covers) = Processor(app).make(uri(id), id, store.now.today(), DateMode.SHIFT, 4, covers = c)
            make(Covers.NONE).let { assertEquals(mime, it.mime); assertNull(it.identity) }
            make(Covers(listOf(Cover.Drawn(Tool.BOX, .1f, .1f, .5f, .5f)))).let { assertEquals("image/jpeg", it.mime); assertEquals(store.now.today(), it.identity) }
            assertTrue(Processor(app).moves(uri(id))); assertFalse(Processor(app).moves(uri(media.add("b.$k", "Other/", sample("still.$k")))))
        }
    }

    @Test fun `nothing is copied when paused or without full access`() = runBlocking {
        val store = readyStore()
        media.add("a.jpg", "DCIM/Camera/", nastyPhoto(1200, 900))
        shadowOf(app).denyPermissions(Manifest.permission.READ_MEDIA_IMAGES); Copier(app).catchUp()
        shadowOf(app).grantPermissions(Manifest.permission.READ_MEDIA_IMAGES)
        store.update { it.copy(settings = it.settings.copy(auto = false)) }; Copier(app).catchUp()
        assertTrue(store.now.copies.isEmpty())
    }

    @Test fun `old copies go, originals stay`() = runBlocking {
        val store = readyStore()
        val photo = media.add("a.jpg", "DCIM/Camera/", nastyPhoto(1200, 900))
        Copier(app).catchUp()
        Copier(app).tidy(System.currentTimeMillis() + 6 * 86_400_000L); assertEquals(1, store.now.copies.size)
        Copier(app).tidy(System.currentTimeMillis() + 8 * 86_400_000L); assertEquals(0, store.now.copies.size)
        assertEquals(setOf(photo), media.rows.keys)
    }

    @Test fun `copies deleted in the gallery are forgotten, without asking for each one`() = runBlocking {
        val store = readyStore(); val all = (1..60).map { media.add("c$it.jpg", "Pictures/Safe/", ByteArray(1)) }; val now = System.currentTimeMillis()
        store.update { s -> s.copy(copies = all.map { Copy(it, it + 1000, 0, "c$it.jpg", now) }, problems = listOf(Problem(all[0], "x"), Problem(99_999, "x"))) }
        media.rows.remove(all[3]); media.bin += all[5]; media.asked = 0
        Copier(app).tidy()
        assertEquals("One in the bin can come back", all - all[3], store.now.copies.map { it.id }); assertEquals(listOf(all[0]), store.now.problems.map { it.sourceId })
        assertTrue("${media.asked} times", media.asked <= 6)
    }

    @Test fun `a voice left behind when Android closed its screen is deleted after a day`() = runBlocking {
        readyStore(); val left = File(app.cacheDir, "voice/one/audio.ogg").apply { parentFile!!.mkdirs(); writeText("x") }; val now = System.currentTimeMillis()
        Copier(app).tidy(now + 3_600_000L); assertTrue("It may be open", left.exists()); Copier(app).tidy(now + 25 * 3_600_000L); assertFalse(left.exists())
    }

    @Test fun `state survives a restart and a backup opens only with its password`() {
        val store = readyStore()
        store.update { it.copy(rules = mapOf("x.y" to 4)) }
        val saved = store.now
        savedState(app); Store.reset(); assertEquals(saved, Store.get(app).now)
        val file = Backup.write(saved, "correct horse")
        assertFalse(String(file, Charsets.ISO_8859_1).contains(saved.identities[0].cityKey))
        val blank = AppState(1, Generator.year(1))
        val back = Backup.read(file, "correct horse", blank)
        assertEquals(saved.identities, back.identities); assertEquals(saved.rules, back.rules); assertEquals(saved.seed, back.seed)
        assertThrows(Exception::class.java) { Backup.read(file, "wrong horse", blank) }
    }

    @Test fun `after running, the watcher waits for the next photo`() {
        WorkManagerTestInitHelper.initializeTestWorkManager(app, Configuration.Builder().setExecutor(SynchronousExecutor()).build())
        readyStore(); media.add("a.jpg", "DCIM/Camera/", nastyPhoto(1200, 900))
        Watcher.start(app)
        val work = WorkManager.getInstance(app)
        val end = System.currentTimeMillis() + 20_000
        fun waiting() = work.getWorkInfosForUniqueWork("photos").get().filter { it.state == WorkInfo.State.ENQUEUED && it.constraints.hasContentUriTriggers() }
        while (waiting().isEmpty() && System.currentTimeMillis() < end) { shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(50) }
        assertEquals(1, waiting().size); assertEquals(1, Store.get(app).now.copies.size)
    }

    @Test fun `the share menu can just save the copy, with what was covered`() {
        val store = readyStore(emptySet())
        val photo = media.add("PXL_3.jpg", "DCIM/Camera/", nastyPhoto(1200, 900, stamp = "2026:06:20 12:00:00"))
        val screen = org.robolectric.Robolectric.buildActivity(ShareActivity::class.java, shareIntent(app, listOf(Library(app).uri(photo)), video = false)).setup()
        val who = store.now.identity(Rotation.slot(LocalDate.of(2026, 6, 20), store.now.seed)); val save = androidx.compose.ui.test.hasText("Save as ${who.cityName}")
        // No app takes photos on this phone, so it is already chosen.
        compose.waitUntil(10_000) { compose.onAllNodes(save and androidx.compose.ui.test.isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(save).performClick(); compose.waitUntil(15_000) { screen.get().isFinishing }
        val copy = store.now.copies.single(); assertTrue(copy.kept); assertEquals(photo, copy.sourceId); assertEquals(who.slot, copy.slot)
        val row = media.rows[copy.id]!!; assertEquals(Library.ALBUM, row.path); assertFalse(row.pending); assertNoSecrets(row.file.readBytes(), who)
        assertNull("Nothing goes to another app", shadowOf(app).nextStartedActivity)
    }

    /** The whole share menu: a photo from an earlier month goes out as that month, through our own file, with its fake place intact. */
    @Test fun `the share menu sends the identity of the month the photo was taken`() {
        val store = readyStore()
        val photo = media.add("PXL_3.jpg", "DCIM/Camera/", nastyPhoto(1200, 900, stamp = "2026:06:20 12:00:00"))
        val target = android.content.ComponentName("mail.app", "mail.app.Send")
        shadowOf(app.packageManager).run {
            addActivityIfNotPresent(target).exported = true
            addIntentFilterForActivity(target, android.content.IntentFilter(android.content.Intent.ACTION_SEND).apply { addCategory("android.intent.category.DEFAULT"); addDataType("image/*") })
        }
        val intent = shareIntent(app, listOf(Library(app).uri(photo)), video = false)
        org.robolectric.Robolectric.buildActivity(ShareActivity::class.java, intent).setup()
        val who = store.now.identity(Rotation.slot(LocalDate.of(2026, 6, 20), store.now.seed))
        compose.waitUntil(10_000) { compose.onAllNodes(androidx.compose.ui.test.hasText("As ${who.cityName}") and androidx.compose.ui.test.isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(androidx.compose.ui.test.hasText("As ${who.cityName}")).performClick()
        var sent: android.content.Intent? = null
        compose.waitUntil(15_000) { sent = shadowOf(app).nextStartedActivity; sent != null }
        assertEquals(target, sent!!.component); assertTrue(sent!!.flags and android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        @Suppress("DEPRECATION") val file = sent!!.getParcelableExtra<Uri>(android.content.Intent.EXTRA_STREAM)!!
        assertEquals("app.careta.files", file.authority)
        val bytes = File(app.cacheDir, "share").walk().single { it.isFile }.readBytes()
        assertNoSecrets(bytes, who)
        val e = ExifInterface(ByteArrayInputStream(bytes))
        assertEquals(who.phone.written, e.getAttribute("Model")); assertTrue(Geo.metres(e.latLong!![0], e.latLong!![1], who.city.lat, who.city.lon) < 1000)
    }
}
