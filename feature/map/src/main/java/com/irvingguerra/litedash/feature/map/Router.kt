package com.irvingguerra.litedash.feature.map

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sqrt

/**
 * Una ruta: sus puntos (pares lat, lon en millonésimas de grado, del punto de salida al de llegada), lo que mide, lo que
 * se tarda (sin tráfico) y la calle por donde va la mayor parte ([mainRoad], "" si no tiene nombre). [online] = vino del
 * servidor de rutas ([OnlineRoute]), no de las calles bajadas.
 */
class Route(
    val points: IntArray, val distanceM: Double, val seconds: Double, val mainRoad: String,
    /** Las vueltas en orden (la primera es la salida y la última la llegada). */
    val maneuvers: List<Maneuver> = emptyList(),
    /** Por punto: metros y segundos desde la salida (para el avance y la llegada). */
    val atM: DoubleArray = DoubleArray(0),
    val atS: DoubleArray = DoubleArray(0),
    val online: Boolean = false,
    /** Metros en línea recta de donde termina la ruta al destino (lo que queda a pie: zona peatonal, lejos de la calle). */
    val walkM: Double = 0.0,
    /** ¿El último tramo es a pie? El destino queda lejos de la calle ([WALK_REST_M]) o no se entra en auto a la más cercana. */
    val walkRest: Boolean = false,
    /** El límite de velocidad a lo largo de la ruta (de las calles bajadas; la ruta en línea no lo trae). */
    val limits: SpeedLimits = SpeedLimits.NONE,
    /** Lo que hay en el camino (altos, topes, radares, casetas), en orden; de las calles bajadas con marcas. */
    val alerts: List<RoadAlert> = emptyList(),
    /** Cuántos carriles hay a lo largo de la ruta (de las calles bajadas; para pintarlos en la vista Auto). */
    val lanes: RouteLanes = RouteLanes.NONE,
) {
    val pointCount get() = points.size / 2

    /** La misma ruta terminando a [m] metros del destino; [moved] = no termina en la calle más cercana a él. */
    internal fun walking(m: Double, moved: Boolean) =
        Route(points, distanceM, seconds, mainRoad, maneuvers, atM, atS, online, m, moved || m >= WALK_REST_M, limits, alerts, lanes)

    /** El rumbo con que sale la ruta (grados desde el norte; null si no se mueve): orienta el mapa antes de la primera lectura del GPS. */
    val startBearing: Float? get() {
        for (j in 1 until pointCount) if (flatMeters(points, 0, j) > 5.0) return bearing(points, 0, j).toFloat()
        return null
    }
}

/** Qué hay en el camino: alto, tope (o reductor), radar de velocidad o caseta de cobro. */
enum class AlertKind { STOP, BUMP, CAMERA, TOLL }

/** Algo en el camino a [atM] metros de la salida de la ruta; [value] = la velocidad del radar (km/h, 0 = no dice). */
data class RoadAlert(val atM: Double, val kind: AlertKind, val value: Int = 0) {
    companion object {
        /** El tipo de marca del LDM1 que se avisa (los semáforos, ceda el paso y salidas no). */
        fun kindOf(type: Int): AlertKind? = when (type) {
            2 -> AlertKind.STOP
            4 -> AlertKind.BUMP
            5 -> AlertKind.CAMERA
            6, 8 -> AlertKind.TOLL
            else -> null
        }
    }
}

/** El sentido de una marca de tramo (bits 6–7 del tipo): 1 = en el de su forma, 2 = al revés. */
private const val SENSE_FORWARD = 1
private const val SENSE_BACKWARD = 2

/** La posición de una marca en su tramo va de 0 a esto. */
private const val MARK_POS_MAX = 65535.0

/** Lo que una marca puede pasarse del final de su parte de la ruta (redondeos): se pega al final. */
private const val MARK_SLACK_M = 2.0

/**
 * El límite de velocidad (km/h; 0 = la calle no lo dice) a lo largo de una ruta: desde [startsM] metros vale [kmh] hasta
 * el siguiente cambio. Sin cambios repetidos.
 */
class SpeedLimits private constructor(private val startsM: DoubleArray, private val kmh: IntArray) {
    /** El límite a [m] metros de la salida (0 = no se sabe). */
    fun at(m: Double): Int {
        if (kmh.isEmpty()) return 0
        var lo = 0
        var hi = startsM.size - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) / 2
            if (startsM[mid] <= m) lo = mid else hi = mid - 1
        }
        return kmh[lo]
    }

    val known: Boolean get() = kmh.any { it > 0 }

    /** Lo mismo con las distancias multiplicadas por [k] (la ruta con las esquinas redondeadas es un poco más corta). */
    internal fun scaled(k: Double) = if (kmh.isEmpty() || k == 1.0) this else SpeedLimits(DoubleArray(startsM.size) { startsM[it] * k }, kmh)

    /** Estos límites y, desde [atM] metros, los de [next] (una ruta detrás de otra). */
    internal fun then(next: SpeedLimits, atM: Double): SpeedLimits =
        of((if (kmh.isEmpty()) doubleArrayOf(0.0) else startsM) + (if (next.kmh.isEmpty()) doubleArrayOf(atM) else DoubleArray(next.startsM.size) { next.startsM[it] + atM }),
            (if (kmh.isEmpty()) intArrayOf(0) else kmh) + (if (next.kmh.isEmpty()) intArrayOf(0) else next.kmh))

    companion object {
        val NONE = SpeedLimits(DoubleArray(0), IntArray(0))

        /** Junta los tramos seguidos con el mismo límite. */
        fun of(startsM: DoubleArray, kmh: IntArray): SpeedLimits {
            val s = ArrayList<Double>()
            val k = ArrayList<Int>()
            for (i in kmh.indices) if (k.isEmpty() || k.last() != kmh[i]) {
                s += if (k.isEmpty()) 0.0 else startsM[i]
                k += kmh[i]
            }
            return if (k.none { it > 0 }) NONE else SpeedLimits(s.toDoubleArray(), k.toIntArray())
        }
    }
}

/** Desde cuántos metros entre el final de la ruta y el destino la guía dice que el resto es a pie. */
private const val WALK_REST_M = 80.0

/** Por qué no salió una ruta. [TOO_BIG] = no cabe en la memoria de esta pantalla (un estado muy grande o un viaje muy largo). */
enum class RouteError { FROM_OFF_ROAD, TO_OFF_ROAD, NO_PATH, TOO_BIG }

/**
 * Busca la ruta más rápida por las calles de [graph] (A*: el tiempo de cada tramo por su clase y velocidad máxima; respeta
 * sentidos y vueltas prohibidas u obligatorias; sin vueltas en U en los cruces; al salir, la vuelta en U para ir contra tu
 * rumbo cuesta [UTURN_S]). Una búsqueda a la vez: llamar desde un solo hilo, fuera del principal.
 *
 * Vueltas guardadas (A6 de la auditoría 1.5.15): en un cruce con vueltas prohibidas u obligatorias, a dónde se puede
 * seguir depende del tramo por el que se llegó. Ahí la etiqueta no es del cruce sino de la **media arista de llegada**
 * (en [turnLabels]): llegar más barato por un tramo con «solo derecho» ya no tapa otra llegada más cara que sí deja dar
 * la vuelta que la ruta necesita. En los demás cruces (casi todos) una etiqueta por cruce, como siempre. Un «estado» de
 * la búsqueda es el cruce (≥ 0) o, en esos cruces, `-(media arista + 1)`.
 *
 * Memoria ([Labels]): en estados chicos (≤ [DENSE_MAX] cruces, todo México) una lista por cruce, ~16 B cada uno (Edomex:
 * ~10 MB); en los grandes (California: ~2.9 millones) solo lo que la búsqueda toca, que crece sobre la marcha y se suelta
 * al terminar. Si no cabe en la memoria de la app, la ruta dice [RouteError.TOO_BIG] en vez de tumbarla.
 */
class Router internal constructor(
    internal val graph: RoadGraph, dense: Boolean, sparseStart: Int,
    /** Solo pruebas: false = la tabla nunca se pasa a la lista (para probar que crezca muchas veces). */
    switchToDense: Boolean = true,
) {
    constructor(graph: RoadGraph) : this(graph, denseFits(graph.vertexCount), SPARSE_START)

    /** ¿Se maneja por la izquierda? Lo pone quien lo crea con [leftHandRegion]; se suma [RoadGraph.leftHand], hoy siempre false. */
    var leftHand = false

    private val room = Room()
    private val labels = Labels(graph.vertexCount, dense, sparseStart, switchToDense, room)
    /** Las llegadas a cruces con vueltas guardadas, por media arista (pocas: siempre tabla, nunca lista). */
    private val turnLabels = Labels(graph.halfCount, false, TURN_START, false, room)
    private val heap = Heap(room)

    /** Cuántos cruces tocó la última búsqueda y su memoria en bytes (para medir en las pruebas). */
    internal var touched = 0
        private set
    internal var touchedBytes = 0L
        private set

    /**
     * La ruta de ([fromLat], [fromLon]) a ([toLat], [toLon]), o por qué no la hay. Con [headingDeg] (tu rumbo al ir
     * manejando, grados desde el norte), salir en sentido contrario cuesta una vuelta en U ([UTURN_S]): al recalcular,
     * la ruta no arranca «para atrás» si hay cómo rodear.
     */
    fun route(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double, headingDeg: Float? = null): Result<Route> = try {
        var a = graph.snap(fromLat, fromLon) ?: throw RouteException(RouteError.FROM_OFF_ROAD)
        var b = graph.snap(toLat, toLon) ?: throw RouteException(RouteError.TO_OFF_ROAD)
        val nearestB = b.edge
        // Un punto pegado a una isla (calles sin salida para autos: un fraccionamiento cuyas entradas son privadas) no
        // tiene camino: se pega a la calle más cercana (≤ [ISLAND_SNAP_M]) fuera de ella. Si los dos están en la misma
        // isla se quedan; si cada uno en la suya, solo se mueve el de la más chica.
        val islandA = island(a)
        val islandB = island(b)
        if (islandA == null || b.edge !in islandA) {
            val moveA = islandA != null && (islandB == null || islandA.size <= islandB.size)
            if (moveA) a = graph.snap(fromLat, fromLon, ISLAND_SNAP_M, islandA) ?: a
            else if (islandB != null) b = graph.snap(toLat, toLon, ISLAND_SNAP_M, islandB) ?: b
        }
        var found = search(a, b, headingDeg)
        // Sin camino porque el destino (o la salida) cayó en un tramo al que no se entra en auto (un callejón de salida de
        // un estacionamiento, una calle peatonal de un solo sentido): se pega a la calle más cercana (≤ [ISLAND_SNAP_M])
        // fuera de ese rincón y el último tramo es a pie ([Route.walkM]). Bellas Artes en la CDMX, un punto de Neza.
        val skipA = HashSet<Int>()
        val skipB = HashSet<Int>()
        var tries = 0
        while (found == null && tries++ < RESNAP_TRIES) {
            // Si los dos parecen encerrados (una red chica), se mueve el del rincón más chico.
            val stuckB = trapped(b, forward = false)
            val stuckA = trapped(a, forward = true)
            if (stuckB != null && (stuckA == null || stuckB.size <= stuckA.size)) {
                skipB += stuckB
                b = graph.snap(toLat, toLon, ISLAND_SNAP_M, skipB) ?: break
            } else if (stuckA != null) {
                skipA += stuckA
                a = graph.snap(fromLat, fromLon, ISLAND_SNAP_M, skipA) ?: break
            } else {
                break
            }
            found = search(a, b, headingDeg)
        }
        found?.let { Result.success(it.walking(b.offM, b.edge != nearestB)) } ?: Result.failure(RouteException(RouteError.NO_PATH))
    } catch (e: RouteException) {
        Result.failure(e)
    } catch (_: OutOfMemoryError) {
        // La red de seguridad: si la cuenta de [Room.need] se quedó corta, sin ruta pero sin tumbar la app.
        Result.failure(RouteException(RouteError.TOO_BIG))
    } catch (_: RuntimeException) {
        // Un archivo dañado por dentro (pasó la revisión de la cabecera): sin ruta, sin tumbar la app.
        Result.failure(RouteException(RouteError.NO_PATH))
    }

    /**
     * La ruta entre dos puntos ya pegados a sus calles, tal cual (sin moverlos de islas ni rincones): para los tramos de
     * un viaje entre regiones ([LongRouter]), que empiezan o terminan justo en un cruce.
     */
    internal fun between(a: Snap, b: Snap, headingDeg: Float? = null): Result<Route> = try {
        shaped = true
        // El mismo punto (la salida o el destino están justo en el cruce): un tramo de cero metros, sin buscar.
        (if (a.edge == b.edge && a.from == b.from && a.alongM == b.alongM) still(a) else search(a, b, headingDeg))
            ?.let { Result.success(it) } ?: Result.failure(RouteException(RouteError.NO_PATH))
    } catch (e: RouteException) {
        Result.failure(e)
    } catch (_: OutOfMemoryError) {
        Result.failure(RouteException(RouteError.TOO_BIG))
    } catch (_: RuntimeException) {
        Result.failure(RouteException(RouteError.NO_PATH))
    } finally {
        shaped = false
    }

    /** ¿La ruta dentro de un mismo tramo lleva sus puntos de forma? Solo para [between]: [route] sigue como siempre. */
    private var shaped = false

    /** La ruta que no se mueve del punto [a]. */
    private fun still(a: Snap): Route {
        val name = graph.name(a.edge)
        val p = intArrayOf(e6(a.lat), e6(a.lon), e6(a.lat), e6(a.lon))
        return Route(
            p, 0.0, 0.0, name, listOf(Maneuver(ManeuverType.DEPART, 0f, name, 0, 0.0), Maneuver(ManeuverType.ARRIVE, 0f, "", 1, 0.0)),
            DoubleArray(2), DoubleArray(2), limits = SpeedLimits.of(doubleArrayOf(0.0), intArrayOf(graph.maxKmh(a.edge))),
        )
    }

    /**
     * Dónde pegar ([lat], [lon]) para salir a la red: fuera de su isla si cayó en una y, si [stuck] (desde ahí no se
     * llegó a nada), fuera del rincón sin salida ([forward]) o sin entrada. [skip] junta los tramos ya descartados.
     * null = no hay calle cerca o ya no queda a dónde moverlo.
     */
    internal fun anchor(lat: Double, lon: Double, forward: Boolean, stuck: Snap?, skip: MutableSet<Int>): Snap? {
        if (stuck == null) {
            val s = graph.snap(lat, lon) ?: return null
            val around = island(s) ?: return s
            return graph.snap(lat, lon, ISLAND_SNAP_M, around) ?: s
        }
        skip += trapped(stuck, forward) ?: return null
        return graph.snap(lat, lon, ISLAND_SNAP_M, skip)
    }

    /**
     * Los tramos de la isla donde cayó [s]: lo que se alcanza desde sus dos cruces (sin ver el sentido) si son a lo más
     * [ISLAND_MAX] cruces; null = se conecta con el resto.
     */
    private fun island(s: Snap): Set<Int>? {
        val seen = hashSetOf(s.from, s.to)
        val queue = ArrayDeque(seen)
        val edges = HashSet<Int>()
        while (queue.isNotEmpty()) {
            val v = queue.removeFirst()
            for (h in graph.firstHalf(v) until graph.firstHalf(v + 1)) {
                edges += graph.halfEdge(h)
                val t = graph.halfTarget(h)
                if (seen.add(t)) {
                    if (seen.size > ISLAND_MAX) return null
                    queue += t
                }
            }
        }
        return edges
    }

    /**
     * Los tramos del rincón donde cayó [s] respetando sentidos: con [forward], lo que se alcanza al salir de él; si no, de
     * dónde se puede llegar a él. Si son a lo más [ISLAND_MAX] cruces, el rincón está cerrado (no hay salida o no hay
     * entrada en auto); null = se conecta con el resto. No mira las vueltas prohibidas.
     */
    private fun trapped(s: Snap, forward: Boolean): Set<Int>? {
        val back = twin(s)
        // Por dónde se sale del tramo (hacia adelante) o desde dónde se entra a él (hacia atrás): mismo cruce, misma mitad.
        val seen = HashSet<Int>()
        if (graph.canLeave(s.half)) seen += if (forward) s.to else s.from
        if (back >= 0 && graph.canLeave(back)) seen += if (forward) s.from else s.to
        val queue = ArrayDeque(seen)
        val edges = hashSetOf(s.edge)
        while (queue.isNotEmpty()) {
            val v = queue.removeFirst()
            for (h in graph.firstHalf(v) until graph.firstHalf(v + 1)) {
                val t = graph.halfTarget(h)
                val e = graph.halfEdge(h)
                // Hacia adelante: salir de v por h. Hacia atrás: venir de t a v por el mismo tramo.
                val ok = if (forward) graph.canLeave(h) else (graph.firstHalf(t) until graph.firstHalf(t + 1)).any {
                    graph.halfEdge(it) == e && graph.halfTarget(it) == v && graph.canLeave(it)
                }
                if (!ok) continue
                edges += e
                if (seen.add(t)) {
                    if (seen.size > ISLAND_MAX) return null
                    queue += t
                }
            }
        }
        return edges
    }

    private fun search(a: Snap, b: Snap, headingDeg: Float?): Route? = try {
        room.collectedAt = 0L
        labels.reset()
        turnLabels.reset()
        heap.clear()
        explore(a, b, headingDeg)
    } finally {
        touched = labels.used + turnLabels.used
        touchedBytes = labels.bytes + turnLabels.bytes + heap.bytes
        // Lo que creció para una búsqueda larga se suelta: la memoria vuelve a la app entre rutas.
        labels.release()
        turnLabels.release()
        heap.release()
    }

    private fun explore(a: Snap, b: Snap, headingDeg: Float?): Route? {
        val aLen = graph.lengthM(a.edge)
        val bLen = graph.lengthM(b.edge)
        val aSpeed = speed(a.edge)
        val bSpeed = speed(b.edge)
        // Salidas: por el tramo de donde estás, hacia adelante (a su cruce de llegada) o, si se puede, hacia atrás.
        val back = twin(a)
        // Con tu rumbo: el sentido del tramo que va contra él lleva el costo de una vuelta en U.
        val turn = headingDeg?.let { startPenalties(a, it.toDouble()) }
        // Mismo tramo, en un sentido permitido: directo, sin pasar por cruces (si no es dar la vuelta en U ahí mismo y
        // hay cómo rodear).
        if (a.edge == b.edge && a.from == b.from) {
            val forward = b.alongM >= a.alongM
            val uTurn = turn != null && (if (forward) turn.first else turn.second) > 0f
            val direct = if (forward) graph.canLeave(a.half) else back >= 0 && graph.canLeave(back)
            if (uTurn) {
                // Solo la salida a favor (la otra sería volver por el mismo tramo): rodea si se puede; si no, directo.
                val ahead = if (forward) Float.POSITIVE_INFINITY to 0f else 0f to Float.POSITIVE_INFINITY
                seedStarts(a, b, back, aLen, aSpeed, ahead)
                val around = exploreFrom(a, b, bLen, bSpeed)
                // Entre regiones ([between]) el cruce puede quedar atrás de ti en tu misma calle: el rodeo solo si tarda menos
                // que dar la vuelta en U (sin límite podía ser de decenas de km).
                if (around != null && (!shaped || !direct || around.seconds < abs(b.alongM - a.alongM) / aSpeed + UTURN_S)) return around
                labels.reset()
                turnLabels.reset()
                heap.clear()
            }
            if (direct) {
                val pts = PointList()
                pts.add(e6(a.lat), e6(a.lon))
                // Entre regiones un tramo de carretera puede medir kilómetros: va con sus curvas, no en línea recta.
                if (shaped) partial(a, a.alongM, b.alongM, pts)
                pts.add(e6(b.lat), e6(b.lon))
                val d = kotlin.math.abs(b.alongM - a.alongM)
                // Con su salida, su llegada y su avance, como cualquier ruta (la guía los usa).
                val name = graph.name(a.edge)
                val points = pts.toArray()
                val last = pts.size - 1
                val atM = DoubleArray(pts.size)
                for (i in 1..last) atM[i] = atM[i - 1] + flatMeters(points, i - 1, i)
                val k = if (atM[last] > 0.0) d / atM[last] else 0.0
                for (i in 1..last) atM[i] = if (i == last) d else atM[i] * k
                return Route(
                    points, d, d / aSpeed, name,
                    listOf(Maneuver(ManeuverType.DEPART, 0f, name, 0, 0.0), Maneuver(ManeuverType.ARRIVE, 0f, "", last, d)),
                    atM, DoubleArray(pts.size) { atM[it] / aSpeed },
                    limits = SpeedLimits.of(doubleArrayOf(0.0), intArrayOf(graph.maxKmh(a.edge))),
                    alerts = alerts(listOf(onlySeg(a, forward, aLen)), atM, d),
                )
            }
        }
        seedStarts(a, b, back, aLen, aSpeed, turn)
        return exploreFrom(a, b, bLen, bSpeed)
    }

    /**
     * Siembra las dos salidas por el tramo de [a] (cada una con su castigo de vuelta en U de [turn], si hay; infinito =
     * esa salida no).
     */
    private fun seedStarts(a: Snap, b: Snap, back: Int, aLen: Double, aSpeed: Double, turn: Pair<Float, Float>?) {
        val ahead = turn?.first ?: 0f
        val behind = turn?.second ?: 0f
        if (graph.canLeave(a.half) && ahead.isFinite()) seed(a.to, ((aLen - a.alongM) / aSpeed).toFloat() + ahead, b)
        if (back >= 0 && graph.canLeave(back) && behind.isFinite()) seed(a.from, (a.alongM / aSpeed).toFloat() + behind, b)
    }

    /**
     * El castigo (segundos) de salir hacia adelante (de [Snap.from] a [Snap.to]) y hacia atrás por el tramo de [a] yendo
     * con rumbo [headingDeg]: el sentido que va contra tu rumbo (más de 90°) cuesta [UTURN_S] si el otro va a favor.
     */
    internal fun startPenalties(a: Snap, headingDeg: Double): Pair<Float, Float>? {
        val dy = (graph.latE6(a.to) - graph.latE6(a.from)) / 1e6 * RoadGraph.M_PER_DEG
        val dx = (graph.lonE6(a.to) - graph.lonE6(a.from)) / 1e6 * cos(Math.toRadians(a.lat)) * RoadGraph.M_PER_DEG
        if (dx * dx + dy * dy < 1.0) return null
        val forward = (Math.toDegrees(kotlin.math.atan2(dx, dy)) + 360) % 360
        val d = ((headingDeg - forward) % 360 + 360) % 360
        val against = minOf(d, 360 - d) > 90
        return if (against) UTURN_S to 0f else 0f to UTURN_S
    }

    private fun exploreFrom(a: Snap, b: Snap, bLen: Double, bSpeed: Double): Route? {
        // Llegadas: al cruce de antes del destino sobre su tramo, más lo que falta (en el sentido permitido).
        val bBack = twin(b)
        val goalFrom = if (graph.canLeave(b.half)) (b.alongM / bSpeed).toFloat() else Float.NaN
        val goalTo = if (bBack >= 0 && graph.canLeave(bBack)) ((bLen - b.alongM) / bSpeed).toFloat() else Float.NaN
        var best = Float.MAX_VALUE
        // El estado del último cruce (los de media arista son negativos: «nada» es MIN_VALUE).
        var bestEnd = Int.MIN_VALUE
        val toLat = b.lat
        val toLon = b.lon
        val kx = cos(Math.toRadians(toLat)) * RoadGraph.M_PER_DEG
        while (heap.size > 0) {
            val f = heap.topKey()
            val state = heap.pop()
            if (f >= best) break
            val v = vertexOf(state)
            val table = tableOf(state)
            val sv = table.find(keyOf(state))
            val g = table.cost[sv]
            // Ya se sacó con algo mejor (las entradas viejas se quedan en el montón).
            if (f > g + heuristic(v, toLat, toLon, kx) + 0.01f) continue
            val inVia = table.via[sv]
            val inEdge = if (inVia >= 0) graph.halfEdge(inVia) else a.edge
            // Entrar al tramo del destino también es una vuelta: sin vuelta en U ni vueltas prohibidas.
            val ontoGoal = inEdge != b.edge && graph.turnAllowed(v, inEdge, b.edge)
            if (ontoGoal && v == b.from && !goalFrom.isNaN() && g + goalFrom < best) {
                best = g + goalFrom
                bestEnd = state
            }
            if (ontoGoal && v == b.to && !goalTo.isNaN() && g + goalTo < best) {
                best = g + goalTo
                bestEnd = state
            }
            for (h in graph.firstHalf(v) until graph.firstHalf(v + 1)) {
                if (!graph.canLeave(h)) continue
                val e = graph.halfEdge(h)
                // Sin vuelta en U por el mismo tramo, ni vueltas prohibidas.
                if (e == inEdge || !graph.turnAllowed(v, inEdge, e)) continue
                val t = graph.halfTarget(h)
                val c = g + (graph.lengthM(e) / speed(e)).toFloat()
                // Al cruce [t] con vueltas guardadas se llega «por h»: cada llegada con su propia etiqueta.
                val next = if (graph.hasTurns(t)) -(h + 1) else t
                val to = tableOf(next)
                val key = keyOf(next)
                val st = to.find(key)
                if (st < 0 || c < to.cost[st]) {
                    val slot = if (st < 0) to.add(key) else st
                    to.cost[slot] = c
                    to.via[slot] = h
                    to.prev[slot] = state
                    heap.push(c + heuristic(t, toLat, toLon, kx), next)
                }
            }
        }
        if (bestEnd == Int.MIN_VALUE) return null
        return build(a, b, bestEnd, best.toDouble())
    }

    /** El cruce del estado [s] de la búsqueda (un cruce, o la llegada por una media arista). */
    private fun vertexOf(s: Int) = if (s >= 0) s else graph.halfTarget(-s - 1)

    /** Dónde guarda su etiqueta el estado [s], y con qué llave. */
    private fun tableOf(s: Int) = if (s >= 0) labels else turnLabels
    private fun keyOf(s: Int) = if (s >= 0) s else -s - 1

    /** La salida: el cruce [v] por el tramo de donde estás (su etiqueta es la del cruce, sin media arista de llegada). */
    private fun seed(v: Int, c: Float, b: Snap) {
        val found = labels.find(v)
        if (found >= 0 && labels.cost[found] <= c) return
        val slot = if (found < 0) labels.add(v) else found
        labels.cost[slot] = c
        labels.via[slot] = -1
        labels.prev[slot] = -1
        val kx = cos(Math.toRadians(b.lat)) * RoadGraph.M_PER_DEG
        heap.push(c + heuristic(v, b.lat, b.lon, kx), v)
    }

    /** La otra mitad del tramo del punto [s] (de su cruce de llegada al de salida); -1 si no está. */
    internal fun twin(s: Snap): Int {
        for (h in graph.firstHalf(s.to) until graph.firstHalf(s.to + 1)) {
            if (graph.halfEdge(h) == s.edge && graph.halfTarget(h) == s.from) return h
        }
        return -1
    }

    /** Lo menos que se puede tardar del cruce [v] al destino: en línea recta a la velocidad más alta. */
    private fun heuristic(v: Int, lat: Double, lon: Double, kx: Double): Float {
        val dy = (graph.latE6(v) / 1e6 - lat) * RoadGraph.M_PER_DEG
        val dx = (graph.lonE6(v) / 1e6 - lon) * kx
        return (sqrt(dx * dx + dy * dy) / FASTEST).toFloat()
    }

    /**
     * Arma la ruta: del punto de salida al cruce de inicio, los tramos y del último cruce al destino. [endState] = el estado
     * de la búsqueda del último cruce.
     */
    private fun build(a: Snap, b: Snap, endState: Int, seconds: Double): Route {
        val halves = ArrayList<Int>()
        val end = vertexOf(endState)
        var state = endState
        while (true) {
            val table = tableOf(state)
            val slot = table.find(keyOf(state))
            val h = table.via[slot]
            if (h < 0) break
            halves += h
            state = table.prev[slot]
        }
        val v = vertexOf(state)
        halves.reverse()
        val pts = PointList()
        // Los tramos de la ruta: dónde empieza cada uno (índice de punto), su tramo y su velocidad.
        val segs = ArrayList<Seg>()
        val aRev = graph.halfReversed(a.half)
        val aLen = graph.lengthM(a.edge)
        segs += Seg(0, a.edge, -1, (v == a.to) != aRev, if (aRev) aLen - a.alongM else a.alongM)
        pts.add(e6(a.lat), e6(a.lon))
        // Lo que queda del tramo de salida, con sus curvas, hasta el primer cruce.
        partial(a, a.alongM, if (v == a.to) Double.MAX_VALUE else 0.0, pts)
        pts.add(graph.latE6(v), graph.lonE6(v))
        var meters = if (v == a.to) graph.lengthM(a.edge) - a.alongM else a.alongM
        val byName = HashMap<String, Double>()
        fun count(edge: Int, len: Double) {
            val name = graph.name(edge)
            if (name.isNotEmpty()) byName[name] = (byName[name] ?: 0.0) + len
        }
        count(a.edge, meters)
        var at = v
        for (h in halves) {
            val e = graph.halfEdge(h)
            val t = graph.halfTarget(h)
            val fwd = !graph.halfReversed(h)
            segs += Seg(pts.size - 1, e, at, fwd, if (fwd) 0.0 else graph.lengthM(e))
            graph.addShape(e, at, t, graph.halfReversed(h), pts)
            val len = graph.lengthM(e)
            meters += len
            count(e, len)
            at = t
        }
        val last = if (end == b.from) b.alongM else graph.lengthM(b.edge) - b.alongM
        meters += last
        count(b.edge, last)
        // Del último cruce al destino, también con las curvas del tramo.
        if (b.edge != segs.last().edge) {
            val fwd = (end == b.from) != graph.halfReversed(b.half)
            segs += Seg(pts.size - 1, b.edge, end, fwd, if (fwd) 0.0 else graph.lengthM(b.edge))
        }
        partial(b, if (end == b.from) 0.0 else Double.MAX_VALUE, b.alongM, pts)
        pts.add(e6(b.lat), e6(b.lon))
        val main = byName.maxByOrNull { it.value }?.key.orEmpty()
        val points = pts.toArray()
        // Metros y segundos por punto (cada tramo a su velocidad); el total se ajusta al calculado.
        val n = points.size / 2
        val atM = DoubleArray(n)
        val atS = DoubleArray(n)
        var seg = 0
        for (i in 1 until n) {
            while (seg + 1 < segs.size && segs[seg + 1].start < i) seg++
            val d = flatMeters(points, i - 1, i)
            atM[i] = atM[i - 1] + d
            atS[i] = atS[i - 1] + d / speed(segs[seg].edge)
        }
        if (atM[n - 1] > 0) for (i in 0 until n) atM[i] *= meters / atM[n - 1]
        if (atS[n - 1] > 0) for (i in 0 until n) atS[i] *= seconds / atS[n - 1]
        // El límite de cada tramo desde donde empieza (en metros de la ruta, ya ajustados al total).
        val limits = SpeedLimits.of(DoubleArray(segs.size) { atM[segs[it].start.coerceIn(0, n - 1)] }, IntArray(segs.size) { graph.maxKmh(segs[it].edge) })
        val lanes = RouteLanes.of(DoubleArray(segs.size) { atM[segs[it].start.coerceIn(0, n - 1)] }, IntArray(segs.size) { lanesOf(segs[it]) })
        return Route(
            points, meters, seconds, main, maneuvers(points, segs, atM), atM, atS, limits = limits, alerts = alerts(segs, atM, meters),
            lanes = lanes,
        )
    }

    /** La ruta que no sale del tramo de [a]: se recorre de [a] hacia su cruce de llegada si [toward]. */
    private fun onlySeg(a: Snap, toward: Boolean, len: Double): Seg {
        val rev = graph.halfReversed(a.half)
        return Seg(0, a.edge, -1, toward != rev, if (rev) len - a.alongM else a.alongM)
    }

    /**
     * Las marcas de los tramos y cruces de la ruta, en metros de la ruta: las de un tramo si van en el sentido en que se
     * recorre y caen en la parte que se recorre; las de un cruce (sin sentido) al pasar por él, salvo los altos (en un
     * cruce no se sabe para qué calle son).
     */
    private fun alerts(segs: List<Seg>, atM: DoubleArray, meters: Double): List<RoadAlert> {
        if (!graph.hasMarks) return emptyList()
        val n = atM.size
        val out = ArrayList<RoadAlert>()
        for ((k, s) in segs.withIndex()) {
            val startM = atM[s.start.coerceIn(0, n - 1)]
            val endM = if (k + 1 < segs.size) atM[segs[k + 1].start.coerceIn(0, n - 1)] else meters
            val len = graph.lengthM(s.edge)
            graph.marks(s.edge, edge = true) { pos, type, sense, value ->
                if ((sense == SENSE_FORWARD && !s.forward) || (sense == SENSE_BACKWARD && s.forward)) return@marks
                val m = pos / MARK_POS_MAX * len
                val ahead = if (s.forward) m - s.entryM else s.entryM - m
                if (ahead < 0) return@marks
                val at = startM + ahead
                if (at > endM + MARK_SLACK_M) return@marks
                RoadAlert.kindOf(type)?.let { out += RoadAlert(at.coerceAtMost(endM), it, value) }
            }
            if (s.via >= 0) graph.marks(s.via, edge = false) { _, type, _, value ->
                RoadAlert.kindOf(type)?.takeIf { it != AlertKind.STOP }?.let { out += RoadAlert(startM, it, value) }
            }
        }
        out.sortBy { it.atM }
        return out
    }

    /**
     * Un tramo de la ruta: empieza en el punto [start], es el tramo [edge] y se entra a él por el cruce [via] (-1 = la
     * salida). [forward] = se recorre en el sentido en que se guardó su forma; [entryM] = dónde se entra, en metros desde
     * el origen de su forma.
     */
    private class Seg(val start: Int, val edge: Int, val via: Int, val forward: Boolean = true, val entryM: Double = 0.0)

    /**
     * Las vueltas de la ruta: la salida, cada cruce donde se da vuelta (o se sigue derecho a otra calle habiendo más
     * opciones) y la llegada. Un cruce sin otras salidas (la calle solo se curva o cambia de nombre) no cuenta.
     */
    private fun maneuvers(points: IntArray, segs: List<Seg>, atM: DoubleArray): List<Maneuver> {
        val out = ArrayList<Maneuver>()
        out += Maneuver(ManeuverType.DEPART, 0f, graph.name(segs[0].edge), 0, 0.0)
        var k = 0
        while (++k < segs.size) {
            val s = segs[k]
            // Una glorieta: una sola indicación al entrar («toma la salida N») y nada dentro ni al salir (#125).
            if (graph.roundabout(s.edge)) {
                if (graph.roundabout(segs[k - 1].edge)) continue
                // Si la ruta termina dentro del anillo (el destino está en la glorieta) no hay salida que contar: se avisa
                // al entrar con «Entra a la glorieta» y lo de dentro se salta solo (auditoría 1.12.1, 11-A1).
                val exitK = (k + 1 until segs.size).firstOrNull { !graph.roundabout(segs[it].edge) }
                if (exitK == null) {
                    out += Maneuver(ManeuverType.ROUNDABOUT, 0f, "", s.start, atM[s.start], Maneuver.EXIT_INSIDE)
                    continue
                }
                val exit = (k + 1..exitK).count { exitsAt(segs[it].via) }
                val turn = turnBetween(points, s.start, segs[exitK].start)
                out += Maneuver(ManeuverType.ROUNDABOUT, turn, graph.name(segs[exitK].edge), s.start, atM[s.start], exit)
                k = exitK
                continue
            }
            val j = s.start
            val before = graph.name(segs[k - 1].edge)
            val name = graph.name(s.edge)
            val turn = turnAngle(points, j)
            // Salidas posibles en ese cruce (sin contar por donde llegas): con una sola, no hay nada que decir.
            val came = segs[k - 1].edge
            val options = if (s.via < 0) 0 else (graph.firstHalf(s.via) until graph.firstHalf(s.via + 1)).count { graph.canLeave(it) && graph.halfEdge(it) != came }
            // La misma calle (aunque cambie "Calle" por "Avenida"): ligeramente o derecho no es vuelta, solo se dobla.
            val same = sameRoad(before, name)
            val type = when {
                options <= 1 -> null
                abs(turn) >= 165f -> ManeuverType.UTURN
                abs(turn) >= 120f -> if (turn > 0) ManeuverType.SHARP_RIGHT else ManeuverType.SHARP_LEFT
                abs(turn) >= 50f -> if (turn > 0) ManeuverType.RIGHT else ManeuverType.LEFT
                same -> null
                abs(turn) >= 20f -> if (turn > 0) ManeuverType.SLIGHT_RIGHT else ManeuverType.SLIGHT_LEFT
                name.isNotEmpty() -> ManeuverType.STRAIGHT
                else -> null
            } ?: continue
            out += Maneuver(type, turn, name, j, atM[j], lanes = laneGuide(type, segs[k - 1]), sign = signOf(s))
        }
        val last = points.size / 2 - 1
        out += Maneuver(ManeuverType.ARRIVE, 0f, "", last, atM[last])
        return out
    }

    /** Cuántos carriles tiene el tramo de la ruta [s] en el sentido en que se maneja; sin dato, los de su clase ([CLASS_LANES]). */
    private fun lanesOf(s: Seg): Int =
        graph.laneCount(s.edge, s.forward).let { n ->
            // Más de los que caben en la fila: mejor nada que pintar de menos.
            if (n > MAX_LANES) 0 else n.takeIf { it >= 1 } ?: CLASS_LANES.getOrElse(graph.roadClass(s.edge)) { 1 }
        }

    /** Los carriles al llegar por [before] a una vuelta [type]: con las flechas del mapa o deducidos (ver [LaneGuide.of]). */
    private fun laneGuide(type: ManeuverType, before: Seg): LaneGuide? {
        val arrows = LaneTurn.parse(graph.laneTurns(before.edge, before.forward))
        // Todos sirven: la fila no dice nada (igual que con la ruta en línea).
        return LaneGuide.of(type, arrows, LaneSource.MAP, lanesOf(before), leftHand || graph.leftHand)?.takeUnless { it.all }
    }

    /**
     * El letrero al entrar al tramo [s]: el número de la salida (del cruce, `motorway_junction`) y la carretera y el lugar
     * a donde lleva (del tramo, `destination`). Solo al entrar a una autopista, troncal o salida (`*_link`): la marca de
     * salida es del cruce y también la pasa quien sigue por la autopista o da vuelta a otra calle.
     */
    private fun signOf(s: Seg): ExitSign? {
        if (graph.roadClass(s.edge) !in SIGN_CLASSES) return null
        val exit = graph.exitAt(s.via).split('\u001f')
        // El número es de la salida que se toma: solo al entrar a la rampa, no al seguir por la autopista en ese cruce.
        val number = if (graph.roadClass(s.edge) in LINK_CLASSES) exit[0].trim() else ""
        val (ref, to) = graph.destination(s.edge)
        val sign = ExitSign(number, ref.trim(), to.ifEmpty { exit.getOrElse(1) { "" } }.trim())
        return sign.takeUnless { it.empty }
    }

    /** ¿En el cruce [v] de una glorieta se puede salir de ella (alguna calle que no es la glorieta deja salir)? */
    private fun exitsAt(v: Int): Boolean {
        if (v < 0) return false
        return (graph.firstHalf(v) until graph.firstHalf(v + 1)).any { graph.canLeave(it) && !graph.roundabout(graph.halfEdge(it)) }
    }

    /** Cuánto se da vuelta en el punto [j] (grados, + a la derecha): rumbo de unos 15 m antes contra unos 15 m después. */
    private fun turnAngle(points: IntArray, j: Int): Float = turnBetween(points, j, j)

    /**
     * Los puntos de forma del tramo de [s] entre [fromM] y [toM] metros desde su cruce de salida (en ese orden: si
     * [toM] < [fromM], al revés), sin los extremos. Las distancias se miden sobre la forma, escaladas a su largo.
     */
    private fun partial(s: Snap, fromM: Double, toM: Double, out: PointList) {
        val shape = PointList()
        shape.add(graph.latE6(s.from), graph.lonE6(s.from))
        graph.addShape(s.edge, s.from, s.to, graph.halfReversed(s.half), shape)
        if (shape.size <= 2) return
        val along = DoubleArray(shape.size)
        for (i in 1 until shape.size) {
            val dy = (shape.lat(i) - shape.lat(i - 1)) / 1e6 * RoadGraph.M_PER_DEG
            val dx = (shape.lon(i) - shape.lon(i - 1)) / 1e6 * cos(Math.toRadians(shape.lat(i) / 1e6)) * RoadGraph.M_PER_DEG
            along[i] = along[i - 1] + sqrt(dx * dx + dy * dy)
        }
        val k = if (along.last() > 0) graph.lengthM(s.edge) / along.last() else 1.0
        val lo = minOf(fromM, toM)
        val hi = maxOf(fromM, toM)
        val inner = (1 until shape.size - 1).filter { along[it] * k > lo && along[it] * k < hi }
        for (i in if (toM >= fromM) inner else inner.reversed()) out.add(shape.lat(i), shape.lon(i))
    }

    /** Velocidad de manejo del tramo en m/s: la de su clase o su máxima (lo que sea menor, con un poco de margen). */
    internal fun speed(e: Int): Double {
        val byClass = CLASS_KMH.getOrElse(graph.roadClass(e)) { 30 }
        val max = graph.maxKmh(e)
        val kmh = if (max > 0) minOf(max * 0.9, byClass * 1.25) else byClass.toDouble()
        return kmh.coerceAtLeast(5.0) / 3.6
    }

    private fun e6(d: Double) = Math.round(d * 1e6).toInt()

    companion object {
        /** Lo que cuesta (segundos) salir en sentido contrario a tu rumbo: dar una vuelta en U o rodear la manzana. */
        private const val UTURN_S = 60f

        /** Carriles por sentido que se suponen por clase cuando el mapa no dice (autopista, troncal y primaria: 2). */
        private val CLASS_LANES = intArrayOf(2, 2, 2, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1)

        /** Clases con letrero de salida: autopista, troncal y las salidas (`*_link`). */
        private val SIGN_CLASSES = setOf(0, 1, 8, 9, 10, 11, 12)

        /** Las salidas y entradas (`*_link`): solo ahí el letrero lleva el número de la salida. */
        private val LINK_CLASSES = 8..12

        /** km/h por clase (el orden de CLASSES en armar_mapa.py), para calles de México sin velocidad marcada. */
        private val CLASS_KMH = intArrayOf(95, 75, 55, 45, 38, 32, 25, 12, 55, 45, 35, 30, 28, 25, 12)

        /** Lo más rápido que va un auto (m/s): la heurística nunca debe pasarse (si no, la ruta deja de ser la mejor). */
        private const val FASTEST = 130 / 3.6

        /** Hasta cuántos cruces va la lista por cruce (16 MB): el estado más grande de México tiene ~650 mil. */
        internal const val DENSE_MAX = 1_000_000

        /** Lugares iniciales de la tabla de lo recorrido (crece al doble cuando se llena a 3/4). */
        private const val SPARSE_START = 1 shl 14
        /** Una isla de calles (ver [island]) tiene a lo más estos cruces; más, ya es parte de la ciudad. */
        private const val ISLAND_MAX = 1_000
        /** Hasta dónde se busca la calle que sí conecta al salir de una isla (metros). */
        private const val ISLAND_SNAP_M = 600.0
        /** Cuántas veces se vuelve a pegar el destino o la salida fuera de un rincón sin entrada o sin salida ([trapped]). */
        private const val RESNAP_TRIES = 4

        /** Lugares iniciales de la tabla de llegadas a cruces con vueltas guardadas (son pocas). */
        private const val TURN_START = 1 shl 8

        /** ¿Cabe la lista por cruce? Solo en estados chicos y si deja de sobra memoria libre (a lo más un cuarto). */
        private fun denseFits(n: Int) = n <= DENSE_MAX && n.toLong() * Labels.DENSE_BYTES <= freeMemory() / 4
    }
}

/** Qué tan lejos se mira antes y después de un cruce para medir la vuelta (las calles se curvan al llegar). */
private const val TURN_LOOK_M = 15.0

/** Cuánto se gira de entrar en el punto [inAt] a salir en el [outAt] (grados, + a la derecha), a unos 15 m de cada uno. */
internal fun turnBetween(points: IntArray, inAt: Int, outAt: Int): Float {
    val n = points.size / 2
    var a = inAt - 1
    while (a > 0 && flatMeters(points, a, inAt) < TURN_LOOK_M) a--
    var b = outAt + 1
    while (b < n - 1 && flatMeters(points, outAt, b) < TURN_LOOK_M) b++
    if (a < 0 || b >= n) return 0f
    var d = bearing(points, outAt, b) - bearing(points, a, inAt)
    while (d > 180) d -= 360
    while (d < -180) d += 360
    return d.toFloat()
}

class RouteException(val error: RouteError) : Exception(error.name)

private fun PointList.toArray(): IntArray = IntArray(size * 2) { if (it % 2 == 0) lat(it / 2) else lon(it / 2) }

/** La memoria que le queda a la app (lo que aún puede pedir antes de un OutOfMemoryError). */
private fun freeMemory(): Long = Runtime.getRuntime().let { it.maxMemory() - (it.totalMemory() - it.freeMemory()) }

/** La memoria de una búsqueda: la basura se recoge pocas veces por búsqueda ([collectedAt] lo reinicia [Router.search]). */
internal class Room {
    /** Lo que se pedía la última vez que se recogió la basura (0 = aún no en esta búsqueda). */
    var collectedAt = 0L

    /** ¿Hay memoria para [bytes] más, dejando la mitad de lo libre a la app? (La basura cuenta como usada: se recoge y se mira otra vez.) */
    fun has(bytes: Long): Boolean {
        if (bytes <= freeMemory() / 2) return true
        // La basura se recoge otra vez solo si se pide el doble que la vez pasada (los arreglos crecen al doble y dejan
        // el viejo de basura): pocas recolecciones por búsqueda, sin dar «muy largo» antes de tiempo.
        if (collectedAt > 0L && bytes < collectedAt * 2) return false
        collectedAt = bytes
        System.gc()
        return bytes <= freeMemory() / 2
    }

    /** Como [has], pero si no cabe la ruta no sale ([RouteError.TOO_BIG]). */
    fun need(bytes: Long) {
        if (!has(bytes)) throw RouteException(RouteError.TOO_BIG)
    }
}

/**
 * Lo que la búsqueda sabe de cada cruce que tocó: costo, por qué media arista llegó y de qué cruce venía, en el lugar que
 * da [find] / [add]. Dos formas: lista por cruce (el lugar es el cruce mismo, marcada por ronda: nada que limpiar entre
 * búsquedas) o tabla de lo tocado (direccionamiento abierto, sondeo lineal) que crece al doble al llenarse a 3/4. Si la
 * tabla fuera a pasar de la mitad de la lista (un viaje muy largo), esa búsqueda se pasa a la lista: nunca gasta más que
 * ella. [startDense] = lista desde el principio (estados chicos).
 */
internal class Labels(
    private val n: Int, private val startDense: Boolean, private val start: Int, private val switchToDense: Boolean, private val room: Room,
) {
    private var dense = startDense
    /** Lista por cruce: la ronda en que se tocó. Tabla: el cruce + 1 (0 = libre). */
    private var keys: IntArray
    var cost: FloatArray
        private set
    var via: IntArray
        private set
    var prev: IntArray
        private set
    private var round = 0
    /** Lo que ocupan sus arreglos ahora. */
    val bytes get() = keys.size * DENSE_BYTES

    /** Cruces tocados en esta búsqueda. */
    var used = 0
        private set
    private var mask = 0
    private var shift = 0

    init {
        val size = if (dense) n else start
        keys = IntArray(size)
        cost = FloatArray(size)
        via = IntArray(size)
        prev = IntArray(size)
        mask = size - 1
        shift = 32 - Integer.numberOfTrailingZeros(size)
        require(dense || size and mask == 0) { "potencia de 2" }
    }

    /** Antes de cada búsqueda: nadie tocado (la tabla se limpia: lo de la búsqueda anterior no debe verse). */
    fun reset() {
        if (dense) {
            if (++round == Int.MAX_VALUE) {
                keys.fill(0)
                round = 1
            }
        } else if (used > 0) {
            keys.fill(0)
        }
        used = 0
    }

    /** Después de cada búsqueda: lo crecido vuelve a la app (la tabla a su tamaño inicial; si no creció, la limpia [reset]). */
    fun release() {
        if (!startDense && keys.size > start) {
            dense = false
            allocate(start)
            used = 0
        }
    }

    /** El lugar del cruce [v], o -1 si esta búsqueda no lo ha tocado. */
    fun find(v: Int): Int {
        if (dense) return if (keys[v] == round) v else -1
        var i = hash(v)
        while (true) {
            val k = keys[i]
            if (k == 0) return -1
            if (k == v + 1) return i
            i = (i + 1) and mask
        }
    }

    /** Aparta un lugar para [v] (que no estaba) y lo regresa; sus valores los pone quien llama. */
    fun add(v: Int): Int {
        if (dense) {
            keys[v] = round
            used++
            return v
        }
        if ((used + 1) * 4 > keys.size * 3) grow()
        if (dense) return add(v)
        var i = hash(v)
        while (keys[i] != 0) i = (i + 1) and mask
        keys[i] = v + 1
        used++
        return i
    }

    /** Hash de Fibonacci: los bits altos del producto (los bajos dependen solo de los bits bajos del cruce). */
    private fun hash(v: Int) = (v * -0x61c88647) ushr shift

    private fun grow() {
        val oldKeys = keys
        val oldCost = cost
        val oldVia = via
        val oldPrev = prev
        // Pasarse a la lista si la tabla doblada ya pasaría de la mitad de ella y la lista cabe; si no, doblar (si cabe).
        val toDense = switchToDense && oldKeys.size.toLong() * 2 * 2 > n && room.has(n * DENSE_BYTES)
        if (!toDense) room.need(oldKeys.size * 2L * DENSE_BYTES)
        if (toDense) {
            // A la lista por cruce (en esta búsqueda): el lugar pasa a ser el cruce y se marca con la ronda.
            dense = true
            if (++round == Int.MAX_VALUE) round = 1
            allocate(n)
            for (j in oldKeys.indices) {
                val k = oldKeys[j]
                if (k == 0) continue
                keys[k - 1] = round
                cost[k - 1] = oldCost[j]
                via[k - 1] = oldVia[j]
                prev[k - 1] = oldPrev[j]
            }
            return
        }
        allocate(oldKeys.size * 2)
        for (j in oldKeys.indices) {
            val k = oldKeys[j]
            if (k == 0) continue
            var i = hash(k - 1)
            while (keys[i] != 0) i = (i + 1) and mask
            keys[i] = k
            cost[i] = oldCost[j]
            via[i] = oldVia[j]
            prev[i] = oldPrev[j]
        }
    }

    private fun allocate(size: Int) {
        keys = IntArray(size)
        cost = FloatArray(size)
        via = IntArray(size)
        prev = IntArray(size)
        mask = size - 1
        shift = 32 - Integer.numberOfTrailingZeros(size)
    }

    companion object {
        /** Bytes por lugar: llave, costo, media arista y cruce de antes. */
        const val DENSE_BYTES = 16L
    }
}

/** Montón mínimo de (llave, cruce) en arreglos que crecen (sin objetos por entrada). */
internal class Heap(private val room: Room) {
    private var keys = FloatArray(START)
    private var values = IntArray(START)
    var size = 0
        private set

    fun clear() {
        size = 0
    }

    val bytes get() = keys.size * 8L

    /** Lo crecido en una búsqueda larga vuelve a la app. */
    fun release() {
        size = 0
        if (keys.size > START) {
            keys = FloatArray(START)
            values = IntArray(START)
        }
    }

    fun topKey() = keys[0]

    fun push(key: Float, value: Int) {
        if (size == keys.size) {
            room.need(size.toLong() * 2 * 8)
            keys = keys.copyOf(size * 2)
            values = values.copyOf(size * 2)
        }
        var i = size++
        while (i > 0) {
            val p = (i - 1) / 2
            if (keys[p] <= key) break
            keys[i] = keys[p]
            values[i] = values[p]
            i = p
        }
        keys[i] = key
        values[i] = value
    }

    fun pop(): Int {
        val top = values[0]
        val lastKey = keys[--size]
        val lastValue = values[size]
        var i = 0
        while (true) {
            var c = 2 * i + 1
            if (c >= size) break
            if (c + 1 < size && keys[c + 1] < keys[c]) c++
            if (keys[c] >= lastKey) break
            keys[i] = keys[c]
            values[i] = values[c]
            i = c
        }
        keys[i] = lastKey
        values[i] = lastValue
        return top
    }

    private companion object {
        const val START = 1024
    }
}

/** Lo que se puede hacer para ir a un lugar con lo bajado. */
sealed interface RoutePlan {
    /**
     * La ruta; [routesOf] = salió en línea aunque tu estado está bajado: le faltan sus calles (se pueden bajar).
     * [stateOf] = sale de la carretera porque tu estado no está bajado (se puede bajar).
     */
    class Found(
        val route: Route, val routesOf: MapRegion? = null, val roadsOf: RoutePlan.NeedsRoads? = null, val stateOf: MapRegion? = null,
    ) : RoutePlan

    /** Tu estado está bajado pero sin sus calles para la ruta: hay que bajarlas ([MapPacks.downloadRoutes]). */
    class NeedsRoutes(val region: MapRegion) : RoutePlan

    /**
     * Los dos estados están bajados y faltan las carreteras del país [country] para ir de uno a otro ([size] bytes de
     * descarga): se ofrece bajarlas.
     */
    class NeedsRoads(val country: String, val size: Long, val online: OnlineMiss? = null) : RoutePlan

    /** Los dos estados están bajados pero no hay carreteras para unirlos (son de países distintos o su país no las publica). [online] = por qué no salió en línea. */
    class TwoStates(val online: OnlineMiss? = null) : RoutePlan

    /** El destino está en otro estado ([region], si se sabe cuál) que no está bajado. */
    class OtherState(val region: MapRegion?, val online: OnlineMiss? = null) : RoutePlan

    /** No estás en un estado bajado: el que hay que bajar ([region]; null = aún no hay mapa de ahí, o no se sabe). */
    class NoState(val region: MapRegion?, val online: OnlineMiss? = null) : RoutePlan

    /** Aún se carga la lista de estados del país (índice por país); al llegar se vuelve a planear. */
    data object Loading : RoutePlan

    /** No se pudo (lejos de las calles o sin camino). */
    class Failed(val error: RouteError) : RoutePlan
}

/** Por qué no hubo ruta en línea donde falta el mapa: sin internet, el servidor falló (o contestó algo raro) o está apagada. */
enum class OnlineMiss { NO_NET, FAILED, OFF }

/** ¿Falta un mapa (tu estado, el del destino o la ruta entre estados)? Ahí sirve la ruta en línea si hay internet. */
val RoutePlan.missingMap: Boolean
    get() = this is RoutePlan.NoState || this is RoutePlan.OtherState || this is RoutePlan.TwoStates

/** Por qué no salió en línea (null = no tocaba o no se sabe). */
val RoutePlan.onlineMiss: OnlineMiss?
    get() = when (this) {
        is RoutePlan.NoState -> online
        is RoutePlan.OtherState -> online
        is RoutePlan.TwoStates -> online
        is RoutePlan.NeedsRoads -> online
        else -> null
    }

/** El mismo plan diciendo por qué no salió en línea ([miss]); los que no son de mapa faltante quedan igual. */
internal fun RoutePlan.missed(miss: OnlineMiss): RoutePlan = when (this) {
    is RoutePlan.NoState -> RoutePlan.NoState(region, miss)
    is RoutePlan.OtherState -> RoutePlan.OtherState(region, miss)
    is RoutePlan.TwoStates -> RoutePlan.TwoStates(miss)
    is RoutePlan.NeedsRoads -> RoutePlan.NeedsRoads(country, size, miss)
    else -> this
}

/** Qué tipo de vuelta es (la flecha y el texto salen de aquí). */
enum class ManeuverType { DEPART, STRAIGHT, SLIGHT_LEFT, LEFT, SHARP_LEFT, SLIGHT_RIGHT, RIGHT, SHARP_RIGHT, UTURN, ROUNDABOUT, ARRIVE }

/**
 * Una vuelta de la ruta: su tipo, cuánto se gira ([angle], grados, + a la derecha, para dibujar la flecha), la calle a la
 * que se entra ([road], "" sin nombre), en qué punto de la ruta está y a cuántos metros de la salida. En una glorieta
 * ([ManeuverType.ROUNDABOUT]), [exit] = qué salida se toma (1 = la primera; 0 = no se sabe; [EXIT_INSIDE] = la ruta
 * termina dentro de la glorieta).
 */
class Maneuver(
    val type: ManeuverType, val angle: Float, val road: String, val point: Int, val atM: Double, val exit: Int = 0,
    /** Los carriles al llegar y cuáles sirven (null = nada que mostrar). */
    val lanes: LaneGuide? = null,
    /** El letrero de la salida (autopista) a la que se entra; null = no trae. */
    val sign: ExitSign? = null,
) {
    /** La misma vuelta en otro punto de la ruta (al redondear las esquinas cambian los índices). */
    internal fun at(point: Int, atM: Double) = Maneuver(type, angle, road, point, atM, exit, lanes, sign)

    companion object {
        /** [exit] de una glorieta donde está el destino: no se sale de ella. */
        const val EXIT_INSIDE = -1
    }
}

/** Metros entre los puntos [i] y [j] de [points] (pares lat, lon en millonésimas), en plano (tramos cortos). */
internal fun flatMeters(points: IntArray, i: Int, j: Int): Double {
    val dy = (points[2 * j] - points[2 * i]) / 1e6 * RoadGraph.M_PER_DEG
    val dx = (points[2 * j + 1] - points[2 * i + 1]) / 1e6 * RoadGraph.M_PER_DEG * cos(Math.toRadians(points[2 * i] / 1e6))
    return sqrt(dx * dx + dy * dy)
}

/** Rumbo (grados desde el norte, a la derecha) del punto [i] al [j]. */
internal fun bearing(points: IntArray, i: Int, j: Int): Double {
    val dy = (points[2 * j] - points[2 * i]) / 1e6
    val dx = (points[2 * j + 1] - points[2 * i + 1]) / 1e6 * cos(Math.toRadians(points[2 * i] / 1e6))
    return Math.toDegrees(kotlin.math.atan2(dx, dy))
}

/** Lo que se le quita a un nombre de calle para compararlo ("Avenida X" es la misma que "X"). */
private val ROAD_PREFIXES = Regex(
    "^(calle|avenida|av\\.?|calzada|calz\\.?|boulevard|bulevar|blvd\\.?|carretera|carr\\.?|prolongación|prol\\.?|privada|priv\\.?|" +
        "andador|callejón|circuito|periférico|eje|street|st\\.?|avenue|ave\\.?|road|rd\\.?)\\s+",
)

/** ¿Es la misma calle? Igual sin mayúsculas ni el tipo de vía al principio; sin nombre las dos, también. */
internal fun sameRoad(a: String, b: String): Boolean {
    fun core(s: String) = s.trim().lowercase().replace(ROAD_PREFIXES, "")
    return core(a) == core(b)
}
