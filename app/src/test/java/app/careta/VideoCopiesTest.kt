package app.careta

import android.Manifest
import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.performClick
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
import app.careta.share.ShareActivity
import app.careta.ui.shareIntent
import app.careta.work.Copier
import app.careta.work.Watcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ContentProviderController
import org.robolectric.shadows.ShadowContentResolver
import java.io.File
import java.nio.channels.FileChannel
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** How videos travel through the app. What happens inside a video is in [VideoTest]. */
@RunWith(AndroidJUnit4::class)
class VideoCopiesTest {
    @get:Rule val compose = androidx.compose.ui.test.junit4.createEmptyComposeRule()
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val media = FakeMedia()
    private val phone = sample("phone.mp4")
    private val recorded = LocalDate.of(2026, 12, 24)

    @Before fun setUp() {
        Store.reset(); freshSharing(app)
        ContentProviderController.of(media).create("media")
        ShadowContentResolver.registerProviderInternal("media", media)
        shadowOf(app).grantPermissions(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.ACCESS_MEDIA_LOCATION)
    }

    private fun sample(name: String) = javaClass.getResource("/videos/$name")!!.readBytes()
    private fun film(bytes: ByteArray = phone, path: String = "DCIM/Camera/") = media.add("PXL_1.mp4", path, bytes, "video/mp4")
    private fun uri(id: Long) = Library(app).uri(id, video = true)
    private fun store(videos: Boolean) = Store.get(app).also { s -> s.update { it.copy(ready = true, settings = it.settings.copy(videos = videos)) } }
    private fun clip(f: File) = FileChannel.open(f.toPath()).use(Clip::read)
    private fun leftovers() = File(app.cacheDir, "share").walk().filter { it.isFile }.toList()
    private fun assertDisguised(f: File, who: Identity) {
        val c = clip(f)
        assertFalse(String(f.readBytes(), Charsets.ISO_8859_1).contains("SECRET"))
        assertTrue(c.phone!!.endsWith(who.phone.model)); assertTrue(Geo.metres(c.lat!!, c.lon!!, who.city.lat, who.city.lon) < 1000)
    }

    @Test fun `the scan tells what a video gives away, and a clean copy gives nothing`() {
        val facts = Videos(app).facts(uri(film()))
        assertEquals(setOf(LeakKind.PLACE, LeakKind.TIME, LeakKind.PHONE, LeakKind.NAME, LeakKind.EDITS), facts.leaks.map { it.kind }.toSet())
        assertEquals(LocalDateTime.ofInstant(java.time.Instant.parse("2026-12-24T13:32:07Z"), ZoneId.systemDefault()), facts.taken)
        assertEquals("PXL_1.mp4", facts.name); assertEquals(2.0, facts.seconds!!, 0.1)
        assertTrue(Videos(app).facts(uri(film(sample("trimmed.mp4")))).leaks.any { it.detail == "1.5 seconds you cut are still in the file" })
        val clean = Videos(app).make(uri(film()), 1, null, DateMode.KEEP, 1)
        assertTrue(clean.name.matches(Regex("video_\\d{6}\\.mp4"))); assertNull(clean.identity)
        assertEquals(emptyList<Leak>(), Videos(app).facts(uri(film(clean.file.readBytes()))).leaks)
    }

    @Test fun `new videos are left alone unless asked for`() = runBlocking {
        val store = store(videos = false); val id = film()
        Copier(app).catchUp()
        assertTrue(store.now.copies.isEmpty()); assertEquals(id, store.now.cursor)
        // Turning it on later doesn't reach back.
        store.update { it.copy(settings = it.settings.copy(videos = true)) }; Copier(app).catchUp()
        assertTrue(store.now.copies.isEmpty()); assertEquals(1, media.rows.size)
    }

    @Test fun `a photo the camera was still saving gets its copy too`() = runBlocking {
        val store = store(videos = false); val now = System.currentTimeMillis() / 1000
        val first = media.add("a.jpg", "DCIM/Camera/", nastyPhoto(1200, 900), added = now)
        // The camera takes a number when it shoots and shows the photo when it's done.
        val second = media.add("b.jpg", "DCIM/Camera/", nastyPhoto(1200, 900), added = now); media.rows[second]!!.pending = true
        repeat(2) { Copier(app).catchUp() } // the second time it meets its own copy, which has a higher number
        assertEquals(listOf(first), store.now.copies.map { it.sourceId })
        media.rows[second]!!.pending = false
        repeat(2) { Copier(app).catchUp() }
        assertEquals(setOf(first, second), store.now.copies.map { it.sourceId }.toSet()); assertEquals(4, media.rows.size)
    }

    @Test fun `new videos are copied once next to photos, and old copies go`() = runBlocking {
        val store = store(videos = true)
        val id = film(); val photo = media.add("a.jpg", "DCIM/Camera/", nastyPhoto(1200, 900)); film(path = "Movies/WhatsApp/")
        repeat(3) { Copier(app).catchUp() }
        assertEquals(setOf(id to true, photo to false), store.now.copies.map { it.sourceId to it.video }.toSet())
        val copy = store.now.copies.single { it.video }; val row = media.rows[copy.id]!!
        assertEquals(Library.FILMS, row.path); assertEquals("video/mp4", row.mime); assertFalse(row.pending)
        assertEquals(Rotation.slot(recorded, store.now.seed), copy.slot); assertDisguised(row.file, store.now.identity(copy.slot))
        assertArrayEquals(phone, media.rows[id]!!.file.readBytes()); assertEquals(5, media.rows.size); assertTrue(leftovers().isEmpty())
        Copier(app).redo(id, video = true)
        assertEquals(2, store.now.copies.size); assertEquals(5, media.rows.size)
        Copier(app).tidy(System.currentTimeMillis() + 8 * 86_400_000L)
        assertTrue(store.now.copies.isEmpty()); assertEquals(3, media.rows.size)
    }

    @Test fun `a video no camera made is cleaned, not disguised`() = runBlocking {
        val store = store(videos = true); film(sample("silent.mp4"), "DCIM/Screen recordings/")
        Copier(app).catchUp()
        assertEquals(if (clip(File(javaClass.getResource("/videos/silent.mp4")!!.toURI())).fromCamera) Rotation.slot(LocalDate.now(), store.now.seed) else NOTHING, store.now.copies.single().slot)
        val plain = Videos(app).make(uri(film(sample("trimmed.mp4"))), 1, store.now.today(), DateMode.KEEP, 1, onlyCamera = true)
        assertNull(plain.identity); assertNull(clip(plain.file).phone)
    }

    @Test fun `a video that can't be copied is reported and leaves nothing behind`() = runBlocking {
        val store = store(videos = true)
        val bad = film(sample("pieces.mp4")); val good = film()
        Copier(app).catchUp()
        val problem = store.now.problems.single()
        assertEquals(bad, problem.sourceId); assertTrue(problem.video); assertTrue(problem.reason, problem.reason.contains("pieces"))
        assertEquals(listOf(good), store.now.copies.map { it.sourceId }); assertTrue(leftovers().isEmpty()); assertEquals(3, media.rows.size)
    }

    @Test fun `stopping halfway leaves nothing behind`() {
        val id = film()
        assertThrows(CancellationException::class.java) { Videos(app).make(uri(id), id, null, DateMode.KEEP, 1) { throw CancellationException() } }
        assertTrue(leftovers().isEmpty())
    }

    @Test fun `what an earlier version saved still opens`() {
        val store = store(videos = false)
        store.update { it.copy(copies = listOf(Copy(1, 2, 3, "a.jpg", 4)), problems = listOf(Problem(5, "x"))) }
        val saved = store.now
        val file = savedState(app); val text = file.readText()
        file.writeText(text.replace(Regex(",\"videos\":(true|false)"), "").replace(Regex(",\"video\":(true|false)"), ""))
        Store.reset(); assertEquals(saved, Store.get(app).now)
    }

    @Test fun `the watcher waits for videos only when asked`() {
        WorkManagerTestInitHelper.initializeTestWorkManager(app, Configuration.Builder().setExecutor(SynchronousExecutor()).build())
        for (on in listOf(false, true)) {
            store(videos = on); Watcher.start(app)
            val end = System.currentTimeMillis() + 20_000
            fun waiting() = WorkManager.getInstance(app).getWorkInfosForUniqueWork("photos").get().filter { it.state == WorkInfo.State.ENQUEUED && it.constraints.hasContentUriTriggers() }
            while (waiting().isEmpty() && System.currentTimeMillis() < end) { shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(50) }
            assertEquals(if (on) 2 else 1, waiting().single().constraints.contentUriTriggers.size)
        }
    }

    private fun target(name: String, vararg types: String) = ComponentName(name, "$name.Send").also { c ->
        shadowOf(app.packageManager).run {
            addActivityIfNotPresent(c).exported = true
            addIntentFilterForActivity(c, IntentFilter(Intent.ACTION_SEND).apply { addCategory("android.intent.category.DEFAULT"); types.forEach(::addDataType) })
        }
    }

    private fun share(intent: Intent, button: String): Intent {
        Robolectric.buildActivity(ShareActivity::class.java, intent).setup()
        compose.waitUntil(10_000) { compose.onAllNodes(hasText(button) and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasText(button)).performClick()
        var sent: Intent? = null
        compose.waitUntil(20_000) { sent = shadowOf(app).nextStartedActivity; sent != null }
        return sent!!
    }

    @Test fun `the share menu sends a video as the month it was recorded`() {
        val store = store(videos = false); val who = store.now.identity(Rotation.slot(recorded, store.now.seed)); val to = target("mail.app", "video/*")
        val sent = share(shareIntent(app, film(), video = true), "Share as ${who.cityKey}")
        assertEquals(to, sent.component); assertEquals("video/mp4", sent.type); assertTrue(sent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertDisguised(leftovers().single(), who)
    }

    @Test fun `a photo and a video go together to an app that takes both`() {
        val store = store(videos = false); val who = store.now.identity(Rotation.slot(recorded, store.now.seed))
        target("a.photos", "image/*"); target("b.videos", "video/*"); val both = target("c.both", "image/*", "video/*")
        val uris = arrayListOf(Library(app).uri(media.add("a.jpg", "DCIM/Camera/", nastyPhoto(1200, 900))), uri(film()))
        val sent = share(shareIntent(app, uris, video = false).setType("*/*"), "Share as ${who.cityKey}")
        assertEquals(both, sent.component); assertEquals("*/*", sent.type)
        @Suppress("DEPRECATION") assertEquals(2, sent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)!!.size)
        assertEquals(listOf("jpg", "mp4"), leftovers().map { it.extension }.sorted())
        assertDisguised(leftovers().single { it.extension == "mp4" }, who)
    }
}
