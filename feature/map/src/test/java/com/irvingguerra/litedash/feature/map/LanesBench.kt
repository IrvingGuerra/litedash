package com.irvingguerra.litedash.feature.map

import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Los carriles de rutas reales (solo en la Mac: LITEDASH_PROBE_LDM = un .ldm; PROBE_ROUTES = «lat,lon,lat,lon;…»):
 * imprime cada vuelta con sus carriles (· = no sirve, ▲ = sirve; M mapa, G deducido) y su letrero, y cuántas vueltas
 * traen carriles en 300 rutas al azar.
 */
class LanesBench {
    @Test
    fun probe() {
        val path = System.getenv("LITEDASH_PROBE_LDM") ?: return
        assumeTrue(File(path).isFile)
        val g = RoadGraph.open(File(path))!!
        val router = Router(g).also { it.leftHand = leftHandRegion(File(path).nameWithoutExtension) }
        fun show(r: Route) {
            for (m in r.maneuvers) {
                val l = m.lanes
                val row = l?.let { (0 until it.count).joinToString("") { i -> if (it.isGood(i)) "▲" else "·" } + " " + it.source.name[0] }
                val sign = m.sign?.let { " [${it.number}|${it.ref}|${it.to}]" } ?: ""
                println("  ${m.atM.toInt()} m ${m.type} ${m.road} ${row ?: ""}$sign")
            }
        }
        System.getenv("PROBE_FIND")?.let { q ->
            val idx = SearchIndex.open(File(path.removeSuffix(".ldm") + ".srch"))!!
            idx.search(q, null, null, 3).forEach { println("LUGAR ${it.name} ${it.lat} ${it.lon}") }
        }
        System.getenv("PROBE_ROUTES")?.split(";")?.forEach { q ->
            val (a, b, c, d) = q.split(",").map { it.trim().toDouble() }
            val r = router.route(a, b, c, d).getOrNull() ?: return@forEach println("SIN RUTA $q")
            println("RUTA $q ${r.distanceM.toInt()} m")
            show(r)
            // Para el GPS simulado: un punto cada ~12 m con su rumbo y los carriles de ahí.
            System.getenv("PROBE_TRACE")?.let { out ->
                val sb = StringBuilder()
                var next = 0.0
                for (i in 0 until r.points.size / 2 - 1) {
                    val m = r.atM[i]
                    if (m < next) continue
                    next = m + 12
                    sb.append("${r.points[2 * i] / 1e6} ${r.points[2 * i + 1] / 1e6} ${m.toInt()} ${r.lanes.at(m)}\n")
                }
                File(out).writeText(sb.toString())
            }
        }
        val rnd = java.util.Random(3)
        var turns = 0
        var withLanes = 0
        // Con lugares o rutas pedidos no se sortean rutas (en un estado grande casi ninguna cabe en 30 km).
        if (System.getenv("PROBE_FIND") != null || System.getenv("PROBE_ROUTES") != null) return
        var fromMap = 0
        var signs = 0
        var routes = 0
        while (routes < 300) {
            val v = rnd.nextInt(g.vertexCount)
            val w = rnd.nextInt(g.vertexCount)
            val r = router.route(g.latE6(v) / 1e6, g.lonE6(v) / 1e6, g.latE6(w) / 1e6, g.lonE6(w) / 1e6).getOrNull() ?: continue
            if (r.distanceM > 30_000) continue
            routes++
            for (m in r.maneuvers) {
                if (m.type == ManeuverType.DEPART || m.type == ManeuverType.ARRIVE || m.type == ManeuverType.ROUNDABOUT) continue
                turns++
                if (m.lanes != null) withLanes++
                if (m.lanes?.source == LaneSource.MAP) fromMap++
                if (m.sign != null) signs++
            }
        }
        println("VUELTAS $turns, con carriles $withLanes (${100 * withLanes / maxOf(turns, 1)} %), del mapa $fromMap, letreros $signs")
    }
}
