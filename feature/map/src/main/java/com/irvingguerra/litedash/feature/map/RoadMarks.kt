package com.irvingguerra.litedash.feature.map

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import kotlin.math.cos

/** Una marca del camino en el mapa (p. ej. un radar): dónde está, qué es y su valor (km/h de un radar; 0 = no dice). */
class RoadMark(val lat: Double, val lon: Double, val kind: AlertKind, val value: Int = 0)

/**
 * De dónde salen las marcas que se ven en el mapa: las de la caja dada, las más cercanas a su centro primero y a lo más
 * [max]. Se llama fuera del hilo principal.
 */
fun interface RoadMarkSource {
    fun marksIn(south: Double, north: Double, west: Double, east: Double, max: Int): List<RoadMark>
}

/** La caja que se ve del mapa (solo las teselas de su zoom, sin lo lejano de la vista inclinada). */
internal class ViewBox(val south: Double, val north: Double, val west: Double, val east: Double) {
    fun inside(o: ViewBox) = south >= o.south && north <= o.north && west >= o.west && east <= o.east

    /** Agrandada [k] veces su lado por cada orilla y, si queda muy grande, recortada a [MARKS_MAX_SPAN_DEG] alrededor del centro. */
    fun grown(k: Double): ViewBox {
        val h = ((north - south) * (0.5 + k)).coerceAtMost(MARKS_MAX_SPAN_DEG / 2)
        val w = ((east - west) * (0.5 + k)).coerceAtMost(MARKS_MAX_SPAN_DEG / 2)
        val cy = (north + south) / 2
        val cx = (east + west) / 2
        return ViewBox(cy - h, cy + h, cx - w, cx + w)
    }
}

/** Lo más que se consulta de lado (grados, ~20 km): con el mapa muy alejado solo lo de alrededor del centro. */
internal const val MARKS_MAX_SPAN_DEG = 0.18

/** A lo más tantas marcas en el mapa a la vez (pantallas lentas; más, es ruido). */
const val MAX_MAP_MARKS = 40

/** Las marcas del camino de un archivo de ruta en una caja. Sin Android, para probarlo con JUnit. */
internal object RoadMarks {
    /**
     * Las marcas de [graph] de los tipos [kinds] que caen en la caja: las de cada tramo que la toca (en su punto a lo largo
     * de la forma) y las de sus cruces. Cuesta un recorrido de los tramos de la caja ([GraphTiles.forEachEdge]) y una
     * búsqueda binaria de marcas por tramo; la forma solo se lee en los tramos con una marca de las pedidas.
     */
    fun inArea(
        graph: RoadGraph, south: Double, north: Double, west: Double, east: Double, kinds: Set<AlertKind>, out: MutableList<RoadMark>,
    ) {
        if (!graph.hasMarks || kinds.isEmpty()) return
        fun inBox(lat: Double, lon: Double) = lat in south..north && lon in west..east
        val pts = PointList()
        GraphTiles.forEachEdge(graph, south, north, west, east) { h, from ->
            val to = graph.halfTarget(h)
            val e = graph.halfEdge(h)
            var shaped = false
            graph.marks(e, edge = true) { pos, type, _, value ->
                val kind = RoadAlert.kindOf(type)?.takeIf { it in kinds } ?: return@marks
                if (!shaped) {
                    // La forma va desde el origen del tramo (la posición de la marca se mide desde ahí).
                    val reversed = graph.halfReversed(h)
                    val origin = if (reversed) to else from
                    val end = if (reversed) from else to
                    pts.clear()
                    pts.add(graph.latE6(origin), graph.lonE6(origin))
                    graph.addShape(e, origin, end, false, pts)
                    shaped = true
                }
                val p = pointAlong(pts, pos / MARK_POS_MAX)
                val lat = p[0] / 1e6
                val lon = p[1] / 1e6
                if (inBox(lat, lon)) out += RoadMark(lat, lon, kind, value)
            }
        }
        // Las de los cruces: los de las celdas de la caja (están ordenados por celda).
        val cell = RoadGraph.CELL_DEG
        for (r in ((south + 90) / cell).toInt()..((north + 90) / cell).toInt()) {
            for (c in ((west + 180) / cell).toInt()..((east + 180) / cell).toInt()) {
                val (first, next) = graph.cellVertices(r * 65536 + c) ?: continue
                for (v in first until next) {
                    val lat = graph.latE6(v) / 1e6
                    val lon = graph.lonE6(v) / 1e6
                    if (!inBox(lat, lon)) continue
                    graph.marks(v, edge = false) { _, type, _, value ->
                        RoadAlert.kindOf(type)?.takeIf { it in kinds }?.let { out += RoadMark(lat, lon, it, value) }
                    }
                }
            }
        }
    }

    /**
     * Las más cercanas al centro de la caja primero, sin repetir las que caen casi en el mismo punto (dos estados que se
     * enciman, o la misma marca de ida y de vuelta), a lo más [max].
     */
    fun nearest(all: List<RoadMark>, lat: Double, lon: Double, max: Int): List<RoadMark> {
        val kx = cos(Math.toRadians(lat))
        fun d2(m: RoadMark): Double {
            val dy = m.lat - lat
            val dx = (m.lon - lon) * kx
            return dx * dx + dy * dy
        }
        val out = ArrayList<RoadMark>()
        for (m in all.sortedBy(::d2)) {
            if (out.size >= max) break
            if (out.any { it.kind == m.kind && near(it, m, kx) }) continue
            out += m
        }
        return out
    }

    private fun near(a: RoadMark, b: RoadMark, kx: Double): Boolean {
        val dy = (a.lat - b.lat) * RoadGraph.M_PER_DEG
        val dx = (a.lon - b.lon) * kx * RoadGraph.M_PER_DEG
        return dx * dx + dy * dy < SAME_MARK_M * SAME_MARK_M
    }

    /** El punto a la fracción [f] (0–1) del largo de la línea [pts], en millonésimas (lat, lon). */
    fun pointAlong(pts: PointList, f: Double): IntArray {
        val n = pts.size
        if (n == 1) return intArrayOf(pts.lat(0), pts.lon(0))
        val seg = DoubleArray(n - 1)
        var total = 0.0
        for (i in 1 until n) {
            val dy = (pts.lat(i) - pts.lat(i - 1)) / 1e6
            val dx = (pts.lon(i) - pts.lon(i - 1)) / 1e6 * cos(Math.toRadians(pts.lat(i) / 1e6))
            seg[i - 1] = kotlin.math.sqrt(dx * dx + dy * dy)
            total += seg[i - 1]
        }
        var left = f.coerceIn(0.0, 1.0) * total
        for (i in 1 until n) {
            val s = seg[i - 1]
            if (left <= s || i == n - 1) {
                val t = if (s > 0) (left / s).coerceIn(0.0, 1.0) else 0.0
                return intArrayOf(
                    (pts.lat(i - 1) + (pts.lat(i) - pts.lat(i - 1)) * t).toInt(),
                    (pts.lon(i - 1) + (pts.lon(i) - pts.lon(i - 1)) * t).toInt(),
                )
            }
            left -= s
        }
        return intArrayOf(pts.lat(n - 1), pts.lon(n - 1))
    }

    /** La posición de una marca a lo largo de su tramo: 0 = su origen, esto = su final. */
    private const val MARK_POS_MAX = 65535.0

    /** Dos marcas iguales a menos de esto (m) son la misma. */
    private const val SAME_MARK_M = 12.0
}

/** El azul de los letreros de servicio (radar, caseta), el mismo en la guía y en el mapa. */
val ROAD_SIGN_BLUE = Color(0xFF1F5FAD)

/** El letrero del radar de lado [w] con su esquina en (0, 0): cuadro azul redondeado y la cámara (cuerpo, visera y lente). */
fun DrawScope.cameraSign(w: Float) {
    drawRoundRect(ROAD_SIGN_BLUE, cornerRadius = CornerRadius(w * 0.16f), size = Size(w, w))
    drawRoundRect(Color.White, Offset(w * 0.2f, w * 0.34f), Size(w * 0.6f, w * 0.38f), CornerRadius(w * 0.06f))
    drawRect(Color.White, Offset(w * 0.38f, w * 0.26f), Size(w * 0.24f, w * 0.1f))
    drawCircle(ROAD_SIGN_BLUE, w * 0.12f, Offset(w * 0.5f, w * 0.53f))
    drawCircle(Color.White, w * 0.06f, Offset(w * 0.5f, w * 0.53f))
}
