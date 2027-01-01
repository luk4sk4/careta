package app.careta.core

/** A habit that gives someone away, and how many times it was there. */
data class Habit(val name: String, val times: Int)

/**
 * Takes the habits out of a text: what someone does without noticing and a program can count, such as how they end a sentence, the
 * words they shorten, the accents they skip and the connectors they like. Each choice goes to one plain option, the same for everybody.
 *
 * It only changes what means the same. Which ideas come first, what is talked about and how is still the person's, so it makes two
 * texts harder to link, not impossible. Links, emails and code stay as they are.
 */
object Style {
    private const val L = "(?<![\\p{L}\\d_])"; private const val R = "(?![\\p{L}\\d_])"
    private val kept = pattern("```[\\s\\S]*?(?:```|$)|`[^`\\n]+`|(?:https?://|www\\.)\\S+|[\\w.+\\-]+@[\\w\\-]+(?:\\.[\\w\\-]+)+|(?<![\\w@])@[\\w.]+")
    private val emoji = pattern("[ \\t]*(?:[\\x{1F000}-\\x{1FAFF}\\x{2600}-\\x{27BF}\\x{2B00}-\\x{2BFF}\\x{2190}-\\x{21FF}\\x{2300}-\\x{23FF}][\\x{FE0F}\\x{200D}\\x{1F3FB}-\\x{1F3FF}]*)+")
    private val face = Regex("(?:(?<=\\s)|^)(?:[:;=]['’]?-?[)(\\]\\[DPpOo3/|*]+|[xX]D+|<3+|\\^_*\\^|[oO]_[oO])(?=[\\s.,!?]|$)", RegexOption.MULTILINE)
    private val laugh = pattern("(?i)$L(?:a*(?:j+[aeiou]+){2,}j*|a*(?:h+a+){2,}h*|lol|lmao|rofl)$R[,.!]*")

    private fun pairs(s: String) = s.trim().split(pattern("\\s*[;\\n]\\s*")).filter { it.isNotEmpty() }.flatMap { p -> val (from, to) = p.split("="); from.split(",").map { it.trim() to to.trim() } }.toMap()
    private val shortSpanish = pairs("q,k,ke,qe=que; xq,pq,xk,pk,xke,porq,x q,x que=porque; x favor=por favor; x eso=por eso; x ejemplo,x ej,p ej=por ejemplo; x la=por la; x el=por el; x lo=por lo; d la=de la; d los=de los; d las=de las; d un=de un; d una=de una; d mi=de mi; d que=de que; tb,tmb,tbn,tmbn,tamb=también; bn=bien; xa,pa=para; dnd=donde; cnd=cuando; msj=mensaje; finde=fin de semana; grax,grcs=gracias; porfa,porfi,pls,plis=por favor; toy=estoy; tmpoco,tpco=tampoco; mñn,mñna=mañana; bss,bsos=besos; hla=hola; nse=no sé; ntp=no te preocupes; mxo=mucho; info=información; profe=profesor; cole=colegio; peli=película; insti=instituto; uni=universidad")
    private val shortEnglish = pairs("u=you; ur=your; r=are; pls,plz=please; thx,ty=thanks; idk=I do not know; gonna=going to; wanna=want to; gotta=have to; cuz,bc,coz=because; tho=though; btw=by the way; imo,imho=in my opinion; rn=right now; kinda=kind of; dunno=do not know; ppl=people; abt=about; info=information; don't=do not; doesn't=does not; didn't=did not; can't=cannot; couldn't=could not; won't=will not; wouldn't=would not; shouldn't=should not; isn't=is not; aren't=are not; wasn't=was not; weren't=were not; haven't=have not; hasn't=has not; hadn't=had not; i'm=I am; i've=I have; i'll=I will; i'd=I would; you're=you are; you've=you have; you'll=you will; we're=we are; we've=we have; we'll=we will; they're=they are; they've=they have; they'll=they will; it's=it is; that's=that is; there's=there is; what's=what is; let's=let us")
    /** Only words that are always written this way. "Mas", "el" or "esta" depend on what they mean. */
    private val accents = pairs("tambien=también; asi=así; dia=día; dias=días; despues=después; ademas=además; aqui=aquí; ahi=ahí; alli=allí; facil=fácil; dificil=difícil; rapido=rápido; ultima=última; proximo=próximo; proxima=próxima; telefono=teléfono; movil=móvil; direccion=dirección; informacion=información; situacion=situación; solucion=solución; cancion=canción; reunion=reunión; opinion=opinión; razon=razón; habitacion=habitación; estacion=estación; atencion=atención; relacion=relación; adios=adiós; jamas=jamás; algun=algún; ningun=ningún; segun=según; comun=común; todavia=todavía; habia=había; habian=habían; tenian=tenían; podria=podría; podrian=podrían; deberia=debería; gustaria=gustaría; queria=quería; hacia falta=hacía falta; pais=país; paises=países; musica=música; pagina=página; politica=política; economico=económico; economica=económica; tecnico=técnico; basico=básico; examenes=exámenes; jovenes=jóvenes; imagenes=imágenes; miercoles=miércoles; sabado=sábado; estan=están; estais=estáis; haiga=haya; aver=a ver; haber si=a ver si; osea=o sea; enserio=en serio; sobretodo=sobre todo; aora,ahroa=ahora; asin=así")
    private val linksSpanish = pairs("sin embargo,no obstante,ahora bien,aun así,aún así=pero; por lo tanto,por tanto,por consiguiente,en consecuencia,así pues,por ende=por eso; asimismo,así mismo,de igual modo,de igual manera,del mismo modo,por otro lado,por otra parte,a su vez=además; puesto que,dado que,ya que,debido a que=porque; a pesar de que,pese a que,si bien=aunque; con el fin de,con el objetivo de,a fin de,con objeto de,con la intención de=para; actualmente,hoy en día,hoy por hoy,a día de hoy=ahora; posteriormente,acto seguido=después; en definitiva,en conclusión,para concluir,a modo de resumen=en resumen; con respecto a,respecto a,en lo que respecta a,en relación con=sobre; únicamente,solamente,tan solo,tan sólo,sólo=solo; frecuentemente,con frecuencia,a menudo=muchas veces; quizás,quizas,quiza,tal vez,a lo mejor=quizá")
    private val linksEnglish = pairs("however,nevertheless,nonetheless=but; therefore,thus,hence,consequently=so; furthermore,moreover,additionally,in addition=also; due to the fact that=because; although,even though,despite the fact that=though; in order to,so as to=to; currently,nowadays,at the moment,at present=now; subsequently,afterwards=then; regarding,concerning,with respect to,with regard to=about; in conclusion,to sum up,all in all,in summary=in short; perhaps,possibly=maybe; frequently,oftentimes=often; extremely,incredibly=very; utilize,utilise=use")
    private val fillSpanish = listOf("en plan", "la verdad es que", "la verdad", "literalmente", "básicamente", "basicamente", "realmente", "sinceramente", "honestamente", "obviamente", "evidentemente", "o sea", "vamos", "a ver", "bueno", "pues", "tío", "tía", "tio", "tia", "macho", "mira", "oye", "ya sabes", "digamos", "como que", "al fin y al cabo", "de hecho", "en realidad", "por así decirlo", "jo", "jope", "buah", "bua", "uf")
    private val fillEnglish = listOf("basically", "literally", "honestly", "actually", "obviously", "frankly", "you know", "i mean", "to be honest", "tbh", "in fact", "well", "anyway", "anyways", "dude", "man", "bro", "ugh", "hmm")
    private val joints = pattern(",? (?=(?:pero|aunque|porque|así que|por eso|y|but|so|because|though|and) )")

    fun spanish(text: String): Boolean {
        val w = pattern("\\p{L}+").findAll(text.lowercase()).map { it.value }.toList()
        return w.count { it in ES } >= w.count { it in EN }
    }
    private val ES = setOf("el", "la", "los", "de", "que", "y", "en", "un", "una", "es", "con", "para", "por", "lo", "se", "me", "mi", "no", "del", "al", "q")
    private val EN = setOf("the", "of", "to", "and", "in", "is", "it", "that", "for", "with", "my", "i", "you", "was", "on", "are", "be", "this", "a")

    /** [text] without its habits, and the ones that were found. */
    fun plain(text: String, spanish: Boolean = spanish(text)): Pair<String, List<Habit>> {
        val seen = LinkedHashMap<String, Int>(); val safe = ArrayList<String>()
        fun saw(name: String, n: Int = 1) { if (n > 0) seen.merge(name, n, Int::plus) }
        // What can't change waits outside, behind a character nobody types.
        var s = kept.replace(text.replace("\r\n", "\n")) { safe += it.value; "\uE000${'\uE100' + safe.lastIndex.coerceAtMost(5000)}" }.takeIf { safe.size < 5000 } ?: return text to emptyList()
        fun every(name: String, r: Regex, to: (MatchResult) -> String) { s = r.replace(s) { m -> to(m).also { if (it != m.value) saw(name) } } }
        fun words(name: String, table: Map<String, String>) {
            val r = pattern("(?i)$L(?:${table.keys.sortedByDescending { it.length }.joinToString("|") { Regex.escape(it).replace("'", "\\E['’]\\Q") }})$R")
            every(name, r) { m -> table.getValue(m.value.lowercase().replace('’', '\'')).let { if (m.value[0].isUpperCase()) it.replaceFirstChar(Char::uppercase) else it } }
        }

        every(tr("Emojis and laughs"), emoji) { "" }; every(tr("Emojis and laughs"), face) { "" }; every(tr("Emojis and laughs"), laugh) { "" }
        every(tr("Stretched words"), pattern("(\\p{Ll})\\1{2,}")) { it.groupValues[1] }
        every(tr("Quotes, dashes and dots"), pattern("[“”«»„]")) { "\"" }; every(tr("Quotes, dashes and dots"), pattern("[‘’]")) { "'" }
        every(tr("Quotes, dashes and dots"), pattern("[ \\t]+[–—-]{1,2}[ \\t]+(?=\\S)")) { m -> if (m.range.first == 0 || s[m.range.first - 1] == '\n') m.value else ", " }
        every(tr("Quotes, dashes and dots"), pattern("(\\p{L})[–—](\\p{L})")) { it.groupValues[1] + ", " + it.groupValues[2] }
        every(tr("Quotes, dashes and dots"), pattern("…|\\.{2,}")) { m -> if (s.getOrNull(m.range.last + 1).let { it == null || it.isWhitespace() }) "." else ". " }
        every(tr("Exclamations"), pattern("[!?]{2,}")) { m -> if ('?' in m.value) "?" else "." }; every(tr("Exclamations"), pattern("!")) { "." }; every(tr("Exclamations"), pattern("¡")) { "" }
        words(tr("Shortened words"), if (spanish) shortSpanish else shortEnglish)
        if (spanish) words(tr("Accents and spelling"), accents.filter { it.key != it.value })
        // A filler only goes when nothing hangs from it: between commas or at the start of a sentence.
        val fill = (if (spanish) fillSpanish else fillEnglish).sortedByDescending { it.length }.joinToString("|", transform = Regex::escape)
        s = pattern("(?m)^[ \\t]+(?=\\p{L})").replace(s, "")
        every(tr("Fillers"), pattern("(?i),\\s*(?:$fill)\\s*,")) { "" }; every(tr("Fillers"), pattern("(?i),\\s*(?:$fill)(?=\\s*[.?])")) { "" }
        every(tr("Fillers"), pattern("(?im)(^|[.?\\n]\\s*)(?:(?:$fill),\\s+)+")) { it.groupValues[1] }
        every(tr("Fillers"), pattern("(?i)$L(?:${if (spanish) "en plan|literalmente|la verdad es que" else "literally|basically"})\\s+|(?im)(?<=^|[.?,] )(?:o sea|osea) ")) { "" }
        // "Súper raro" is a habit, "el súper" is a shop.
        if (spanish) every(tr("Favourite connectors"), pattern("(?i)(?<!\\b(?:al|el|del|un|este|ese)\\s)$L(?:s[uú]per|mega|hiper) (?=\\p{Ll})")) { "muy " }
        words(tr("Favourite connectors"), if (spanish) linksSpanish else linksEnglish)
        s = pattern("(?i)$L(pero|por eso|además|porque|aunque|but|so|also|because|though),").replace(s) { it.groupValues[1] }
        every(tr("Semicolons"), pattern("\\s*;\\s*(?=\\S)")) { ". " }

        // Same spaces and the same capitals and full stops for everybody.
        val before = s
        s = s.replace(pattern("[ \\t\\u00A0]{2,}"), " ").replace(pattern("[ \\t]+(?=[,.?!:)])"), "").replace(pattern("(?<=[,?!])(?=\\p{L})|(?<=\\p{Ll}[.:])(?=\\p{Lu}\\p{Ll})"), " ").replace(pattern(",(?=\\s*[.?])"), "").replace(pattern("\\.(?:\\s*\\.)+"), ".").replace(pattern("(?m)^[ \\t,.]+(?=\\S)|[ \\t]+$"), "").replace(pattern("\\n{3,}"), "\n\n")
        s = s.split("\n").joinToString("\n") { line -> sentences(line, spanish) }
        if (s != before) saw(tr("Spaces, capitals and full stops"))
        return pattern("\uE000(.)").replace(s) { safe[it.groupValues[1][0] - '\uE100'] } to seen.map { Habit(it.key, it.value) }
    }

    private fun sentences(line: String, spanish: Boolean): String {
        if (line.isBlank()) return ""
        val item = pattern("^\\s*(?:[-*•]|\\d+[.)])\\s+").find(line)?.value.orEmpty(); val body = line.drop(item.length)
        val all = body.split(pattern("(?<=[.?])\\s+")).filter { it.isNotBlank() }.flatMap(::halves)
        return item.trimStart().replace(pattern("^[*•]"), "-") + all.mapIndexed { i, one ->
            var s = one.trim(); val last = i == all.lastIndex
            if (spanish && s.endsWith("?") && '¿' !in s) s = "¿$s"
            s = pattern("^([¿\"(]*)(\\p{Ll})").replace(s) { it.groupValues[1] + it.groupValues[2].uppercase() }
            if (!spanish) s = pattern("$L" + "i(?=\\s|')").replace(s, "I")
            // Short lines without a full stop may be a title, a greeting or a list.
            if (last && s.last().let { it.isLetterOrDigit() || it == ')' || it == '"' } && item.isEmpty() && (i > 0 || s.count { it == ' ' } > 3)) "$s." else s
        }.joinToString(" ")
    }

    /** Long sentences are cut near the middle, where a word joins two halves. */
    private fun halves(s: String): List<String> {
        val words = s.count { it == ' ' } + 1; if (words < 28 || s.contains('"') || s.contains('(')) return listOf(s)
        val cut = joints.findAll(s).filter { m -> s.take(m.range.first).count { it == ' ' } in 7..words - 8 }.minByOrNull { kotlin.math.abs(it.range.first - s.length / 2) } ?: return listOf(s)
        return halves(s.take(cut.range.first) + ".") + halves(s.substring(cut.range.last + 1).let { if (s.contains('¿') && s.endsWith('?')) return listOf(s) else it })
    }
}
