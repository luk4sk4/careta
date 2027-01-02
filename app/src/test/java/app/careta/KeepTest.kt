package app.careta

import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.careta.core.Generator
import app.careta.data.*
import app.careta.media.Cover
import app.careta.share.ShareSheet
import app.careta.ui.*
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Nobody loses what they wrote, or where they were, for leaving a screen. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w390dp-h844dp-xhdpi")
class KeepTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private lateinit var store: Store

    @Before fun setUp() {
        Store.reset(); freshSharing(ui.activity); store = Store.get(ui.activity)
        store.update { s -> s.copy(ready = true, identities = Generator.year(11), copies = (0L until 60).map { Copy(it, 100 + it, 0, "a.jpg", System.currentTimeMillis()) }) }
        loadThumb = { _, _, _ -> scene(64, 64, 1).asImageBitmap() }; loadFacts = { _, _ -> null }
    }
    private fun app(first: Screen) = Navigator(first).also { nav -> ui.setContent { CaretaTheme { App(store, nav) } } }
    private fun until(what: String) = ui.waitUntil(5_000) { ui.onAllNodes(hasText(what, substring = true)).fetchSemanticsNodes().isNotEmpty() }

    @Test fun `a text is still there after leaving the screen`() {
        val nav = app(Screen.Scan); ui.runOnIdle { nav.open(Screen.Text) }
        ui.onNodeWithContentDescription("Your text").performTextInput("Soy Marta García"); until("What changes")
        ui.runOnIdle { nav.back() }; ui.waitForIdle(); ui.runOnIdle { nav.open(Screen.Text) }
        ui.onNodeWithContentDescription("Your text").assertTextContains("Soy Marta García")
    }

    @Test fun `looking at the other side of the text screen deletes nothing`() {
        app(Screen.Text); ui.onNodeWithContentDescription("Your text").performTextInput("Soy Marta García")
        ui.onNodeWithText("Its answer").performClick(); ui.onNodeWithText("Before sending").performClick()
        ui.onNodeWithContentDescription("Your text").assertTextContains("Soy Marta García")
    }

    @Test fun `the photos stay where they were after looking at one`() {
        val media = FakeMedia(); org.robolectric.android.controller.ContentProviderController.of(media).create("media"); org.robolectric.shadows.ShadowContentResolver.registerProviderInternal("media", media)
        repeat(60) { media.add("a.jpg", app.careta.media.Library.ALBUM, ByteArray(1)) }; val first = media.add("a.jpg", app.careta.media.Library.ALBUM, ByteArray(1)) - 60
        store.update { s -> s.copy(copies = s.copies.map { it.copy(id = it.id + first) }) }
        val nav = app(Screen.Photos); ui.onNode(hasScrollToIndexAction()).performScrollToIndex(50); ui.onNodeWithText("Safe copies").assertDoesNotExist()
        ui.runOnIdle { nav.open(Screen.Compare(store.now.copies[49])) }; ui.waitForIdle(); ui.runOnIdle { nav.back() }; ui.waitForIdle()
        ui.onNodeWithText("Safe copies").assertDoesNotExist()
    }

    @Test fun `a text is there even after Android closes the app, until it is deleted`() {
        val saved = StateRestorationTester(ui); saved.setContent { CaretaTheme { Gate(store, true) {} } }
        ui.onNodeWithText("Scan").performClick(); ui.onNodeWithText("Write or paste").performScrollTo().performClick()
        ui.onNodeWithContentDescription("Your text").performTextInput("Soy Marta García"); until("What changes")
        val fake = Drafts(ui.activity).let { d -> saved.emulateSavedInstanceStateRestore(); until("What changes"); d.read(7).swaps.first { it.real == "Marta" }.fake }
        // The same screen, the same words and the same made-up name.
        ui.onNodeWithContentDescription("Your text").assertTextContains("Soy Marta García"); until("Soy $fake")
        shot("text-kept"); ui.onNodeWithText("Delete").performClick(); shot("text-delete"); ui.onAllNodesWithText("Delete").onLast().performClick()
        ui.onNodeWithContentDescription("Your text").assertTextContains(""); ui.onNodeWithText("Delete").assertDoesNotExist(); assertTrue(Drafts(ui.activity).read(7).empty)
    }

    @Test fun `unlocking goes back to where the person was`() {
        val open = mutableStateOf(true); ui.setContent { CaretaTheme { Gate(store, open.value) {} } }
        ui.onNodeWithText("Scan").performClick(); ui.onNodeWithText("Write or paste").performScrollTo().performClick(); ui.onNodeWithContentDescription("Your text").performTextInput("Hola")
        ui.runOnIdle { open.value = false }; ui.onNodeWithText("Careta is locked").assertExists(); ui.onNodeWithContentDescription("Your text").assertDoesNotExist()
        ui.runOnIdle { open.value = true }; ui.onNodeWithContentDescription("Your text").assertTextContains("Hola")
    }

    @Test fun `text from another app is not left here, nor shows the one that was`() {
        Drafts(ui.activity).keep(Draft("My secret")); val sent = mutableStateOf(true)
        ui.setContent { CaretaTheme { if (sent.value) TextScreen(store, "Hola, Jimena", null) {} } }
        ui.onNodeWithContentDescription("Your text").assertTextContains("Hola, Jimena"); ui.runOnIdle { sent.value = false }; ui.waitForIdle(); assertEquals("My secret", Drafts(ui.activity).read(7).text)
    }

    @Test fun `an old text is forgotten`() {
        val d = Drafts(ui.activity); d.keep(Draft("Old")); val f = java.io.File(ui.activity.filesDir, "draft.json"); f.writeText(f.readText().replace(Regex("\"day\":(\\d+)")) { "\"day\":${it.groupValues[1].toLong() - 7}" })
        assertEquals("Old", d.read(8).text); assertTrue(d.read(7).empty); assertFalse(f.exists())
    }

    @Test fun `pasting adds to what is written`() {
        app(Screen.Text); ui.onNodeWithContentDescription("Your text").performTextInput("Hola")
        ui.activity.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("", "y adiós")); ui.onNodeWithText("Paste").performClick()
        ui.onNodeWithContentDescription("Your text").assertTextContains("Hola\ny adiós")
    }

    @Test fun `an identity half changed asks before it is lost`() {
        val nav = app(Screen.Identities); fun back() { ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }; ui.waitForIdle() }
        fun edit() { ui.runOnIdle { nav.open(Screen.Edit(3)) }; ui.onNodeWithContentDescription("Author name in photos").performScrollTo().performTextInput("Robin") }
        ui.runOnIdle { nav.open(Screen.Edit(3)) }; ui.waitForIdle(); back(); ui.runOnIdle { assertEquals(Screen.Identities, nav.top) } // nothing changed, nothing asked
        edit(); back(); ui.onNodeWithText("Save the changes?").assertExists(); shot("leave-identity"); ui.onNodeWithText("Stay here").performClick(); ui.onNodeWithContentDescription("Author name in photos").assertTextContains("Robin")
        ui.onNodeWithContentDescription("Back").performScrollTo().performClick(); ui.onNodeWithText("Leave and lose it").performClick(); ui.runOnIdle { assertEquals(Screen.Identities, nav.top); assertEquals("", store.now.identity(3).author) }
        edit(); back(); ui.onAllNodesWithText("Save ${store.now.identity(3).cityName}").onLast().performClick(); ui.runOnIdle { assertEquals(Screen.Identities, nav.top); assertEquals("Robin", store.now.identity(3).author) }
    }

    @Test fun `a new voice asks before it is lost`() {
        val file = java.io.File.createTempFile("audio", ".ogg").apply { writeText("sound") }
        openVoice = { _, _ -> object : app.careta.media.VoiceWork { override fun read(step: (Float) -> Unit) = step(1f); override fun make(step: (Float) -> Unit) = file; override fun close() {} } }
        val nav = app(Screen.Scan); ui.runOnIdle { nav.open(Screen.Voice(Uri.parse("content://x/1"))) }; until("Listen to it first"); ui.onNodeWithContentDescription("Back").performClick()
        ui.onNodeWithText("Leave without this voice?").assertExists(); shot("leave-voice"); ui.onNodeWithText("Leave and lose it").performClick(); ui.runOnIdle { assertEquals(Screen.Scan, nav.top) }
    }

    @Test fun `what was covered asks before it is lost`() {
        val s = Sights().apply { picture = scene(300, 300, 1); looking = false }; var closed = 0; val today = java.time.LocalDate.now()
        ui.setContent { CaretaTheme { ShareSheet(store.now, listOf(Uri.parse("content://x/1")), listOf(today), emptyList(), { closed++ }, sights = listOf(s)) { _, _ -> null } } }
        ui.onNodeWithContentDescription("Close").performClick(); ui.runOnIdle { assertEquals(1, closed); s.cover(listOf(Cover.Found(app.careta.core.Spot(app.careta.core.Sight.FACE, 0.1f, 0.1f, 0.3f, 0.3f)))) }
        ui.onNodeWithContentDescription("Close").performClick(); ui.onNodeWithText("You’ve covered 1 part. If you leave, you’ll have to do it again.").assertExists(); shot("leave-share"); ui.onNodeWithText("Stay here").performClick(); ui.runOnIdle { assertEquals(1, closed) }
        ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }; ui.onNodeWithText("Leave and lose it").performClick(); ui.runOnIdle { assertEquals(2, closed) }
    }

    @Test fun `opening the app again doesn't put another on top`() {
        val icon = ui.activity.packageManager.getLaunchIntentForPackage(ui.activity.packageName)!!; val main = ui.activity.packageManager.getActivityInfo(icon.component!!, 0)
        assertEquals(android.content.pm.ActivityInfo.LAUNCH_SINGLE_TOP, main.launchMode)
    }

    @Test fun `every screen can be opened again from what is saved`() {
        val u = Uri.parse("content://media/a b/1?x=y"); val all = Screen.tabs + listOf(Screen.Doc(u), Screen.Video(u), Screen.Voice(u), Screen.Edit(7), Screen.Compare(store.now.copies[3]), Screen.Inspector, Screen.Text, Screen.Rules, Screen.Settings)
        assertEquals(all, all.map { Screen.of(it.key) }); assertEquals(all.size, all.map { it.key }.toSet().size); assertNull(Screen.of("Gone"))
    }

    private fun shot(name: String) { ui.waitForIdle(); ui.onAllNodes(isRoot()).onLast().captureRoboImage("build/screens/$name.png") }
}
