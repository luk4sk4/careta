package app.careta.core

import kotlinx.serialization.Serializable
import kotlin.random.Random

/** A pattern where (?i) also covers letters with accents. Android always does that, but Java on a computer only when asked. */
internal fun pattern(p: String): Regex = java.util.regex.Pattern.compile(p, java.util.regex.Pattern.UNICODE_CASE).toRegex()

/** What a piece of text gives away. */
enum class Datum(private val english: String) {
    NAME("Name"), WORD("Your word"), SECRET("Password or key"), EMAIL("Email"), PROFILE("Profile"), PHONE("Phone number"), ID("ID number"), COMPANY("Company number"), DOCUMENT("Document number"),
    IBAN("Bank account"), CARD("Card"), SOCIAL("Social security number"), PLATE("Number plate"), ADDRESS("Address"), BIRTH("Date of birth"), NET("Internet address");

    val label get() = tr(english)
    /** Only its letters and digits count: an answer may space it differently. */
    val code get() = this in setOf(PHONE, ID, COMPANY, DOCUMENT, IBAN, CARD, SOCIAL, PLATE)
}

/** Something in a text that says who someone is, from [start] up to [end]. */
data class Found(val kind: Datum, val start: Int, val end: Int)

/** A text with the real data back in it. [marks] are the places. */
class Back(val text: String, val marks: List<IntRange>)

/** [fake] stands for [real] in everything sent, so an answer about one is an answer about the other. People go word by word. */
@Serializable
data class Swap(val kind: Datum, val real: String, val fake: String) {
    /** The same for every way of writing it. */
    val key get() = key(kind, real)
    internal companion object { fun key(kind: Datum, s: String) = if (kind.code) s.filter(Char::isLetterOrDigit).uppercase() else s.lowercase() }
}

/**
 * Takes the personal data out of a text on its way to an AI, and puts it back into the answer. Instead of tags it uses made-up data
 * of the same kind, so the text still reads well and the answer makes sense. The made-up numbers pass the same checks as real ones,
 * but come from ranges nobody has been given.
 *
 * It finds what has a shape (numbers, emails, addresses) and names it knows. It can't find what only makes sense to a person, such as
 * "the only florist in my village".
 */
object Swapper {
    private const val L = "(?<![\\p{L}\\d])"; private const val R = "(?![\\p{L}\\d])"
    private val secret = pattern("(?:$L(?:sk-|sk_live_|sk_test_|pk_live_|ghp_|gho_|github_pat_|glpat-|xox[abp]-|AKIA|AIza|hf_|eyJ)[\\w.\\-]{12,})|(?i:(?:password|passwd|pwd|contraseña|clave|token|secret|api[_ -]?key|pin)[\"']?\\s*(?:[:=]|es:?|is:?)\\s*[\"']?)([^\\s\"',;]{3,}[^\\s\"',;.!?)])")
    private val email = pattern("[\\p{L}\\d._%+\\-]+@[\\p{L}\\d\\-]+(?:\\.[\\p{L}\\d\\-]+)*\\.\\p{L}{2,}")
    private val profile = pattern("(?i:(?:https?://)?(?:[a-z]{2,3}\\.)?(?:linkedin\\.com/in|instagram\\.com|facebook\\.com|tiktok\\.com|twitter\\.com|x\\.com|github\\.com|t\\.me)/@?[\\w.\\-%]+)|(?<![\\w.@/])@[A-Za-z_][\\w.]{2,29}(?<!\\.)")
    private val iban = pattern("$L[A-Za-z]{2}\\d{2}(?:[ \\-]?[A-Za-z0-9]){11,30}$R")
    private val card = pattern("$L\\d(?:[ \\-]?\\d){12,18}$R")
    private val social = pattern("$L\\d{2}[ /\\-]?\\d{8}[ /\\-]?\\d{2}$R")
    private val id = pattern("$L(?:[XYZxyz][ \\-]?\\d{7}|\\d{8}|\\d{1,2}\\.\\d{3}\\.\\d{3})(?:[ \\-]?[A-Z]|-?[a-z])$R")
    private val idBare = pattern("(?i:\\b(?:dni|nif|nie)\\b[^\\d\\n]{0,15}?)([XYZxyz]?-?\\d[\\d.]{6,9}(?:[ \\-]?[A-Z]|-?[a-z])?)$R")
    private val company = pattern("$L[ABCDEFGHJNPQRSUVW][ \\-]?\\d{7}[ \\-]?[\\dA-J]$R")
    private val document = pattern("$L[A-Z]{3}\\d{6}$R")
    private val phone = pattern("(?<![\\p{L}\\d.,])[6789]\\d{2}(?:[ .\\-]?\\d{3}[ .\\-]?\\d{3}|[ .\\-]?\\d{2}[ .\\-]?\\d{2}[ .\\-]?\\d{2})(?![\\p{L}\\d])(?![.,]\\d)")
    private val abroad = pattern("(?<![\\p{L}\\d])(?:\\+|00)(?!34)[1-9]\\d{0,2}(?:[ .\\-]?\\(?\\d\\)?){7,12}$R")
    private val plate = pattern("$L\\d{4}[ \\-]?[BCDFGHJKLMNPRSTVWXYZ]{3}$R|$L[A-Z]{1,2}-\\d{4}-[A-Z]{1,2}$R")
    private val net = pattern("(?<![\\d.])(?:\\d{1,3}\\.){3}\\d{1,3}(?![\\d.]*\\d)")
    private const val UP = "\\p{Lu}[\\p{L}'’\\-]*"
    private const val FLAT = "(?:\\s*,?\\s*(?:\\d{1,2}\\s?[ºª°]?\\s?(?:[A-Z]|izq(?:uierda)?|dcha|derecha)\\b|\\d{1,2}[ºª°]|(?i:piso|planta|puerta|portal|bloque|bajo|ático|escalera)\\s?[\\dA-Z]{0,3}))*"
    private val street = pattern("$L(?:(?i:calle|avenida|avda\\.?|av\\.|plaza|pza\\.?|paseo|camino|carretera|ctra\\.?|ronda|travesía|urbanización|urb\\.)|[Cc]/|C\\.)\\s*(?:(?:de|del|la|las|los|el)\\s+){0,2}$UP(?:\\s+(?:(?:de|del|la|las|los|y)\\s+){0,2}$UP)*(?:\\s*,?\\s*(?:nº|n\\.º|núm\\.?|número)?\\s*\\d{1,4}$FLAT)?")
    private val streetEnglish = pattern("$L\\d{1,5}\\s+(?:$UP\\s+){1,3}(?:Street|St|Road|Rd|Avenue|Ave|Lane|Ln|Drive|Court|Square)\\b\\.?")
    private val town = pattern("$L(?:0[1-9]|[1-4]\\d|5[0-2])\\d{3},?\\s+$UP(?:[ ]+(?:(?:de|del|la|las|los|el)[ ]+){0,2}$UP)*|(?i:\\bc\\.?p\\.?:?\\s*)\\d{5}$R")
    private val birth = pattern("(?i:\\b(?:nac[ií]|naci[óo]|nacid[oa]|nacimiento|cumpleaños|born|birth|birthday|dob)$R[^\\d\\n]{0,25}?)(\\d{1,2}(?:[/.\\-]\\d{1,2}[/.\\-]|\\s+(?:de\\s+)?\\p{L}{3,10}\\s+(?:de[l]?\\s+)?)\\d{2,4})$R")
    private val word = pattern("\\p{L}[\\p{L}'’\\-]*")
    /** What people write right before a name. */
    private val intro = pattern("(?i)$L(?:me llamo|mi nombre es|mi nombre completo es|se llama|my name is|firmado:?|fdo\\.?:?|nombre(?: completo)?:|name:|don|doña|dña\\.?|sr\\.?|sra\\.?|srta\\.?|mr\\.?|mrs\\.?|ms\\.?)\\s+")

    /** Everything found in [text], in order and without overlaps. [own] are words the person wants out, such as where they work. */
    fun find(text: String, own: Collection<String> = emptyList()): List<Found> {
        val out = ArrayList<Found>()
        fun add(kind: Datum, r: IntRange) { if (!r.isEmpty() && out.none { it.start <= r.last && r.first < it.end }) out += Found(kind, r.first, r.last + 1) }
        fun all(kind: Datum, shape: Regex, group: Int = 0, real: (String) -> Boolean = { true }) { for (m in shape.findAll(text)) m.groups[group]?.let { if (real(it.value)) add(kind, it.range) } }
        for (w in own.map(String::trim).filter { it.length > 1 }.sortedByDescending { it.length }) if (!named(w)) all(Datum.WORD, whole(Regex.escape(w)))
        for (m in secret.findAll(text)) (m.groups[1] ?: m.groups[0])?.let { add(Datum.SECRET, it.range) }
        all(Datum.EMAIL, email); all(Datum.PROFILE, profile)
        // An account followed by more words would swallow them, so the longest part that passes the check counts.
        for (m in iban.findAll(text)) (m.range.last downTo m.range.first + 14).firstOrNull { e -> text[e].isLetterOrDigit() && !(text.getOrNull(e + 1)?.isLetterOrDigit() ?: false) && ibanFits(text.substring(m.range.first, e + 1)) }?.let { add(Datum.IBAN, m.range.first..it) }
        all(Datum.ID, id) { idFits(it) }; all(Datum.ID, idBare, 1)
        all(Datum.SOCIAL, social) { socialFits(it) }; all(Datum.CARD, card) { luhn(it) }
        all(Datum.COMPANY, company) { companyFits(it) }; all(Datum.DOCUMENT, document)
        all(Datum.PHONE, abroad); all(Datum.PHONE, phone); all(Datum.PLATE, plate)
        all(Datum.NET, net) { a -> a.split('.').map(String::toInt).let { o -> o.all { it < 256 } && o[0] !in setOf(0, 10, 127) && !(o[0] == 192 && o[1] == 168) } }
        all(Datum.BIRTH, birth, 1); all(Datum.ADDRESS, street); all(Datum.ADDRESS, streetEnglish); all(Datum.ADDRESS, town)
        names(text, own.filter(::named)) { add(Datum.NAME, it) }
        return out.sortedBy { it.start }
    }

    private fun named(w: String) = w.trim().split(pattern("\\s+")).any { People.given(it) || it.lowercase() in People.last }
    private fun whole(what: String) = pattern("(?i)$L$what$R")
    private fun upper(s: String) = s[0].isUpperCase()

    private fun names(text: String, own: List<String>, add: (IntRange) -> Unit) {
        val words = word.findAll(text).toList(); val parts = LinkedHashSet<String>()
        fun near(i: Int) = i in 1..words.lastIndex && text.substring(words[i - 1].range.last + 1, words[i].range.first).let { it.isNotEmpty() && (it.all { c -> c == ' ' } || it == ". " && words[i - 1].value.length == 1) }
        fun family(i: Int) = near(i) && words[i].value.let { (upper(it) && it.lowercase() !in People.never) || it.lowercase() in People.last || People.given(it) && it.lowercase() !in People.words }
        /** The last word of the name that starts at [i]: surnames, second names and the "de la" between them. */
        fun last(i: Int): Int {
            var end = i
            while (end - i < 6) {
                if (family(end + 1)) { end++; continue }
                var k = end + 1
                while (k - end < 3 && near(k) && words[k].value in People.between) k++
                if (k > end + 1 && near(k) && upper(words[k].value) && words[k].value.lowercase() !in People.never) end = k else break
            }
            return end
        }
        fun take(i: Int, e: Int) { add(words[i].range.first..words[e].range.last); for (k in i..e) words[k].value.let { if (it.length > 2 && it !in People.between) parts += it.lowercase() } }
        for (w in own) for (p in w.split(pattern("\\s+"))) if (p.length > 2 && p.lowercase() !in People.between) parts += p.lowercase()
        val led = intro.findAll(text).mapTo(HashSet()) { it.range.last + 1 }
        var i = 0
        while (i < words.size) {
            val w = words[i].value; val low = w.lowercase(); val end = last(i)
            val starts = text.substring(0, words[i].range.first).trimEnd(' ', '"', '«', '“', '(', '¿', '¡', '-', '*').let { it.isEmpty() || it.last() in ".!?\n:" }
            val is_ = when {
                words[i].range.first in led -> low !in People.never
                !People.given(w) -> false
                // "Rosa" or "Pilar" may be just a word: with a surname, or with a capital in the middle of a sentence, it's a person.
                low in People.words -> upper(w) && (end > i || !starts)
                else -> true
            }
            // "me llamo lukas kowalski", typed in a hurry. Only one word more, because what follows is a guess.
            val more = is_ && end == i && words[i].range.first in led && !upper(w) && near(i + 1) && words[i + 1].value.let { it.length > 2 && it.lowercase() !in People.never && it.lowercase() !in People.after }
            if (is_) { val e = if (more) last(i + 1) else end; take(i, e); i = e + 1 } else i++
        }
        // Once a person is known, their first name or surname on its own is them too.
        for (m in words) if (m.value.lowercase() in parts && (upper(m.value) || m.value.lowercase() !in People.words)) add(m.range)
    }

    /** The [text] with every one of [found] changed, and the swaps that were needed. What is already in [known] gets the same made-up data as before, and the keys in [off] stay as they are. */
    fun swap(text: String, found: List<Found>, known: List<Swap> = emptyList(), random: Random = Random.Default, off: Set<String> = emptySet()): Pair<String, List<Swap>> {
        val used = LinkedHashMap<String, Swap>(); val before = known.associateBy { it.key }; val taken = known.mapTo(HashSet()) { it.fake.lowercase() }; val low = text.lowercase()
        fun fake(kind: Datum, real: String): String {
            val key = Swap.key(kind, real); if (key in off) return real
            return used.getOrPut(key) {
                before[key] ?: run {
                    // A made-up name that is already in the text would come back as somebody else.
                    var made: String; var tries = 0
                    do { made = make(kind, real, random, tries++) } while (made.lowercase() in taken || made.lowercase() in low)
                    taken += made.lowercase(); Swap(kind, real, made)
                }
            }.fake
        }
        val out = StringBuilder(); var at = 0
        for (f in found.sortedBy { it.start }) {
            val real = text.substring(f.start, f.end); out.append(text, at, f.start); at = f.end
            out.append(when {
                f.kind == Datum.NAME -> word.replace(real) { m -> if (m.value.lowercase() in People.between) m.value else like(m.value, fake(f.kind, m.value)) }
                f.kind.code -> shaped(real, fake(f.kind, real))
                else -> fake(f.kind, real)
            })
        }
        return out.append(text, at, text.length).toString() to used.values.toList()
    }

    /** Puts the real data back into an [answer]. Spaces, dashes and capitals may have changed on the way. */
    fun restore(answer: String, swaps: List<Swap>): Back {
        val out = StringBuilder(); var at = 0; val marks = ArrayList<IntRange>()
        for ((r, s) in fakes(answer, swaps)) {
            out.append(answer, at, r.first); at = r.last + 1; val from = out.length
            out.append(if (s.kind == Datum.NAME) like(answer.substring(r), s.real) else s.real); marks += from until out.length
        }
        return Back(out.append(answer, at, answer.length).toString(), marks)
    }

    /** Where the made-up data is in a [text]. */
    fun fakes(text: String, swaps: List<Swap>): List<Pair<IntRange, Swap>> {
        if (swaps.isEmpty()) return emptyList()
        // All at once and the longest first, so what is put back isn't changed again.
        val all = swaps.sortedByDescending { it.fake.length }
        val shape = pattern(all.joinToString("|", "(?i)$L(?:", ")$R") { s ->
            "(" + (if (s.kind.code) s.fake.filter(Char::isLetterOrDigit).toList().joinToString("[ .\\-/]?") else s.fake.split(' ').joinToString("\\s+", transform = Regex::escape)) + ")"
        })
        return shape.findAll(text).map { m -> m.range to all[(1 until m.groups.size).first { m.groups[it] != null } - 1] }.toList()
    }

    /** [new] with the capitals of [old]. */
    private fun like(old: String, new: String) = when { old.length > 1 && old.none(Char::isLowerCase) -> new.uppercase(); upper(old) -> new.replaceFirstChar(Char::uppercase); else -> new.lowercase() }

    /** The letters and digits of [fake] in the places [real] had them, if there are as many. */
    private fun shaped(real: String, fake: String): String {
        val f = fake.filter(Char::isLetterOrDigit); if (real.count(Char::isLetterOrDigit) != f.length) return fake
        var i = 0; return buildString { for (c in real) append(if (c.isLetterOrDigit()) f[i++].let { if (c.isLowerCase()) it.lowercaseChar() else it } else c) }
    }

    private fun make(kind: Datum, real: String, random: Random, n: Int): String {
        fun digits(k: Int) = String(CharArray(k) { '0' + random.nextInt(10) })
        fun <T> List<T>.some() = this[random.nextInt(size)]
        val number = n / 40 // Only once a list runs out.
        return when (kind) {
            Datum.NAME -> (when { real.length == 1 -> List(26) { "${'A' + it}" }; real.lowercase() in People.last && !People.given(real) || !People.given(real) && !real.endsWith("a") -> People.newLast; People.woman(real) -> People.newWomen; else -> People.newMen }).some() + People.more(number)
            Datum.WORD -> People.invented.some() + People.more(number)
            Datum.SECRET -> "SECRET_${digits(4)}"
            Datum.EMAIL -> "contact${digits(3)}@example.com"
            Datum.PROFILE -> if (real.startsWith("@")) "@user${digits(4)}" else "https://example.com/user${digits(4)}"
            // 75 to 79 are kept for when mobiles run out of numbers and 99 has no use yet, so nobody has one. Checked in 2026: README.md.
            Datum.PHONE -> if (real[0] in "+0") "+34 79" + digits(7) else (if (real[0] in "67") "79" else "99") + digits(7)
            // The numbers Spain's own test certificates use. Foreigners' numbers haven't got that far.
            Datum.ID -> (if (real[0].isLetter()) "Z9999${digits(3)}" else "99999${digits(3)}").let { if (real.last().isLetter()) it + idLetter(it) else it }
            Datum.COMPANY -> real[0].uppercase() + "0000${digits(3)}".let { it + companyCheck(real[0].uppercaseChar(), it) }
            Datum.DOCUMENT -> "ZZZ000${digits(3)}"
            Datum.IBAN -> real.filter(Char::isLetterOrDigit).let { r -> val c = r.take(2).uppercase(); val rest = "00000000" + digits(maxOf(3, r.length - 12)); c + "%02d".format(98 - mod97(rest + c + "00")) + rest }
            // No card starts with 0.
            Datum.CARD -> (if (real.count(Char::isDigit) < 13) 13 else real.count(Char::isDigit)).let { k -> val head = "0000" + digits(k - 5); head + (0..9).first { luhn(head + it) } }
            Datum.SOCIAL -> "99${digits(8)}".let { it + "%02d".format(socialCheck(it)) }
            Datum.PLATE -> digits(4) + "Z" + List(2) { "BCDFGHJKLMNPRSTVWXYZ".random(random) }.joinToString("")
            Datum.ADDRESS -> if (real[0].isDigit() && !real.contains(pattern("(?i)st|rd|ave|lane|ln|drive|court|square"))) "99${digits(3)} ${People.towns.some()}" else if (real.startsWith("c", true) && real.none { it == '/' } && real.all { it.isDigit() || it in "cCpP.: " }) "CP 99${digits(3)}" else "${People.streets.some()}, ${random.nextInt(1, 99)}"
            Datum.BIRTH -> pattern("\\d{2,4}$").find(real)!!.value.let { year -> "%02d/%02d/".format(random.nextInt(1, 29), random.nextInt(1, 13)) + year }
            Datum.NET -> "203.0.113.${random.nextInt(1, 255)}" // Kept for examples by RFC 5737.
        }
    }

    private fun idLetter(s: String) = "TRWAGMYFPDXBNJZSQVHLCKE"[(s.replaceFirstChar { "XYZ".indexOf(it).let { i -> if (i < 0) it else '0' + i } }.toLong() % 23).toInt()]
    private fun idFits(s: String) = s.filter(Char::isLetterOrDigit).uppercase().let { it.last() == idLetter(it.dropLast(1)) }
    private fun luhn(s: String) = s.filter(Char::isDigit).reversed().mapIndexed { i, c -> (c - '0').let { if (i % 2 == 0) it else (it * 2).let { d -> d / 10 + d % 10 } } }.sum() % 10 == 0 && s.any { it in '1'..'9' }
    private fun mod97(s: String): Int { var r = 0; for (c in s) r = if (c.isDigit()) (r * 10 + (c - '0')) % 97 else (r * 100 + (c.uppercaseChar() - 'A' + 10)) % 97; return r }
    private fun ibanFits(s: String) = s.filter(Char::isLetterOrDigit).let { it.length >= 15 && mod97(it.drop(4) + it.take(4)) == 1 }
    private fun socialCheck(ten: String) = ten.drop(2).toLong().let { n -> ((if (n < 10_000_000) ten.take(2).toLong() * 10_000_000 + n else ten.toLong()) % 97).toInt() }
    private fun socialFits(s: String) = s.filter(Char::isDigit).let { it.take(2).toInt() in 1..66 && socialCheck(it.take(10)) == it.takeLast(2).toInt() }
    private fun companyCheck(type: Char, seven: String): String {
        val c = (10 - seven.mapIndexed { i, d -> (d - '0').let { if (i % 2 == 1) it else (it * 2).let { x -> x / 10 + x % 10 } } }.sum() % 10) % 10
        return if (type in "NPQRSW") "${"JABCDEFGHI"[c]}" else "$c"
    }
    private fun companyFits(s: String) = s.filter(Char::isLetterOrDigit).let { val d = it.substring(1, 8); val c = it.last(); c == companyCheck('B', d)[0] || c == companyCheck('P', d)[0] }
}
