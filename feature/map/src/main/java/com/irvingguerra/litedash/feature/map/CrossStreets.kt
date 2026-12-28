package com.irvingguerra.litedash.feature.map

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * Una calle que vas a cruzar: su [name] (ya abreviado), el cruce ([lat], [lon]) y dónde va su globito ([labelLat],
 * [labelLon], unos metros sobre esa calle), a [aheadM] metros de ti siguiendo tu calle.
 */
class CrossStreet(
    val name: String, val lat: Double, val lon: Double, val labelLat: Double, val labelLon: Double, val aheadM: Double,
)

/**
 * De dónde salen las calles que vas a cruzar: las de adelante de ([lat], [lon]) yendo hacia [headingDeg], hasta [reachM]
 * metros. Se llama fuera del hilo principal; vacía si ahí no hay calles bajadas.
 */
fun interface CrossStreetSource {
    fun crossingsAt(lat: Double, lon: Double, headingDeg: Float, reachM: Double): List<CrossStreet>
}

/**
 * Las calles que cruzas adelante de ([lat], [lon]) en [graph]: se busca el tramo donde vas ([roadMatch]) y se avanza de
 * cruce en cruce por tu calle (la del mismo nombre o, si no hay, la que sigue más derecho) hasta [reachM]. En cada cruce,
 * cada tramo que sale de lado con otro nombre es una calle que cruzas; el que sigue casi derecho con otro nombre es tu
 * misma calle que cambia de nombre y no cuenta. Una por nombre (la más cercana), a lo más [MAX_CROSSINGS].
 */
internal fun crossingsAhead(graph: RoadGraph, lat: Double, lon: Double, headingDeg: Float, reachM: Double): List<CrossStreet> {
    val snap = roadMatch(graph, lat, lon, headingDeg) ?: return emptyList()
    val forward = angleBetween(snap.bearing, headingDeg) <= 90f
    var edge = snap.edge
    var at = if (forward) snap.to else snap.from
    var ahead = if (forward) graph.lengthM(edge) - snap.alongM else snap.alongM
    val mine = graph.nameRef(edge)
    val named = mine >= 0 && graph.text(mine).isNotBlank()
    val found = LinkedHashMap<String, CrossStreet>()
    val seen = HashSet<Int>()
    val pts = PointList()
    // Hacia dónde llegas al primer cruce: el último pedazo de tu tramo (con curva, no es el rumbo de donde vas).
    val start = if (forward) snap.from else snap.to
    pts.add(graph.latE6(start), graph.lonE6(start))
    graph.addShape(edge, start, at, graph.halfReversed(snap.half) == forward, pts)
    var travel = bearingOf(pts.lat(pts.size - 2), pts.lon(pts.size - 2), pts.lat(pts.size - 1), pts.lon(pts.size - 1))
    var steps = 0
    while (ahead <= reachM && steps++ < MAX_STEPS && seen.add(at)) {
        // [travel] = hacia dónde llegas al cruce (el último pedazo del tramo por el que vienes).
        var next = -1
        var nextScore = Float.MAX_VALUE
        var nextTarget = -1
        var nextReversed = false
        for (h in graph.firstHalf(at) until graph.firstHalf(at + 1)) {
            val e = graph.halfEdge(h)
            if (e == edge) continue
            val t = graph.halfTarget(h)
            pts.clear()
            pts.add(graph.latE6(at), graph.lonE6(at))
            graph.addShape(e, at, t, graph.halfReversed(h), pts)
            if (pts.size < 2) continue
            val out = bearingOf(pts.lat(0), pts.lon(0), pts.lat(1), pts.lon(1))
            val turn = signedTurn(travel, out)
            val ref = graph.nameRef(e)
            // Tu calle solo si tiene nombre (todas las sin nombre comparten el texto vacío) y sin vueltas en U.
            val sameStreet = named && ref == mine && abs(turn) < SAME_MAX_TURN
            // Seguir: tu misma calle primero; si no, la más derecha (< MAX_STRAIGHT°).
            val score = if (sameStreet) abs(turn) - 1000f else abs(turn)
            if ((sameStreet || abs(turn) < MAX_STRAIGHT) && score < nextScore) {
                next = e; nextScore = score; nextTarget = t; nextReversed = graph.halfReversed(h)
            }
            if ((named && ref == mine) || abs(turn) < MIN_CROSS || abs(turn) > 180f - MIN_CROSS || ahead < MIN_AHEAD_M) continue
            val name = graph.name(e).trim()
            if (name.isEmpty()) continue
            val shown = abbreviate(name)
            if (found.containsKey(shown)) continue
            val vLat = graph.latE6(at) / 1e6
            val vLon = graph.lonE6(at) / 1e6
            val (la, lo) = offset(vLat, vLon, out, LABEL_OFFSET_M)
            found[shown] = CrossStreet(shown, vLat, vLon, la, lo, ahead)
        }
        if (next < 0) break
        pts.clear()
        pts.add(graph.latE6(at), graph.lonE6(at))
        graph.addShape(next, at, nextTarget, nextReversed, pts)
        val n = pts.size
        if (n >= 2) travel = bearingOf(pts.lat(n - 2), pts.lon(n - 2), pts.lat(n - 1), pts.lon(n - 1))
        ahead += graph.lengthM(next)
        edge = next
        at = nextTarget
    }
    return found.values.sortedBy { it.aheadM }.take(MAX_CROSSINGS)
}

/**
 * Las que siguen adelante: las nuevas ([found]) más las de antes ([old]) que la búsqueda no volvió a ver pero cuyo cruce
 * sigue adelante de ([lat], [lon]) hacia [headingDeg] (más de [PASSED_M] y a menos de [KEEP_SIDE_M] de lado) y se vieron
 * hace menos de [KEEP_MS]: así un rumbo que baila un poco no las quita antes de llegar. [seenAt] = cuándo se vio cada
 * nombre por última vez (se actualiza aquí).
 */
internal fun keepCrossings(
    found: List<CrossStreet>, old: List<CrossStreet>, lat: Double, lon: Double, headingDeg: Float, now: Long,
    seenAt: MutableMap<String, Long>,
): List<CrossStreet> {
    for (c in found) seenAt[c.name] = now
    val kx = cos(Math.toRadians(lat)) * RoadGraph.M_PER_DEG
    val r = Math.toRadians(headingDeg.toDouble())
    val out = ArrayList(found)
    for (o in old) {
        if (found.any { it.name == o.name }) continue
        if (now - (seenAt[o.name] ?: 0L) > KEEP_MS) continue
        val dx = (o.lon - lon) * kx
        val dy = (o.lat - lat) * RoadGraph.M_PER_DEG
        val forward = dx * sin(r) + dy * cos(r)
        val side = abs(dx * cos(r) - dy * sin(r))
        if (forward < PASSED_M || side > KEEP_SIDE_M) continue
        out += CrossStreet(o.name, o.lat, o.lon, o.labelLat, o.labelLon, forward)
    }
    seenAt.keys.retainAll(out.map { it.name }.toSet())
    return out.sortedBy { it.aheadM }.take(MAX_CROSSINGS)
}

/** Hasta dónde se buscan: unos 12 s a tu velocidad, entre 150 y 260 m (una o dos cuadras en ciudad, más en carretera). */
fun crossReach(kmh: Float?): Double = ((kmh ?: 0f) / 3.6 * 12.0).coerceIn(150.0, 260.0)

/**
 * Los prefijos (y sufijos en inglés) más comunes, cortos para que el globito quepa: «Avenida Juárez» → «Av. Juárez»,
 * «Main Street» → «Main St». Solo al principio o al final; lo demás tal cual.
 */
internal fun abbreviate(name: String): String {
    for ((long, short) in PREFIXES) {
        if (name.length > long.length && name.regionMatches(0, long, 0, long.length, ignoreCase = true)) {
            return short + name.substring(long.length)
        }
    }
    for ((long, short) in SUFFIXES) {
        if (name.length > long.length && name.regionMatches(name.length - long.length, long, 0, long.length, ignoreCase = true)) {
            return name.substring(0, name.length - long.length) + short
        }
    }
    return name
}

private val PREFIXES = listOf(
    "Avenida " to "Av. ", "Calzada " to "Calz. ", "Boulevard " to "Blvd. ", "Bulevar " to "Blvr. ", "Carretera " to "Carr. ",
    "Carrera " to "Cra. ", "Diagonal " to "Dg. ", "Transversal " to "Tv. ", "Calle " to "C. ", "Rua " to "R. ",
    "Avenue " to "Ave ",
)

private val SUFFIXES = listOf(
    " Street" to " St", " Avenue" to " Ave", " Road" to " Rd", " Boulevard" to " Blvd", " Drive" to " Dr", " Lane" to " Ln",
    " Straße" to " Str.", "straße" to "str.",
)

/** Grados entre dos rumbos (0–180). */
private fun angleBetween(a: Float, b: Float): Float {
    var d = abs(a - b) % 360f
    if (d > 180f) d = 360f - d
    return d
}

/** Cuánto gira (−180..180, positivo a la derecha) para ir de [from] a [to]. */
private fun signedTurn(from: Float, to: Float): Float = ((to - from) % 360f + 540f) % 360f - 180f

/** Rumbo (grados desde el norte) del punto a al b, en millonésimas de grado. */
private fun bearingOf(aLat: Int, aLon: Int, bLat: Int, bLon: Int): Float {
    val dy = (bLat - aLat).toDouble()
    val dx = (bLon - aLon) * cos(Math.toRadians(aLat / 1e6))
    return ((Math.toDegrees(atan2(dx, dy)) + 360.0) % 360.0).toFloat()
}

/** El punto a [m] metros de ([lat], [lon]) hacia [deg]. */
private fun offset(lat: Double, lon: Double, deg: Float, m: Double): Pair<Double, Double> {
    val r = Math.toRadians(deg.toDouble())
    val kx = cos(Math.toRadians(lat)) * RoadGraph.M_PER_DEG
    return (lat + m * cos(r) / RoadGraph.M_PER_DEG) to (lon + m * sin(r) / kx)
}

/** Cuántas calles a la vez (como Google Maps: unas pocas, las de adelante). */
internal const val MAX_CROSSINGS = 4

/** Cuántos cruces se recorren a lo más (ciudad densa: ~10 por cada 150 m). */
private const val MAX_STEPS = 40

/** Lo menos que gira una calle para contar como cruce (menos = tu calle que sigue con otro nombre). */
private const val MIN_CROSS = 30f

/** Lo más que se desvía tu calle para seguirla sin su nombre (una curva o una bifurcación suave). */
private const val MAX_STRAIGHT = 45f

/** Un cruce a menos de esto ya lo estás pasando: no se anuncia. */
private const val MIN_AHEAD_M = 6.0

/** A cuántos metros del cruce, sobre la calle que cruzas, va el globito. */
private const val LABEL_OFFSET_M = 18.0

/** Lo más que gira tu misma calle para seguirla (más = vuelta en U de un camellón). */
private const val SAME_MAX_TURN = 120f

/** Una calle ya cruzada: su cruce quedó a menos de esto adelante (o atrás). */
private const val PASSED_M = 3.0

/** Un cruce de antes sigue si queda a menos de esto de tu rumbo (una curva lo mueve de lado). */
private const val KEEP_SIDE_M = 45.0

/** Una calle de antes que la búsqueda ya no ve se queda a lo más este rato. */
private const val KEEP_MS = 12_000L
