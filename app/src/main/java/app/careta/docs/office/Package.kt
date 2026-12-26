package app.careta.docs.office

import app.careta.core.tr
import app.careta.media.NotSafe
import java.io.File
import java.io.IOException
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.ZipFile

/** A pointer from one part of an Office file to another, or to somewhere outside. */
class Link(val id: String, val type: String, val target: String, val outside: Boolean) { val kind = type.substringAfterLast('/') }

/** An Office file: a ZIP of parts, each with a kind, joined by links. */
class Package(val parts: Map<String, ByteArray>) {
    private val types = part("[Content_Types].xml")?.let(Xml::parse) ?: throw IOException("Not an Office file")
    private val defaults = types.els.filter { it.local == "Default" }.associate { (it.attr("Extension") ?: "").lowercase() to (it.attr("ContentType") ?: "") }
    private val overrides = types.els.filter { it.local == "Override" }.associate { (it.attr("PartName") ?: "").trimStart('/').lowercase() to (it.attr("ContentType") ?: "") }

    fun part(name: String) = parts[name] ?: parts.entries.firstOrNull { it.key.equals(name, true) }?.value
    fun kind(name: String) = overrides[name.lowercase()] ?: defaults[name.substringAfterLast('.', "").lowercase()] ?: ""

    /** Links from [name], or from the file itself when it is empty. */
    fun links(name: String): List<Link> {
        val dir = name.substringBeforeLast('/', "")
        val rels = part((if (dir.isEmpty()) "" else "$dir/") + "_rels/" + name.substringAfterLast('/') + ".rels") ?: return emptyList()
        return Xml.parse(rels).els.filter { it.local == "Relationship" }.map { r ->
            val outside = r.attr("TargetMode") == "External"; val t = r.attr("Target") ?: ""
            Link(r.attr("Id") ?: "", r.attr("Type") ?: "", if (outside) t else resolve(dir, t), outside)
        }
    }

    companion object {
        private const val TOTAL = 300_000_000L

        fun open(f: File): Package {
            val head = f.inputStream().use { i -> ByteArray(8).also { i.read(it) } }
            if (head[0] == 0xD0.toByte() && head[1] == 0xCF.toByte()) throw NotSafe(tr("This file has a password or uses the old Office format. Save it as .docx, .xlsx or .pptx first."))
            val parts = LinkedHashMap<String, ByteArray>(); var total = 0L
            ZipFile(f).use { z ->
                if (z.size() > 6000) throw NotSafe(tr("This file has too many parts to be safe."))
                for (e in z.entries()) {
                    if (e.isDirectory || e.name.startsWith("__MACOSX/")) continue
                    if (e.name in parts || e.name.contains("..") || e.name.startsWith("/")) throw IOException("Odd part name")
                    // Counted while unpacking: the size a file claims can be a lie.
                    val out = java.io.ByteArrayOutputStream(e.size.coerceIn(0, 1_000_000).toInt()); val buffer = ByteArray(65536)
                    z.getInputStream(e).use { i -> while (true) { val n = i.read(buffer); if (n < 0) break; total += n; if (total > TOTAL) throw NotSafe(tr("This file is too large once unpacked.")); out.write(buffer, 0, n) } }
                    parts[e.name] = out.toByteArray()
                }
            }
            return Package(parts)
        }

        fun resolve(dir: String, target: String): String {
            if (target.startsWith("/")) return target.substring(1)
            val at = ArrayList(dir.split('/').filter { it.isNotEmpty() })
            for (p in target.split('/')) when (p) { "..", -> if (at.isNotEmpty()) at.removeAt(at.lastIndex); ".", "" -> Unit; else -> at += p }
            return at.joinToString("/")
        }

        /**
         * Office stamps every part with 1 January 1980, so the ZIP says nothing about when it was made. Written by hand,
         * because the usual ZIP writer adds a second, exact time to such parts.
         */
        fun write(f: File, parts: Map<String, ByteArray>) = f.outputStream().buffered().use { o ->
            var at = 0L; val index = java.io.ByteArrayOutputStream()
            fun java.io.OutputStream.n(size: Int, v: Long) { for (i in 0 until size) write((v shr (8 * i)).toInt() and 255) }
            for ((name, b) in parts) {
                val packed = name.substringAfterLast('.').lowercase() !in listOf("png", "jpg", "jpeg", "gif")
                val data = if (!packed) b else Deflater(Deflater.DEFAULT_COMPRESSION, true).run { setInput(b); finish(); val out = java.io.ByteArrayOutputStream(b.size / 2 + 64); val x = ByteArray(65536); while (!finished()) out.write(x, 0, deflate(x)); end(); out.toByteArray() }
                val crc = CRC32().apply { update(b) }.value; val id = name.toByteArray(); val utf = if (id.size == name.length) 0L else 0x800L
                fun head(to: java.io.OutputStream) { to.n(2, 20); to.n(2, utf); to.n(2, if (packed) 8 else 0); to.n(2, 0); to.n(2, 0x21); to.n(4, crc); to.n(4, data.size.toLong()); to.n(4, b.size.toLong()); to.n(2, id.size.toLong()); to.n(2, 0) }
                o.n(4, 0x04034b50); head(o); o.write(id); o.write(data)
                index.n(4, 0x02014b50); index.n(2, 20); head(index); index.n(2, 0); index.n(2, 0); index.n(2, 0); index.n(4, 0); index.n(4, at); index.write(id)
                at += 30 + id.size + data.size
            }
            index.writeTo(o); o.n(4, 0x06054b50); o.n(4, 0); o.n(2, parts.size.toLong()); o.n(2, parts.size.toLong()); o.n(4, index.size().toLong()); o.n(4, at); o.n(2, 0)
        }
    }
}
