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
import androidx.compose.ui.test.click
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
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
                Leak(LeakKind.PLACE, "Place", "39.4621, -0.3744"), Leak(LeakKind.TIME, "Date", "24 Dec 2026, 14:32"),
                Leak(LeakKind.PHONE, "Phone", "Google Pixel 7, HDR+ 1.0.5"), Leak(LeakKind.THUMBNAIL, "Inside", "What you cropped out")))
            else Facts(who.phone.label, who.city.lat, who.city.lon, LocalDateTime.of(2026, 12, 24, 14, 9), "${who.phone.focal35} mm, f/1.8", 4000, 3000, "20261224_140912.jpg", true, emptyList())
        }
    }

    /** All that is on the screen, with a sheet over the rest. */
    private fun shot(name: String) { ui.waitForIdle(); Thread.sleep(250); ui.waitForIdle(); com.github.takahirom.roborazzi.captureScreenRoboImage("build/screens/$name.png") }
    private fun shot(name: String, content: @Composable () -> Unit) {
        ui.setContent { Cloak(looks[11].palette, content) }
        save(name)
    }
    private fun save(name: String) { ui.waitForIdle(); Thread.sleep(250); ui.waitForIdle(); ui.onRoot().captureRoboImage("build/screens/$name.png") }
    private fun app(first: Screen) = Navigator(first).also { nav -> ui.setContent { App(store, nav) } }
    /** With the start behind, which is where leaving goes. */
    private fun over(s: Screen) = Navigator(listOf(Screen.Home, s)).also { nav -> ui.setContent { App(store, nav) } }

    /** A recording as loud along the way as [Voice.levels] says of this one, which goes up and down. */
    private val spoken = app.careta.core.Voice.levels(FloatArray(27_000) { i -> kotlin.math.sin(i * .3f) * kotlin.math.abs(kotlin.math.sin(i / 2_500f)) }, 27)
    @Test fun `a voice note gets another voice, and a new one each time`() {
        var made = 0; var closed = false; val file = java.io.File.createTempFile("audio", ".ogg").apply { writeText("sound") }
        openVoice = { _, _ -> object : VoiceWork { override fun read(step: (Float) -> Unit) = spoken.also { step(1f) }; override fun make(step: (Float) -> Unit) = app.careta.media.Spoken(file, spoken.reversed()).also { made++; step(1f) }; override fun close() { closed = true } } }
        val nav = over(Screen.Voice(Uri.parse("content://x/1"))); until("The new one"); save("voice"); assertEquals(1, made)
        ui.onNodeWithText("Try another voice").performScrollTo().performClick(); soon { made == 2 }; until("The new one")
        ui.onNodeWithText("Share").performClick(); soon { org.robolectric.Shadows.shadowOf(ui.activity).peekNextStartedActivity() != null }
        val sent = org.robolectric.Shadows.shadowOf(ui.activity).nextStartedActivity.getParcelableExtra(android.content.Intent.EXTRA_INTENT, android.content.Intent::class.java)!!; assertEquals("audio/ogg", sent.type)
        // It has gone somewhere, so nothing is lost for leaving.
        ui.onNodeWithContentDescription("Close").performClick(); ui.runOnIdle { assertEquals(Screen.Home, nav.top) }; soon { closed }
    }
    @Test fun `the new voice is saved once, and says where`() {
        val media = FakeMedia(); org.robolectric.android.controller.ContentProviderController.of(media).create("media"); org.robolectric.shadows.ShadowContentResolver.registerProviderInternal("media", media)
        val file = java.io.File.createTempFile("audio", ".ogg").apply { writeText("sound") }
        openVoice = { _, _ -> object : VoiceWork { override fun read(step: (Float) -> Unit) = spoken; override fun make(step: (Float) -> Unit) = app.careta.media.Spoken(file, spoken); override fun close() {} } }
        app(Screen.Voice(Uri.parse("content://x/1"))); until("The new one"); ui.onNodeWithText("Save").performClick(); until("Saved in Download/Safe as"); save("voice-saved"); ui.onNodeWithText("Save").assertIsNotEnabled()
        assertEquals("sound", media.rows.values.single().file.readText())
    }
    @Test fun `while it works it says how far it is, and leaving stops it`() {
        val go = java.util.concurrent.CountDownLatch(1); var stopped = false; var closed = false
        openVoice = { _, _ -> object : VoiceWork { override fun read(step: (Float) -> Unit): List<Float> { step(1f); go.await(); try { step(1f) } catch (e: kotlinx.coroutines.CancellationException) { stopped = true; throw e }; return spoken }; override fun make(step: (Float) -> Unit) = error("It was left"); override fun close() { closed = true } } }
        val nav = over(Screen.Voice(Uri.parse("content://x/1"))); until("55%"); save("waiting"); ui.onNodeWithContentDescription("Close").performClick(); ui.runOnIdle { assertEquals(Screen.Home, nav.top) }
        go.countDown(); soon { stopped && closed }
    }

    @Test fun `a recording that can't be opened says why`() {
        openVoice = { _, _ -> object : VoiceWork { override fun read(step: (Float) -> Unit): List<Float> = throw NotSafe("It’s too short."); override fun make(step: (Float) -> Unit) = error("no"); override fun close() {} } }
        val nav = over(Screen.Voice(Uri.parse("content://x/1"))); until("It’s too short."); save("voice-refused"); ui.onNodeWithText("Close").performClick(); ui.runOnIdle { assertEquals(Screen.Home, nav.top) }
    }

    /** Without asking the screen something, Android's queue doesn't move. */
    private fun soon(done: () -> Boolean) = ui.waitUntil(5_000) { ui.waitForIdle(); done() }
    private fun until(what: String) = ui.waitUntil(5_000) { ui.onAllNodes(hasText(what, substring = true)).fetchSemanticsNodes().isNotEmpty() }

    private val board get() = RuntimeEnvironment.getApplication().getSystemService(android.content.ClipboardManager::class.java)
    private val copied get() = board.primaryClip!!.getItemAt(0).text.toString()
    private fun put(text: String) = board.setPrimaryClip(android.content.ClipData.newPlainText("", text))
    @Test fun `a text goes out with made-up data and its answer comes back with the real one`() {
        val swaps = app.careta.data.Swaps(RuntimeEnvironment.getApplication()); swaps.keep(listOf(app.careta.core.Swap(app.careta.core.Datum.NAME, "Iñaki", "Gorka")), 30)
        app(Screen.Text); save("text-empty"); ui.onNodeWithText("Copy text").assertDoesNotExist()
        put("holaaa soy Marta García, DNI 12345678Z!! escríbeme a marta@acme.es"); ui.onNodeWithText("Paste").performClick(); until("4 changes"); save("text-out")
        ui.onNodeWithText("4 changes").performClick(); until("What changes"); save("text-changes")
        // One of them stays as it is.
        ui.onNode(hasText("marta@acme.es") and isToggleable()).assertIsOn().performClick(); until("Stays as it is"); ui.onNode(hasText("marta@acme.es") and isToggleable()).assertIsOff()
        ui.onNodeWithText("Always change another word").performScrollTo().performClick(); ui.onNodeWithText("Add").assertIsNotEnabled()
        ui.onNodeWithContentDescription("A name or word").performScrollTo().performTextInput("escríbeme"); ui.onNodeWithText("Add").performScrollTo().performClick(); ui.waitUntil(5_000) { ui.onAllNodes(hasText("escríbeme") and isToggleable()).fetchSemanticsNodes().isNotEmpty() }; assertEquals(setOf("escríbeme"), store.now.settings.words)
        ui.onNodeWithText("Plainer").performScrollTo().performClick(); ui.waitForIdle(); save("text-plain"); ui.onNodeWithText("Done").performClick(); ui.waitForIdle(); ui.onNodeWithText("What changes").assertDoesNotExist()
        ui.onNodeWithText("Copy text").performClick(); val sent = copied
        for (gone in listOf("Marta", "García", "12345678Z", "holaaa", "!!", "scríbeme")) assertFalse("$gone in $sent", gone in sent); assertTrue(sent, "marta@acme.es" in sent)
        val name = Regex("soy (\\S+)").find(sent)!!.groupValues[1]
        ui.onNodeWithText("I have its answer").performClick(); save("text-answer"); put("Estimada ${name.uppercase()}: gracias, $name."); ui.onNodeWithText("Paste").performClick(); until("With your data")
        ui.onNodeWithText("Estimada MARTA: gracias, Marta.").assertExists(); save("text-back"); ui.onNodeWithText("Copy text").performClick()
        assertEquals("Estimada MARTA: gracias, Marta.", copied); assertTrue(board.primaryClipDescription!!.extras.getBoolean("android.content.extra.IS_SENSITIVE"))
        // Back is the text, with its changes. Those of other texts can be forgotten, and its answer can still be read.
        androidx.test.espresso.Espresso.pressBack(); until("What the AI reads"); ui.onNode(hasText("changes", substring = true) and hasClickAction()).performClick(); ui.onNodeWithText("Forget the changes of other texts").performScrollTo().performClick(); ui.waitForIdle()
        ui.onNodeWithText("Forget the changes of other texts").assertDoesNotExist(); swaps.all(30).map { it.real }.let { assertFalse("Iñaki" in it); assertTrue("Marta" in it) }
        ui.onNodeWithText("Done").performClick(); ui.waitForIdle(); ui.onNodeWithText("I have its answer").performClick(); ui.onNodeWithText("Estimada MARTA: gracias, Marta.").assertExists()
        // Deleting the text takes its answer too, and says so.
        androidx.test.espresso.Espresso.pressBack(); ui.onNodeWithText("Delete").performClick(); ui.onNodeWithText("The answer you pasted goes too.").assertExists()
    }
    @Test fun `while a text is being worked out, what there was before can't go out`() {
        app(Screen.Text); put("Hola, soy Marta"); ui.onNodeWithText("Paste").performClick(); until("1 change"); ui.onNodeWithText("Copy text").assertIsEnabled()
        ui.mainClock.autoAdvance = false; store.update { it.copy(settings = it.settings.copy(words = setOf("Hola"))) }
        // Long enough for the change to take a while.
        ui.onNodeWithContentDescription("Your text").performTextReplacement("Hola, soy Marta y vivo en Madrid. ".repeat(3_000)); ui.mainClock.advanceTimeByFrame(); ui.onNodeWithText("Copy text").assertIsNotEnabled(); ui.onNodeWithText("Share").assertIsNotEnabled()
        ui.mainClock.autoAdvance = true; ui.waitUntil(20_000) { ui.onAllNodes(hasText("Copy text") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }; ui.onNodeWithText("Copy text").performClick(); assertFalse("Marta" in copied); assertFalse("Hola" in copied)
    }
    @Test fun `touching the paper beside the mask is also to write`() {
        app(Screen.Text); val field = ui.onNodeWithContentDescription("Your text"); field.assertIsNotFocused()
        field.performTouchInput { click(androidx.compose.ui.geometry.Offset(width * .3f, height + 60f)) }; field.assertIsFocused()
    }
    @Test fun `the AI can be asked to change how it is written`() {
        app(Screen.Text); put("Hola, soy Marta"); ui.onNodeWithText("Paste").performClick(); until("1 change"); ui.onNodeWithText("1 change").performClick(); ui.onNodeWithText("The AI changes it").performScrollTo().performClick(); ui.waitForIdle(); ui.onNodeWithText("Done").performClick(); until("Rewrite this text")
    }
    @Test fun `deleting the answer leaves the text`() {
        app(Screen.Text); put("Hola, qué tal"); ui.onNodeWithText("Paste").performClick(); until("No personal data found"); save("text-nothing"); ui.onNodeWithText("I have its answer").performClick(); put("Bien"); ui.onNodeWithText("Paste").performClick(); until("Nothing to put back"); save("text-back-nothing")
        ui.onNodeWithText("Copy text").assertDoesNotExist(); ui.onNodeWithText("Delete").performClick(); until("Delete this answer?"); ui.onAllNodesWithText("Delete").onLast().performClick(); ui.waitForIdle()
        ui.onNodeWithContentDescription("Its answer").assertTextContains(""); ui.onNodeWithContentDescription("Back").performClick(); ui.onNodeWithContentDescription("Your text").assertTextContains("Hola, qué tal")
    }
    @Test @Config(qualifiers = "w320dp-h568dp-xhdpi") fun smallText() { RuntimeEnvironment.setFontScale(1.5f); app(Screen.Text); save("text-small-empty"); put("Hola, soy Marta García y vivo en la calle de Alcalá, 45, 28014 Madrid"); ui.onNodeWithText("Paste").performClick(); until("What the AI reads"); ui.onNodeWithContentDescription("Your text").assertHeightIsAtLeast(60.dp); save("text-small"); ui.onNodeWithText("Copy text").assertIsDisplayed() }

    @Test fun `the text screen in Spanish`() {
        val before = java.util.Locale.getDefault(); java.util.Locale.setDefault(java.util.Locale.forLanguageTag("es-ES"))
        try {
            ui.setContent { Cloak(looks[1].palette) { TextScreen(store, "holaaa, soy Marta García y vivo en la calle de Alcalá, 45, 28014 Madrid. Mi móvil es el 612 34 56 78", null) {} } }
            until("Lo que lee la IA"); save("text-es"); ui.onNode(hasText("cambios", substring = true)).performClick(); until("Qué cambia"); save("text-es-changes"); ui.onNodeWithText("Que la cambie la IA").assertExists()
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
        ui.setContent { Cloak(looks[0].palette) { TextScreen(store, "Hola, Jimena", { put = it }) {} } }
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
        save("months"); for (n in names) ui.onNodeWithText(n).assertIsDisplayed()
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
        app(Screen.Photos); until("Deleted tomorrow"); save("photos-old"); store.update { s -> s.copy(copies = s.copies.map { it.copy(kept = true) }) }; ui.onNodeWithText("Deleted tomorrow").assertDoesNotExist()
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
        ui.onNodeWithText("Dismiss").performClick(); soon { store.now.problems.isEmpty() }; ui.onNodeWithText("Without a copy").assertDoesNotExist()
    }
    @Test fun compare() {
        val c = store.now.copies[0]; val who = store.now.identity(c.slot); app(Screen.Compare(c)); until("39.4621, -0.3744"); save("compare")
        ui.onNodeWithText("Google Pixel 7").assertExists(); ui.onNodeWithText(who.phone.label).assertExists(); ui.onAllNodesWithText(who.cityName).assertCountEquals(2)
    }
    @Test fun `a copy whose original is gone says so`() { val old = loadFacts; loadFacts = { c, u -> if ((u.lastPathSegment ?: "0").toLong() >= 100) null else old(c, u) }; app(Screen.Compare(store.now.copies[0])); until("The original photo isn’t on this phone any more."); save("compare-lost"); ui.onNodeWithText("Redo").assertDoesNotExist() }
    @Test fun compareKept() {
        val kept = store.now.copies[0].copy(id = 50, kept = true); store.update { it.copy(copies = it.copies + kept) }
        val nav = Navigator(listOf(Screen.Home, Screen.Inspector, Screen.Compare(kept))); ui.setContent { App(store, nav) }; save("compare-kept"); ui.onNodeWithText("You saved this copy, so it isn’t deleted by itself.").assertExists(); ui.onNodeWithText("Redo").assertDoesNotExist()
        ui.onNodeWithText("Delete").performScrollTo().performClick(); ui.onNodeWithText("Delete this copy?").assertExists()
        // Touched twice in a hurry, it is deleted once, and only this screen closes.
        ui.waitForIdle(); ui.mainClock.autoAdvance = false; repeat(2) { ui.onAllNodesWithText("Delete").onLast().performClick(); ui.mainClock.advanceTimeBy(48) }; ui.mainClock.autoAdvance = true; soon { store.now.copies.none { it.id == 50L } }; assertEquals(9, store.now.copies.size); ui.runOnIdle { assertEquals(Screen.Inspector, nav.top) }
    }
    private val photo = Uri.parse("content://media/external/images/media/100")
    private fun find(vararg spots: app.careta.core.Spot) { loadUpright = { _, _ -> scene(900, 1200) }; isMoving = { _, _ -> false }; findSpots = { _, _, _, _ -> spots.toList() } }
    private val someone = app.careta.core.Spot(app.careta.core.Sight.FACE, .3f, .2f, .6f, .5f)

    @Test fun inspector() {
        find(someone); app(Screen.Look(photo)); until("Gives away 5 things"); until("1 face"); save("inspector"); for (said in listOf("39.4621, -0.3744", "Google Pixel 7, HDR+ 1.0.5", "24 Dec 2026, 14:32", "What you cropped out")) ui.onNodeWithText(said).assertExists()
        ui.onNodeWithText("Share").performClick(); assertFalse(sent().getBooleanExtra(app.careta.share.COVER, true))
        ui.onNodeWithText("Cover").performClick(); sent().let { assertTrue(it.getBooleanExtra(app.careta.share.COVER, false)); assertEquals(listOf(photo), it.uris()) }
    }
    @Test fun `a photo that says nothing says so, and only once it has been looked at`() {
        val end = java.util.concurrent.CountDownLatch(1); find(); findSpots = { _, _, _, _ -> end.await(); emptyList() }; loadFacts = { _, _ -> Facts(null, null, null, null, null, 900, 1200, "a.jpg", false, emptyList()) }
        app(Screen.Look(photo)); until("Looking…"); ui.onNodeWithText("Reading…").assertExists(); ui.onNodeWithText("It says nothing about you").assertDoesNotExist(); end.countDown(); until("It says nothing about you"); save("inspector-nothing")
    }
    @Test fun `a photo that couldn't be looked at doesn't pass for one that says nothing`() {
        find(); findSpots = { _, _, _, _ -> throw OutOfMemoryError() }; loadFacts = { _, _ -> Facts(null, null, null, null, null, 900, 1200, "a.jpg", false, emptyList()) }
        app(Screen.Look(photo)); until("Careta couldn’t look for faces and writing"); ui.onNodeWithText("Nothing in its data").assertExists(); ui.onNodeWithText("It says nothing about you").assertDoesNotExist()
    }
    @Test fun chosen() {
        app(Screen.Picked(listOf(photo))); val who = store.now.today(java.time.LocalDate.of(2026, 12, 24)); until(who.phone.label); save("picked"); ui.onNodeWithText(who.cityName).assertExists()
        ui.onNodeWithText("Mark who it’s for (ID, payslip)").performClick(); assertTrue(sent().getBooleanExtra(app.careta.share.MARK, false)); ui.onNodeWithText("Cover faces and text").performClick(); assertTrue(sent().getBooleanExtra(app.careta.share.COVER, false))
        ui.onNodeWithText("Share with a mask").performClick(); sent().let { assertFalse(it.getBooleanExtra(app.careta.share.MARK, true)); assertFalse(it.getBooleanExtra(app.careta.share.COVER, true)) }
        ui.onNodeWithText("See what it says about you").performClick(); until("Gives away")
    }
    @Test fun `photos from different months go each as its own`() {
        val all = listOf(photo, Uri.parse("content://media/external/images/media/101")); val old = loadFacts; loadFacts = { c, u -> old(c, u)!!.let { if (u == photo) it else it.copy(taken = it.taken!!.minusMonths(4)) } }
        app(Screen.Picked(all)); until("Each one as its month"); save("picked-two"); ui.onNodeWithText("2 photos").assertExists(); ui.onNodeWithText("See what it says about you").assertDoesNotExist()
    }
    @Test @Config(qualifiers = "w320dp-h568dp-xhdpi") fun smallPicked() { RuntimeEnvironment.setFontScale(1.5f); app(Screen.Picked(listOf(photo))); until("Share with a mask"); save("picked-small"); ui.onNodeWithText("See what it says about you").performScrollTo().assertIsDisplayed() }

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

    @Test fun `Careta stays open on a phone without a lock, and closed on one with it`() {
        androidx.work.testing.WorkManagerTestInitHelper.initializeTestWorkManager(ui.activity)
        // As after bringing a backup to another phone, or taking the lock off this one.
        store.update { it.copy(settings = it.settings.copy(lock = true)) }; val phone = org.robolectric.shadow.api.Shadow.extract<org.robolectric.shadows.ShadowBiometricManager>(ui.activity.getSystemService(android.hardware.biometrics.BiometricManager::class.java))
        for (can in listOf(false, true)) {
            phone.setCanAuthenticate(can)
            androidx.test.core.app.ActivityScenario.launch(MainActivity::class.java).use { ui.onAllNodesWithText("Careta is locked").assertCountEquals(if (can) 1 else 0); ui.onAllNodesWithText("Identities").assertCountEquals(if (can) 0 else 1) }
        }
        phone.setCanAuthenticate(false); app(Screen.Settings); ui.onNodeWithText("Fingerprint lock").performScrollTo().assertIsOff()
    }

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
    private fun sheet(apps: List<ShareApp>, days: List<java.time.LocalDate>, videos: Int = 0, progress: () -> Float = { 0f }, sights: List<Sights?> = days.map { null }, onClose: () -> Unit = {}, send: suspend (ShareApp, Boolean) -> String?) =
        ui.setContent { Cloak(looks[0].palette) { ShareSheet(store.now, days.indices.map { Uri.parse("content://media/external/${if (videos > 0) "video" else "images"}/media/${100 + it}") }, days, apps, onClose, videos, progress, sights, onSend = send) } }

    @Test fun share() {
        val apps = listOf(ShareApp("com.instagram.android", "a", "Instagram"), ShareApp("mail", "b", "Email"), ShareApp("com.wallapop", "c", "Wallapop"), ShareApp("wa", "d", "WhatsApp"), ShareApp("tg", "e", "Telegram"))
        val sent = mutableListOf<String>(); val taken = java.time.LocalDate.now().minusMonths(3); val then = store.now.today(taken); assertNotEquals(then.slot, store.now.today().slot)
        sheet(apps, listOf(taken)) { a, nothing -> sent += "${a.label}:$nothing"; "Nothing was shared." }; save("share"); ui.onNodeWithText("As ${store.now.identity(0).cityName}").assertExists()
        ui.onNodeWithText("Just copy").performClick(); save("share-copy"); ui.onNodeWithText("Save as ${then.cityName}").performClick(); ui.onNodeWithText("No data").performClick()
        ui.onNodeWithText("Instagram").performClick(); ui.onNodeWithText("As ${store.now.identity(0).cityName}").performClick()
        ui.onNodeWithText("Wallapop").performClick(); ui.waitForIdle(); save("share-nothing"); ui.onNodeWithText("Share").performClick()
        ui.onNodeWithText("Email").performClick(); ui.onNodeWithText("Nothing was shared.").assertDoesNotExist(); ui.onNodeWithText("As ${then.cityName}").performClick(); ui.waitForIdle(); save("share-problem"); ui.onNodeWithText("Nothing was shared.").assertExists()
        assertEquals(listOf("Just copy:false", "Just copy:true", "Instagram:false", "Wallapop:true", "Email:false"), sent)
    }
    @Test @Config(qualifiers = "w320dp-h568dp-xhdpi") fun smallShare() { RuntimeEnvironment.setFontScale(1.5f); sheet(listOf(ShareApp("mail", "b", "Email")), listOf(java.time.LocalDate.now())) { _, _ -> null }; save("share-small"); ui.onNodeWithText("As ${store.now.today().cityName}").assertIsDisplayed() }
    @Test fun shareMonths() {
        val now = java.time.LocalDate.now(); sheet(listOf(ShareApp("mail", "b", "Email")), listOf(now, now.minusMonths(4))) { _, _ -> null }; save("share-months"); ui.onNodeWithText("Where are they going?").assertExists(); ui.onNodeWithText("Each one as its month").assertExists(); ui.onNodeWithText("Share").assertExists()
    }
    @Test fun shareMoving() {
        val sights = Sights().apply { moves = true; picture = scene(900, 1200); looking = false }; val sent = mutableListOf<Boolean>()
        org.robolectric.Shadows.shadowOf(ui.activity.contentResolver).registerInputStreamSupplier(photo) { javaClass.getResourceAsStream("/moving/dot.gif") }
        sheet(listOf(ShareApp("mail", "b", "Email")), listOf(java.time.LocalDate.now()), sights = listOf(sights)) { _, nothing -> sent += nothing; null }; save("share-moving")
        ui.onNodeWithText("Pictures that move only lose their data").assertExists(); ui.onNodeWithText("Share").performClick(); assertEquals(listOf(true), sent)
        // Covered, it becomes a photo like any other.
        ui.onNodeWithText("Cover").performClick(); ui.onNodeWithText("It moves. Covered, only its first moment stays.").assertExists(); save("cover-moving")
        ui.runOnIdle { sights.cover(listOf(Cover.Drawn(Tool.BOX, .1f, .1f, .5f, .5f))) }; ui.onNodeWithText("Done").performClick(); ui.onNodeWithText("As ${store.now.today().cityName}").assertExists()
    }
    @Test fun shareVideo() {
        val at = mutableFloatStateOf(0f); sheet(listOf(ShareApp("mail", "b", "Email")), listOf(java.time.LocalDate.now()), 1, { at.floatValue }) { _, _ -> kotlinx.coroutines.awaitCancellation() }
        ui.onNodeWithContentDescription("The video to share").assertExists(); ui.onNodeWithText("Cover").assertDoesNotExist()
        ui.onNodeWithText("As ${store.now.today().cityName}").performClick(); at.floatValue = .42f; ui.onNodeWithText("Working… 42%").assertIsNotEnabled(); save("share-video")
    }
    private val filmFacts = Facts("Samsung SM-S921B", REAL_LAT, REAL_LON, LocalDateTime.of(2026, 12, 24, 14, 32), null, 1920, 1080, "20261224_143207.mp4", false, listOf(
        Leak(LeakKind.PLACE, "Place", "39.4621, -0.3744"), Leak(LeakKind.TIME, "Date", "24 Dec 2026, 14:32, UTC+0100"),
        Leak(LeakKind.PHONE, "Phone", "Samsung SM-S921B, Android 15"), Leak(LeakKind.THUMBNAIL, "Inside", "4.2 s you trimmed off")), 72.4)
    @Test fun videoReport() {
        loadFacts = { _, _ -> filmFacts }; app(Screen.Video(Uri.parse("content://media/external/video/media/100"))); until("Gives away 4 things"); save("video-report"); ui.onNodeWithText("1:12").assertExists(); ui.onNodeWithText("Cover").assertDoesNotExist()
        ui.onNodeWithText("Share").performClick(); assertEquals("video/*", sent().type)
    }
    @Test fun videoUnreadable() { loadFacts = { _, _ -> null }; app(Screen.Video(Uri.parse("content://x/1"))); until("This video can’t be read"); save("video-unreadable"); ui.onNodeWithText("Share").assertDoesNotExist() }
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
    @Test fun locked() { var asked = 0; shot("locked") { Locked(11) { asked++ } }; ui.onNodeWithText("Unlock").performClick(); assertEquals(1, asked) }

    private fun doc(findings: List<Finding>, ask: Ask?, signed: Boolean = false, people: Set<String> = setOf("Ana López"), fail: String? = null, makes: MutableList<String> = mutableListOf()) {
        val cache = ui.activity.cacheDir
        openDoc = { _, _ -> object : DocWork {
            override val name = "Contrato Ana López.pdf"; override val kind = DocKind.PDF
            override fun scan(step: (Float) -> Unit) = fail?.let { throw NotSafe(it) } ?: Report(findings, LocalDateTime.now().minusMonths(3), null, ask, signed, people)
            override fun make(who: Author?, keep: Boolean, name: String, step: (Float) -> Unit): Made { makes += "${who?.name}|$keep|$name"; if (name == "bad") throw NotSafe("Page 2 would look different."); return Made(java.io.File(cache, "$name.pdf").apply { writeText("x") }, listOf("The size of a black box still hints at how long the text under it was.")) }
            override fun close() {}
        } }
    }
    private val found = listOf(Finding(Level.WHO, "Author", "Ana López", brief = true), Finding(Level.CRITICAL, "Covered text you can still copy", "“48.200 €”\n“Calle Mayor 12”\n“Calle Menor 3”\n“The last one”"), Finding(Level.CRITICAL, "2 comments or drawings", "By Ana López\n“¿Bajamos el precio?”"),
        Finding(Level.WHO, "Date", "Created 3 September 2026, 18:22\nTime zone UTC+02:00", brief = true), Finding(Level.MINOR, "Program", "Microsoft® Word para Microsoft 365", brief = true))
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
        val makes = mutableListOf<String>(); doc(found, comments, signed = true, makes = makes); val who = store.now.today(java.time.LocalDate.now().minusMonths(3)); val copy = "As ${who.cityName}"
        // Five things inside, and its own name.
        app(Screen.Doc(Uri.parse("content://x/1"))); until("Gives away 6 things"); save("doc"); ui.onNodeWithText("Contrato Ana López.pdf").assertExists(); ui.onNodeWithText("The signature only counts on the original.").assertExists()
        assertTrue(ui.onNodeWithText("2 comments or drawings").fetchSemanticsNode().positionInRoot.y < ui.onNodeWithText("Author").fetchSemanticsNode().positionInRoot.y)
        ui.onNodeWithText("Name of the copy").performScrollTo().performClick(); ui.onNodeWithContentDescription("Name of the copy").performTextReplacement("Nota de Ana"); shot("doc-name"); ui.onAllNodesWithText("This name still says “Ana”.").onLast().assertExists()
        ui.onNodeWithContentDescription("Name of the copy").performTextReplacement("bad"); ui.onNodeWithText("Done").performClick(); ui.waitForIdle(); ui.onNodeWithText("This name still says “Ana”.").assertDoesNotExist()
        // What to do with the comments is asked when the copy is, and closing the question makes none.
        ui.onNodeWithText(copy).performClick(); until("This PDF has comments"); shot("doc-question"); androidx.test.espresso.Espresso.pressBack(); ui.waitForIdle(); assertTrue(makes.isEmpty())
        ui.onNodeWithText(copy).performClick(); until("This PDF has comments"); ui.onNodeWithText("Keep them").performClick(); until("No copy was made. Page 2 would look different."); save("doc-problem")
        ui.onNodeWithText("Name of the copy").performScrollTo().performClick(); ui.onNodeWithContentDescription("Name of the copy").performTextReplacement("Contrato"); ui.onNodeWithText("Done").performClick(); ui.waitForIdle()
        ui.onNodeWithText("No data").performClick(); until("This PDF has comments"); ui.onNodeWithText("Take them out").performClick(); until("Copy ready"); save("doc-done")
        assertEquals(listOf("${who.name}|true|bad", "null|false|Contrato"), makes); ui.onNodeWithText("Contrato.pdf").assertExists()
        ui.onNodeWithText("Share").performClick(); val sent = org.robolectric.Shadows.shadowOf(ui.activity).nextStartedActivity.getParcelableExtra(android.content.Intent.EXTRA_INTENT, android.content.Intent::class.java)!!
        assertEquals("application/pdf", sent.type); assertEquals("x", ui.activity.contentResolver.openInputStream(sent.getParcelableExtra(android.content.Intent.EXTRA_STREAM, Uri::class.java)!!)!!.readBytes().decodeToString())
    }
    @Test fun documentClean() { doc(emptyList(), null, people = emptySet()); app(Screen.Doc(Uri.parse("content://x/1"))); until("It says nothing about you"); save("doc-clean"); ui.onNodeWithText("No data").assertIsEnabled() }
    @Test fun documentRefused() { doc(emptyList(), null, fail = "This PDF needs a password. Careta doesn’t open protected files."); val nav = over(Screen.Doc(Uri.parse("content://x/1"))); until("There’s no copy"); save("doc-refused"); ui.onNodeWithText("Close").performClick(); ui.runOnIdle { assertEquals(Screen.Home, nav.top) } }
    @Test @Config(qualifiers = "w320dp-h568dp-xhdpi") fun smallDocument() { RuntimeEnvironment.setFontScale(1.5f); doc(found, comments); app(Screen.Doc(Uri.parse("content://x/1"))); until("Gives away 6 things"); save("doc-small"); ui.onNodeWithText("No data").assertIsDisplayed(); ui.onNodeWithText("Name of the copy").performScrollTo().assertIsDisplayed() }
    @Test @Config(qualifiers = "w320dp-h568dp-xhdpi") fun smallVoice() {
        RuntimeEnvironment.setFontScale(1.5f); val file = java.io.File.createTempFile("audio", ".ogg"); openVoice = { _, _ -> object : VoiceWork { override fun read(step: (Float) -> Unit) = spoken; override fun make(step: (Float) -> Unit) = app.careta.media.Spoken(file, spoken); override fun close() {} } }
        app(Screen.Voice(Uri.parse("content://x/1"))); until("The new one"); save("voice-small"); ui.onNodeWithText("Yours").performScrollTo().assertIsDisplayed(); ui.onNodeWithText("Share").assertIsDisplayed()
    }
    @Test fun `stopping a copy goes back to what the document says`() {
        val go = java.util.concurrent.CountDownLatch(1); doc(found, null); val real = openDoc; var stopped = false
        openDoc = { c, u -> val d = real(c, u); object : DocWork by d { override fun make(who: Author?, keep: Boolean, name: String, step: (Float) -> Unit): Made { step(.3f); go.await(); try { step(.6f) } catch (e: kotlinx.coroutines.CancellationException) { stopped = true; throw e }; return d.make(who, keep, name, step) } } }
        app(Screen.Doc(Uri.parse("content://x/1"))); until("Gives away 6 things"); ui.onNodeWithText("No data").performClick(); until("30%"); ui.onNodeWithContentDescription("Close").performClick(); until("Gives away 6 things")
        go.countDown(); soon { stopped }; ui.onNodeWithText("Copy ready").assertDoesNotExist()
    }
    @Test fun documentShare() {
        val pm = org.robolectric.Shadows.shadowOf(ui.activity.packageManager)
        for ((name, label) in listOf("com.instagram.android" to "Instagram", "com.wallapop" to "Wallapop", "mail" to "Email")) {
            val c = android.content.ComponentName(name, "$name.A"); pm.addActivityIfNotPresent(c).also { it.exported = true; it.nonLocalizedLabel = label }; pm.addIntentFilterForActivity(c, android.content.IntentFilter("android.intent.action.SEND", "application/pdf").apply { addCategory("android.intent.category.DEFAULT") })
        }
        val makes = mutableListOf<String>(); doc(found, null, makes = makes); var closed = false
        ui.setContent { DocScreen(store.now, Uri.parse("content://x/1"), sending = true) { closed = true } }
        until("Gives away 6 things"); save("doc-sending"); ui.onNodeWithText("Share").performClick(); save("doc-where")
        ui.onNodeWithText("Wallapop").performClick(); ui.onNodeWithText("No data").assertExists(); ui.onNodeWithText("Share").assertExists(); ui.onNodeWithText("Email").performClick()
        val who = store.now.today(java.time.LocalDate.now().minusMonths(3)); ui.onNodeWithText(who.name).assertExists(); ui.onNodeWithText("As ${who.cityName}").performClick(); soon { closed }
        val sent = org.robolectric.Shadows.shadowOf(ui.activity).nextStartedActivity; assertEquals("mail", sent.component!!.packageName); assertEquals("application/pdf", sent.type); assertEquals(listOf("${who.name}|false|Contrato"), makes)
    }
}
