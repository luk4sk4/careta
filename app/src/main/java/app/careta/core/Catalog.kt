package app.careta.core

import java.time.LocalDate
import kotlin.random.Random

/** How a phone names its photo files. */
enum class NameStyle { SAMSUNG, PIXEL, XIAOMI, ONEPLUS }

/** What the main camera of a real phone writes into its photos and videos. */
data class Phone(
    val key: String, val label: String, val make: String, val model: String,
    val focal: Double, val focal35: Int, val fNumber: Double,
    val width: Int, val height: Int, val names: NameStyle,
    /** The day it went on sale. An earlier photo can't be from it. */
    val since: String,
    /** The aperture again, in hundredths of the unit photographers call a stop, rounded as the maker rounds it. */
    val apex: Int = 169,
    /** Android version, which videos mention. The one it had when it was new or soon after, so no date is too early for it. */
    val android: Int = 13,
    /** How photos call it, when that isn't [model]. */
    val written: String = model,
    /** Whether everything this phone writes can be written honestly. New identities only get those that are. */
    val exact: Boolean = true,
    /** The size of a wide (16:9) photo. */
    val wide: Pair<Int, Int> = width to width * 9 / 16 / 2 * 2,
    /** The code of the camera part, which Samsung writes. */
    val unique: String? = null,
    /** System versions with the day each one came out, oldest first. */
    val versions: List<Pair<String, String>> = emptyList(),
    /** Whether it describes its lens and the time zone, as newer ones do. */
    val lens: Boolean = true,
    /** From which day its photos carry a map for HDR screens, if they do. */
    val bright: String? = if (names == NameStyle.PIXEL && lens) Camera.PIXEL_CHANGE.toString() else null,
) {
    /** What it signed photos with on [day]. */
    fun software(day: LocalDate?): String? {
        val all = if (names == NameStyle.PIXEL) Camera.PIXEL_APPS else versions
        return (all.lastOrNull { it.first <= (day ?: LocalDate.parse(since)).toString() } ?: all.firstOrNull())?.second
    }
    /** Samsung leaves the picture as the sensor saw it and notes how to turn it. The others turn it themselves. */
    val turns get() = names != NameStyle.SAMSUNG
}

/** [lat], [lon] is the middle of a neighbourhood well away from open water. */
data class City(
    val key: String, val area: String, val lat: Double, val lon: Double, val altitude: Int, val zone: String,
) {
    val french get() = zone == "Europe/Paris"
}

object Catalog {
    // Numbers, sizes and versions as real photos have them, and as Samsung's update lists give them.
    val phones = listOf(
        Phone("s23", "Galaxy S23", "samsung", "SM-S911B", 5.4, 23, 1.8, 4000, 3000, NameStyle.SAMSUNG, "2023-02-17", written = "Galaxy S23", unique = "F50XLPE00VM",
            versions = listOf("2023-02-17" to "S911BXXS1AWBM", "2025-03-01" to "S911BXXS8CYBD", "2025-10-01" to "S911BXXS8DYI3")),
        Phone("s22", "Galaxy S22", "samsung", "SM-S901B", 5.4, 23, 1.8, 4000, 3000, NameStyle.SAMSUNG, "2022-02-25", unique = "O10XSOD00CM",
            versions = listOf("2022-02-25" to "S901BXXS1AVB3", "2023-04-15" to "S901BXXU4CWCG", "2023-09-01" to "S901BXXS6CWH6", "2023-11-25" to "S901BXXU6DWK4", "2026-02-01" to "S901BXXSLGZA1", "2026-09-01" to "S901BXXSOGZH3", "2026-12-01" to "S901BXXSPGZK3")),
        Phone("s21", "Galaxy S21", "samsung", "SM-G991B", 5.4, 26, 1.8, 4032, 3024, NameStyle.SAMSUNG, "2021-01-29", unique = "R12LLMF05VM",
            versions = listOf("2021-08-01" to "G991BXXU3AUG4", "2022-01-15" to "G991BXXU4BULF", "2022-05-10" to "G991BXXU5CVDD", "2023-06-10" to "G991BXXU7EWE6")),
        Phone("a54", "Galaxy A54", "samsung", "SM-A546B", 5.54, 23, 1.8, 4080, 3060, NameStyle.SAMSUNG, "2023-03-24", written = "Galaxy A54 5G", wide = 4080 to 2296,
            versions = listOf("2023-04-01" to "A546EXXS2AWC6", "2024-01-20" to "A546BXXU6BXA2", "2026-01-26" to "A546BXXSHEZA3", "2026-03-30" to "A546BXXSIEZC3", "2026-04-16" to "A546BXXSJEZD1", "2026-06-29" to "A546BXXSKFZF3", "2026-07-27" to "A546BXXSLFZG3")),
        Phone("p8", "Pixel 8", "Google", "Pixel 8", 6.9, 24, 1.68, 4080, 3072, NameStyle.PIXEL, "2023-10-12", 150, 14, wide = 4032 to 2268),
        Phone("p7", "Pixel 7", "Google", "Pixel 7", 6.81, 24, 1.85, 4080, 3072, NameStyle.PIXEL, "2022-10-13", 178, wide = 4032 to 2268),
        Phone("p7a", "Pixel 7a", "Google", "Pixel 7a", 5.43, 25, 1.89, 4624, 3472, NameStyle.PIXEL, "2023-05-11", 184, wide = 4032 to 2268),
        Phone("p6a", "Pixel 6a", "Google", "Pixel 6a", 4.38, 27, 1.73, 4032, 3024, NameStyle.PIXEL, "2022-07-28", 158),
        Phone("x13", "Xiaomi 13", "Xiaomi", "2211133G", 5.43, 23, 1.8, 4096, 3072, NameStyle.XIAOMI, "2023-03-08", exact = false),
        Phone("op11", "OnePlus 11", "OnePlus", "CPH2449", 5.59, 24, 1.8, 4096, 3072, NameStyle.ONEPLUS, "2023-02-16"),
    )

    /** For photos from before an identity's phone existed: the one its owner had until then. */
    val before = Phone("p2", "Pixel 2", "Google", "Pixel 2", 4.442, 27, 1.8, 4032, 3024, NameStyle.PIXEL, "2017-10-19", 170, 8, lens = false)

    // Same time zone and similar daylight, so the light in a photo doesn't contradict its place.
    val cities = listOf(
        City("Lyon", "Croix-Rousse", 45.7790, 4.8280, 245, "Europe/Paris"),
        City("Turin", "San Salvario", 45.0560, 7.6790, 240, "Europe/Rome"),
        City("Toulouse", "Saint-Cyprien", 43.5985, 1.4260, 145, "Europe/Paris"),
        City("Genoa", "Marassi", 44.4190, 8.9560, 35, "Europe/Rome"),
        City("Montpellier", "Boutonnet", 43.6215, 3.8690, 55, "Europe/Paris"),
        City("Bologna", "Bolognina", 44.5110, 11.3460, 45, "Europe/Rome"),
        City("Nice", "Libération", 43.7110, 7.2600, 30, "Europe/Paris"),
        City("Milan", "Isola", 45.4880, 9.1890, 122, "Europe/Rome"),
        City("Marseille", "La Conception", 43.2930, 5.3960, 40, "Europe/Paris"),
        City("Verona", "Borgo Trento", 45.4530, 10.9860, 60, "Europe/Rome"),
        City("Nîmes", "Feuchères", 43.8330, 4.3640, 45, "Europe/Paris"),
        City("Parma", "Oltretorrente", 44.8010, 10.3170, 57, "Europe/Rome"),
        City("Grenoble", "Championnet", 45.1840, 5.7220, 212, "Europe/Paris"),
        City("Padua", "Arcella", 45.4210, 11.8830, 13, "Europe/Rome"),
        City("Avignon", "Saint-Ruf", 43.9400, 4.8060, 20, "Europe/Paris"),
        City("Florence", "Rifredi", 43.7930, 11.2410, 48, "Europe/Rome"),
    )

    // Common names, so none of them points at one person.
    private val french = listOf("Camille", "Léa", "Manon", "Chloé", "Sarah", "Julie", "Claire", "Marion", "Thomas", "Nicolas", "Julien", "Antoine", "Lucas", "Hugo", "Maxime", "Mathieu") to
        listOf("Laurent", "Martin", "Bernard", "Dubois", "Moreau", "Simon", "Michel", "Lefebvre", "Leroy", "Roux", "Fournier", "Girard", "Bonnet", "Dupont", "Lambert", "Fontaine")
    private val italian = listOf("Giulia", "Chiara", "Martina", "Francesca", "Sara", "Elena", "Silvia", "Valentina", "Marco", "Luca", "Matteo", "Alessandro", "Davide", "Francesco", "Stefano", "Paolo") to
        listOf("Rossi", "Russo", "Ferrari", "Bianchi", "Romano", "Colombo", "Ricci", "Marino", "Greco", "Conti", "Costa", "Giordano", "Rizzo", "Lombardi", "Moretti", "Barbieri")

    /** A name for someone from [city] that isn't [taken]. */
    fun name(city: City, random: Random, taken: Collection<String> = emptyList()): String {
        val (first, last) = if (city.french) french else italian
        while (true) { val n = "${first.random(random)} ${last.random(random)}"; if (n !in taken) return n }
    }

    fun phone(key: String) = phones.first { it.key == key }
    fun city(key: String) = cities.first { it.key == key }
}
