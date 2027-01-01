package app.careta

import app.careta.core.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class SwapTest {
    private fun found(text: String, vararg own: String) = Swapper.find(text, own.toList()).map { it.kind to text.substring(it.start, it.end) }
    private fun only(kind: Datum, text: String, vararg real: String) = assertEquals(text, real.toList(), found(text).filter { it.first == kind }.map { it.second })

    private val mail = """Hola, soy Marta García López, con DNI 12345678Z. Nací el 3 de mayo de 1991 y vivo en la calle de Alcalá, 45, 3º B, 28014 Madrid.
        |Mi móvil es el 612 34 56 78 y el fijo 915551234. Cobro en ES91 2100 0418 4502 0005 1332 y pago con la 4111 1111 1111 1111.
        |Mi compañero Javier Ortiz (javier.ortiz@acme-sl.es, NIE X1234567L) tiene el coche 1234 BCD. Marta y García firman.
        |El servidor es 88.12.33.4 y la contraseña: hunter2secreto. El NAF es 28/12345678/40.""".trimMargin()

    @Test fun `finds what has a shape only when its check passes`() {
        only(Datum.ID, "DNI 12345678Z y 12345678A, 12.345.678-Z, X1234567L", "12345678Z", "12.345.678-Z", "X1234567L")
        only(Datum.ID, "Mi dni es 12345678A", "12345678A"); only(Datum.ID, "El pedido 12345678 a las 9", *emptyArray())
        only(Datum.IBAN, "ES91 2100 0418 4502 0005 1332 es mía. ES00 2100 0418 4502 0005 1332 no", "ES91 2100 0418 4502 0005 1332")
        only(Datum.IBAN, "GB82 WEST 1234 5698 7654 32 please", "GB82 WEST 1234 5698 7654 32")
        only(Datum.CARD, "4111 1111 1111 1111 o 4111 1111 1111 1112", "4111 1111 1111 1111")
        only(Datum.COMPANY, "A58818501 y A58818502", "A58818501")
        only(Datum.PHONE, "612345678, +34 612 345 678, 612 34 56 78, +44 7911 123456, 1612345678, 612345678901", "612345678", "612 345 678", "612 34 56 78", "+44 7911 123456")
        only(Datum.EMAIL, "Escribe a ana.lopez+x@mail.uc3m.es.", "ana.lopez+x@mail.uc3m.es")
        only(Datum.PLATE, "1234 BCD, M-1234-AB, 1234 ABC", "1234 BCD", "M-1234-AB")
        only(Datum.NET, "88.12.33.4, 192.168.1.1, 300.1.1.1", "88.12.33.4")
        only(Datum.SECRET, "api_key = abcd1234efgh, contraseña: hunter2 y ghp_abcdefghijklmnop1234", "abcd1234efgh", "hunter2", "ghp_abcdefghijklmnop1234")
        only(Datum.BIRTH, "Nacido el 03/05/1991. La reunión es el 04/05/2026", "03/05/1991")
        only(Datum.PROFILE, "linkedin.com/in/marta-garcia y @marta_g", "linkedin.com/in/marta-garcia", "@marta_g")
        only(Datum.ADDRESS, "Vivo en C/ Mayor 12, 2º A. Cruza la calle y sigue", "C/ Mayor 12, 2º A")
    }

    @Test fun `finds names however they are written, and not the words that look like them`() {
        only(Datum.NAME, "me llamo lukas kowalski y quiero ayuda", "lukas kowalski")
        only(Datum.NAME, "me llamo lucas vivo en Getafe", "lucas")
        only(Datum.NAME, "He quedado con marta garcía y con José Luis de la Fuente.", "marta garcía", "José Luis de la Fuente")
        only(Datum.NAME, "Dile a la Sra. Zubizarreta que venga", "Zubizarreta")
        only(Datum.NAME, "MARTA GARCÍA LÓPEZ", "MARTA GARCÍA LÓPEZ")
        only(Datum.NAME, "Pilar Gómez llamó. Luego Pilar salió", "Pilar Gómez", "Pilar")
        for (plain in listOf("Rosa es un color y la paz es un pilar. El mar, la luz y el sol.", "Marcos de madera. Blanco y moreno.", "El castillo de las torres blancas", "Mark the box and hope for the best. Will you?", "Lucía el sol cuando llegué"))
            only(Datum.NAME, plain, *emptyArray())
    }

    @Test fun `your own words go too`() {
        assertEquals(listOf(Datum.WORD to "Acme", Datum.WORD to "proyecto fénix"), found("En Acme llevo el proyecto fénix, no en Acmela", "acme", "Proyecto Fénix"))
        assertEquals(listOf(Datum.NAME to "Kowalski"), found("Lo firma Kowalski", "Lukas Kowalski"))
    }

    @Test fun `nothing personal is left and the answer comes back whole`() {
        for (seed in 0..200) {
            val (sent, swaps) = Swapper.swap(mail, Swapper.find(mail), random = Random(seed))
            for (secret in listOf("Marta", "García", "López", "12345678", "1991 y vivo en la calle de Alcalá", "Alcalá", "28014", "Madrid", "612 34", "915551234", "2100 0418", "0005 1332", "4111 1111", "Javier", "Ortiz", "acme", "X1234567L", "1234 BCD", "88.12", "hunter2", "28/12345678"))
                assertFalse("$seed: $secret in\n$sent", secret in sent)
            assertEquals(mail, Swapper.restore(sent, swaps).text)
            // Each made-up number is as good as a real one to whoever checks it. Only the social security one has a province that doesn't exist.
            val kinds = Swapper.find(mail).map { it.kind }.toSet() - Datum.SOCIAL; val again = Swapper.find(sent).map { it.kind }.toSet()
            assertEquals("$seed\n$sent", emptySet<Datum>(), kinds - again)
        }
    }

    @Test fun `the answer may write things its own way`() {
        val (sent, swaps) = Swapper.swap(mail, Swapper.find(mail), random = Random(1))
        fun fake(real: String) = swaps.first { it.real == real }.fake
        val n = fake("Marta"); val s = fake("García"); val phone = fake("612 34 56 78"); val iban = fake("ES91 2100 0418 4502 0005 1332"); val id = fake("12345678Z")
        assertTrue(n in sent)
        val back = Swapper.restore("Estimada $n ${s.uppercase()}: llama al ${phone.chunked(3).joinToString(" ")}. IBAN ${iban.chunked(4).joinToString(" ")}, DNI ${id.dropLast(1)}-${id.last()}. ${fake("javier.ortiz@acme-sl.es")}. ${n}bel no es nadie.", swaps)
        assertEquals("Estimada Marta GARCÍA: llama al 612 34 56 78. IBAN ES91 2100 0418 4502 0005 1332, DNI 12345678Z. javier.ortiz@acme-sl.es. ${n}bel no es nadie.", back.text); assertEquals(6, back.marks.size)
        assertEquals(listOf("Marta", "GARCÍA"), back.marks.take(2).map(back.text::substring))
        // Leaving something as it is doesn't change the rest.
        val (half, kept) = Swapper.swap(mail, Swapper.find(mail), swaps, off = setOf("marta", "12345678Z")); assertTrue("Marta $s" in half && "12345678Z" in half); assertTrue(kept.none { it.real == "Marta" })
    }

    @Test fun `the same person stays the same in the next message, and nobody in the text lends their name`() {
        val (_, first) = Swapper.swap("Marta García viene", Swapper.find("Marta García viene"), random = Random(3))
        val next = "¿Y si Marta no puede? Que venga Nerea Olmedo."; val (sent, second) = Swapper.swap(next, Swapper.find(next), first, Random(4))
        assertTrue(first.first { it.real == "Marta" }.fake in sent); assertEquals(next, Swapper.restore(sent, (first + second).distinct()).text)
        for (seed in 0..300) { val (_, s) = Swapper.swap(next, Swapper.find(next), random = Random(seed)); assertTrue(s.none { it.fake in setOf("Nerea", "Olmedo") }) }
    }

    @Test fun `long texts and many people are quick and never run out of names`() {
        val people = (0 until 400).map { "Marta ${'A' + it % 26}${"bcdfghjklm"[it / 26 % 10]}${"aeiou"[it / 260]}rez" }; val text = people.joinToString(". ") + ". " + "palabra suelta 12 ".repeat(20_000)
        val start = System.nanoTime(); val (sent, swaps) = Swapper.swap(text, Swapper.find(text), random = Random(1)); val back = Swapper.restore(sent, swaps).text; val ms = (System.nanoTime() - start) / 1_000_000
        assertEquals(text, back); assertEquals(swaps.size, swaps.map { it.fake.lowercase() }.toSet().size); assertTrue("$ms ms", ms < 8_000); println("${text.length} letters: $ms ms")
    }

    @Test fun `whatever made-up data comes out, the answer gets the real one back`() {
        val text = "holaaa soy Marta García, DNI 12345678Z!! escríbeme a marta@acme.es"; val bad = ArrayList<String>()
        for (seed in 1..5_000) {
            val r = Random(seed); val (new, used) = Swapper.swap(text, Swapper.find(text, listOf("escríbeme")), emptyList(), r); val sent = Style.plain(new).first
            val name = Regex("soy (\\S+)").find(sent)!!.groupValues[1]; val back = Swapper.restore("Estimada ${name.uppercase()}: gracias, $name.", used).text
            if (back != "Estimada MARTA: gracias, Marta.") bad += "$seed: $sent -> $back"
        }
        assertTrue("${bad.size} of 5000, such as\n" + bad.take(8).joinToString("\n"), bad.isEmpty())
    }

    @Test fun `capitals with accents are the same letters`() {
        for ((text, gone) in listOf("CONTRASEÑA: tr3sTigres" to "tr3sTigres", "DOÑA Benilda Quirós" to "Benilda", "NACIÓ el 12/03/1987" to "12/03/1987", "Vive en la TRAVESÍA de San Mateo, 12" to "San Mateo", "El proyecto ÁGUILA sigue" to "ÁGUILA"))
            assertFalse(text, gone in Swapper.swap(text, Swapper.find(text, listOf("Águila")), emptyList(), Random(1)).first)
    }
}
