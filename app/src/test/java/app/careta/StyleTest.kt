package app.careta

import app.careta.core.*
import org.junit.Assert.*
import org.junit.Test

class StyleTest {
    private fun plain(s: String) = Style.plain(s).first

    @Test fun `two ways of writing the same end up the same`() {
        val one = plain("holaaa!! q tal?? 😂😂 mañana no puedo ir xq tengo un examen... sin embargo el sabado si jajaja")
        val two = plain("Hola. ¿Que tal? Mañana no puedo ir porque tengo un examen. Pero el sábado si.")
        assertEquals("Hola. ¿Que tal? Mañana no puedo ir porque tengo un examen. Pero el sábado si.", one); assertEquals(two, one)
        assertEquals(plain("I don’t know… however we’re late!!! lol"), plain("i do not know. But we are late."))
    }

    @Test fun `what is said stays`() {
        for (same in listOf("El informe llega mañana a las 9:30 y cuesta 12,50 euros.", "¿Puedes revisar el contrato?", "Mira el capítulo III de www.ejemplo.es/a...b y escribe a q.k@example.com.", "Hola Marta", "Es una persona seria y publico lo que practica.", "La variable x vale 3 y la cause es otra.", "The report is due on Monday at 9.30.")) assertEquals(same, plain(same))
        val code = "Falla esto:\n```\nfor (x in q) { d = x!! } // osea...\n```\ny `k = q ; x` también falla"
        val out = plain(code); assertTrue(out, "```\nfor (x in q) { d = x!! } // osea...\n```" in out && "`k = q ; x`" in out)
        assertEquals("- Leche\n- Pan", plain("* leche\n* pan")); assertEquals("", plain(""))
        // A filler that says something stays.
        assertEquals("Mira la foto y pues eso es la verdad.", plain("Mira la foto y pues eso es la verdad."))
    }

    @Test fun `connectors, fillers and long sentences`() {
        assertEquals("No me gusta. Pero lo haré.", plain("La verdad, no me gusta; no obstante, lo haré."))
        assertEquals("Ayer fui al centro.", plain("Bueno, ayer fui, en plan, al centro."))
        assertEquals("Esto es muy raro. Voy al super.", plain("Esto es super raro. Voy al super."))
        val long = "Ayer estuve toda la tarde en la biblioteca con mis compañeros preparando la presentación del proyecto de fin de curso, pero al final no nos dio tiempo a terminar la parte de los resultados y tendremos que volver el lunes."
        assertTrue(plain(long), ". Pero al final" in plain(long)); assertTrue(plain(long).split(". ").size >= 2)
    }

    @Test fun `doing it twice changes nothing, and it says what it found`() {
        val s = "Jajaja tío, osea esto es superrrr raro!!! :) Por lo tanto — creo yo — mejor no ir... tb podemos quedar el finde; tu veras"
        val (once, habits) = Style.plain(s); assertEquals(once, plain(once))
        assertTrue(habits.toString(), habits.map { it.name }.containsAll(listOf("Emojis and laughs", "Exclamations", "Shortened words", "Semicolons")))
        for (gone in listOf("aja", "!", ":)", "—", "...", "tb", "finde", ";")) assertFalse("$gone in $once", gone in once)
    }

    @Test fun `swapped data survives`() {
        val text = "holaaa soy Marta García, mi DNI es 12345678Z y mi correo marta@acme.es!!! vivo en la calle de Alcalá, 45"
        val (sent, swaps) = Swapper.swap(text, Swapper.find(text)); val out = plain(sent)
        assertEquals("Hola soy Marta García, mi DNI es 12345678Z y mi correo marta@acme.es. Vivo en la calle de Alcalá, 45.", Swapper.restore(out, swaps).text)
    }
}
