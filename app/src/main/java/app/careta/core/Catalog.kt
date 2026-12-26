package app.careta.core

import kotlin.random.Random

/** How a phone names its photo files. */
enum class NameStyle { SAMSUNG, PIXEL, XIAOMI, ONEPLUS }

/** What the main camera of a real phone writes into its photos and videos. */
data class Phone(
    val key: String, val label: String, val make: String, val model: String,
    val focal: Double, val focal35: Int, val fNumber: Double,
    val width: Int, val height: Int, val names: NameStyle,
    /** Android version, which videos mention. The one it had when it was new or soon after, so no date is too early for it. */
    val android: Int = 13,
)

/** [lat], [lon] is the middle of a neighbourhood well away from open water. */
data class City(
    val key: String, val area: String, val lat: Double, val lon: Double, val altitude: Int, val zone: String,
) {
    val french get() = zone == "Europe/Paris"
}

object Catalog {
    val phones = listOf(
        Phone("s23", "Galaxy S23", "samsung", "SM-S911B", 5.4, 23, 1.8, 4000, 3000, NameStyle.SAMSUNG),
        Phone("s22", "Galaxy S22", "samsung", "SM-S901B", 5.4, 23, 1.8, 4000, 3000, NameStyle.SAMSUNG),
        Phone("s21", "Galaxy S21", "samsung", "SM-G991B", 5.4, 26, 1.8, 4000, 3000, NameStyle.SAMSUNG),
        Phone("a54", "Galaxy A54", "samsung", "SM-A546B", 5.5, 23, 1.8, 4080, 3060, NameStyle.SAMSUNG),
        Phone("p8", "Pixel 8", "Google", "Pixel 8", 6.9, 25, 1.68, 4080, 3072, NameStyle.PIXEL, 14),
        Phone("p7", "Pixel 7", "Google", "Pixel 7", 6.81, 25, 1.85, 4080, 3072, NameStyle.PIXEL),
        Phone("p7a", "Pixel 7a", "Google", "Pixel 7a", 5.43, 26, 1.89, 4624, 3472, NameStyle.PIXEL),
        Phone("p6a", "Pixel 6a", "Google", "Pixel 6a", 4.38, 27, 1.73, 4032, 3024, NameStyle.PIXEL),
        Phone("x13", "Xiaomi 13", "Xiaomi", "2211133G", 6.7, 23, 1.8, 4096, 3072, NameStyle.XIAOMI),
        Phone("op11", "OnePlus 11", "OnePlus", "CPH2449", 5.6, 24, 1.8, 4096, 3072, NameStyle.ONEPLUS),
    )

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
