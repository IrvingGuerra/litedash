package com.irvingguerra.litedash.feature.map

import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Medición de la ruta entre regiones con archivos reales (solo en la Mac de desarrollo; sin las variables se salta).
 * LITEDASH_LONG_DIR = carpeta con los `.ldm`; LITEDASH_LONG_PAIRS = archivo con renglones
 * «región-salida carreteras región-destino lat lon lat lon». Imprime tiempo, distancia, horas y las vueltas de las costuras.
 */
class LongRouterBench {
    @Test
    fun benchmark() {
        val dir = System.getenv("LITEDASH_LONG_DIR")?.let(::File)
        val pairs = System.getenv("LITEDASH_LONG_PAIRS")?.let(::File)
        assumeTrue(dir != null && pairs != null && dir.isDirectory && pairs.isFile)
        val graphs = HashMap<String, Router>()
        fun router(name: String) = graphs.getOrPut(name) { Router(RoadGraph.open(File(dir, "$name.ldm"))!!) }
        for (line in pairs!!.readLines()) {
            val p = line.trim().split(Regex("\\s+"))
            if (p.size < 7 || line.startsWith("#")) continue
            val long = LongRouter(router(p[0]), router(p[1]), router(p[2]))
            val (a, b, c, d) = p.subList(3, 7).map { it.toDouble() }
            long.route(a, b, c, d)
            val t = System.nanoTime()
            val r = long.route(a, b, c, d)
            val ms = (System.nanoTime() - t) / 1e6
            r.fold(
                {
                    println("LARGA ${p[0]} -> ${p[2]} : ${"%.0f".format(ms)} ms ${"%.1f".format(it.distanceM / 1000)} km ${"%.2f".format(it.seconds / 3600)} h por ${it.mainRoad} puntos=${it.pointCount} vueltas=${it.maneuvers.size} alertas=${it.alerts.size}")
                    var back = 0
                    for (i in 1 until it.pointCount) if (it.atM[i] < it.atM[i - 1]) back++
                    println("   metros que retroceden=$back, último atM=${"%.0f".format(it.atM.last())}, último atS=${"%.0f".format(it.atS.last())}, vueltas en U=${it.maneuvers.count { m -> m.type == ManeuverType.UTURN }}")
                    it.maneuvers.forEachIndexed { i, m ->
                        if (m.type == ManeuverType.UTURN) println("   EN U: " + it.maneuvers.subList(maxOf(0, i - 2), minOf(it.maneuvers.size, i + 3)).joinToString(" | ") { x -> "${x.type} ${x.road} @${"%.2f".format(x.atM / 1000)} ${"%.0f".format(x.angle)}° ${it.points[2 * x.point] / 1e6},${it.points[2 * x.point + 1] / 1e6}" })
                    }
                    println("   " + it.maneuvers.take(6).joinToString(" | ") { m -> "${m.type} ${m.road} @${"%.1f".format(m.atM / 1000)}" })
                    println("   … " + it.maneuvers.takeLast(6).joinToString(" | ") { m -> "${m.type} ${m.road} @${"%.1f".format(m.atM / 1000)}" })
                },
                { println("LARGA ${p[0]} -> ${p[2]} : ${"%.0f".format(ms)} ms ERROR ${it.message}") },
            )
        }
    }
}
