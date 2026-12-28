package com.irvingguerra.litedash.feature.map

/**
 * La ruta entre dos regiones bajadas sin bajar las de en medio: de la salida a las carreteras del país por las calles de
 * su región ([from]), por las carreteras ([roads]: un archivo con solo las vías principales de todo el país) y de ahí al
 * destino por las calles de la suya ([to]). Los tres archivos se cosen en los cruces que comparten: el mismo cruce de
 * OpenStreetMap tiene la misma coordenada exacta en todos.
 *
 * Dónde se entra y se sale de las carreteras lo decide el viaje completo: se mide el tiempo de la salida a cada cruce
 * compartido cercano, el de cada cruce compartido cercano al destino, y una sola búsqueda por las carreteras elige la
 * pareja que da el viaje más corto. Cada tramo lo arma después el [Router] de su archivo, con sus vueltas, límites y
 * carriles, y se juntan. Esas medidas no miran las vueltas prohibidas: el tramo ya armado sí.
 *
 * Una búsqueda a la vez: llamar desde un solo hilo, fuera del principal.
 */
class LongRouter(private val from: Router, private val roads: Router, private val to: Router) {
    /** Un cruce compartido: el de la región ([local]), el mismo en las carreteras ([onRoads]), lo que se tarda entre él y el punto, y la media arista que lo une al camino (-1 = está en el tramo del punto). */
    private class Gate(val local: Int, val onRoads: Int, val seconds: Float, val via: Int)

    /** ¿Hay una carretera a no más de [maxM] metros de ([lat], [lon])? */
    fun nearRoads(lat: Double, lon: Double, maxM: Double) = roads.graph.snap(lat, lon, maxM) != null

    /** La ruta de ([fromLat], [fromLon]) a ([toLat], [toLon]) o por qué no la hay; [headingDeg] como en [Router.route]. */
    fun route(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double, headingDeg: Float? = null): Result<Route> = try {
        val nearest = to.graph.snap(toLat, toLon) ?: throw RouteException(RouteError.TO_OFF_ROAD)
        val skipA = HashSet<Int>()
        val skipB = HashSet<Int>()
        var a = from.anchor(fromLat, fromLon, true, null, skipA) ?: throw RouteException(RouteError.FROM_OFF_ROAD)
        var b = to.anchor(toLat, toLon, false, null, skipB) ?: throw RouteException(RouteError.TO_OFF_ROAD)
        var outs = gates(from, a, true, headingDeg)
        var tries = 0
        // Sin llegar a ninguna carretera porque el punto cayó en un rincón sin salida: se pega fuera, como en [Router.route].
        while (outs.gates.isEmpty() && tries++ < RESNAP_TRIES) {
            a = from.anchor(fromLat, fromLon, true, a, skipA) ?: break
            outs = gates(from, a, true, headingDeg)
        }
        var ins = gates(to, b, false)
        tries = 0
        while (ins.gates.isEmpty() && tries++ < RESNAP_TRIES) {
            b = to.anchor(toLat, toLon, false, b, skipB) ?: break
            ins = gates(to, b, false)
        }
        if (outs.gates.isEmpty() || ins.gates.isEmpty()) throw RouteException(RouteError.NO_PATH)
        // Lo medido no mira las vueltas prohibidas: si un tramo ya armado no sale por esas puertas, se prueba sin ellas.
        var outGates = outs.gates
        var inGates = ins.gates
        var tried = 0
        try {
            var route: Route? = null
            while (route == null) {
                try {
                    route = stitched(a, b, nearest, outs, ins, outGates, inGates, headingDeg)
                } catch (dropped: Dropped) {
                    if (dropped.cause.let { it is RouteException && it.error != RouteError.NO_PATH } || ++tried > RETRIES) throw dropped.cause
                    outGates = outGates.filter { it.onRoads != dropped.middle.out.onRoads }
                    inGates = inGates.filter { it.onRoads != dropped.middle.into.onRoads }
                    if (outGates.isEmpty() || inGates.isEmpty()) throw dropped.cause
                }
            }
            Result.success(route)
        } finally {
            outs.spread.release()
            ins.spread.release()
        }
    } catch (e: RouteException) {
        Result.failure(e)
    } catch (_: OutOfMemoryError) {
        Result.failure(RouteException(RouteError.TOO_BIG))
    } catch (_: RuntimeException) {
        // Un archivo dañado por dentro: sin ruta, sin tumbar la app.
        Result.failure(RouteException(RouteError.NO_PATH))
    }

    /** Un tramo que no salió con las puertas de [middle]. */
    private class Dropped(val middle: Middle, override val cause: Throwable) : RuntimeException()

    /** El viaje armado con la mejor pareja de [outGates] y [inGates]. */
    private fun stitched(
        a: Snap, b: Snap, nearest: Snap, outs: Reach, ins: Reach, outGates: List<Gate>, inGates: List<Gate>, headingDeg: Float?,
    ): Route {
        val legs = ArrayList<Route>(3)
        val middle = across(outGates, inGates) ?: throw RouteException(RouteError.NO_PATH)
        val road = middle.road
        // Las carreteras solo tienen cruces entre ellas: si tu calle sale a media recta, lo medido se pasa hasta el
        // siguiente cruce y regresa. Ese ida y vuelta se recorta: el tramo de carretera empieza o termina a media recta.
        var out = middle.out
        var into = middle.into
        var roadStart = road?.let { leaving(roads.graph, it.first) }
        var roadEnd = road?.let { arriving(roads.graph, it.second) }
        if (road != null) {
            val cutOut = cut(outs.spread, from.graph, out.local, road.first, true)
            val cutIn = cut(ins.spread, to.graph, into.local, road.second, false)
            // En un mismo tramo, los dos recortes no deben cruzarse.
            if (road.first != road.second || cutOut == null || cutIn == null || cutOut.alongM < cutIn.alongM) {
                if (cutOut != null) {
                    out = Gate(cutOut.local, -1, 0f, outs.spread.via(cutOut.local))
                    roadStart = roadStart!!.copy(alongM = cutOut.alongM, lat = cutOut.lat, lon = cutOut.lon)
                }
                if (cutIn != null) {
                    into = Gate(cutIn.local, -1, 0f, ins.spread.via(cutIn.local))
                    roadEnd = roadEnd!!.copy(alongM = cutIn.alongM, lat = cutIn.lat, lon = cutIn.lon)
                }
            }
        }
        val endA = atEnd(from.graph, a, out)
        val startB = atStart(to.graph, b, into)
        // En cada costura, ¿había a dónde más ir? Como en [Router]: con una sola salida la calle solo se curva y no se dice nada.
        // Las regiones traen todas las calles (las carreteras también), así que las salidas se cuentan en ellas.
        val choices = ArrayList<Boolean>(2)
        val leave = exits(to.graph, into.local, startB.edge)
        legs += from.between(a, endA, headingDeg).getOrElse { throw Dropped(middle, it) }
        if (road != null) {
            choices += exits(from.graph, out.local, endA.edge) > 1
            legs += roads.between(roadStart!!, roadEnd!!).getOrElse { throw Dropped(middle, it) }
            choices += leave - (if (canLeave(roads.graph, reverse(roads.graph, road.second))) 1 else 0) > 0
        } else {
            val back = if (out.local == endA.to) reverse(from.graph, endA.half) else endA.half
            choices += leave - (if (canLeave(from.graph, back)) 1 else 0) > 0
        }
        legs += to.between(startB, b).getOrElse { throw Dropped(middle, it) }
        return joined(legs, choices).walking(b.offM, b.edge != nearest.edge)
    }

    /**
     * Los cruces compartidos con las carreteras cerca del punto [s] y lo que se tarda: de [s] a cada uno ([forward]) o de
     * cada uno a [s]. Se deja de buscar [REACH_S] después del primero (las carreteras también pasan por dentro de la
     * región: quien sale lejos ya va por ellas) o al tocar [REACH_MAX] cruces. Con [headingDeg], salir contra tu rumbo
     * cuesta la vuelta en U, como en [Router.route].
     */
    private fun gates(router: Router, s: Snap, forward: Boolean, headingDeg: Float? = null): Reach {
        val graph = router.graph
        val spread = Spread(router)
        val back = router.twin(s)
        val len = graph.lengthM(s.edge)
        val speed = router.speed(s.edge)
        // Por el tramo del punto: hacia adelante se sale por su cruce de llegada; hacia atrás se llega desde el de salida.
        val ahead = ((len - s.alongM) / speed).toFloat()
        val behind = (s.alongM / speed).toFloat()
        val turn = headingDeg?.let { router.startPenalties(s, it.toDouble()) }
        if (graph.canLeave(s.half)) if (forward) spread.seed(s.to, ahead + (turn?.first ?: 0f)) else spread.seed(s.from, behind)
        if (back >= 0 && graph.canLeave(back)) if (forward) spread.seed(s.from, behind + (turn?.second ?: 0f)) else spread.seed(s.to, ahead)
        val found = ArrayList<Gate>()
        var until = Float.MAX_VALUE
        var seen = 0
        // Con el castigo, llegar al cruce de adelante y regresar por tu mismo tramo saldría más barato: es la misma vuelta en U.
        spread.run(forward, if (turn != null) s.edge else -1) { v, seconds, via ->
            if (seconds > until) return@run false
            val shared = roads.graph.vertexAt(graph.latE6(v), graph.lonE6(v))
            // Dentro de una glorieta no se cose: el aviso «toma la salida N» necesita la glorieta entera en un tramo.
            if (shared >= 0 && !onRoundabout(graph, v)) {
                found += Gate(v, shared, seconds, via)
                if (until == Float.MAX_VALUE) until = seconds + REACH_S
            }
            ++seen < REACH_MAX
        }
        return Reach(found, spread)
    }

    /** Las puertas de una región y la búsqueda que las halló (guarda el camino de cada cruce tocado). */
    private class Reach(val gates: List<Gate>, val spread: Spread)

    /** Un recorte: el cruce de la región ([local]) donde de verdad se deja o se toma la carretera y a cuántos metros cae sobre su tramo. */
    private class Cut(val local: Int, val alongM: Double, val lat: Double, val lon: Double)

    /**
     * Hasta dónde el camino de la región (el de [spread], desde su puerta [gate]) va encimado con el tramo de carretera
     * [half]: con [forward] la región llega a la puerta y la carretera sale de ella; si no, la carretera llega y la
     * región sale. Un cruce de la región con la coordenada de un punto de forma del tramo es ese mismo punto de la
     * carretera: ahí se puede cambiar de una a otra. null = no van encimados.
     */
    private fun cut(spread: Spread, graph: RoadGraph, gate: Int, half: Int, forward: Boolean): Cut? {
        val shape = PointList()
        val origin = roads.graph.halfOrigin(half)
        shape.add(roads.graph.latE6(origin), roads.graph.lonE6(origin))
        roads.graph.addShape(roads.graph.halfEdge(half), origin, roads.graph.halfTarget(half), roads.graph.halfReversed(half), shape)
        // La puerta es el principio del tramo (la carretera sale) o su final (la carretera llega); los extremos no cuentan.
        var at = if (forward) 0 else shape.size - 1
        var v = gate
        while (spread.via(v) >= 0) {
            val next = spread.prev(v)
            val lat = graph.latE6(next)
            val lon = graph.lonE6(next)
            val range = if (forward) at + 1 until shape.size - 1 else at - 1 downTo 1
            val hit = range.firstOrNull { shape.lat(it) == lat && shape.lon(it) == lon } ?: break
            if (onRoundabout(graph, next)) break
            at = hit
            v = next
        }
        if (v == gate) return null
        var whole = 0.0
        var upTo = 0.0
        for (i in 1 until shape.size) {
            val dy = (shape.lat(i) - shape.lat(i - 1)) / 1e6 * RoadGraph.M_PER_DEG
            val dx = (shape.lon(i) - shape.lon(i - 1)) / 1e6 * kotlin.math.cos(Math.toRadians(shape.lat(i) / 1e6)) * RoadGraph.M_PER_DEG
            whole += kotlin.math.sqrt(dx * dx + dy * dy)
            if (i == at) upTo = whole
        }
        if (whole <= 0.0) return null
        return Cut(v, roads.graph.lengthM(roads.graph.halfEdge(half)) * upTo / whole, graph.latE6(v) / 1e6, graph.lonE6(v) / 1e6)
    }

    /** Por dónde va el viaje: el cruce de salida, el de entrada y, entre ellos, la primera y la última media arista por las carreteras ([road] null = son el mismo cruce). */
    private class Middle(val out: Gate, val into: Gate, val road: Pair<Int, Int>?)

    /** La pareja de cruces ([outs], [ins]) que da el viaje más corto contando lo de antes, lo de las carreteras y lo de después. */
    private fun across(outs: List<Gate>, ins: List<Gate>): Middle? {
        val spread = Spread(roads)
        val starts = HashMap<Int, Gate>()
        for (g in outs) if (starts[g.onRoads].let { it == null || g.seconds < it.seconds }) starts[g.onRoads] = g
        val ends = HashMap<Int, Gate>()
        for (g in ins) if (ends[g.onRoads].let { it == null || g.seconds < it.seconds }) ends[g.onRoads] = g
        for (g in starts.values) spread.seed(g.onRoads, g.seconds)
        var best = Float.MAX_VALUE
        var end = -1
        spread.run(true, -1) { v, seconds, _ ->
            if (seconds >= best) return@run false
            ends[v]?.let {
                if (seconds + it.seconds < best) {
                    best = seconds + it.seconds
                    end = v
                }
            }
            true
        }
        if (end < 0) return null
        // De regreso hasta el cruce donde se entró a las carreteras (el que quedó sin media arista de llegada).
        val last = spread.via(end)
        var first = -1
        var v = end
        while (true) {
            val h = spread.via(v)
            if (h < 0) break
            first = h
            v = spread.prev(v)
        }
        return Middle(starts.getValue(v), ends.getValue(end), if (first < 0) null else first to last)
    }

    private companion object {
        /** Cuánto más allá del primer cruce compartido se siguen buscando otros (segundos de manejo). */
        const val REACH_S = 1_800f

        /** Hasta cuántos cruces de la región se tocan buscando carreteras. */
        const val REACH_MAX = 400_000

        const val RESNAP_TRIES = 4

        /** Cuántas parejas de puertas más se prueban si un tramo no sale. */
        const val RETRIES = 2

        /** ¿Alguno de los tramos del cruce [v] es de glorieta? */
        fun onRoundabout(graph: RoadGraph, v: Int) = (graph.firstHalf(v) until graph.firstHalf(v + 1)).any { graph.roundabout(graph.halfEdge(it)) }

        /** A menos de esto del principio o del final de un tramo, una vuelta es de la costura (se mide aparte). */
        const val SEAM_M = 1.0

        /** Por cuántos tramos se puede salir del cruce [v] sin contar el tramo [skip]. */
        fun exits(graph: RoadGraph, v: Int, skip: Int) =
            (graph.firstHalf(v) until graph.firstHalf(v + 1)).count { graph.canLeave(it) && graph.halfEdge(it) != skip }

        /** La media arista del mismo tramo que [h] en sentido contrario, o -1. */
        fun reverse(graph: RoadGraph, h: Int): Int {
            val t = graph.halfTarget(h)
            val from = graph.halfOrigin(h)
            for (o in graph.firstHalf(t) until graph.firstHalf(t + 1)) if (o != h && graph.halfEdge(o) == graph.halfEdge(h) && graph.halfTarget(o) == from) return o
            return -1
        }

        fun canLeave(graph: RoadGraph, h: Int) = h >= 0 && graph.canLeave(h)

        /** El punto justo donde empieza la media arista [h] (en su cruce de salida). */
        fun leaving(graph: RoadGraph, h: Int): Snap {
            val v = graph.halfOrigin(h)
            return Snap(h, v, graph.halfTarget(h), graph.halfEdge(h), 0.0, graph.latE6(v) / 1e6, graph.lonE6(v) / 1e6, 0.0)
        }

        /** El punto justo donde termina la media arista [h] (en su cruce de llegada). */
        fun arriving(graph: RoadGraph, h: Int): Snap {
            val v = graph.halfTarget(h)
            return Snap(h, graph.halfOrigin(h), v, graph.halfEdge(h), graph.lengthM(graph.halfEdge(h)), graph.latE6(v) / 1e6, graph.lonE6(v) / 1e6, 0.0)
        }

        /** El punto del tramo de [s] que está justo en su cruce [v] (uno de sus dos extremos). */
        fun onOwnEdge(graph: RoadGraph, s: Snap, v: Int) =
            s.copy(alongM = if (v == s.to) graph.lengthM(s.edge) else 0.0, lat = graph.latE6(v) / 1e6, lon = graph.lonE6(v) / 1e6, offM = 0.0)

        /** Dónde termina el primer tramo: en el cruce de [g], llegando por donde se midió. */
        fun atEnd(graph: RoadGraph, a: Snap, g: Gate) = if (g.via < 0) onOwnEdge(graph, a, g.local) else arriving(graph, g.via)

        /** Dónde empieza el último tramo: en el cruce de [g], saliendo por donde se midió. */
        fun atStart(graph: RoadGraph, b: Snap, g: Gate) = if (g.via < 0) onOwnEdge(graph, b, g.local) else leaving(graph, g.via)

        /** Las rutas de [legs] una detrás de otra como una sola, con la vuelta de cada costura donde había a dónde más ir ([choices], una por costura). */
        fun joined(legs: List<Route>, choices: List<Boolean>): Route {
            val line = JoinedLine(legs)
            val all = line.points
            val atM = line.atM
            val maneuvers = ArrayList<Maneuver>()
            val alerts = ArrayList<RoadAlert>()
            var limits = SpeedLimits.NONE
            var lanes = RouteLanes.NONE
            var meters = 0.0
            // Las costuras: punto donde cae, metros, y los nombres de la calle de antes y la de después.
            val seams = ArrayList<Pair<Int, Pair<String, String>>>()
            for ((k, leg) in legs.withIndex()) {
                val shift = line.shifts[k]
                if (k > 0) {
                    val before = maneuvers.lastOrNull()?.road.orEmpty()
                    seams += shift to (before to leg.maneuvers.firstOrNull()?.road.orEmpty())
                }
                for (m in leg.maneuvers) {
                    val keep = when (m.type) {
                        ManeuverType.DEPART -> k == 0
                        ManeuverType.ARRIVE -> k == legs.lastIndex
                        // Lo que cae en la costura (el tramo empieza o termina justo en un cruce) lo mide la costura.
                        else -> (k == 0 || m.atM > SEAM_M) && (k == legs.lastIndex || m.atM < leg.distanceM - SEAM_M)
                    }
                    if (keep) maneuvers += m.at(m.point + shift, meters + m.atM)
                }
                for (alert in leg.alerts) alerts += alert.copy(atM = meters + alert.atM)
                limits = if (k == 0) leg.limits else limits.then(leg.limits, meters)
                lanes = if (k == 0) leg.lanes else lanes.then(leg.lanes, meters)
                meters += leg.distanceM
            }
            // Una costura pegada a la salida o a la llegada (un tramo de cero metros) no es una vuelta.
            for ((k, seam) in seams.withIndex()) if (choices[k] && atM[seam.first] > SEAM_M && atM[seam.first] < meters - SEAM_M) seam.let { (at, names) -> seamTurn(all, at, names.first, names.second, atM[at]) }?.let { maneuvers += it }
            maneuvers.sortBy { it.atM }
            val main = legs.maxByOrNull { it.distanceM }?.mainRoad.orEmpty()
            return Route(all, meters, line.seconds, main, maneuvers, atM, line.atS, limits = limits, alerts = alerts, lanes = lanes)
        }

        /** La vuelta en la costura del punto [at] (de la calle [before] a la calle [after]), o null si se sigue derecho. */
        fun seamTurn(points: IntArray, at: Int, before: String, after: String, atM: Double): Maneuver? {
            val turn = turnBetween(points, at, at)
            val size = kotlin.math.abs(turn)
            val type = when {
                size >= 165f -> ManeuverType.UTURN
                size >= 120f -> if (turn > 0) ManeuverType.SHARP_RIGHT else ManeuverType.SHARP_LEFT
                size >= 50f -> if (turn > 0) ManeuverType.RIGHT else ManeuverType.LEFT
                sameRoad(before, after) -> null
                size >= 20f -> if (turn > 0) ManeuverType.SLIGHT_RIGHT else ManeuverType.SLIGHT_LEFT
                else -> null
            } ?: return null
            return Maneuver(type, turn, after, at, atM)
        }
    }
}

/**
 * Los puntos de los tramos [legs] uno detrás de otro, con los metros y los segundos desde la salida. En arreglos de su
 * tamaño justo: en una ruta larga son decenas de miles de puntos y la pantalla puede tener 1 GB (11-A6).
 */
internal class JoinedLine(legs: List<Route>) {
    val points: IntArray
    val atM: DoubleArray
    val atS: DoubleArray
    val seconds: Double

    /** De cada tramo, cuánto se corren sus puntos en la ruta entera. */
    val shifts = IntArray(legs.size)

    init {
        // El primer punto de cada tramo siguiente es el último del anterior: va una vez.
        var size = 0
        for ((k, leg) in legs.withIndex()) size += if (k == 0) leg.pointCount else (leg.pointCount - 1).coerceAtLeast(0)
        points = IntArray(2 * size)
        atM = DoubleArray(size)
        atS = DoubleArray(size)
        var at = 0
        var metersBefore = 0.0
        var secondsBefore = 0.0
        for ((k, leg) in legs.withIndex()) {
            val skip = if (k == 0) 0 else 1
            shifts[k] = at - skip
            for (i in skip until leg.pointCount) {
                points[2 * at] = leg.points[2 * i]
                points[2 * at + 1] = leg.points[2 * i + 1]
                atM[at] = metersBefore + leg.atM[i]
                atS[at] = secondsBefore + leg.atS[i]
                at++
            }
            metersBefore += leg.distanceM
            secondsBefore += leg.seconds
        }
        seconds = secondsBefore
    }
}

/**
 * Se extiende por las calles del archivo de [router] desde los cruces sembrados, del más cercano en tiempo al más
 * lejano, sin destino (Dijkstra). Hacia atrás mide lo que se tarda en llegar a los sembrados. Guarda solo lo que toca.
 */
private class Spread(private val router: Router) {
    private val graph = router.graph
    private val room = Room()
    private val labels = Labels(graph.vertexCount, false, START, false, room)
    private val heap = Heap(room)

    fun seed(v: Int, seconds: Float) = reach(v, seconds, -1, -1)

    /** La media arista por la que se llegó al cruce [v] (-1 = es un sembrado) y el cruce anterior. */
    fun via(v: Int) = labels.via[labels.find(v)]
    fun prev(v: Int) = labels.prev[labels.find(v)]

    /** Lo crecido vuelve a la app. */
    fun release() {
        labels.release()
        heap.release()
    }

    private fun reach(v: Int, seconds: Float, via: Int, prev: Int) {
        val found = labels.find(v)
        if (found >= 0 && labels.cost[found] <= seconds) return
        val slot = if (found < 0) labels.add(v) else found
        labels.cost[slot] = seconds
        labels.via[slot] = via
        labels.prev[slot] = prev
        heap.push(seconds, v)
    }

    /**
     * Da cada cruce una vez, en orden de tiempo, con su media arista de camino (hacia atrás: la que sale de él hacia los
     * sembrados); [each] contesta false para parar. Desde un sembrado no se sale por el tramo [skip] (-1 = por todos).
     */
    inline fun run(forward: Boolean, skip: Int, each: (v: Int, seconds: Float, via: Int) -> Boolean) {
        while (heap.size > 0) {
            val key = heap.topKey()
            val v = heap.pop()
            val slot = labels.find(v)
            val seconds = labels.cost[slot]
            // Una entrada vieja: el cruce ya salió con algo mejor.
            if (key > seconds) continue
            val via = labels.via[slot]
            if (!each(v, seconds, via)) return
            for (h in graph.firstHalf(v) until graph.firstHalf(v + 1)) {
                val e = graph.halfEdge(h)
                if (via < 0 && e == skip) continue
                val t = graph.halfTarget(h)
                // Hacia atrás se viene de [t] a [v] por el mismo tramo: cuenta su media arista (la que sale de [t]).
                val drive = if (forward) h else twin(t, e, v)
                if (drive < 0 || !graph.canLeave(drive)) continue
                reach(t, seconds + (graph.lengthM(e) / router.speed(e)).toFloat(), drive, v)
            }
        }
    }

    /** La media arista del tramo [e] que sale de [t] hacia [v], o -1. */
    fun twin(t: Int, e: Int, v: Int): Int {
        for (h in graph.firstHalf(t) until graph.firstHalf(t + 1)) if (graph.halfEdge(h) == e && graph.halfTarget(h) == v) return h
        return -1
    }

    private companion object {
        const val START = 1 shl 12
    }
}
