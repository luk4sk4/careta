package app.careta

import app.careta.core.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class CoreTest {
    @Test fun `a year has twelve different cities and no neighbouring months share a phone`() {
        for (seed in 0L..300L) {
            val year = Generator.year(seed)
            assertEquals((0..11).toList(), year.map { it.slot })
            assertEquals(12, year.map { it.cityKey }.toSet().size)
            for (i in 0..11) assertNotEquals("seed $seed", year[i].phoneKey, year[(i + 1) % 12].phoneKey)
        }
    }

    @Test fun `your own phone is never used`() {
        for (seed in 0L..100L) assertTrue(Generator.year(seed, "Pixel 7").none { it.phone.model == "Pixel 7" })
    }

    @Test fun `places stay in the area`() {
        for (seed in 0L..100L) for (who in Generator.year(seed)) for (p in who.places)
            assertTrue(Geo.metres(p.lat, p.lon, who.city.lat, who.city.lon) <= Generator.AREA_METRES + 1)
    }

    @Test fun `usual places are not on top of each other`() {
        for (seed in 0L..100L) for (who in Generator.year(seed)) for (a in who.places) for (b in who.places)
            if (a !== b) assertTrue(Geo.metres(a.lat, a.lon, b.lat, b.lon) >= Generator.APART_METRES)
    }

    @Test fun `another identity gets an unused city and a new phone`() {
        val year = Generator.year(5)
        for (seed in 0L..50L) {
            val new = Generator.another(year[3], year, seed)
            assertEquals(3, new.slot); assertTrue(year.none { it.cityKey == new.cityKey }); assertNotEquals(year[3].phoneKey, new.phoneKey)
        }
    }

    @Test fun `identities change once a month, on a varying day, with no gaps`() {
        val seed = 42L
        var day = LocalDate.of(2026, 1, 1)
        val changes = mutableListOf<LocalDate>()
        repeat(800) {
            val next = day.plusDays(1)
            if (Rotation.slot(day, seed) != Rotation.slot(next, seed)) {
                changes += next
                assertEquals((Rotation.slot(day, seed) + 1) % 12, Rotation.slot(next, seed))
                assertEquals(next, Rotation.next(day, seed)); assertEquals(next, Rotation.start(next, seed))
            }
            day = next
        }
        assertTrue(changes.all { it.dayOfMonth in 2..10 })
        assertTrue(changes.map { it.dayOfMonth }.toSet().size > 3)
        assertTrue(changes.size in 25..27)
    }

    @Test fun `copies move 3 days, 1 hour and 27 minutes earlier, or exactly as chosen, and never into the future`() {
        val real = LocalDateTime.of(2026, 12, 24, 14, 32, 7); val latest = real.plusHours(3); val usual = LocalDateTime.of(2026, 12, 21, 13, 5, 7)
        fun moved(by: Int, mode: DateMode = DateMode.SHIFT) = Faker.moved(real, mode, by, latest)
        assertEquals(usual, moved(Faker.USUAL)); assertEquals(real.minusDays(2).minusHours(3), moved(-(2 * 1440 + 180))); assertEquals(real.plusHours(1), moved(60)); assertEquals(latest, moved(180))
        assertEquals("Not from tomorrow", usual, moved(181)); assertEquals(real, moved(-60, DateMode.KEEP))
        // Photos and videos of one moment stay together.
        val who = Generator.year(3)[11]; val now = java.time.Instant.parse("2026-12-26T11:00:00Z")
        val photo = Faker.plan(Source(4000, 3000, 1, real, true, null, null, null, null, 1), who, DateMode.SHIFT, 5, now, by = -10_000).taken!!
        assertEquals(real.minusMinutes(10_000), LocalDateTime.ofInstant(photo, java.time.ZoneId.of(who.city.zone)).withNano(0))
    }

    @Test fun `phones sign and lay out photos as they did on that day`() {
        val s23 = Catalog.phone("s23"); fun day(s: String) = LocalDate.parse(s)
        assertEquals("S911BXXU3CXCF", s23.software(day("2024-04-05"))); assertEquals("S911BXXS3BXBD", s23.software(day("2024-03-30")))
        assertFalse(s23.fresh(day("2024-03-30"))); assertTrue(s23.fresh(day("2024-04-05"))); assertEquals(14, s23.android(day("2024-04-05"))); assertEquals(13, s23.android(day("2023-05-01")))
        assertEquals("QQFHHHHR", Camera.look(s23, day("2026-12-24")).style.order); assertEquals("FqhR", Camera.look(s23, day("2023-05-01")).style.order)
        assertTrue("A phone on sale has a version from its first day", s23.software(day(s23.since))!!.startsWith("S911B"))
        val op = Catalog.phone("op11"); assertEquals(listOf(13, 15, 16), listOf("2023-05-01", "2025-06-01", "2026-12-24").map { op.android(day(it)) })
        val p8 = Catalog.phone("p8"); val p7 = Catalog.phone("p7")
        assertEquals("gqF", Camera.look(p8, day("2025-06-01")).style.order); assertEquals("QQFHHHH", Camera.look(p8, day("2024-01-01")).style.order)
        assertNotNull(Camera.look(p7, day("2023-01-01")).late); assertNull(Camera.look(p7, day("2024-01-01")).late)
        for (p in Catalog.phones.filter { it.names == NameStyle.SAMSUNG }) {
            assertTrue(p.key, p.updates.size > 15 && p.updates.zipWithNext().all { (a, b) -> a.day <= b.day }); assertTrue(p.key, p.updates.all { it.name.startsWith(p.model.drop(3)) })
            assertTrue(p.key, p.fresh(day("2026-12-24"))); assertTrue(p.key, p.updates.any { it.day.toString() == p.relaid } || p.relaid == p.since)
        }
    }

    @Test fun `new identities live where taking photos makes sense, and old ones can stay`() {
        val left = Catalog.cities.filter { !it.given }.map { it.key }; assertEquals(listOf("Toulouse", "Genoa", "Verona"), left)
        for (seed in 0L until 200) assertTrue(Generator.year(seed).none { it.cityKey in left })
        assertTrue(Generator.places("Verona", kotlin.random.Random(1)).size == 3)
        assertEquals(Catalog.cities.size, Catalog.cities.map { it.key }.toSet().size)
        // Nobody of the list is a neighbour of someone else on it, so a place always tells which identity it is.
        for (a in Catalog.cities) for (b in Catalog.cities) if (a.key < b.key) assertTrue("${a.key} ${b.key}", Geo.metres(a.lat, a.lon, b.lat, b.lon) > 10_000)
    }

    @Test fun `sizes match the fake phone without enlarging small pictures`() {
        val s23 = Catalog.phone("s23")
        assertEquals(4000 to 3000, Faker.size(4080, 3072, s23))
        assertEquals(3000 to 4000, Faker.size(3072, 4080, s23))
        assertEquals(4000 to 2252, Faker.size(4080, 2296, s23)); assertEquals(4000 to 2250, Faker.size(4080, 2296, Catalog.phone("a34")))
        assertEquals(4000 to 3000, Faker.size(8160, 6120, s23))
        assertEquals(1600 to 1200, Faker.size(1600, 1200, s23))
        assertEquals("No phone saves a square larger than its own photos", 3000 to 3000, Faker.size(5000, 5000, s23))
        assertEquals(4032 to 2268, Faker.size(4080, 2296, Catalog.phone("p8")))
        assertEquals(1000 to 200, Faker.size(1000, 200, s23))
    }

    @Test fun `accents are dropped from the author name`() = assertEquals("Noemi Nunez", Faker.plain(" Noemí Núñez 🙂"))

    @Test fun `broken files are refused instead of half cleaned`() {
        val jpeg = byteArrayOf(-1, -40, -1, -32, 0, 4, 1, 2)
        assertThrows(IllegalArgumentException::class.java) { Jpeg.rebuild(jpeg, null) }
        assertThrows(IllegalArgumentException::class.java) { Jpeg.rebuild(ByteArray(10), null) }
    }
}
