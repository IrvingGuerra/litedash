package com.irvingguerra.litedash.feature.map

import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import kotlin.math.atan2
import kotlin.math.cos

/**
 * Las calles que cruzan contra un estado real (solo en la Mac: LITEDASH_PROBE_LDM = un .ldm; PROBE_CROSS = «lat,lon,rumbo;…»
 * a imprimir). Además recorre tramos con nombre al azar y mide cuánto tarda cada consulta y cuántas calles salen.
 */
class CrossStreetsBench {
    @Test
    fun probe() {
        val path = System.getenv("LITEDASH_PROBE_LDM") ?: return
        assumeTrue(File(path).isFile)
        val g = RoadGraph.open(File(path))!!
        System.getenv("PROBE_CROSS")?.split(";")?.forEach { q ->
            val (lat, lon, h) = q.split(",").map { it.trim().toDouble() }
            val c = crossingsAhead(g, lat, lon, h.toFloat(), 260.0)
            println("CRUCES $q: ${c.map { "${it.name}@${it.aheadM.toInt()}" }}")
        }
        val rnd = java.util.Random(7)
        var n = 0; var found = 0; var empty = 0; var worst = 0L; var total = 0L
        val pl = PointList()
        repeat(4000) {
            if (n >= 500) return@repeat
            val h = rnd.nextInt(g.halfCount)
            val e = g.halfEdge(h)
            if (g.name(e).isBlank() || g.lengthM(e) < 40) return@repeat
            val from = g.halfOrigin(h); val to = g.halfTarget(h)
            pl.clear(); pl.add(g.latE6(from), g.lonE6(from)); g.addShape(e, from, to, g.halfReversed(h), pl)
            if (pl.size < 2) return@repeat
            val la = (pl.lat(0) + pl.lat(1)) / 2e6; val lo = (pl.lon(0) + pl.lon(1)) / 2e6
            val dy = (pl.lat(1) - pl.lat(0)).toDouble(); val dx = (pl.lon(1) - pl.lon(0)) * cos(Math.toRadians(la))
            val brg = ((Math.toDegrees(atan2(dx, dy)) + 360) % 360).toFloat()
            val t0 = System.nanoTime()
            val c = crossingsAhead(g, la, lo, brg, 260.0)
            val dt = System.nanoTime() - t0
            if (n > 20) { total += dt; if (dt > worst) worst = dt }
            n++; found += c.size; if (c.isEmpty()) empty++
        }
        println("BANCO: $n consultas, ${"%.2f".format(found.toDouble() / n)} calles por consulta, $empty vacías, media ${"%.3f".format(total / 1e6 / (n - 21))} ms, peor ${"%.2f".format(worst / 1e6)} ms")
        g.close()
    }
}
