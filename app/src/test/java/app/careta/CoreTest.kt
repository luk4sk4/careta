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

    @Test fun `shifted times stay on the day, in order, never later, at most 40 minutes`() {
        for (seed in 0L..60L) {
            val day = LocalDateTime.of(2026, 12, 24, 0, 0)
            var last = day.minusSeconds(1)
            for (s in 0 until 86_400 step 97) {
                val real = day.plusSeconds(s.toLong()); val fake = Faker.shift(real, seed)
                assertEquals(real.toLocalDate(), fake.toLocalDate())
                assertFalse(fake.isAfter(real)); assertFalse(fake.isBefore(real.minusMinutes(40))); assertFalse(fake.isBefore(last))
                last = fake
            }
            val noon = day.plusHours(12)
            assertTrue(Faker.shift(noon, seed).isBefore(noon.minusMinutes(4)))
        }
    }

    @Test fun `sizes match the fake phone without enlarging small pictures`() {
        val s23 = Catalog.phone("s23")
        assertEquals(4000 to 3000, Faker.size(4080, 3072, s23))
        assertEquals(3000 to 4000, Faker.size(3072, 4080, s23))
        assertEquals(4000 to 2250, Faker.size(4080, 2296, s23))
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
