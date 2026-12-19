package com.irvingguerra.litedash.feature.map

import android.content.Context
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.util.Locale
import kotlin.math.roundToInt

/**
 * La ruta de HERE Routing API v8, con el tráfico de este momento (los minutos que da ya lo cuentan, y rodea lo cerrado),
 * los límites de velocidad y los letreros de las salidas. Solo con tu clave de API ([HereMaps]) e internet: un pedido al
 * pedir la ruta o al recalcular (quien llama espera ≥ [OnlineRoute.RECALC_GAP_MS] entre recálculos), la misma ruta pedida
 * dos veces a la vez sale una sola vez y las últimas quedan en memoria [CACHE_MS] (poco: el tráfico cambia). Con los
 * tiempos de la ruta en línea ([OnlineRoute.fetchWithin]). Si falla, quien llama sigue con lo de siempre.
 */
object HereRoute {
    private const val ENDPOINT = "https://router.hereapi.com/v8/routes"
    private const val USER_AGENT = "LiteDash (+https://litedash.dev)"
    private const val CACHE_SIZE = 2
    private const val CACHE_MS = 3 * 60_000L
    private const val WAIT_MS = 16_000L

    private class Entry(val atMs: Long, val route: Route)

    private val cache = object : LinkedHashMap<String, Entry>(CACHE_SIZE, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>) = size > CACHE_SIZE
    }
    private val inFlight = SharedCalls<Route>()

    /** Suelta las rutas guardadas (Android pide memoria o cambió la clave). */
    fun clearCache() = synchronized(cache) { cache.clear() }

    /**
     * La ruta en auto de ([fromLat], [fromLon]) a ([toLat], [toLon]) saliendo ahora, sin curvas suavizadas aún. Con
     * [headingDeg] (al recalcular andando) arranca hacia donde vas. null = sin clave, sin red, la clave no sirve, HERE no
     * encontró camino o la respuesta es demasiado grande. Bloqueante: fuera del hilo principal.
     */
    fun route(context: Context, fromLat: Double, fromLon: Double, toLat: Double, toLon: Double, headingDeg: Float?): Route? {
        val apiKey = HereMaps.apiKey ?: return null
        if (!OnlineRoute.hasInternet(context)) return null
        val key = routeKey(fromLat, fromLon, toLat, toLon, headingDeg)
        val now = SystemClock.elapsedRealtime()
        synchronized(cache) { cache[key]?.let { if (now - it.atMs in 0 until CACHE_MS) return it.route } }
        return inFlight.run(key, WAIT_MS) {
            val url = hereRouteUrl(apiKey, fromLat, fromLon, toLat, toLon, headingDeg)
            OnlineRoute.fetchWithin(context, { url }, USER_AGENT)?.let(::parseHere)?.also {
                // Una ruta enorme no se guarda (ocupa megas), como en la ruta en línea.
                if (it.pointCount <= MAX_CACHED_POINTS) synchronized(cache) { cache[key] = Entry(SystemClock.elapsedRealtime(), it) }
            }
        }
    }

    private const val MAX_CACHED_POINTS = 30_000
}

/**
 * El pedido a HERE Routing API v8: en auto, la más rápida saliendo ahora (sin `departureTime` HERE usa la hora de este
 * momento y su tráfico), con la línea, las vueltas con sus calles, los totales y el límite de velocidad por tramo. Con
 * [headingDeg], el rumbo con el que se sale (`course`).
 */
internal fun hereRouteUrl(apiKey: String, fromLat: Double, fromLon: Double, toLat: Double, toLon: Double, headingDeg: Float?): String = buildString {
    append("https://router.hereapi.com/v8/routes?transportMode=car&routingMode=fast")
    append(String.format(Locale.ROOT, "&origin=%.6f,%.6f", fromLat, fromLon))
    headingDeg?.takeUnless { it.isNaN() }?.let { append(";course=").append((((it % 360f) + 360f) % 360f).roundToInt() % 360) }
    append(String.format(Locale.ROOT, "&destination=%.6f,%.6f", toLat, toLon))
    append("&return=polyline,turnByTurnActions,summary&spans=speedLimit")
    append("&apiKey=").append(apiKey)
}

private const val FLEX_CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

/**
 * Decodifica una línea en el formato Flexible Polyline de HERE (github.com/heremaps/flexible-polyline): pares lat, lon en
 * millonésimas de grado. La altura, si viene, se salta. null = no es una línea válida (versión desconocida, letras de más).
 */
internal fun decodeFlexiblePolyline(text: String): IntArray? {
    var i = 0
    // Un número sin signo: 5 bits por letra, de menos a más; el sexto bit dice si sigue. -1 = se acabó o letra rara.
    fun next(): Long {
        var result = 0L
        var shift = 0
        while (true) {
            if (i >= text.length || shift > 60) return -1
            val v = FLEX_CHARS.indexOf(text[i++])
            if (v < 0) return -1
            result = result or ((v and 0x1F).toLong() shl shift)
            if (v and 0x20 == 0) return result
            shift += 5
        }
    }
    fun signed(v: Long) = if (v and 1L != 0L) (v shr 1).inv() else v shr 1
    if (next() != 1L) return null
    val header = next()
    if (header < 0) return null
    val precision = (header and 0xF).toInt()
    val third = ((header shr 4) and 0x7).toInt() != 0
    // A millonésimas: con 5 decimales (lo usual) se multiplica por 10; con más de 6, se divide.
    var up = 1L
    var down = 1L
    if (precision <= 6) repeat(6 - precision) { up *= 10 } else repeat(precision - 6) { down *= 10 }
    val out = IntList((text.length / 2).coerceAtLeast(16))
    var lat = 0L
    var lon = 0L
    while (i < text.length) {
        val dLat = next()
        val dLon = next()
        if (dLat < 0 || dLon < 0) return null
        if (third && next() < 0) return null
        lat += signed(dLat)
        lon += signed(dLon)
        out.add((lat * up / down).toInt())
        out.add((lon * up / down).toInt())
    }
    return IntArray(out.size) { out[it] }
}

/** Una vuelta de HERE ya con su lugar en la línea completa de la ruta. */
private class HereAction(val json: JSONObject, val offset: Int) {
    val kind: String = json.optString("action")
    val lengthM: Double = json.optDouble("length", 0.0)
    val seconds: Double = json.optDouble("duration", 0.0)
}

/**
 * Convierte la respuesta de HERE Routing API v8 (`return=polyline,turnByTurnActions,summary`, `spans=speedLimit`) en una
 * [Route] marcada [Route.online]: los puntos de todos sus tramos seguidos (con transbordador viene en varios), metros y
 * segundos por punto (los de cada vuelta repartidos por lo que mide; el total, el de HERE con tráfico), las vueltas con el
 * tipo más parecido ([hereType]) y el límite de velocidad. null si no es la respuesta esperada o no hay ruta.
 */
internal fun parseHere(json: String): Route? {
    val sections = try {
        JSONObject(json).optJSONArray("routes")?.optJSONObject(0)?.optJSONArray("sections")
    } catch (_: JSONException) {
        null
    } ?: return null
    if (sections.length() == 0) return null
    val line = IntList(1024)
    val actions = ArrayList<HereAction>()
    // Dónde cambia el límite (índice en la línea completa) y a cuánto (km/h, 0 = no se sabe).
    val limitAt = ArrayList<Int>()
    val limitKmh = ArrayList<Int>()
    var distance = 0.0
    var duration = 0.0
    for (s in 0 until sections.length()) {
        val section = sections.optJSONObject(s) ?: return null
        val shape = decodeFlexiblePolyline(section.optString("polyline")) ?: return null
        if (shape.size < 2) return null
        // El primer punto de un tramo es el último del anterior: no se repite.
        val skip = if (line.size >= 2 && line[line.size - 2] == shape[0] && line[line.size - 1] == shape[1]) 1 else 0
        val base = line.size / 2 - skip
        for (i in skip * 2 until shape.size) line.add(shape[i])
        val last = shape.size / 2 - 1
        val summary = section.optJSONObject("summary") ?: return null
        distance += summary.optDouble("length", Double.NaN)
        duration += summary.optDouble("duration", Double.NaN)
        section.optJSONArray("turnByTurnActions")?.let { list ->
            for (k in 0 until list.length()) {
                val a = list.optJSONObject(k) ?: continue
                actions += HereAction(a, base + a.optInt("offset", 0).coerceIn(0, last))
            }
        }
        section.optJSONArray("spans")?.let { spans ->
            for (k in 0 until spans.length()) {
                val span = spans.optJSONObject(k) ?: continue
                limitAt += base + span.optInt("offset", 0).coerceIn(0, last)
                limitKmh += hereLimit(span.optDouble("speedLimit", Double.NaN))
            }
        }
    }
    val whole = IntArray(line.size) { line[it] }
    val total = whole.size / 2
    if (total < 2 || distance.isNaN() || duration.isNaN() || distance <= 0.0) return null
    // De un tramo al siguiente (subir al transbordador) solo queda la salida del primero y la llegada del último.
    val steps = actions.filterIndexed { k, a ->
        (a.kind != "depart" || k == 0) && (a.kind != "arrive" || k == actions.size - 1)
    }
    if (steps.size < 2 || steps.first().kind != "depart" || steps.last().kind != "arrive") return null
    // Dónde empieza cada vuelta en la línea, siempre hacia adelante.
    val starts = IntArray(steps.size)
    for (k in steps.indices) starts[k] = when (k) {
        0 -> 0
        steps.size - 1 -> total - 1
        else -> steps[k].offset.coerceIn(starts[k - 1], total - 1)
    }
    // Los metros de camino en la línea completa: de ahí salen los metros de cada cambio de límite.
    val wholeM = DoubleArray(total)
    for (i in 1 until total) wholeM[i] = wholeM[i - 1] + flatMeters(whole, i - 1, i)
    val scale = if (wholeM[total - 1] > 0) distance / wholeM[total - 1] else 1.0
    val limits = if (limitKmh.none { it > 0 }) SpeedLimits.NONE else
        SpeedLimits.of(DoubleArray(limitAt.size) { wholeM[limitAt[it]] * scale }, IntArray(limitKmh.size) { limitKmh[it] })
    // El rumbo al entrar y al salir de cada glorieta, con la línea completa (antes de quitarle puntos).
    val maneuvers = hereManeuvers(steps, starts, whole)
    // Sin los puntos que casi no se mueven, como en la ruta en línea: menos memoria aquí, al suavizar y al dibujar.
    val points = thinned(whole, starts, HERE_THIN_METERS)
    val n = points.size / 2
    if (n < 2) return null
    val atM = DoubleArray(n)
    for (i in 1 until n) atM[i] = atM[i - 1] + flatMeters(points, i - 1, i)
    if (atM[n - 1] > 0) for (i in 0 until n) atM[i] *= distance / atM[n - 1]
    // Los segundos: cada vuelta a su paso (calles lentas y rápidas, y lo que va lento por el tráfico), y el total el de HERE.
    val atS = DoubleArray(n)
    for (k in steps.indices) {
        val from = starts[k]
        val to = if (k + 1 < steps.size) starts[k + 1] else n - 1
        val stepM = atM[to] - atM[from]
        for (i in from + 1..to) atS[i] = atS[i - 1] + if (stepM > 0) steps[k].seconds * (atM[i] - atM[i - 1]) / stepM else 0.0
    }
    if (atS[n - 1] > 0) for (i in 0 until n) atS[i] *= duration / atS[n - 1]
    else for (i in 0 until n) atS[i] = duration * atM[i] / atM[n - 1].coerceAtLeast(1.0)
    val byName = HashMap<String, Double>()
    for (step in steps) {
        val name = hereRoad(step.json)
        if (name.isNotEmpty()) byName[name] = (byName[name] ?: 0.0) + step.lengthM
    }
    val placed = maneuvers.map { m -> m.at(starts[m.point], atM[starts[m.point]]) }
    // Lo que HERE movió el destino para llegar a una calle (lo que queda a pie).
    val walk = sections.optJSONObject(sections.length() - 1)?.optJSONObject("arrival")?.optJSONObject("place")?.let { place ->
        val on = place.optJSONObject("location")
        val asked = place.optJSONObject("originalLocation")
        if (on == null || asked == null) null
        else distanceKm(asked.optDouble("lat"), asked.optDouble("lng"), on.optDouble("lat"), on.optDouble("lng")) * 1000.0
    }?.takeUnless { it.isNaN() } ?: 0.0
    return Route(points, distance, duration, byName.maxByOrNull { it.value }?.key.orEmpty(), placed, atM, atS, online = true, limits = limits, here = true)
        .walking(walk, moved = false)
}

/** Entre dos puntos seguidos de la ruta de HERE, al menos esto (m); los de las vueltas se quedan siempre. */
private const val HERE_THIN_METERS = 3.0

/**
 * Las vueltas de [steps] (la primera es la salida y la última la llegada). Su [Maneuver.point] es aquí el índice de su
 * paso en [steps] (quien llama lo cambia por su punto en la ruta ya sin los puntos de más); [starts] = dónde está cada
 * paso en [line], la línea completa.
 */
private fun hereManeuvers(steps: List<HereAction>, starts: IntArray, line: IntArray): List<Maneuver> {
    val out = ArrayList<Maneuver>()
    var k = 0
    while (k < steps.size) {
        val step = steps[k]
        val a = step.json
        val at = k
        var type = when (k) {
            0 -> ManeuverType.DEPART
            steps.size - 1 -> ManeuverType.ARRIVE
            else -> hereType(step.kind, a.optString("direction"), a.optString("severity"))
        }
        var angle = 0f
        var road = if (type == ManeuverType.ARRIVE) "" else hereRoad(a)
        var exit = 0
        if (k in 1 until steps.size - 1 && (step.kind == "roundaboutEnter" || step.kind == "roundaboutExit")) {
            // Una sola vuelta por glorieta, donde se entra: la salida (su número y su calle) viene en `roundaboutExit`.
            var end = k
            while (end < steps.size - 1 && steps[end].kind != "roundaboutExit" && (end == k || steps[end].kind == "roundaboutPass")) end++
            val leaving = steps[end].takeIf { it.kind == "roundaboutExit" }
            type = ManeuverType.ROUNDABOUT
            if (leaving == null) {
                // La ruta termina dentro de la glorieta (o HERE no dijo por dónde se sale).
                exit = if (steps[end].kind == "arrive") Maneuver.EXIT_INSIDE else 0
            } else {
                exit = leaving.json.optInt("exit", 0).coerceAtLeast(0)
                road = hereRoad(leaving.json)
                angle = turnBetween(line, starts[k], starts[end])
                k = end
            }
        } else if (type != null && type != ManeuverType.DEPART && type != ManeuverType.ARRIVE) {
            // El ángulo de HERE (+ a la derecha) si va hacia el mismo lado que el tipo de vuelta; si no, el del tipo, que es
            // el que se dice en voz alta.
            val usual = HERE_ANGLES[type] ?: 0f
            val told = a.optDouble("turnAngle").takeUnless { it.isNaN() }?.toFloat()?.coerceIn(-180f, 180f)
            angle = if (told != null && (usual == 0f || told * usual > 0f)) told else usual
        }
        k++
        if (type == null) continue
        // Si dos vueltas caen en el mismo punto, se queda la primera (la que dice qué hacer ahí).
        if (out.isNotEmpty() && starts[out.last().point] == starts[at] && type != ManeuverType.ARRIVE) continue
        val ramp = step.kind == "exit" || step.kind == "ramp" || step.kind == "enterHighway" || step.kind == "keep"
        out += Maneuver(type, angle, road, at, 0.0, exit, sign = if (ramp) hereSign(a) else null)
    }
    return out
}

/**
 * El tipo de vuelta de una acción de HERE ([kind] = `action`; [direction] = left, right o middle; [severity] = light,
 * quite o heavy); null = no se dice nada ahí: seguir por la misma calle o autopista y lo de dentro de una glorieta (la
 * glorieta se arma aparte, en [hereManeuvers]).
 */
internal fun hereType(kind: String, direction: String, severity: String): ManeuverType? {
    val left = direction == "left"
    val right = direction == "right"
    return when (kind) {
        "depart" -> ManeuverType.DEPART
        "arrive" -> ManeuverType.ARRIVE
        "uTurn" -> ManeuverType.UTURN
        "turn" -> when {
            left -> when (severity) { "light" -> ManeuverType.SLIGHT_LEFT; "heavy" -> ManeuverType.SHARP_LEFT; else -> ManeuverType.LEFT }
            right -> when (severity) { "light" -> ManeuverType.SLIGHT_RIGHT; "heavy" -> ManeuverType.SHARP_RIGHT; else -> ManeuverType.RIGHT }
            else -> ManeuverType.STRAIGHT
        }
        // Bifurcaciones, salidas y entradas de autopista: se toma un lado, sin dar vuelta.
        "keep", "exit", "ramp", "enterHighway" -> when {
            left -> ManeuverType.SLIGHT_LEFT
            right -> ManeuverType.SLIGHT_RIGHT
            else -> ManeuverType.STRAIGHT
        }
        "roundaboutEnter", "roundaboutExit" -> ManeuverType.ROUNDABOUT
        // continue, continueHighway, roundaboutPass y los que se agreguen (HERE avisa que la lista puede crecer).
        else -> null
    }
}

/** La flecha de cada tipo cuando HERE no manda `turnAngle` (grados, + a la derecha). */
private val HERE_ANGLES = mapOf(
    ManeuverType.UTURN to 180f, ManeuverType.SHARP_RIGHT to 135f, ManeuverType.RIGHT to 90f, ManeuverType.SLIGHT_RIGHT to 35f,
    ManeuverType.SLIGHT_LEFT to -35f, ManeuverType.LEFT to -90f, ManeuverType.SHARP_LEFT to -135f,
)

/** Cuánto se gira (grados, + a la derecha) del rumbo con que se llega al punto [from] de [line] al rumbo con que se sale de [to]. */
private fun turnBetween(line: IntArray, from: Int, to: Int): Float {
    val n = line.size / 2
    var before = from
    while (before > 0 && flatMeters(line, before, from) < TURN_REACH_M) before--
    var after = to
    while (after < n - 1 && flatMeters(line, to, after) < TURN_REACH_M) after++
    if (before == from || after == to) return 0f
    return shortTurn(bearing(line, before, from).toFloat(), bearing(line, to, after).toFloat())
}

/** Para el rumbo de entrada y de salida de una glorieta se mira esto (m) antes y después. */
private const val TURN_REACH_M = 12.0

/** El límite de HERE (m/s) en km/h; 0 = no viene, o es de una vía sin límite. */
internal fun hereLimit(metersPerSecond: Double): Int {
    if (metersPerSecond.isNaN() || metersPerSecond <= 0.0) return 0
    return (metersPerSecond * 3.6).roundToInt().takeIf { it in 1..200 } ?: 0
}

/**
 * La calle a la que se entra con la acción [a] (`nextRoad`; en la salida, que no trae, la calle donde estás,
 * `currentRoad`): su nombre o, sin nombre, su número de carretera; "" sin ninguno.
 */
private fun hereRoad(a: JSONObject): String {
    for (key in HERE_ROADS) {
        val road = a.optJSONObject(key) ?: continue
        val name = hereText(road.opt("name")).ifEmpty { hereText(road.opt("number")) }
        if (name.isNotEmpty()) return name
    }
    return ""
}

private val HERE_ROADS = arrayOf("nextRoad", "currentRoad")

/**
 * El letrero de una salida de HERE: el número de la salida (`exitSign.number`), la carretera a la que lleva (el primer
 * `routeNumber` de `signpost.labels`, o el número de `nextRoad`) y hacia dónde (el primer `name` del letrero, o
 * `nextRoad.toward`).
 */
internal fun hereSign(a: JSONObject): ExitSign? {
    val number = hereText(a.optJSONObject("exitSign")?.opt("number"))
    var ref = ""
    var to = ""
    a.optJSONObject("signpost")?.optJSONArray("labels")?.let { labels ->
        for (i in 0 until labels.length()) {
            val label = labels.optJSONObject(i) ?: continue
            if (ref.isEmpty()) ref = hereText(label.opt("routeNumber"))
            if (to.isEmpty()) to = hereText(label.opt("name"))
        }
    }
    val next = a.optJSONObject("nextRoad")
    if (ref.isEmpty()) ref = hereText(next?.opt("number"))
    if (to.isEmpty()) to = hereText(next?.opt("toward"))
    return ExitSign(number, ref, to).takeUnless { it.empty }
}

/** El texto de un dato de HERE, que viene suelto, como `{"value": …}` o como lista de esos (se toma el primero); "" sin él. */
private fun hereText(value: Any?): String = when (value) {
    is String -> value.trim()
    is JSONObject -> value.optString("value").trim()
    is JSONArray -> if (value.length() > 0) hereText(value.opt(0)) else ""
    else -> ""
}
