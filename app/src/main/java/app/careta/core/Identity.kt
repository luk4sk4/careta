package app.careta.core

import kotlinx.serialization.Serializable
import java.time.LocalDate
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

@Serializable
enum class Editor(val label: String, val software: String?) {
    NONE("None", null), SNAPSEED("Snapseed", "Snapseed 2.0"), LIGHTROOM("Lightroom", "Adobe Lightroom (Android)")
}

@Serializable
data class Place(val name: String, val lat: Double, val lon: Double)

/** One made-up photographer. [slot] is the calendar month it belongs to, 0 for January. */
@Serializable
data class Identity(
    val slot: Int, val cityKey: String, val phoneKey: String, val places: List<Place>,
    val editor: Editor = Editor.NONE, val author: String = "",
    /** Who wrote the documents of this month. Blank only in data from Careta 1.0, until [Generator.named] fills it in. */
    val name: String = "",
) {
    val city get() = Catalog.city(cityKey)
    /** The city as people here call it. */
    val cityName get() = tr(cityKey)
    val phone get() = Catalog.phone(phoneKey)
}

/** Mixes numbers into one well-spread value, so the same inputs always give the same choice. */
fun mix(vararg parts: Long): Long {
    var h = -0x61c8864680b583ebL
    for (p in parts) {
        h = (h xor p) * -0x4b47d0c5a1a3b1a5L
        h = h xor (h ushr 29)
    }
    return h * -0x40a7b892e31b1a47L xor (h ushr 32)
}

object Geo {
    fun metres(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = PI / 180
        val a = sin((lat2 - lat1) * r / 2).pow(2) + cos(lat1 * r) * cos(lat2 * r) * sin((lon2 - lon1) * r / 2).pow(2)
        return 2 * 6_371_000 * asin(sqrt(a))
    }

    /** A point at most [radius] metres from the given one. */
    fun near(lat: Double, lon: Double, radius: Double, random: Random): Pair<Double, Double> {
        val d = radius * sqrt(random.nextDouble())
        val angle = random.nextDouble() * 2 * PI
        return lat + d * cos(angle) / 111_320 to lon + d * sin(angle) / (111_320 * cos(lat * PI / 180))
    }
}

object Generator {
    /** Places stay this close to the middle of the neighbourhood. */
    const val AREA_METRES = 900.0
    const val APART_METRES = 450.0

    fun year(seed: Long, avoidModel: String? = null): List<Identity> {
        val random = Random(seed)
        val cities = Catalog.cities.filter { it.given }.shuffled(random)
        val phones = usable(avoidModel).shuffled(random)
        return named((0 until 12).map { build(it, cities[it].key, phones[it % phones.size].key, random) }, seed)
    }

    /** A different person for the same month, in a city nobody else uses. */
    fun another(old: Identity, all: List<Identity>, seed: Long, avoidModel: String? = null): Identity {
        val random = Random(seed)
        val used = all.map { it.cityKey }.toSet()
        val city = Catalog.cities.filter { it.given && it.key !in used }.random(random)
        val phone = usable(avoidModel).filter { it.key != old.phoneKey }.random(random)
        return build(old.slot, city.key, phone.key, random).copy(name = Catalog.name(city, random, all.map { it.name }))
    }

    /** Gives a name to everyone without one: the author they already had in photos, or a new one. The same [seed] gives the same names. */
    fun named(all: List<Identity>, seed: Long): List<Identity> {
        val taken = all.mapTo(HashSet()) { it.name }
        return all.map { who ->
            if (who.name.isNotBlank()) who
            else who.copy(name = who.author.trim().ifEmpty { Catalog.name(who.city, Random(mix(seed, who.slot.toLong(), 99)), taken) }.also(taken::add))
        }
    }

    fun places(cityKey: String, random: Random): List<Place> = Catalog.city(cityKey).let { c ->
        val found = mutableListOf<Place>()
        for (name in listOf("Home", "Café", "Work")) {
            // Home, café and work a few steps apart wouldn't look like a real week.
            var at = Geo.near(c.lat, c.lon, AREA_METRES, random)
            while (found.any { Geo.metres(it.lat, it.lon, at.first, at.second) < APART_METRES }) at = Geo.near(c.lat, c.lon, AREA_METRES, random)
            found += Place(name, at.first, at.second)
        }
        found
    }

    // Never hand out the phone the person really owns.
    private fun usable(avoidModel: String?) = Catalog.phones.filter { it.exact && it.model != avoidModel }

    private fun build(slot: Int, city: String, phone: String, random: Random) =
        Identity(slot, city, phone, places(city, random))
}

/** Decides who you are on a given day. Identities change once a month, on a day that varies. */
object Rotation {
    fun changeDay(year: Int, month: Int, seed: Long): LocalDate =
        LocalDate.of(year, month, 2 + Math.floorMod(mix(seed, year.toLong(), month.toLong()), 9))

    fun start(date: LocalDate, seed: Long): LocalDate {
        val own = changeDay(date.year, date.monthValue, seed)
        if (!date.isBefore(own)) return own
        val before = date.minusMonths(1)
        return changeDay(before.year, before.monthValue, seed)
    }

    /** The first day of the next identity. */
    fun next(date: LocalDate, seed: Long): LocalDate {
        val after = start(date, seed).plusMonths(1)
        return changeDay(after.year, after.monthValue, seed)
    }

    fun slot(date: LocalDate, seed: Long) = start(date, seed).monthValue - 1
}
