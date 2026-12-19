package com.irvingguerra.litedash.feature.map

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * Los nombres de las calles del mapa minimalista, como en Waze: derechos aunque el mapa esté inclinado, sobre el tramo
 * recto más largo de cada calle, sin encimarse. Sin Android, para probarlo con JUnit.
 */

/**
 * Dónde puede ir el nombre de una calle: su tramo recto más largo, de ([x0], [y0]) a ([x1], [y1]) en coordenadas de
 * tesela del zoom del mapa. [width] = lo que mide el texto en pantalla (px).
 */
class LabelRun(val name: String, val tier: RoadTier, val x0: Double, val y0: Double, val x1: Double, val y1: Double, val width: Float)

/** Un nombre ya acomodado: centro en pantalla, giro (grados, siempre legible) y lo que mide. Se reusa cuadro a cuadro. */
class PlacedLabel internal constructor() {
    var name = ""
        private set
    var x = 0f
        private set
    var y = 0f
        private set
    var degrees = 0f
        private set
    var width = 0f
        private set

    internal fun set(name: String, x: Float, y: Float, degrees: Float, width: Float) {
        this.name = name; this.x = x; this.y = y; this.degrees = degrees; this.width = width
    }
}

/** Lleva un punto en teselas del zoom del mapa a la pantalla, en `out` (x, y); false = detrás de la cámara. */
fun interface ScreenPoint {
    fun toScreen(x: Double, y: Double, out: FloatArray): Boolean
}

/**
 * Los tramos de [tiles] (tesela origen → sus nombres) donde caben los nombres, en el zoom [z] con teselas de [tilePx]
 * en pantalla ([dp] = px por dp). [measure] = lo que mide un texto (px). Un tramo por calle de cada tesela: el más largo.
 */
fun labelRuns(tiles: Map<Long, TileNames>, z: Int, tilePx: Float, dp: Float, measure: (String) -> Float): List<LabelRun> {
    val out = ArrayList<LabelRun>()
    for ((origin, names) in tiles) {
        // De unidades de la tesela origen a teselas del zoom del mapa.
        val scale = Math.pow(2.0, (z - keyZ(origin)).toDouble())
        val ox = keyX(origin) * scale
        val oy = keyY(origin) * scale
        val unit = scale / names.extent
        for (road in names.roads) {
            val width = measure(road.name)
            val best = longestStraight(road.shape) ?: continue
            val (a, b) = best
            val pts = road.shape.points
            val x0 = ox + pts[a * 2] * unit
            val y0 = oy + pts[a * 2 + 1] * unit
            val x1 = ox + pts[b * 2] * unit
            val y1 = oy + pts[b * 2 + 1] * unit
            // Que quepa el texto con aire; lo que no, ni se intenta.
            if (hypot(x1 - x0, y1 - y0) * tilePx < width + LABEL_PAD * 2 * dp) continue
            out += LabelRun(road.name, road.tier, x0, y0, x1, y1, width)
        }
    }
    // Las grandes primero; entre iguales, las de tramo más largo.
    out.sortWith(compareBy<LabelRun> { it.tier.ordinal }.thenByDescending { hypot(it.x1 - it.x0, it.y1 - it.y0) })
    return out
}

/**
 * El tramo casi recto más largo de [shape] (índices del primer y último punto): se alarga mientras la dirección no se
 * aparte más de [MAX_BEND] grados de la del primer pedazo. null si no tiene ni un pedazo.
 */
internal fun longestStraight(shape: Shape): Pair<Int, Int>? {
    val p = shape.points
    var best: Pair<Int, Int>? = null
    var bestLength = 0.0
    val bend = MAX_BEND * PI / 180
    for (part in shape.parts.indices) {
        val start = shape.parts[part]
        val end = (if (part + 1 < shape.parts.size) shape.parts[part + 1] else p.size / 2) - 1
        var i = start
        while (i < end) {
            // Un pedazo de largo cero no tiene dirección: se salta.
            if (p[i * 2 + 2] == p[i * 2] && p[i * 2 + 3] == p[i * 2 + 1]) {
                i++
                continue
            }
            val dir = atan2((p[i * 2 + 3] - p[i * 2 + 1]).toDouble(), (p[i * 2 + 2] - p[i * 2]).toDouble())
            var j = i + 1
            while (j < end) {
                if (p[j * 2 + 2] == p[j * 2] && p[j * 2 + 3] == p[j * 2 + 1]) {
                    j++
                    continue
                }
                val next = atan2((p[j * 2 + 3] - p[j * 2 + 1]).toDouble(), (p[j * 2 + 2] - p[j * 2]).toDouble())
                if (abs(angleBetween(dir, next)) > bend) break
                j++
            }
            val length = hypot((p[j * 2] - p[i * 2]).toDouble(), (p[j * 2 + 1] - p[i * 2 + 1]).toDouble())
            if (length > bestLength) {
                bestLength = length
                best = i to j
            }
            i = j
        }
    }
    return best
}

/** Diferencia de dos ángulos (radianes) entre −π y π. */
private fun angleBetween(a: Double, b: Double): Double {
    var d = b - a
    while (d > PI) d -= 2 * PI
    while (d < -PI) d += 2 * PI
    return d
}

/**
 * Dónde van los nombres en pantalla: a lo más [max], sin encimarse ni repetir uno cerca de otro igual. Se reusa cuadro
 * a cuadro: los nombres, sus cajas y los puntos viven aquí ([placed] = lo último que se acomodó).
 */
class LabelLayout(private val max: Int) {
    private val pool = Array(max) { PlacedLabel() }
    private val boxes = FloatArray(4 * max)
    private val a = FloatArray(3)
    private val b = FloatArray(3)
    private val shown = ArrayList<PlacedLabel>(max)
    val placed: List<PlacedLabel> get() = shown

    /**
     * Acomoda los nombres de [runs] en una vista de [width] × [height] px (nada arriba de [top]: el cielo del mapa
     * inclinado). [screen] lleva un punto en teselas del zoom del mapa a la pantalla; [textHeight] = alto del texto y
     * [dp] = px por dp.
     */
    fun place(runs: List<LabelRun>, width: Float, height: Float, top: Float, textHeight: Float, dp: Float, screen: ScreenPoint) {
        shown.clear()
        for (i in runs.indices) {
            val run = runs[i]
            if (shown.size >= max) break
            if (!screen.toScreen(run.x0, run.y0, a) || !screen.toScreen(run.x1, run.y1, b)) continue
            val dx = b[0] - a[0]
            val dy = b[1] - a[1]
            val length = sqrt(dx * dx + dy * dy)
            // Inclinado, lo lejano se achica: si ya no cabe ahí, no va.
            if (length < run.width + LABEL_PAD * 2 * dp) continue
            val cx = (a[0] + b[0]) / 2
            val cy = (a[1] + b[1]) / 2
            var degrees = (atan2(dy, dx) * 180 / PI).toFloat()
            // Siempre de izquierda a derecha (nunca de cabeza).
            if (degrees > 90f) degrees -= 180f else if (degrees < -90f) degrees += 180f
            // El rectángulo girado, en su caja derecha (con poco aire: las calles van juntas).
            val r = degrees * PI / 180
            val c = abs(cos(r)).toFloat()
            val s = abs(kotlin.math.sin(r)).toFloat()
            val halfW = (run.width * c + textHeight * s) / 2 + LABEL_GAP * dp
            val halfH = (run.width * s + textHeight * c) / 2 + LABEL_GAP * dp
            val l = cx - halfW
            val t = cy - halfH
            val rt = cx + halfW
            val bt = cy + halfH
            // Completo o nada: un nombre cortado por la orilla se ve roto.
            if (l < 0f || rt > width || t < top || bt > height) continue
            if (overlaps(l, t, rt, bt) || repeatsNear(run.name, cx, cy, dp)) continue
            val n = shown.size
            boxes[n * 4] = l; boxes[n * 4 + 1] = t; boxes[n * 4 + 2] = rt; boxes[n * 4 + 3] = bt
            shown += pool[n].also { it.set(run.name, cx, cy, degrees, run.width) }
        }
    }

    /** ¿La caja toca la de algún nombre ya acomodado? (Para lo que se escribe después: los nombres sueltos.) */
    fun covers(l: Float, t: Float, r: Float, b: Float): Boolean = overlaps(l, t, r, b)

    private fun overlaps(l: Float, t: Float, r: Float, b: Float): Boolean {
        for (i in shown.indices) {
            val o = i * 4
            if (boxes[o] < r && l < boxes[o + 2] && boxes[o + 1] < b && t < boxes[o + 3]) return true
        }
        return false
    }

    private fun repeatsNear(name: String, x: Float, y: Float, dp: Float): Boolean {
        for (i in shown.indices) {
            val p = shown[i]
            if (p.name == name && hypot(p.x - x, p.y - y) < SAME_NAME_GAP * dp) return true
        }
        return false
    }
}

/**
 * Un nombre suelto listo para acomodarse: qué dice, qué es, desde qué zoom va ([rank]), dónde (en teselas del zoom del
 * mapa) y lo que mide en pantalla (px).
 */
class PointRun(val text: String, val kind: PointKind, val rank: Float, val x: Double, val y: Double, val width: Float)

/**
 * Los nombres sueltos de [tiles] (tesela origen → los suyos) en teselas del zoom [z], por orden de importancia: los
 * lugares, luego los sitios (los que se ven desde más lejos primero) y al final los números de casa. [measure] = lo que
 * mide un texto de un tipo (px).
 */
fun pointRuns(tiles: Map<Long, TilePoints>, z: Int, measure: (String, PointKind) -> Float): List<PointRun> {
    val out = ArrayList<PointRun>()
    for ((origin, tile) in tiles) {
        val scale = Math.pow(2.0, (z - keyZ(origin)).toDouble())
        val ox = keyX(origin) * scale
        val oy = keyY(origin) * scale
        val unit = scale / tile.extent
        for (p in tile.points) out += PointRun(p.text, p.kind, p.rank, ox + p.x * unit, oy + p.y * unit, measure(p.text, p.kind))
    }
    // Entre iguales, por nombre y lugar: que el orden no dependa de qué tesela llegó primero (si no, brincarían).
    out.sortWith(compareBy<PointRun> { it.kind.ordinal }.thenBy { it.rank }.thenBy { it.text }.thenBy { it.x }.thenBy { it.y })
    return out
}

/** Un nombre suelto ya acomodado: el centro de su texto en pantalla, lo que mide y dónde va su punto (los sitios). */
class PlacedPoint internal constructor() {
    var text = ""
        private set
    var kind = PointKind.POI
        private set
    var x = 0f
        private set
    var y = 0f
        private set
    var width = 0f
        private set
    var dotX = 0f
        private set
    var dotY = 0f
        private set

    internal fun set(text: String, kind: PointKind, x: Float, y: Float, width: Float, dotX: Float, dotY: Float) {
        this.text = text; this.kind = kind; this.x = x; this.y = y; this.width = width; this.dotX = dotX; this.dotY = dotY
    }
}

/**
 * Dónde van los nombres sueltos (lugares, sitios, números de casa): siempre derechos, sin encimarse entre ellos ni con
 * los nombres de las calles, y solo desde su zoom. Un sitio lleva su punto y el nombre arriba; lo demás, centrado en su
 * lugar. Se reusa cuadro a cuadro ([placed] = lo último que se acomodó). Sin Android, para probarlo con JUnit.
 */
class PointLayout(private val max: Int) {
    private val pool = Array(max) { PlacedPoint() }
    private val boxes = FloatArray(4 * max)
    private val at = FloatArray(3)
    private val shown = ArrayList<PlacedPoint>(max)
    private val count = IntArray(PointKind.entries.size)
    val placed: List<PlacedPoint> get() = shown

    /**
     * Acomoda [runs] (ya en orden de importancia) en una vista de [width] × [height] px, sin nada arriba de [top]. [zoom]
     * = el del mapa, con fracción; [heights] = el alto del texto de cada tipo ([PointKind]); [roads] = los nombres de
     * calles ya puestos; [screen] lleva un punto en teselas del zoom del mapa a la pantalla y [dp] = px por dp.
     */
    fun place(runs: List<PointRun>, roads: LabelLayout, zoom: Float, width: Float, height: Float, top: Float, heights: FloatArray, dp: Float, screen: ScreenPoint) {
        shown.clear()
        count.fill(0)
        for (i in runs.indices) {
            if (shown.size >= max) break
            val run = runs[i]
            val k = run.kind.ordinal
            if (count[k] >= POINT_MOST[k]) continue
            // Los números de casa, solo muy de cerca; lo demás, desde su zoom (con medio nivel de gracia).
            if (run.kind == PointKind.HOUSE) {
                if (zoom < HOUSE_ZOOM) continue
            } else if (run.rank > zoom + RANK_SLACK) continue
            if (!screen.toScreen(run.x, run.y, at)) continue
            val h = heights[k]
            val cx = at[0]
            // El nombre de un sitio va arriba de su punto.
            val cy = if (run.kind == PointKind.POI) at[1] - POINT_DOT * dp - POINT_LIFT * dp - h / 2 else at[1]
            val gap = POINT_GAP * dp
            val l = cx - run.width / 2 - gap
            val r = cx + run.width / 2 + gap
            val t = cy - h / 2 - gap
            val b = (if (run.kind == PointKind.POI) at[1] + POINT_DOT * dp else cy + h / 2) + gap
            if (l < 0f || r > width || t < top || b > height) continue
            if (roads.covers(l, t, r, b) || overlaps(l, t, r, b)) continue
            val n = shown.size
            boxes[n * 4] = l; boxes[n * 4 + 1] = t; boxes[n * 4 + 2] = r; boxes[n * 4 + 3] = b
            shown += pool[n].also { it.set(run.text, run.kind, cx, cy, run.width, at[0], at[1]) }
            count[k]++
        }
    }

    private fun overlaps(l: Float, t: Float, r: Float, b: Float): Boolean {
        for (i in shown.indices) {
            val o = i * 4
            if (boxes[o] < r && l < boxes[o + 2] && boxes[o + 1] < b && t < boxes[o + 3]) return true
        }
        return false
    }
}

/**
 * La calle donde estás: la de [names] (de la tesela origen [origin]) más cerca de ([lat], [lon]), si está a menos de
 * [MAX_STREET_METERS]. null si no hay ninguna tan cerca.
 */
fun nearestStreet(origin: Long, names: TileNames, lat: Double, lon: Double): String? {
    val z = keyZ(origin)
    // Tu posición en unidades de la tesela.
    val px = (tileX(lon, z) - keyX(origin)) * names.extent
    val py = (tileY(lat, z) - keyY(origin)) * names.extent
    val metersPerUnit = EQUATOR_METERS * cos(Math.toRadians(lat)) / (1 shl z) / names.extent
    var best: String? = null
    var bestDistance = MAX_STREET_METERS / metersPerUnit
    for (road in names.roads) {
        val p = road.shape.points
        val parts = road.shape.parts
        for (part in parts.indices) {
            val start = parts[part]
            val end = (if (part + 1 < parts.size) parts[part + 1] else p.size / 2) - 1
            for (i in start until end) {
                val d = segmentDistance(px, py, p[i * 2].toDouble(), p[i * 2 + 1].toDouble(), p[i * 2 + 2].toDouble(), p[i * 2 + 3].toDouble())
                if (d < bestDistance) {
                    bestDistance = d
                    best = road.name
                }
            }
        }
    }
    return best
}

/** Distancia del punto ([px], [py]) al segmento de ([ax], [ay]) a ([bx], [by]). */
private fun segmentDistance(px: Double, py: Double, ax: Double, ay: Double, bx: Double, by: Double): Double {
    val vx = bx - ax
    val vy = by - ay
    val length = vx * vx + vy * vy
    val t = if (length == 0.0) 0.0 else (((px - ax) * vx + (py - ay) * vy) / length).coerceIn(0.0, 1.0)
    return hypot(px - (ax + t * vx), py - (ay + t * vy))
}

/** Lo que más se dobla un tramo para llevar nombre (grados). */
private const val MAX_BEND = 18.0

/** Aire a cada lado del texto sobre su tramo (dp). */
private const val LABEL_PAD = 8f

/** Aire entre dos nombres (dp). */
private const val LABEL_GAP = 3f

/** Dos nombres iguales no van más cerca que esto (dp). */
private const val SAME_NAME_GAP = 160f

/** Más lejos que esto de cualquier calle con nombre, no se dice en cuál estás. */
private const val MAX_STREET_METERS = 30.0

/** El radio del punto de un sitio, lo que sube su nombre sobre él y el aire alrededor de cada nombre suelto (dp). */
const val POINT_DOT = 2.5f
private const val POINT_LIFT = 2f
private const val POINT_GAP = 3f

/** Desde qué zoom del mapa se ven los números de casa, y cuánto antes de su zoom se deja ver lo demás. */
private const val HOUSE_ZOOM = 17.6f
private const val RANK_SLACK = 0.5f

/** A lo más tantos a la vez de cada tipo ([PointKind]: lugares, sitios, números de casa). */
private val POINT_MOST = intArrayOf(6, 36, 60)
