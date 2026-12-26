package app.careta

import app.careta.core.SPANISH
import app.careta.core.listed
import app.careta.core.spoken
import app.careta.core.tr
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.File
import java.time.LocalDateTime
import java.util.Locale

/** Careta must say everything in Spanish too, and never half a sentence in each language. */
class WordsTest {
    private val before = Locale.getDefault()
    @Before fun spanish() = Locale.setDefault(Locale.forLanguageTag("es-ES"))
    @After fun back() = Locale.setDefault(before)

    private val nouns = listOf("photo", "photos", "video", "videos", "file", "files", "Photos", "Videos", "Files")
    private val code = File("../app/src/main/java").takeIf(File::exists) ?: File("src/main/java")
    private val said = code.walk().filter { it.extension == "kt" && it.name != "Words.kt" && it.name != "Spanish.kt" }
        .flatMap { f -> Regex("\\btr\\(\"((?:[^\"\\\\]|\\\\.)*)\"").findAll(f.readText()).map { it.groupValues[1].replace("\\n", "\n").replace("\\\"", "\"") } }.toSet()

    @Test fun `every sentence has a translation`() {
        assertTrue(said.size > 250)
        assertEquals(emptyList<String>(), said.filter { t -> t !in SPANISH && nouns.none { n -> (0..2).any { i -> t.replace("{$i}", n) in SPANISH } } })
    }

    @Test fun `nothing people read is left out of the translation`() {
        val shown = Regex("(?:\\bText\\(|Title\\(|BigButton\\(|TextButton\\(|Section\\(|Finding\\(Level\\.\\w+, )\"([A-Z][^\"]*)\"")
        val left = code.walk().filter { it.extension == "kt" }.flatMap { f -> shown.findAll(f.readText()).map { f.name + ": " + it.groupValues[1] } }.toList()
        assertEquals(listOf("HomeScreens.kt: Careta"), left) // its own name
    }

    @Test fun `translations keep the same gaps and none says how the English one ends`() {
        val gap = Regex("\\{\\d\\}|%\\.\\df")
        for ((en, es) in SPANISH) {
            val extra = gap.findAll(es).map { it.value }.toSet() - gap.findAll(en).map { it.value }.toSet()
            assertEquals("$en → $es", emptySet<String>(), extra)
            assertEquals(en, en.endsWith("\n"), es.endsWith("\n")); assertEquals(en, en.startsWith("\n"), es.startsWith("\n"))
            assertEquals(en, en.endsWith("."), es.endsWith(".")); assertEquals(en, en.contains("?"), es.contains("¿") && es.contains("?"))
        }
    }

    @Test fun `words that change the sentence do so`() {
        assertEquals("Esta foto no delata nada", tr("This {0} gives nothing away", "photo"))
        assertEquals("Este vídeo delata 3 cosas", tr("This {0} gives away {1} things", "video", 3))
        assertEquals("2 de 5 fotos", tr("{0} of {1} {2}", 2, 5, "photos"))
        assertEquals("La copia dice \$1 {1}", tr("La copia dice {0}", "\$1 {1}"))
        assertEquals("a, b y c", listed(listOf("a", "b", "c")))
        assertEquals("24 de diciembre de 2026, 14:32", LocalDateTime.of(2026, 12, 24, 14, 32).format(spoken("d MMMM yyyy, HH:mm")))
        Locale.setDefault(Locale.FRANCE)
        assertEquals("This photo gives nothing away", tr("This {0} gives nothing away", "photo")); assertEquals("a and b", listed(listOf("a", "b")))
    }
}
