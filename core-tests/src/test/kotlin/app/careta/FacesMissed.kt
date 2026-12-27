package app.careta

import app.careta.core.*
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import java.util.concurrent.Executors
import java.util.zip.ZipFile
import javax.imageio.ImageIO
import kotlin.math.max
import kotlin.math.min

/**
 * Counts the faces Careta misses in photos where people marked every face by hand (WIDER FACE, the part no model learned from).
 * `python tools/fetch_faces.py` gets them, `./gradlew -p core-tests faces` counts. The search is the app's own.
 */
private class Marked(val name: String, val faces: List<Face>)
private class Face(val x: Float, val y: Float, val w: Float, val h: Float, val clear: Boolean, val counts: Boolean)
private class Looked(val marked: Marked, val w: Int, val h: Int, val found: List<Spot>, val before: List<Spot>)

private fun small(b: BufferedImage, p: Search.Part, grow: Double): Small {
    val (w, h) = Small.size(p.w, p.h, Search.SIDE, grow); val to = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
    to.createGraphics().apply { setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR); drawImage(b, 0, 0, w, h, p.x, p.y, p.x + p.w, p.y + p.h, null); dispose() }
    return Small(w, h, to.getRGB(0, 0, w, h, null, 0, w))
}

private fun look(m: Marked, b: BufferedImage, finder: FaceFinder): Looked {
    val w = b.width; val h = b.height
    var before = finder.find(small(b, Search.Part(0, 0, w, h), 1.0), 0.6f)
    if (max(w, h) > Search.SIDE * 1.2) for (p in Search.quarters(w, h)) before = Spots.merge(before, finder.find(small(b, p, 1.0), 0.7f).map { p.place(it, w, h) })
    return Looked(m, w, h, Search.faces(finder, w, h) { p, grow -> small(b, p, grow) }, before)
}

/** How much of [f] is under the cover Careta draws for [s], which is larger than the face it found. */
private fun hidden(f: Face, s: Spot, w: Int, h: Int): Float {
    val l = (s.left - s.width * 0.22f) * w; val r = (s.right + s.width * 0.22f) * w; val t = (s.top - s.height * 0.24f) * h; val d = (s.bottom + s.height * 0.22f) * h
    return max(0f, min(r, f.x + f.w) - max(l, f.x)) * max(0f, min(d, f.y + f.h) - max(t, f.y)) / (f.w * f.h)
}

fun main(args: Array<String>) {
    val every = args.firstOrNull()?.toInt() ?: 6; val dir = File("../pruebas/wider")
    val lines = ZipFile(File(dir, "split.zip")).use { z -> z.getInputStream(z.getEntry("wider_face_split/wider_face_val_bbx_gt.txt")).bufferedReader().readLines() }
    val all = mutableListOf<Marked>(); var i = 0
    while (i < lines.size && lines[i].isNotBlank()) {
        val name = lines[i]; val n = lines[i + 1].trim().toInt()
        all += Marked(name, lines.subList(i + 2, i + 2 + n).map { l -> l.trim().split(' ').map { it.toInt() } }.map { v -> Face(v[0].toFloat(), v[1].toFloat(), v[2].toFloat(), v[3].toFloat(), v[4] == 0 && v[8] == 0, v[7] == 0 && v[2] > 0 && v[3] > 0) })
        i += 2 + max(1, n)
    }
    val some = all.filterIndexed { k, _ -> k % every == 0 }
    val pool = Executors.newFixedThreadPool(6); val finder = ThreadLocal.withInitial { FaceFinder(File("../app/src/main/assets/faces.net").inputStream()) }
    val seen = ZipFile(File(dir, "val.zip")).use { z ->
        some.map { m -> pool.submit<Looked> { look(m, ImageIO.read(synchronized(z) { z.getInputStream(z.getEntry("WIDER_val/images/${m.name}")).readBytes() }.inputStream()), finder.get()) } }.map { it.get() }
    }
    pool.shutdown()

    val sizes = listOf(0, 10, 16, 24, 40, 80, 5000)
    println("${seen.size} photos, ${seen.sumOf { s -> s.marked.faces.count { it.counts } }} faces. Of each size, the share left uncovered (all / only sharp faces with nothing in front):")
    println("height in points: " + sizes.zipWithNext().joinToString { (a, b) -> if (b == 5000) "$a+" else "$a-$b" } + " | marks where there is no face, per 100 photos")
    fun report(name: String, found: (Looked) -> List<Spot>) {
        val spots = seen.map { it to found(it) }
        val cells = sizes.zipWithNext().map { (a, b) ->
            fun share(only: (Face) -> Boolean): String {
                var n = 0; var miss = 0
                for ((s, f) in spots) for (x in s.marked.faces) if (x.counts && x.h >= a && x.h < b && only(x)) { n++; if (f.none { hidden(x, it, s.w, s.h) >= 0.7f }) miss++ }
                return if (n == 0) "-" else "%.0f%% of %d".format(java.util.Locale.ROOT, 100.0 * miss / n, n)
            }
            share { true } + " / " + share { it.clear }
        }
        val wrong = spots.sumOf { (s, f) -> f.count { c -> s.marked.faces.none { x -> hidden(x, c, s.w, s.h) > 0.1f } } }
        println("%-34s %s | %.0f".format(java.util.Locale.ROOT, name, cells.joinToString("  "), 100.0 * wrong / seen.size))
    }
    report("the app") { it.found }
    report("as it was in 1.5") { it.before }
}
