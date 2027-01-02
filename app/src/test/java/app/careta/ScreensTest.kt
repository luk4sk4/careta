package app.careta

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.activity.ComponentActivity
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.careta.core.Generator
import app.careta.core.Kind
import app.careta.data.*
import app.careta.docs.*
import app.careta.media.*
import app.careta.share.ShareSheet
import app.careta.ui.*
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDateTime

@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w390dp-h844dp-xhdpi")
class ScreensTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private lateinit var store: Store

    @Before fun setUp() {
        Store.reset()
        freshSharing(ui.activity)
        store = Store.get(ui.activity)
        val now = System.currentTimeMillis(); val day = 86_400_000L
        val slot = store.now.today().slot
        store.update {
            it.copy(
                ready = true, identities = Generator.year(11), rules = mapOf("com.instagram.android" to 0, "com.wallapop" to NOTHING),
                copies = (0L until 7).map { i -> Copy(i, 100 + i, slot, "a.jpg", now) } + Copy(8, 108, (slot + 5) % 12, "b.jpg", now - day) + Copy(9, 109, NOTHING, "c.jpg", now - day),
                problems = listOf(Problem(110, "The photo couldn’t be read. It may have been moved or deleted.")),
            )
        }
        loadThumb = { _, uri, _ -> scene(320, 320, (uri.lastPathSegment ?: "0").toIntOrNull() ?: 0).asImageBitmap() }
        val who = store.now.today()
        loadFacts = { _, uri ->
            if ((uri.lastPathSegment ?: "0").toLong() >= 100) Facts("Google Pixel 7", REAL_LAT, REAL_LON, LocalDateTime.of(2026, 12, 24, 14, 32), "25 mm, f/1.85", 4080, 3072, "PXL_20261224_133207.jpg", true, listOf(
                Leak(LeakKind.PLACE, "Where you were", "39.46210, -0.37440. That’s usually exact to a few metres."), Leak(LeakKind.TIME, "When you were there", "24 December 2026, 14:32:07"),
                Leak(LeakKind.PHONE, "Which phone you own", "Google Pixel 7, with software HDR+ 1.0.5"), Leak(LeakKind.THUMBNAIL, "What you cropped out", "The hidden thumbnail has a different shape, so it may show the whole photo")))
            else Facts(who.phone.label, who.city.lat, who.city.lon, LocalDateTime.of(2026, 12, 24, 14, 9), "${who.phone.focal35} mm, f/1.8", 4000, 3000, "20261224_140912.jpg", true, emptyList())
        }
    }

    /** All that is on the screen, with a sheet over the rest. */
    private fun shot(name: String) { ui.waitForIdle(); Thread.sleep(250); ui.waitForIdle(); com.github.takahirom.roborazzi.captureScreenRoboImage("build/screens/$name.png") }
    private fun shot(name: String, content: @Composable () -> Unit) {
        ui.setContent { CaretaTheme(content) }
        save(name)
    }
    private fun save(name: String) { ui.waitForIdle(); Thread.sleep(250); ui.waitForIdle(); ui.onRoot().captureRoboImage("build/screens/$name.png") }
    private fun app(first: Screen) = Navigator(first).also { nav -> ui.setContent { CaretaTheme { App(store, nav) } } }

    @Test fun `a voice note gets another voice, and a new one each time`() {
        var made = 0; var closed = false; val file = java.io.File.createTempFile("audio", ".ogg").apply { writeText("sound") }
        openVoice = { _, _ -> object : VoiceWork { override fun read(step: (Float) -> Unit) = step(1f); override fun make(step: (Float) -> Unit) = file.also { made++; step(1f) }; override fun close() { closed = true } } }
        val nav = app(Screen.Voice(Uri.parse("content://x/1"))); until("Listen to it first"); save("voice"); assertEquals(1, made)
        ui.onNodeWithText("Try another voice").performClick(); soon { made == 2 }; until("Listen to it first")
        ui.onNodeWithText("Share").performClick(); soon { org.robolectric.Shadows.shadowOf(ui.activity).peekNextStartedActivity() != null }
        val sent = org.robolectric.Shadows.shadowOf(ui.activity).nextStartedActivity.getParcelableExtra(android.content.Intent.EXTRA_INTENT, android.content.Intent::class.java)!!; assertEquals("audio/ogg", sent.type)
        ui.runOnIdle { nav.tab(Screen.Home) }; soon { closed }
    }

    @Test fun `a recording that can't be opened says why`() {
        openVoice = { _, _ -> object : VoiceWork { override fun read(step: (Float) -> Unit): Unit = throw NotSafe("It’s too short."); override fun make(step: (Float) -> Unit) = error("no"); override fun close() {} } }
        app(Screen.Voice(Uri.parse("content://x/1"))); until("It’s too short."); ui.onNodeWithText("Close").assertExists()
    }

    /** Without asking the screen something, Android's queue doesn't move. */
    private fun soon(done: () -> Boolean) = ui.waitUntil(5_000) { ui.waitForIdle(); done() }
    private fun until(what: String) = ui.waitUntil(5_000) { ui.onAllNodes(hasText(what, substring = true)).fetchSemanticsNodes().isNotEmpty() }

    @Test fun `a text goes out with made-up data and its answer comes back with the real one`() {
        app(Screen.Text); save("text-empty")
        ui.onNodeWithContentDescription("Your text").performTextInput("holaaa soy Marta García, DNI 12345678Z!! escríbeme a marta@acme.es"); until("What changes"); save("text-out")
        ui.onNodeWithText("Ask the AI").performScrollTo().performClick(); until("Rewrite this text"); ui.onNodeWithText("Plainer").performScrollTo().performClick(); until("Changed in how you write"); save("text-plain")
        // One of them stays as it is.
        ui.onNode(hasText("marta@acme.es") and isToggleable()).performScrollTo().performClick(); until("Email, stays as it is")
        ui.onNodeWithContentDescription("A name or word").performScrollTo().performTextInput("escríbeme"); ui.onNodeWithText("Add").performScrollTo().performClick(); until("Your word, becomes"); assertEquals(setOf("escríbeme"), store.now.settings.words)
        ui.onNodeWithText("Copy it").performClick()
        val board = RuntimeEnvironment.getApplication().getSystemService(android.content.ClipboardManager::class.java); val sent = board.primaryClip!!.getItemAt(0).text.toString()
        for (gone in listOf("Marta", "García", "12345678Z", "holaaa", "!!", "scríbeme")) assertFalse("$gone in $sent", gone in sent); assertTrue(sent, "marta@acme.es" in sent)
        val name = Regex("soy (\\S+)").find(sent)!!.groupValues[1]
        ui.onNodeWithText("Its answer").performScrollTo().performClick(); ui.onNodeWithContentDescription("The AI’s answer").performTextInput("Estimada ${name.uppercase()}: gracias, $name."); until("With your data")
        ui.onNodeWithText("Estimada MARTA: gracias, Marta.").assertExists(); save("text-back"); ui.onNodeWithText("Copy it").performClick()
        assertEquals("Estimada MARTA: gracias, Marta.", board.primaryClip!!.getItemAt(0).text.toString()); assertTrue(board.primaryClipDescription!!.extras.getBoolean("android.content.extra.IS_SENSITIVE"))
        ui.onNodeWithText("Forget it now").performScrollTo().performClick(); until("Nothing to put back"); assertTrue(app.careta.data.Swaps(RuntimeEnvironment.getApplication()).all(30).isEmpty())
    }

    @Test fun `the text screen in Spanish`() {
        val before = java.util.Locale.getDefault(); java.util.Locale.setDefault(java.util.Locale.forLanguageTag("es-ES"))
        try {
            ui.setContent { CaretaTheme { TextScreen(store, "holaaa, soy Marta García y vivo en la calle de Alcalá, 45, 28014 Madrid. Mi móvil es el 612 34 56 78", null) {} } }
            until("Lo que cambia"); save("text-es"); ui.onNodeWithText("Más neutro").performScrollTo().performClick(); until("Cambios en tu forma"); ui.onNodeWithText("Con la IA").performScrollTo(); save("text-es-end")
        } finally { java.util.Locale.setDefault(before) }
    }

    @Test fun `other apps find it for text`() {
        val context = RuntimeEnvironment.getApplication()
        for (action in listOf(android.content.Intent.ACTION_PROCESS_TEXT, android.content.Intent.ACTION_SEND)) {
            val asked = android.content.Intent(action).setType("text/plain"); assertEquals(action, listOf("app.careta.share.TextActivity"), context.packageManager.queryIntentActivities(asked, 0).map { it.activityInfo.name })
            org.robolectric.Robolectric.buildActivity(app.careta.share.TextActivity::class.java, asked.putExtra(android.content.Intent.EXTRA_TEXT, "Hola")).use { it.setup(); assertFalse(it.get().isFinishing) }
        }
    }

    @Test fun `text chosen in another app is put back in its place`() {
        var put: String? = null; val context = RuntimeEnvironment.getApplication()
        app.careta.data.Swaps(context).keep(listOf(app.careta.core.Swap(app.careta.core.Datum.NAME, "Marta", "Jimena")), 7)
        ui.setContent { CaretaTheme { TextScreen(store, "Hola, Jimena", { put = it }) {} } }
        ui.onNodeWithText("With your data").assertExists(); ui.onNodeWithText("Put it in").performClick(); assertEquals("Hola, Marta", put)
        assertTrue(app.careta.data.Swaps(context).all(0).isEmpty()); assertTrue(app.careta.data.Swaps(context).all(30).isEmpty())
    }

    private val uses = listOf("Document", "Photo", "ID card", "Text for an AI", "Video", "Voice note")
    @Test fun home() {
        org.robolectric.Shadows.shadowOf(ui.activity.application).grantPermissions(android.Manifest.permission.READ_MEDIA_IMAGES)
        app(Screen.Home); save("home"); for (u in uses) ui.onNodeWithText(u).assertIsDisplayed(); ui.onNodeWithText("7 today").assertExists(); ui.onNodeWithText("Careta can’t see new photos").assertDoesNotExist()
        ui.onNodeWithText("Change new photos").performClick(); assertFalse(store.now.settings.auto); ui.onNodeWithText("Paused").assertExists(); save("home-paused")
        ui.onNodeWithText("Text for an AI").performClick(); ui.onNodeWithContentDescription("Your text").assertExists()
    }
    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi") fun `the six uses are in sight on a small phone`() {
        org.robolectric.Shadows.shadowOf(ui.activity.application).grantPermissions(android.Manifest.permission.READ_MEDIA_IMAGES)
        app(Screen.Home); save("home-small"); for (u in uses) ui.onNodeWithText(u).assertIsDisplayed()
    }
    @Test fun `home says what is wrong and what was left half done`() {
        Drafts(ui.activity).keep(Draft("Hola")); RuntimeEnvironment.setFontScale(1.5f)
        app(Screen.Home); until("Go on with your text"); save("home-large"); ui.onNodeWithText("Careta can’t see new photos").assertExists()
        ui.onNodeWithContentDescription("Delete the text you left").performScrollTo().performClick(); ui.onNodeWithText("Delete this text?").assertExists(); ui.onNodeWithText("Delete").performClick(); ui.waitForIdle()
        ui.onNodeWithText("Go on with your text").assertDoesNotExist(); assertTrue(Drafts(ui.activity).read(7).empty)
    }
    @Test fun `a dot tells that something has no copy, until it has`() {
        app(Screen.Home); val missing = SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.StateDescription, "Something has no copy")
        ui.onNode(hasText("Copies") and missing).assertExists(); store.update { it.copy(problems = emptyList()) }; ui.onNode(hasText("Copies") and missing).assertDoesNotExist()
    }
    @Test fun months() {
        // The names that are hardest to fit, one for each month.
        val names = listOf("Dijon", "Lyon", "Aix-en-Provence", "Tours", "Rennes", "La Spezia", "Montpellier", "Orléans", "Florence", "Saint-Étienne", "Reggio Emilia", "Clermont-Ferrand")
        ui.setContent { Cloak(looks[11].palette) { androidx.compose.foundation.layout.Column { for (row in 0 until 4) androidx.compose.foundation.layout.Row { for (i in row * 3 until row * 3 + 3) Box(Modifier.size(130.dp, 211.dp)) { androidx.compose.ui.platform.LocalDensity.current.let { d ->
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(d.density / 3, d.fontScale)) { Hero(i, names[i], 360.dp) { c -> androidx.compose.material3.Text("Galaxy A35", color = c) } }
        } } } } } }
        save("months")
    }
    @Test fun `a new photo in the same place shows itself, not the last one`() {
        val colours = listOf(android.graphics.Color.RED, android.graphics.Color.GREEN)
        loadThumb = { _, uri, _ -> android.graphics.Bitmap.createBitmap(8, 8, android.graphics.Bitmap.Config.ARGB_8888).apply { eraseColor(colours[uri.lastPathSegment!!.toInt() - 1]) }.asImageBitmap() }
        var id by mutableStateOf(1)
        ui.setContent { Photo(Uri.parse("content://media/new/$id"), Modifier.size(40.dp), "It") }
        /** Which of the two colours is on screen. */
        fun seen(): List<Int> {
            ui.waitForIdle(); Thread.sleep(250); ui.waitForIdle()
            val v = ui.activity.window.decorView; val b = android.graphics.Bitmap.createBitmap(v.width, v.height, android.graphics.Bitmap.Config.ARGB_8888); v.draw(android.graphics.Canvas(b))
            val all = IntArray(v.width * v.height).also { b.getPixels(it, 0, v.width, 0, 0, v.width, v.height) }
            return colours.filter { it in all }
        }
        assertEquals(colours.take(1), seen()); id = 2; assertEquals(colours.drop(1), seen())
    }
    @Test fun identities() {
        app(Screen.Identities); save("identities"); for (i in store.now.identities) ui.onNodeWithText(i.cityName).assertIsDisplayed()
        ui.onNodeWithText(store.now.identity(3).cityName).performClick(); ui.onNodeWithText(store.now.identity(3).phone.label).assertExists()
    }
    @Test @Config(qualifiers = "w320dp-h568dp-xhdpi") fun `the quilt can be seen whole on a small phone`() {
        RuntimeEnvironment.setFontScale(1.5f); app(Screen.Identities); save("identities-small"); for (i in store.now.identities) ui.onNodeWithText(i.cityName).performScrollTo().assertIsDisplayed()
    }
    @Test fun `what is changed in an identity is saved at once, and undone step by step`() {
        val slot = store.now.today().slot; app(Screen.Edit(slot)); val first = store.now.identity(slot); save("edit"); ui.onNodeWithText("Undo").assertDoesNotExist()
        ui.onNodeWithText("Somebody else").performClick(); val second = store.now.identity(slot); assertNotEquals(first.cityKey, second.cityKey); ui.onNodeWithText(second.cityName).assertExists()
        ui.onNodeWithText("Edits with").performScrollTo().performClick(); ui.onNodeWithText("Snapseed").performClick(); soon { store.now.identity(slot).editor.label == "Snapseed" }; save("edit-changed"); ui.onNodeWithText("Edits with").assertExists()
        ui.onNodeWithText("Undo").performClick(); assertEquals(second, store.now.identity(slot)); ui.onNodeWithText("Undo").performClick(); assertEquals(first, store.now.identity(slot)); ui.onNodeWithText("Undo").assertDoesNotExist()
    }
    @Test fun `the phone and the area are chosen from a list, and the other months keep theirs`() {
        val slot = store.now.today().slot; app(Screen.Edit(slot)); val before = store.now.identities
        ui.onNodeWithText("Phone").performClick(); shot("edit-phone"); val phone = app.careta.core.Catalog.phones.first { it.key != before[slot].phoneKey && it.model != android.os.Build.MODEL }
        ui.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(phone.label)); ui.onNodeWithText(phone.label).performClick(); soon { store.now.identity(slot).phoneKey == phone.key }
        ui.onNodeWithText("Area").performClick(); shot("edit-area"); val free = app.careta.core.Catalog.cities.first { c -> c.given && before.none { it.cityKey == c.key } }
        ui.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(free.area)); ui.onNode(hasText(free.area) and isSelectable()).performClick(); soon { store.now.identity(slot).cityKey == free.key }
        assertTrue(store.now.identity(slot).places.all { app.careta.core.Geo.metres(it.lat, it.lon, free.lat, free.lon) < 1100 }); assertEquals(before.filter { it.slot != slot }, store.now.identities.filter { it.slot != slot })
    }
    @Test fun editName() {
        val slot = store.now.today().slot; app(Screen.Edit(slot)); val old = store.now.identity(slot).name
        fun write(row: String, label: String, text: String) { ui.onNodeWithText(row).performScrollTo().performClick(); ui.onNodeWithContentDescription(label).performTextReplacement(text); shot("edit-write"); ui.onNodeWithText("Done").performClick(); ui.waitForIdle() }
        write("Documents", "Name in documents", " Robin Petit "); assertEquals("Robin Petit", store.now.identity(slot).name); write("Author in photos", "Author in photos", "Robin"); assertEquals("Robin", store.now.identity(slot).author)
        // Documents always have a name. Photos needn't.
        write("Documents", "Name in documents", ""); assertEquals("Robin Petit", store.now.identity(slot).name); write("Author in photos", "Author in photos", ""); assertEquals("", store.now.identity(slot).author); ui.onNodeWithText("Nobody").assertExists(); assertNotEquals(old, "Robin Petit")
    }
    @Test fun allNew() {
        app(Screen.Identities); val keep = store.now.today(); val before = store.now.identities
        ui.onNodeWithText("Renew").performClick(); shot("identities-renew"); ui.onNodeWithText("Cancel").performClick(); ui.waitForIdle(); assertEquals(before, store.now.identities)
        ui.onNodeWithText("Renew").performClick(); ui.onAllNodesWithText("Renew").onLast().performClick(); soon { store.now.identities != before }
        assertEquals(keep, store.now.today()); assertEquals(12, store.now.identities.map { it.cityKey }.toSet().size)
    }
    /** A collection like the phone's, with a file for each copy and its original. Returns the copies. */
    private fun album(media: FakeMedia = FakeMedia()): FakeMedia {
        org.robolectric.android.controller.ContentProviderController.of(media).create("media")
        org.robolectric.shadows.ShadowContentResolver.registerProviderInternal("media", media)
        store.update { s -> s.copy(copies = s.copies.mapIndexed { i, c ->
            val video = i == 3; val mime = if (video) "video/mp4" else "image/jpeg"
            val from = media.add("o$i.jpg", "DCIM/Camera/", byteArrayOf(1), mime); c.copy(id = media.add(c.name, if (video) Library.FILMS else Library.ALBUM, byteArrayOf(i.toByte()), mime, millis = 12_400), sourceId = from, video = video)
        }) }
        return media
    }
    private fun sent() = org.robolectric.Shadows.shadowOf(ui.activity).nextStartedActivity
    private fun android.content.Intent.uris(): List<Uri> = getParcelableArrayListExtra(android.content.Intent.EXTRA_STREAM, Uri::class.java) ?: listOf(getParcelableExtra(android.content.Intent.EXTRA_STREAM, Uri::class.java)!!)
    private val copyTile = hasContentDescription("Copy, ", substring = true)

    @Test fun photos() {
        album(); val old = System.currentTimeMillis() - 6 * 86_400_000L; val who = store.now.copies[0]
        store.update { s -> s.copy(copies = s.copies + (0 until 6).map { s.copies[it % 3].copy(id = s.copies[it % 3].id + 1000 + it, made = old) }) }
        // Those aren't in the album, and the screen forgets what the person deleted in the gallery.
        app(Screen.Photos); ui.waitUntil(5_000) { store.now.copies.size == 9 }; until("0:12"); save("photos")
        ui.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Yesterday")); save("photos-end")
        assertEquals(who, store.now.copies[0])
    }
    @Test fun `old copies say when they go`() {
        val media = album(); val old = System.currentTimeMillis() - 6 * 86_400_000L
        store.update { s -> s.copy(copies = s.copies.map { it.copy(made = old) }, problems = emptyList()) }
        app(Screen.Photos); until("Deleted tomorrow"); save("photos-old"); store.update { s -> s.copy(copies = s.copies.map { it.copy(kept = true) }) }; ui.onNodeWithText("Deleted tomorrow").assertDoesNotExist(); assertTrue(media.rows.isNotEmpty())
    }
    @Test fun noPhotos() { store.update { it.copy(copies = emptyList(), problems = emptyList()) }; app(Screen.Photos); save("photos-none"); ui.onNodeWithText("Take a photo").assertIsDisplayed(); ui.onNodeWithText("Select").assertDoesNotExist() }

    @Test fun `several copies are chosen, shared together and deleted together`() {
        val media = album(); store.update { it.copy(problems = emptyList()) }; app(Screen.Photos)
        ui.onNodeWithText("Select").performClick(); ui.onNodeWithText("0 selected").assertExists(); ui.onNodeWithText("Share").assertIsNotEnabled(); ui.onNodeWithText("Identities").assertDoesNotExist()
        for (i in 0..2) ui.onAllNodes(copyTile)[i].performClick(); ui.onNodeWithText("3 selected").assertExists(); save("photos-choosing"); ui.onAllNodes(copyTile)[1].performClick(); ui.onNodeWithText("2 selected").assertExists()
        // They are made again from the originals, for whoever gets them.
        ui.onNodeWithText("Share").performClick(); var out: android.content.Intent? = null; soon { sent()?.also { out = it } != null }
        assertEquals(listOf(0, 2).map { Library(ui.activity).uri(store.now.copies[it].sourceId) }, out!!.uris()); soon { ui.onAllNodesWithText("2 selected").fetchSemanticsNodes().isEmpty() }
        // Holding one starts choosing with it.
        val two = listOf(store.now.copies[0], store.now.copies[1]); ui.onAllNodes(copyTile)[0].performTouchInput { longClick() }; ui.onNodeWithText("1 selected").assertExists(); ui.onAllNodes(copyTile)[1].performClick()
        ui.onNodeWithText("Delete").performClick(); ui.onNodeWithText("Delete 2 copies?").assertExists(); ui.onAllNodesWithText("Delete").onLast().performClick()
        soon { store.now.copies.size == 7 }; assertTrue(store.now.copies.none { it in two }); for (c in two) { assertFalse(c.id in media.rows); assertTrue("The original stays", c.sourceId in media.rows) }; ui.onNodeWithText("Identities").assertExists()
    }
    @Test fun `leaving with the back button only stops choosing`() {
        album(); val nav = app(Screen.Photos); ui.onAllNodes(copyTile)[0].performTouchInput { longClick() }; ui.onNodeWithText("1 selected").assertExists()
        ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }; ui.onNodeWithText("Select").assertExists(); ui.runOnIdle { assertEquals(Screen.Photos, nav.top) }
    }
    @Test fun `copies that were saved go out as they are, covers and all`() {
        album(); store.update { s -> s.copy(copies = s.copies.mapIndexed { i, c -> c.copy(kept = i == 0) }, problems = emptyList()) }; app(Screen.Photos)
        ui.onNodeWithText("Select").performClick(); for (i in 0..1) ui.onAllNodes(copyTile)[i].performClick(); ui.onNodeWithText("Share").performClick(); var out: android.content.Intent? = null; soon { sent()?.also { out = it } != null }
        val inside = out!!.getParcelableExtra(android.content.Intent.EXTRA_INTENT, android.content.Intent::class.java)!!; assertEquals(android.content.Intent.ACTION_SEND_MULTIPLE, inside.action)
        val dir = java.io.File(ui.activity.cacheDir, "share"); assertEquals(listOf(0, 1), inside.uris().map { u -> java.io.File(dir, u.path!!.removePrefix("/photo/")).readBytes().single().toInt() })
    }
    @Test fun `a photo without a copy says why, and can be tried again or forgotten`() {
        val id = album().add("new.jpg", "DCIM/Camera/", ByteArray(1)); store.update { s -> s.copy(problems = listOf(s.problems[0].copy(sourceId = id))) }
        app(Screen.Photos); ui.onNodeWithText("No copy").performClick(); ui.onNodeWithText("This photo has no copy").assertExists(); ui.onNodeWithText("The photo couldn’t be read. It may have been moved or deleted.").assertExists()
        ui.onNodeWithText("Dismiss").performClick(); assertTrue(store.now.problems.isEmpty()); ui.onNodeWithText("Without a copy").assertDoesNotExist()
    }
    @Test fun compare() {
        val c = store.now.copies[0]; val who = store.now.identity(c.slot); app(Screen.Compare(c)); until("39.4621, -0.3744"); save("compare")
        ui.onNodeWithText("Google Pixel 7").assertExists(); ui.onNodeWithText(who.phone.label).assertExists(); ui.onAllNodesWithText(who.cityName).assertCountEquals(2)
    }
    @Test fun `a copy whose original is gone says so`() { val old = loadFacts; loadFacts = { c, u -> if ((u.lastPathSegment ?: "0").toLong() >= 100) null else old(c, u) }; app(Screen.Compare(store.now.copies[0])); until("The original photo isn’t on this phone any more."); save("compare-lost"); ui.onNodeWithText("Redo").assertDoesNotExist() }
    @Test fun compareKept() {
        val kept = store.now.copies[0].copy(id = 50, kept = true); store.update { it.copy(copies = it.copies + kept) }
        app(Screen.Compare(kept)); save("compare-kept"); ui.onNodeWithText("You saved this copy, so it isn’t deleted by itself.").assertExists(); ui.onNodeWithText("Redo").assertDoesNotExist()
        ui.onNodeWithText("Delete").performScrollTo().performClick(); ui.onAllNodesWithText("Delete").onLast().performClick(); assertTrue(store.now.copies.none { it.id == 50L }); assertEquals(9, store.now.copies.size)
    }
    @Test fun inspector() {
        shot("inspector") { PhotoReport(Uri.parse("content://media/external/images/media/100"), Navigator()) }
        ui.onNodeWithText("Cover sensitive parts").performClick()
        assertTrue(org.robolectric.Shadows.shadowOf(ui.activity).nextStartedActivity.getBooleanExtra(app.careta.share.COVER, false))
    }
    /** Opens a line of the settings by its name. */
    private fun settings(line: String) { app(Screen.Settings); ui.onNodeWithText(line).performScrollTo().performClick(); ui.waitForIdle() }

    @Test fun settings() {
        app(Screen.Settings); save("settings"); ui.onNodeWithText("3 days earlier").assertExists(); ui.onNodeWithText("2 apps").assertExists()
        ui.onNodeWithText("Say when my identity changes").performScrollTo().assertIsOn().performClick().assertIsOff(); assertFalse(store.now.settings.tell)
        ui.onNodeWithText("Deleted after").performScrollTo().performClick(); shot("settings-days"); ui.onNodeWithText("30 days").performClick(); soon { store.now.settings.keepDays == 30 }; ui.onNodeWithText("30 days").assertExists()
    }
    @Test @Config(qualifiers = "w320dp-h568dp-xhdpi") fun smallSettings() { RuntimeEnvironment.setFontScale(1.5f); app(Screen.Settings); save("settings-small"); ui.onNodeWithText("Backup").performScrollTo().assertIsDisplayed(); save("settings-small-end") }
    @Test fun `the phone is asked to let Careta run, and the warning goes once it does`() {
        app(Screen.Settings); ui.onNodeWithText("Your phone may stop Careta").assertExists(); ui.onNodeWithText("Prevent it").performClick(); assertEquals(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, sent().action)
        org.robolectric.Shadows.shadowOf(ui.activity.getSystemService(android.os.PowerManager::class.java)).setIgnoringBatteryOptimizations(ui.activity.packageName, true)
        ui.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.STARTED).moveToState(androidx.lifecycle.Lifecycle.State.RESUMED); ui.onNodeWithText("Your phone may stop Careta").assertDoesNotExist(); save("settings-free")
    }
    @Test fun `the lock needs a phone with a lock`() {
        org.robolectric.shadow.api.Shadow.extract<org.robolectric.shadows.ShadowBiometricManager>(ui.activity.getSystemService(android.hardware.biometrics.BiometricManager::class.java)).setCanAuthenticate(false); settings("Fingerprint lock"); assertFalse(store.now.settings.lock); assertEquals("Set up a screen lock on your phone first", org.robolectric.shadows.ShadowToast.getTextOfLatestToast()) }

    @Test fun moveTheTime() {
        settings("Date"); shot("settings-date"); fun type(label: String, text: String) = ui.onNodeWithContentDescription(label).performTextReplacement(text)
        type("days", "2x"); type("hours", "3"); type("minutes", ""); assertEquals(-51 * 60, store.now.settings.shift)
        ui.onNodeWithText("Later").performClick(); type("days", ""); type("minutes", "1"); assertEquals(181, store.now.settings.shift); ui.onNodeWithText("If it would be in the future: 3 days earlier.").assertExists(); shot("settings-later")
        // Nothing at all would be the real time, which has its own button.
        type("hours", ""); type("minutes", "0"); assertEquals(app.careta.core.Faker.USUAL, store.now.settings.shift)
        ui.onNodeWithText("No date").performClick(); assertEquals(app.careta.core.DateMode.REMOVE, store.now.settings.dates); ui.onNodeWithContentDescription("days").assertDoesNotExist(); ui.onNodeWithText("no date").assertExists(); shot("settings-undated")
        ui.onNodeWithText("Real").performClick(); assertEquals(app.careta.core.DateMode.KEEP, store.now.settings.dates)
    }
    @Test fun `the time that was chosen is there when it's opened again`() {
        store.update { it.copy(settings = it.settings.copy(shift = -1501)) }; app(Screen.Settings); ui.onNodeWithText("1 day earlier").performClick()
        for ((label, text) in listOf("days" to "1", "hours" to "1", "minutes" to "1")) ui.onNodeWithContentDescription(label).assertTextContains(text)
        store.update { it.copy(settings = it.settings.copy(shift = -400 * 1440)) }; ui.onNodeWithText("If that phone wasn’t sold yet: no date.").assertExists()
    }
    @Test fun ownFolders() {
        val media = FakeMedia(); org.robolectric.android.controller.ContentProviderController.of(media).create("media"); org.robolectric.shadows.ShadowContentResolver.registerProviderInternal("media", media)
        repeat(3) { media.add("a.jpg", "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/", ByteArray(1)) }; media.add("b.jpg", "Pictures/Trips/", ByteArray(1)); media.add("c.jpg", "DCIM/Camera/", ByteArray(1)); media.add("d.jpg", Library.ALBUM, ByteArray(1))
        settings("Folders"); ui.onNodeWithText("Screenshots").performClick(); assertTrue(Folder.SCREENSHOTS in store.now.settings.folders)
        ui.onNodeWithText("Another folder").performClick(); until("Trips"); shot("settings-more"); ui.onNodeWithText("Safe").assertDoesNotExist(); ui.onNodeWithText("Camera").assertDoesNotExist()
        ui.onNodeWithText("WhatsApp Images").performClick(); assertEquals(setOf("Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/"), store.now.settings.own); shot("settings-folders"); ui.onNodeWithText("Camera, Screenshots, WhatsApp Images").assertExists()
        ui.onNodeWithText("WhatsApp Images").assertIsOn().performClick(); assertEquals(emptySet<String>(), store.now.settings.own)
        ui.onNodeWithText("Another folder").performClick(); ui.onNodeWithText("Look for it on the phone").performClick(); assertEquals(android.content.Intent.ACTION_OPEN_DOCUMENT_TREE, sent().action)
    }
    @Test fun appRules() {
        val pm = org.robolectric.Shadows.shadowOf(ui.activity.packageManager)
        for ((app, name) in listOf("com.whatsapp" to "WhatsApp", "org.telegram" to "Telegram")) {
            val info = android.content.pm.ActivityInfo().apply { packageName = app; this.name = "$app.Send"; exported = true; applicationInfo = android.content.pm.ApplicationInfo().apply { packageName = app; nonLocalizedLabel = name } }
            pm.installPackage(android.content.pm.PackageInfo().apply { packageName = app; applicationInfo = info.applicationInfo; activities = arrayOf(info) }); pm.addResolveInfoForIntent(android.content.Intent(android.content.Intent.ACTION_SEND).setType("image/jpeg"), android.content.pm.ResolveInfo().apply { activityInfo = info; nonLocalizedLabel = name })
        }
        settings("What each app sees"); save("apps"); val city = store.now.identity(4).cityName; ui.onNodeWithText("The rest").assertExists()
        ui.onNodeWithText("Add an app").performClick(); until("Telegram"); shot("apps-add"); ui.onNodeWithText("WhatsApp").performClick(); shot("apps-who"); until("This month’s")
        fun choose(what: String) { ui.onNode(hasScrollToNodeAction() and hasAnyDescendant(isSelectable())).performScrollToNode(hasText(what)); ui.onNode(hasText(what) and isSelectable()).performClick() }
        fun again() { ui.onNodeWithText("WhatsApp").performClick(); ui.waitForIdle() }
        choose(city); soon { store.now.rules["com.whatsapp"] == 4 }; save("apps-after"); ui.onNodeWithText(city).assertExists()
        again(); ui.onNode(hasText(city) and isSelectable()).assertIsSelected(); choose("No data"); soon { store.now.rules["com.whatsapp"] == app.careta.data.NOTHING }
        again(); choose("This month’s"); soon { "com.whatsapp" !in store.now.rules }; ui.onNodeWithText("WhatsApp").assertDoesNotExist()
    }
    @Test fun `a backup goes out to a file and comes back`() {
        val file = java.io.File(ui.activity.cacheDir, "b.bin"); val uri = Uri.fromFile(file); val before = store.now.identities; val copies = store.now.copies
        val picker = object : androidx.activity.result.ActivityResultRegistry() { override fun <I, O> onLaunch(code: Int, contract: androidx.activity.result.contract.ActivityResultContract<I, O>, input: I, options: androidx.core.app.ActivityOptionsCompat?) { dispatchResult(code, android.app.Activity.RESULT_OK, android.content.Intent().setData(uri)) } }
        ui.setContent { androidx.compose.runtime.CompositionLocalProvider(androidx.activity.compose.LocalActivityResultRegistryOwner provides object : androidx.activity.result.ActivityResultRegistryOwner { override val activityResultRegistry = picker }) { App(store, Navigator(Screen.Settings)) } }
        fun open() { ui.onNodeWithText("Backup").performScrollTo().performClick(); ui.waitForIdle() }
        fun said(text: String) { soon { org.robolectric.shadows.ShadowToast.getTextOfLatestToast() == text }; soon { ui.onAllNodesWithContentDescription("Password").fetchSemanticsNodes().isEmpty() } }
        open(); ui.onNodeWithText("Save file").assertIsNotEnabled(); ui.onNodeWithContentDescription("Password").performTextInput("1234567"); ui.onNodeWithText("Save file").assertIsNotEnabled(); ui.onNodeWithContentDescription("Password").performTextReplacement("correct horse"); shot("settings-backup")
        ui.onNodeWithText("Save file").performClick(); said("Backup saved"); assertTrue(file.length() > 1000)
        store.update { it.copy(identities = app.careta.core.Generator.year(99, "x"), settings = it.settings.copy(keepDays = 1)) }; assertNotEquals(before, store.now.identities)
        open(); ui.onNodeWithText("Restore").performClick(); ui.onNodeWithContentDescription("Password").performTextInput("wrong horse"); ui.onNodeWithText("Choose file").performClick(); said("Wrong password, or this isn’t a Careta backup"); assertNotEquals(before, store.now.identities)
        open(); ui.onNodeWithText("Restore").performClick(); ui.onNodeWithContentDescription("Password").performTextInput("correct horse"); shot("settings-restore"); ui.onNodeWithText("Choose file").performClick(); said("Identities restored"); assertEquals(before, store.now.identities); assertEquals(7, store.now.settings.keepDays); assertEquals(copies, store.now.copies)
    }
    private fun setup(step: Int) { ui.setContent { Cloak(looks[store.now.today().slot].palette) { Setup(store, store.now, step) } }; save("setup$step") }
    @Test fun setup1() { setup(1); ui.onNodeWithText("Photos talk. Give them a mask.").assertIsDisplayed(); ui.onNodeWithText("Allow access to photos").assertIsDisplayed() }
    @Test fun setup2() { setup(2); ui.onNodeWithText("Use these identities").performClick(); ui.onNodeWithText("Start using Careta").assertExists() }
    @Test fun setup3() { store.update { it.copy(ready = false, rules = emptyMap()) }; androidx.work.testing.WorkManagerTestInitHelper.initializeTestWorkManager(ui.activity); setup(3); ui.onNodeWithText("Start using Careta").performClick(); assertTrue(store.now.ready); assertEquals(store.now.today().slot, store.now.toldSlot) }
    @Test fun share() {
        val apps = listOf(ShareApp("com.instagram.android", "a", "Instagram"), ShareApp("mail", "b", "Email"), ShareApp("com.wallapop", "c", "Wallapop"), ShareApp("wa", "d", "WhatsApp"), ShareApp("tg", "e", "Telegram"))
        val sent = mutableListOf<String>()
        val taken = java.time.LocalDate.now().minusMonths(3)
        ui.setContent { CaretaTheme { ShareSheet(store.now, listOf(Uri.parse("content://media/external/images/media/100")), listOf(taken), apps, {}) { a, nothing -> sent += "${a.label}:$nothing"; "Nothing was shared." } } }
        save("share")
        ui.onNodeWithText("Just copy").performClick(); save("share-copy"); ui.onNode(hasText("Save as", substring = true)).performClick(); ui.onNodeWithText("Save with nothing").performClick(); ui.onNodeWithText("Instagram").performClick()
        ui.onNode(hasText("Share as", substring = true)).performClick()
        ui.onNodeWithText("Wallapop").performClick(); save("share-nothing"); ui.onNodeWithText("Share with nothing").performClick()
        ui.onNodeWithText("Email").performClick(); ui.onNode(hasText("Share as", substring = true)).performClick(); ui.waitForIdle(); save("share-problem")
        ui.onNodeWithText("Share as ${store.now.today(taken).cityKey}").assertExists(); assertNotEquals(store.now.today(taken).slot, store.now.today().slot)
        assertEquals(listOf("Just copy:false", "Just copy:true", "Instagram:false", "Wallapop:true", "Email:false"), sent)
    }
    @Test fun shareMoving() {
        val sights = Sights().apply { moves = true; picture = scene(900, 1200); looking = false }; val sent = mutableListOf<Boolean>()
        org.robolectric.Shadows.shadowOf(ui.activity.contentResolver).registerInputStreamSupplier(Uri.parse("content://x/1")) { javaClass.getResourceAsStream("/moving/dot.gif") }
        shot("share-moving") { ShareSheet(store.now, listOf(Uri.parse("content://x/1")), listOf(java.time.LocalDate.now()), listOf(ShareApp("mail", "b", "Email")), {}, 0, { 0f }, listOf(sights)) { _, nothing -> sent += nothing; null } }
        ui.onNodeWithText("Pictures that move don’t come from a camera, so the copy only loses its metadata").assertExists(); ui.onNodeWithText("Share with nothing").performClick(); assertEquals(listOf(true), sent)
        // Covered, it becomes a photo like any other.
        ui.onNodeWithText("Cover sensitive parts").performClick(); ui.onNodeWithText("This picture moves. If you cover something, only its first moment stays.").assertExists(); save("cover-moving")
        ui.runOnIdle { sights.cover(listOf(Cover.Drawn(Tool.BOX, .1f, .1f, .5f, .5f))) }; ui.onNodeWithText("Done").performClick(); ui.onNodeWithText("Share as ${store.now.today().cityName}").assertExists()
    }
    @Test fun shareVideo() {
        var go: ((Float) -> Unit)? = null
        ui.setContent { CaretaTheme {
            val at = androidx.compose.runtime.remember { androidx.compose.runtime.mutableFloatStateOf(0f) }; go = { at.floatValue = it }
            ShareSheet(store.now, listOf(Uri.parse("content://media/external/video/media/100")), listOf(java.time.LocalDate.now()), listOf(ShareApp("mail", "b", "Email")), {}, 1, { at.floatValue }) { _, _ -> kotlinx.coroutines.awaitCancellation() }
        } }
        ui.onNodeWithContentDescription("The video to share").assertExists()
        ui.onNode(hasText("Share as", substring = true)).performClick(); go!!(0.42f); ui.onNodeWithText("Working… 42%").assertExists(); save("share-video")
    }
    private val filmFacts = Facts("Samsung SM-S921B", REAL_LAT, REAL_LON, LocalDateTime.of(2026, 12, 24, 14, 32), null, 1920, 1080, "20261224_143207.mp4", false, listOf(
        Leak(LeakKind.PLACE, "Where you were", "39.4621, -0.3744. That’s usually exact to a few metres."), Leak(LeakKind.TIME, "When you were there", "24 December 2026, 14:32:07, time zone UTC+0100"),
        Leak(LeakKind.PHONE, "Which phone you own", "Samsung SM-S921B, with Android 15"), Leak(LeakKind.THUMBNAIL, "What you trimmed off", "4.2 seconds you cut are still in the file")), 72.4)
    @Test fun videoReport() {
        loadFacts = { _, _ -> filmFacts }
        app(Screen.Video(Uri.parse("content://media/external/video/media/100"))); ui.onNodeWithText("This video gives away 4 things").assertExists(); save("video-report")
        ui.onNodeWithText("Share it safely").performClick()
        assertEquals("video/*", org.robolectric.Shadows.shadowOf(ui.activity).nextStartedActivity.type)
    }
    @Test fun videoUnreadable() { loadFacts = { _, _ -> null }; app(Screen.Video(Uri.parse("content://x/1"))); save("video-unreadable"); ui.onNodeWithText("Share it safely").assertDoesNotExist() }
    @Test fun compareVideo() {
        album(); val c = store.now.copies.first { it.video }; val old = loadFacts; loadFacts = { x, u -> if (u.lastPathSegment == "${c.sourceId}") filmFacts else old(x, u)?.copy(seconds = 72.4) }
        app(Screen.Compare(c)); until("Samsung SM-S921B"); until("0:12"); save("compare-video"); ui.onNodeWithText("Your video").assertExists()
    }
    @Test fun videosSwitch() {
        settings("Videos"); assertFalse("It needs permission first", store.now.settings.videos)
        org.robolectric.Shadows.shadowOf(ui.activity.application).grantPermissions(android.Manifest.permission.READ_MEDIA_VIDEO)
        androidx.work.testing.WorkManagerTestInitHelper.initializeTestWorkManager(ui.activity); ui.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.STARTED).moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
        ui.onNodeWithText("Videos").performClick(); ui.waitUntil(10_000) { store.now.settings.videos }; ui.onNodeWithText("Videos").assertIsOn().performClick(); ui.waitForIdle(); assertFalse(store.now.settings.videos)
    }
    @Test fun locked() { shot("locked") { Locked(11) {} } }

    private fun doc(findings: List<Finding>, ask: Ask?, signed: Boolean = false, people: Set<String> = setOf("Ana López"), fail: String? = null, makes: MutableList<String> = mutableListOf()) {
        val cache = ui.activity.cacheDir
        openDoc = { _, _ -> object : DocWork {
            override val name = "Contrato Ana López.pdf"; override val kind = DocKind.PDF
            override fun scan(step: (Float) -> Unit) = fail?.let { throw NotSafe(it) } ?: Report(findings, LocalDateTime.now().minusMonths(3), null, ask, signed, people)
            override fun make(who: Author?, keep: Boolean, name: String, step: (Float) -> Unit): Made { makes += "${who?.name}|$keep|$name"; if (name == "bad") throw NotSafe("Page 2 would look different."); return Made(java.io.File(cache, "$name.pdf").apply { writeText("x") }, listOf("The size of a black box still hints at how long the text under it was.")) }
            override fun close() {}
        } }
    }
    private val found = listOf(Finding(Level.CRITICAL, "Covered text you can still copy", "“48.200 €”\n“Calle Mayor 12”"), Finding(Level.CRITICAL, "2 comments or drawings", "By Ana López\n“¿Bajamos el precio?”"),
        Finding(Level.WHO, "Who wrote it", "Ana López"), Finding(Level.WHO, "When it was made", "Created 3 September 2026, 18:22\nTime zone UTC+02:00"), Finding(Level.MINOR, "Which program made it", "Microsoft® Word para Microsoft 365"))
    private val comments = Ask("This PDF has comments", "Take them out", "Notes go. Highlights and drawings become part of the page.", "Keep them", "They get the made-up name and dates.")

    @Test fun `each kind of file opens its own screen`() {
        fun goes(vararg kinds: Kind?): Pair<Screen, String?> { val nav = Navigator(); val said = open(ui.activity, nav, kinds.indices.map { Uri.parse("content://x/$it") }, kinds.toList()); return nav.top to said }
        fun uri(i: Int) = Uri.parse("content://x/$i")
        assertEquals(Screen.Picked(listOf(uri(0))) to null, goes(Kind.PHOTO)); assertEquals(Screen.Picked(listOf(uri(0), uri(1))) to null, goes(Kind.PHOTO, Kind.PHOTO))
        assertEquals(Screen.Video(uri(0)) to null, goes(Kind.VIDEO)); assertEquals(Screen.Voice(uri(0)) to null, goes(Kind.VOICE)); assertEquals(Screen.Doc(uri(0)) to null, goes(Kind.DOCUMENT))
        for (bad in listOf(goes(null), goes(Kind.PHOTO, Kind.DOCUMENT), goes(Kind.VOICE, Kind.VOICE))) { assertEquals(Screen.Home, bad.first); assertNotNull(bad.second) }
        // A photo and a video go together to the screen that shares both.
        assertEquals(Screen.Home to null, goes(Kind.PHOTO, Kind.VIDEO)); val sent = org.robolectric.Shadows.shadowOf(ui.activity).nextStartedActivity
        assertEquals(android.content.Intent.ACTION_SEND_MULTIPLE, sent.action); assertEquals(2, sent.getParcelableArrayListExtra(android.content.Intent.EXTRA_STREAM, Uri::class.java)!!.size)
    }
    @Test fun documentCopy() {
        val media = FakeMedia(); org.robolectric.android.controller.ContentProviderController.of(media).create("media"); org.robolectric.shadows.ShadowContentResolver.registerProviderInternal("media", media)
        val makes = mutableListOf<String>(); doc(found, comments, signed = true, makes = makes)
        app(Screen.Doc(Uri.parse("content://x/1"))); ui.waitUntil(10_000) { ui.onAllNodesWithText("This file gives away 5 things").fetchSemanticsNodes().isNotEmpty() }; save("doc")
        val who = store.now.today(java.time.LocalDate.now().minusMonths(3)); val copy = "Copy as ${who.cityKey}"
        ui.onNodeWithText(copy).assertIsNotEnabled(); ui.onNodeWithText("Keep them").performScrollTo().performClick()
        ui.onNodeWithContentDescription("Name of the copy").performScrollTo().performTextReplacement("Nota de Ana"); save("doc-end"); ui.onNodeWithText("This name still says “Ana”.").assertExists()
        ui.onNodeWithContentDescription("Name of the copy").performTextReplacement("bad"); ui.onNodeWithText(copy).performClick()
        ui.waitUntil(10_000) { ui.onAllNodesWithText("No copy was made. Page 2 would look different.").fetchSemanticsNodes().isNotEmpty() }; save("doc-problem")
        ui.onNodeWithContentDescription("Name of the copy").performTextReplacement("Contrato"); ui.onNodeWithText(copy).performClick()
        ui.waitUntil(10_000) { ui.onAllNodesWithText("Copy ready").fetchSemanticsNodes().isNotEmpty() }; save("doc-done")
        assertEquals(listOf("${who.name}|true|bad", "${who.name}|true|Contrato"), makes)
    }
    @Test fun documentClean() { doc(emptyList(), null, people = emptySet()); app(Screen.Doc(Uri.parse("content://x/1"))); ui.waitUntil(10_000) { ui.onAllNodesWithText("This file gives nothing away").fetchSemanticsNodes().isNotEmpty() }; save("doc-clean"); ui.onNodeWithText("Copy with nothing").assertIsEnabled() }
    @Test fun documentRefused() { doc(emptyList(), null, fail = "This PDF needs a password. Careta doesn’t open protected files."); app(Screen.Doc(Uri.parse("content://x/1"))); ui.waitUntil(10_000) { ui.onAllNodesWithText("No copy of this one").fetchSemanticsNodes().isNotEmpty() }; save("doc-refused") }
    @Test fun documentShare() {
        val pm = org.robolectric.Shadows.shadowOf(ui.activity.packageManager)
        for ((name, label) in listOf("com.instagram.android" to "Instagram", "com.wallapop" to "Wallapop", "mail" to "Email")) {
            val c = android.content.ComponentName(name, "$name.A"); pm.addActivityIfNotPresent(c).also { it.exported = true; it.nonLocalizedLabel = label }; pm.addIntentFilterForActivity(c, android.content.IntentFilter("android.intent.action.SEND", "application/pdf").apply { addCategory("android.intent.category.DEFAULT") })
        }
        val makes = mutableListOf<String>(); doc(found, null, makes = makes); var closed = false
        ui.setContent { CaretaTheme { DocScreen(store.now, Uri.parse("content://x/1"), sending = true) { closed = true } } }
        ui.waitUntil(10_000) { ui.onAllNodesWithText("Choose where to send it").fetchSemanticsNodes().isNotEmpty() }; save("doc-sending"); ui.onNodeWithText("Choose where to send it").performClick()
        ui.onNodeWithText("Wallapop").performClick(); ui.onNodeWithText("Nothing").assertExists(); ui.onNodeWithText("Email").performClick(); save("doc-where")
        val who = store.now.today(java.time.LocalDate.now().minusMonths(3)); ui.onNodeWithText("Share as ${who.cityKey}").performClick(); ui.waitUntil(10_000) { closed }
        val sent = org.robolectric.Shadows.shadowOf(ui.activity).nextStartedActivity; assertEquals("mail", sent.component!!.packageName); assertEquals("application/pdf", sent.type); assertEquals(listOf("${who.name}|false|Contrato"), makes)
    }
}
