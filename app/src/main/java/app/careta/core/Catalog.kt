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
    /** Whether it describes its lens and the time zone, as newer ones do. */
    val lens: Boolean = true,
    /** From which day its photos carry a map for HDR screens, if they do. */
    val bright: String? = if (names == NameStyle.PIXEL && lens) Camera.PIXEL_CHANGE.toString() else null,
    /** The day of the update that made its camera lay out photos in another way. For Samsung that is One UI 6.1. */
    val relaid: String? = null,
    /** The later Androids it got and about when they had reached Europe, for makers without a public list. Videos mention them. */
    val systems: List<Pair<String, Int>> = emptyList(),
    /** Which table of wide colours its photos carry. Null when it keeps to ordinary ones. */
    val vivid: (() -> ByteArray)? = null,
) {
    /** System versions, oldest first. Only for Samsung, which signs photos with them. */
    val updates by lazy { Updates.of(key) }

    /** The version it had on [day]. Nobody installs one the minute it comes out. */
    fun update(day: LocalDate?): Update? = updates.lastOrNull { it.day <= (day ?: LocalDate.parse(since)).minusDays(5) } ?: updates.firstOrNull()

    /** What it signed photos with on [day]. */
    fun software(day: LocalDate?): String? =
        if (names == NameStyle.PIXEL) Camera.PIXEL_APPS.let { all -> all.lastOrNull { it.first <= (day ?: LocalDate.parse(since)).toString() } ?: all.first() }.second else update(day)?.name

    /** The Android it had on [day], which videos mention. */
    fun android(day: LocalDate?): Int = update(day)?.android ?: systems.lastOrNull { it.first <= (day ?: LocalDate.parse(since)).toString() }?.second ?: android

    /** Whether it already wrote photos the way it does since [relaid]. */
    fun fresh(day: LocalDate?): Boolean = relaid != null && ((if (names == NameStyle.SAMSUNG) update(day)?.day else day) ?: LocalDate.parse(since)) >= LocalDate.parse(relaid)
    /** Samsung leaves the picture as the sensor saw it and notes how to turn it. The others turn it themselves. */
    val turns get() = names != NameStyle.SAMSUNG
}

/** [lat], [lon] is the middle of a neighbourhood well away from open water. */
data class City(
    val key: String, val area: String, val lat: Double, val lon: Double, val altitude: Int, val zone: String,
    /** Whether new identities may live here. A few neighbourhoods have a river or a steep hill in them; whoever already lives there stays. */
    val given: Boolean = true,
) {
    val french get() = zone == "Europe/Paris"
}

object Catalog {
    // Numbers, sizes and versions as real photos have them, and as Samsung's update lists give them.
    val phones = listOf(
        Phone("s24", "Galaxy S24", "samsung", "SM-S921B", 5.4, 23, 1.8, 4000, 3000, NameStyle.SAMSUNG, "2024-01-31", 169, 14, written = "Galaxy S24", unique = "F50XLPE00PM", wide = 4000 to 2252,
            bright = "2024-01-31", relaid = "2024-01-31", vivid = { Profiles.GALAXY_S24 }),
        Phone("s23", "Galaxy S23", "samsung", "SM-S911B", 5.4, 23, 1.8, 4000, 3000, NameStyle.SAMSUNG, "2023-02-17", written = "Galaxy S23", unique = "F50XLPE00VM", wide = 4000 to 2252, relaid = "2024-03-28", vivid = { Profiles.GALAXY }),
        Phone("s22", "Galaxy S22", "samsung", "SM-S901B", 5.4, 23, 1.8, 4000, 3000, NameStyle.SAMSUNG, "2022-02-25", 169, 12, unique = "O10XSOD00CM", wide = 4000 to 2252, relaid = "2024-05-10"),
        Phone("s21", "Galaxy S21", "samsung", "SM-G991B", 5.4, 26, 1.8, 4032, 3024, NameStyle.SAMSUNG, "2021-01-29", 169, 11, unique = "R12LLMF05VM", relaid = "2024-05-10"),
        Phone("a54", "Galaxy A54", "samsung", "SM-A546B", 5.54, 23, 1.8, 4080, 3060, NameStyle.SAMSUNG, "2023-03-24", written = "Galaxy A54 5G", wide = 4080 to 2296, relaid = "2024-05-14"),
        Phone("a35", "Galaxy A35", "samsung", "SM-A356B", 4.69, 25, 1.8, 4080, 3060, NameStyle.SAMSUNG, "2024-03-20", 169, 14, written = "Galaxy A35 5G", wide = 4080 to 2296, relaid = "2024-03-20", vivid = { Profiles.GALAXY_A }),
        Phone("a34", "Galaxy A34", "samsung", "SM-A346B", 4.65, 25, 1.8, 4000, 3000, NameStyle.SAMSUNG, "2023-03-24", written = "Galaxy A34 5G", relaid = "2024-05-14"),
        Phone("p9", "Pixel 9", "Google", "Pixel 9", 6.9, 24, 1.68, 4080, 3072, NameStyle.PIXEL, "2024-08-22", 150, 14, wide = 4032 to 2268, relaid = "2024-08-22"),
        Phone("p9a", "Pixel 9a", "Google", "Pixel 9a", 4.53, 24, 1.7, 4000, 3000, NameStyle.PIXEL, "2025-04-10", 153, 15, wide = 3840 to 2160, relaid = "2025-04-10"),
        Phone("p8", "Pixel 8", "Google", "Pixel 8", 6.9, 24, 1.68, 4080, 3072, NameStyle.PIXEL, "2023-10-12", 150, 14, wide = 4032 to 2268, relaid = "2025-01-31"),
        Phone("p7", "Pixel 7", "Google", "Pixel 7", 6.81, 24, 1.85, 4080, 3072, NameStyle.PIXEL, "2022-10-13", 178, wide = 4032 to 2268),
        Phone("p7a", "Pixel 7a", "Google", "Pixel 7a", 5.43, 25, 1.89, 4624, 3472, NameStyle.PIXEL, "2023-05-11", 184, wide = 4032 to 2268),
        Phone("p6a", "Pixel 6a", "Google", "Pixel 6a", 4.38, 27, 1.73, 4032, 3024, NameStyle.PIXEL, "2022-07-28", 158),
        Phone("x13", "Xiaomi 13", "Xiaomi", "2211133G", 5.43, 23, 1.8, 4096, 3072, NameStyle.XIAOMI, "2023-03-08", exact = false, systems = listOf("2024-01-31" to 14, "2025-02-28" to 15)),
        Phone("op11", "OnePlus 11", "OnePlus", "CPH2449", 5.59, 24, 1.8, 4096, 3072, NameStyle.ONEPLUS, "2023-02-16", systems = listOf("2023-11-15" to 14, "2025-01-07" to 15, "2026-01-15" to 16)),
    )

    /** For photos from before an identity's phone existed: the one its owner had until then. */
    val before = Phone("p2", "Pixel 2", "Google", "Pixel 2", 4.442, 27, 1.8, 4032, 3024, NameStyle.PIXEL, "2017-10-19", 170, 8, lens = false)

    // Same time zone and similar daylight, so the light in a photo doesn't contradict its place.
    val cities = listOf(
        City("Lyon", "Croix-Rousse", 45.7790, 4.8280, 245, "Europe/Paris"),
        City("Turin", "San Salvario", 45.0560, 7.6790, 240, "Europe/Rome"),
        City("Toulouse", "Saint-Cyprien", 43.5985, 1.4260, 145, "Europe/Paris", given = false),
        City("Genoa", "Marassi", 44.4190, 8.9560, 35, "Europe/Rome", given = false),
        City("Montpellier", "Boutonnet", 43.6215, 3.8690, 40, "Europe/Paris"),
        City("Bologna", "Bolognina", 44.5110, 11.3460, 45, "Europe/Rome"),
        City("Nice", "Libération", 43.7110, 7.2600, 30, "Europe/Paris"),
        City("Milan", "Isola", 45.4880, 9.1890, 130, "Europe/Rome"),
        City("Marseille", "La Conception", 43.2930, 5.3960, 40, "Europe/Paris"),
        City("Verona", "Borgo Trento", 45.4530, 10.9860, 60, "Europe/Rome", given = false),
        City("Nîmes", "Feuchères", 43.8330, 4.3640, 45, "Europe/Paris"),
        City("Parma", "Oltretorrente", 44.8010, 10.3170, 57, "Europe/Rome"),
        City("Grenoble", "Championnet", 45.1840, 5.7220, 212, "Europe/Paris"),
        City("Padua", "Arcella", 45.4210, 11.8830, 13, "Europe/Rome"),
        City("Avignon", "Saint-Ruf", 43.9400, 4.8060, 20, "Europe/Paris"),
        City("Florence", "Rifredi", 43.7930, 11.2410, 48, "Europe/Rome"),
        City("Bordeaux", "Caudéran", 44.8518, -0.6175, 22, "Europe/Paris"),
        City("Rome", "Pigneto", 41.8885, 12.5282, 45, "Europe/Rome"),
        City("Nantes", "Zola", 47.2142, -1.5860, 32, "Europe/Paris"),
        City("Bari", "Carrassi", 41.1034, 16.8731, 19, "Europe/Rome"),
        City("Rennes", "Sud-Gare", 48.0963, -1.6754, 37, "Europe/Paris"),
        City("Brescia", "Borgo Trento", 45.5542, 10.2227, 156, "Europe/Rome"),
        City("Strasbourg", "Neudorf", 48.5666, 7.7672, 138, "Europe/Paris"),
        City("Modena", "Crocetta", 44.6539, 10.9437, 30, "Europe/Rome"),
        City("Lille", "Wazemmes", 50.6248, 3.0512, 23, "Europe/Paris"),
        City("Reggio Emilia", "Santa Croce", 44.7033, 10.6535, 42, "Europe/Rome"),
        City("Dijon", "Montchapet", 47.3307, 5.0343, 251, "Europe/Paris"),
        City("Ferrara", "Giardino", 44.8394, 11.6094, 7, "Europe/Rome"),
        City("Angers", "La Fayette", 47.4615, -0.5537, 40, "Europe/Paris"),
        City("Vicenza", "San Bortolo", 45.5625, 11.5432, 35, "Europe/Rome"),
        City("Reims", "Clairmarais", 49.2603, 4.0222, 81, "Europe/Paris"),
        City("Udine", "Chiavris", 46.0778, 13.2351, 115, "Europe/Rome"),
        City("Tours", "Prébendes", 47.3847, 0.6842, 46, "Europe/Paris"),
        City("Novara", "Sant'Andrea", 45.4577, 8.6264, 148, "Europe/Rome"),
        City("Perpignan", "Saint-Assiscle", 42.6940, 2.8756, 32, "Europe/Paris"),
        City("Pisa", "Porta a Lucca", 43.7296, 10.4021, 1, "Europe/Rome"),
        City("Metz", "Sablon", 49.1002, 6.1782, 168, "Europe/Paris"),
        City("Lecce", "Santa Rosa", 40.3640, 18.1737, 45, "Europe/Rome"),
        City("Nancy", "Mon Désert", 48.6838, 6.1750, 219, "Europe/Paris"),
        City("Treviso", "Santa Bona", 45.6863, 12.2180, 18, "Europe/Rome"),
        City("Orléans", "Dunois", 47.9120, 1.8960, 111, "Europe/Paris"),
        City("Forlì", "Ca' Ossi", 44.2056, 12.0358, 32, "Europe/Rome"),
        City("Clermont-Ferrand", "Les Salins", 45.7690, 3.0792, 387, "Europe/Paris"),
        City("Piacenza", "Infrangibile", 45.0521, 9.6718, 56, "Europe/Rome"),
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
