package app.careta.docs.office

import app.careta.core.tr
import app.careta.docs.Author
import app.careta.docs.Pictures
import app.careta.media.NotSafe
import java.io.File
import java.util.zip.ZipFile

/** Opens a finished copy again, as a stranger would, and refuses it unless everything in it is accounted for. */
object OfficeCheck {
    private fun fail(why: String): Nothing = throw NotSafe(tr("The copy didn’t pass its check, so it was thrown away. {0}", why))

    /** Returns what the person should still know. */
    fun check(copy: File, clean: Cleaner, wish: Wish, before: List<String>, secrets: Set<String>, people: Set<String>, who: Author?): List<String> {
        ZipFile(copy).use { z -> if (z.comment != null || z.entries().asSequence().any { it.comment != null || it.extra?.isNotEmpty() == true }) fail(tr("It has notes in the ZIP.")) }
        val doc = Tree(Package.open(copy)); val p = doc.pack; val stays = LinkedHashSet<String>()
        if (clean.visible(doc, wish) != before) fail(tr("The words people see would change."))
        val reached = doc.reach { clean.follows(it, wish) }.toSet()
        val top = p.links("").map { it.target }
        for ((n, b) in p.parts) {
            if (n == "[Content_Types].xml") continue
            if (n.endsWith(".rels")) {
                val from = n.replace("_rels/", "").removeSuffix(".rels")
                for (l in p.links(from)) if (l.outside) { if (l.kind != "hyperlink" || !OfficeJob.WEB.containsMatchIn(l.target)) fail(tr("It still points to another file.")) } else if (p.part(l.target) == null) fail(tr("A part is missing."))
                continue
            }
            if (n !in reached && n !in top) fail(tr("It has a part nobody uses."))
            if (p.kind(n).isEmpty()) fail(tr("It has a part of unknown kind."))
            if (p.kind(n).startsWith("image/")) { if (Pictures.clean(b)?.contentEquals(b) != true) fail(tr("A picture still has metadata.")); continue }
            if (!OfficeJob.isXml(n)) { if (!OfficeJob.isFont(n)) fail(tr("It has a part of unknown kind.")); continue }
            val root = doc.tree(n)!!; val ids = p.links(n).map { it.id }.toSet()
            root.walk { e ->
                if (e.ns.isNotEmpty() && OfficeJob.FAMILIES.none { e.ns.startsWith(it) }) fail(tr("It still has private data of a program."))
                for ((k, v) in e.attrs) {
                    if (k.startsWith("xmlns")) continue
                    if (k.substringAfter(':').startsWith("rsid")) fail(tr("It still has edit numbers."))
                    if (k.substringAfter(':') == "author" && v != wish.name) fail(tr("It still names who changed it."))
                    if (OfficeJob.isLink(e, k) && v.isNotEmpty() && v !in ids) fail(tr("Something points to a part that’s gone."))
                    if (v in secrets && who?.name != v && k.substringAfter(':') != "name") fail(tr("It still has data from the original."))
                }
            }
            if (n in top && n != doc.main) { if (secrets.any { s -> root.els.any { it.text() == s && s != who?.name } }) fail(tr("It still has data from the original.")); continue }
            val seen = before.joinToString("\n")
            val text = String(b, Charsets.UTF_8)
            for (s in secrets) if (s.length > 5 && s != who?.name && s !in seen && s.replace("&", "&amp;") in text) stays += tr("“{0}” is still in there, for example in the name of a style or in a chart.", s)
        }
        for (s in people) if (s.length > 4 && s != who?.name && before.any { it.contains(s, true) }) stays += tr("The text itself mentions “{0}”.", s)
        return stays.toList()
    }
}
