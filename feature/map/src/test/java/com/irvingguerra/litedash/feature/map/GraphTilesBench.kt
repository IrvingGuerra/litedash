package com.irvingguerra.litedash.feature.map

import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Lo que cuesta armar las calles de una tesela lejana con un estado real (solo en la Mac: LITEDASH_PROBE_LDM = un .ldm,
 * PROBE_AT = «lat,lon»): líneas leídas, las que se quedan, lo que se pide de memoria y lo que tarda, del zoom 4 al 12.
 */
class GraphTilesBench {
    @Test
    fun farTiles() {
        val path = System.getenv("LITEDASH_PROBE_LDM")
        assumeTrue(path != null && File(path).isFile)
        val g = RoadGraph.open(File(path!!))!!
        val (lat, lon) = (System.getenv("PROBE_AT") ?: return).split(",").map { it.trim().toDouble() }
        val bean = java.lang.management.ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        val me = Thread.currentThread().id
        for (z in 4..12) {
            val tx = tileX(lon, z).toInt()
            val ty = tileY(lat, z).toInt()
            var lines = 0
            var major = 0
            val seen = HashSet<Int>()
            val pts = PointList()
            val line = DrawLine()
            GraphTiles.forEachCell(tileLat(ty + 1.0, z), tileLat(ty.toDouble(), z), tileLon(tx.toDouble(), z), tileLon(tx + 1.0, z), RoadGraph.FAR_CELL_DEG) { cell ->
                g.forEachListed(RoadGraph.FAR, cell) { off ->
                    if (!seen.add(off)) return@forEachListed
                    pts.clear()
                    g.readLine(RoadGraph.FAR, off, pts, line)
                    lines++
                    if (line.roadClass <= 2 || line.roadClass in 8..10) major++
                }
            }
            System.gc()
            val rt = Runtime.getRuntime()
            val before = bean.getThreadAllocatedBytes(me)
            val t0 = System.nanoTime()
            val roads = GraphTiles.roads(g, tileKey(z, tx, ty), 4096)
            val ms = (System.nanoTime() - t0) / 1_000_000
            val asked = (bean.getThreadAllocatedBytes(me) - before) / 1024
            val kept = roads.roads.sumOf { tier -> tier.sumOf { it.points.size * 4L } } / 1024
            for (mb in listOf(5L, 16L, 63L, 98L, 213L)) {
                val b0 = bean.getThreadAllocatedBytes(me)
                val small = GraphTiles.far(g, z, tx, ty, 4096, tileLat(ty + 1.03, z), tileLat(ty - 0.03, z), tileLon(tx - 0.03, z), tileLon(tx + 1.03, z), mb * 1024 * 1024)
                println("  con ${mb} MB: pedido=${(bean.getThreadAllocatedBytes(me) - b0) / 1024}K queda=${small.roads.sumOf { t -> t.sumOf { it.points.size * 4L } } / 1024}K")
            }
            println("LEJANA z=$z lineas=$lines principales=$major pedido=${asked}K queda=${kept}K ${ms}ms usado=${(rt.totalMemory() - rt.freeMemory()) / 1024 / 1024}M")
        }
        g.close()
    }
}
