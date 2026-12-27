package app.careta

import app.careta.core.*
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneOffset
import java.util.stream.IntStream
import kotlin.math.sin
import kotlin.random.Random

/**
 * Makes copies for the lab to attack (lab/LABORATORIO.md), with the app's own code. `./gradlew -p core-tests copies` reads lab/sources.tsv, what
 * real photos of many phones say about how they were taken, and pretends that each phone of the catalogue took them, in the months of its own real
 * photos (lab/months.tsv): phones change how they write, so copies have to be compared with photos of the same time.
 * In build/copies, `whole` has full files, to look at their layout, and `values` many whose picture is one square, to look at their numbers.
 */
private class Taken(val who: String, val source: Source, val bright: Boolean)

private const val VALUES = 150
private const val WHOLE = 8

private fun sources(file: File) = file.readLines().drop(1).mapIndexed { n, line ->
    val (who, w, h, turn, at) = line.split('\t'); val (exposure, iso, model, bright) = line.split('\t').drop(5)
    Taken(who, Source(w.toInt(), h.toInt(), turn.toInt(), LocalTime.parse(at).atDate(LocalDate.EPOCH), true, null, null, exposure.toDouble(), iso.toInt(), n.toLong(), model), bright == "1")
}

/** Something with soft parts and, in the small pictures, some [grain]. Those of real Samsungs weigh from 25 to 64 KB, so these have to as well: one that doesn't fit is left out. */
private fun scene(w: Int, h: Int, y: Int, count: Int, grain: Int, into: IntArray) {
    for (r in 0 until count) for (x in 0 until w) {
        val u = x * 4000 / w; val v = (y + r) * 4000 / w; val s = SINES[u * 7 % 4096] * SINES[v * 5 % 4096]; val spot = if (grain > 0) (u * 31 + v * 17 xor (u * v)).mod(grain) else 0
        into[r * w + x] = 0xFF shl 24 or ((128 + 90 * s).toInt() + spot shl 16) or ((u / 16 + spot) shl 8) or (if (u / 160 + v / 160 and 1 == 0) 50 else 200)
    }
}
private val SINES = FloatArray(4096) { sin(it * Math.PI / 2048).toFloat() }

private fun draw(w: Int, h: Int, grain: Int = 0) = { s: JpegStyle -> JpegWriter.write(s, w, h) { y, count, into -> scene(w, h, y, count, grain, into) } }

fun main(args: Array<String>) {
    val all = sources(File(args[0], "sources.tsv")); val out = File(args[1]); out.deleteRecursively()
    val months = File(args[0], "months.tsv").readLines().associate { l -> l.split('\t').let { (phone, list) -> phone to list.split(' ').filter(String::isNotEmpty).map(YearMonth::parse) } }
    // Fixed, so that the same code always makes the same copies.
    val now: Instant = months.values.flatten().max().plusMonths(1).atDay(20).atStartOfDay().toInstant(ZoneOffset.UTC); val seed = 20261227L
    for (phone in Catalog.phones) {
        val random = Random(mix(seed, phone.key.hashCode().toLong())); val city = Catalog.cities.filter { it.given }.random(random)
        val id = Identity(0, city.key, phone.key, Generator.places(city.key, random))
        val dates = months[phone.written].orEmpty().shuffled(random); if (dates.isEmpty()) { println("${phone.written}: no real photos"); continue }
        // Going round the sources again gives another photo, because the month, the key and the place change.
        val made = generateSequence(0) { it + 1 }.take(VALUES * 6).zip(generateSequence { all.shuffled(random) }.flatten()).filter { (_, t) -> t.source.model != phone.written && t.source.model != phone.model }
            .map { (n, t) -> val m = dates[n % dates.size]; val s = t.source
                Taken(t.who, s.copy(taken = m.atDay(random.nextInt(1, m.lengthOfMonth() + 1)).atTime(s.taken.toLocalTime()).plusMinutes(-Faker.USUAL.toLong()), key = n.toLong()), t.bright) }
            .map { it to Faker.plan(it.source, id, DateMode.SHIFT, seed, now) }.filter { (_, f) -> f.whole && f.taken != null && f.phone == phone }.take(VALUES).toList()
        fun save(folder: String, n: Int, t: Taken, bytes: ByteArray) = File(out, "$folder/${phone.written}").apply { mkdirs() }.let { File(it, "%03d-%s.jpg".format(n, t.who)).writeBytes(bytes) }
        made.forEachIndexed { n, (t, f) -> save("values", n, t, f.file(null, null) { draw(16, 16)(it!!) }) }
        // Spread over time, because phones change how they write.
        val days = made.sortedBy { it.second.taken }; val some = (0 until minOf(WHOLE, days.size)).map { days[it * (days.size - 1) / maxOf(1, WHOLE - 1)] }.distinct()
        IntStream.range(0, some.size).parallel().forEach { n ->
            val (t, f) = some[n]; val (w, h) = Camera.small(f.phone, f.width, f.height); val mw = (f.width + 2) / 4; val mh = (f.height + 2) / 4
            val map = if (f.bright && t.bright) BrightMap(mw, mh, ByteArray(mw * mh) { (it % mw * 200 / mw).toByte() }, BrightMap.SAMSUNG_STOPS) else null
            save("whole", n, t, f.file(map, draw(w, h, 3 + n)) { draw(f.width, f.height)(it!!) })
        }
        println("${phone.written}: ${made.size} copies, ${some.size} whole")
    }
}
