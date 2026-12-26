package com.irvingguerra.litedash.feature.map

/**
 * Carriles (1.14): cuántos hay donde vas, qué flecha lleva cada uno y cuáles sirven para la siguiente vuelta.
 * Las flechas de cada carril son una máscara de [LaneTurn]; 0 = el mapa no dice (se toma como «derecho»).
 * Los carriles van de izquierda a derecha, como los ve quien maneja.
 */
object LaneTurn {
    const val SHARP_LEFT = 1
    const val LEFT = 2
    const val SLIGHT_LEFT = 4
    const val THROUGH = 8
    const val SLIGHT_RIGHT = 16
    const val RIGHT = 32
    const val SHARP_RIGHT = 64
    const val REVERSE = 128

    /** Una flecha de OSM (`turn:lanes`: «left», «through», «slight_right»…) o de OSRM («slight right», «straight»…). */
    fun of(word: String): Int = when (word.trim().lowercase().replace(' ', '_')) {
        "sharp_left" -> SHARP_LEFT
        "left" -> LEFT
        "slight_left" -> SLIGHT_LEFT
        "through", "straight" -> THROUGH
        "slight_right" -> SLIGHT_RIGHT
        "right" -> RIGHT
        "sharp_right" -> SHARP_RIGHT
        "reverse", "uturn" -> REVERSE
        else -> 0
    }

    /** Las flechas de `turn:lanes` («left|through;right|»), una máscara por carril; null si no trae carriles. */
    fun parse(text: String): IntArray? {
        if (text.isBlank()) return null
        val lanes = text.split('|')
        if (lanes.size > MAX_LANES) return null
        return IntArray(lanes.size) { i -> lanes[i].split(';').fold(0) { acc, w -> acc or of(w) } }
    }
}

/** De dónde salió qué carril sirve: del mapa bajado, del servidor de rutas o deducido por el tipo de vuelta. */
enum class LaneSource { MAP, ONLINE, GUESS }

/**
 * Los carriles al llegar a una vuelta: [arrows] = la flecha de cada carril (de izquierda a derecha; 0 = sin flecha),
 * [good] = bit i prendido si el carril i sirve para la vuelta.
 */
class LaneGuide(val arrows: IntArray, val good: Int, val source: LaneSource) {
    val count: Int get() = arrows.size

    fun isGood(i: Int) = good and (1 shl i) != 0

    /** ¿Sirven todos? (entonces no hay nada que decir). */
    val all: Boolean get() = good == (1 shl count) - 1

    /** Cuántos sirven y si están juntos a la derecha (1), a la izquierda (-1) o en otro lado (0): para la voz. */
    val goodCount: Int get() = Integer.bitCount(good)
    val side: Int get() = when {
        isGood(count - 1) && contiguous() -> 1
        isGood(0) && contiguous() -> -1
        else -> 0
    }

    private fun contiguous(): Boolean {
        val g = good ushr Integer.numberOfTrailingZeros(good)
        return g and (g + 1) == 0
    }

    companion object {
        /**
         * Qué carriles sirven para una vuelta [type] de [angle] grados: con flechas ([arrows] de [source]) los que la
         * llevan; sin flechas (o si ninguna cuadra) se deduce de [count] carriles: a la derecha el de la derecha, a la
         * izquierda el de la izquierda, en U el del lado contrario a donde se maneja ([leftHand]). Null si no hay qué
         * mostrar: menos de 2 carriles, glorieta, salida o llegada, o deducido y sirven todos.
         */
        fun of(type: ManeuverType, arrows: IntArray?, source: LaneSource, count: Int, leftHand: Boolean): LaneGuide? {
            val want = when (type) {
                ManeuverType.SHARP_LEFT -> intArrayOf(LaneTurn.SHARP_LEFT or LaneTurn.LEFT, LaneTurn.SLIGHT_LEFT)
                ManeuverType.LEFT -> intArrayOf(LaneTurn.LEFT, LaneTurn.SHARP_LEFT or LaneTurn.SLIGHT_LEFT)
                ManeuverType.SLIGHT_LEFT -> intArrayOf(LaneTurn.SLIGHT_LEFT, LaneTurn.LEFT)
                ManeuverType.STRAIGHT -> intArrayOf(LaneTurn.THROUGH)
                ManeuverType.SLIGHT_RIGHT -> intArrayOf(LaneTurn.SLIGHT_RIGHT, LaneTurn.RIGHT)
                ManeuverType.RIGHT -> intArrayOf(LaneTurn.RIGHT, LaneTurn.SHARP_RIGHT or LaneTurn.SLIGHT_RIGHT)
                ManeuverType.SHARP_RIGHT -> intArrayOf(LaneTurn.SHARP_RIGHT or LaneTurn.RIGHT, LaneTurn.SLIGHT_RIGHT)
                ManeuverType.UTURN -> intArrayOf(LaneTurn.REVERSE, if (leftHand) LaneTurn.RIGHT else LaneTurn.LEFT)
                else -> return null
            }
            if (arrows != null && arrows.size >= 2 && arrows.any { it != 0 }) {
                for (w in want) {
                    var good = 0
                    for (i in arrows.indices) {
                        // Sin flecha = derecho (así lo marca OSM en los carriles de en medio).
                        val a = if (arrows[i] == 0) LaneTurn.THROUGH else arrows[i]
                        if (a and w != 0) good = good or (1 shl i)
                    }
                    if (good != 0) return LaneGuide(arrows, good, source)
                }
            }
            val n = arrows?.size?.takeIf { it >= 2 } ?: count
            if (n < 2 || n > MAX_LANES) return null
            val good = when (type) {
                ManeuverType.SHARP_LEFT, ManeuverType.LEFT, ManeuverType.SLIGHT_LEFT -> 1
                ManeuverType.SHARP_RIGHT, ManeuverType.RIGHT, ManeuverType.SLIGHT_RIGHT -> 1 shl (n - 1)
                ManeuverType.UTURN -> if (leftHand) 1 shl (n - 1) else 1
                else -> return null
            }
            // Las flechas deducidas: el carril bueno con la de la vuelta, los demás derecho.
            val turn = want[0]
            return LaneGuide(IntArray(n) { if (good and (1 shl it) != 0) turn else LaneTurn.THROUGH }, good, LaneSource.GUESS)
        }
    }
}

/**
 * Cuántos carriles hay a lo largo de una ruta en el sentido en que se maneja (para pintarlos en la vista Auto): desde
 * [startsM] metros hay [counts] carriles hasta el siguiente cambio. Sin dato del mapa se estima por la clase de la calle.
 */
class RouteLanes private constructor(private val startsM: DoubleArray, private val counts: IntArray) {
    /** Los carriles a [m] metros de la salida (1 si no se sabe). */
    fun at(m: Double): Int {
        if (counts.isEmpty()) return 1
        var lo = 0
        var hi = startsM.size - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) / 2
            if (startsM[mid] <= m) lo = mid else hi = mid - 1
        }
        return counts[lo]
    }

    val known: Boolean get() = counts.isNotEmpty()

    internal fun scaled(k: Double) = if (counts.isEmpty() || k == 1.0) this else RouteLanes(DoubleArray(startsM.size) { startsM[it] * k }, counts)

    /** Estos carriles y, desde [atM] metros, los de [next] (una ruta detrás de otra). */
    internal fun then(next: RouteLanes, atM: Double): RouteLanes =
        of((if (counts.isEmpty()) doubleArrayOf(0.0) else startsM) + (if (next.counts.isEmpty()) doubleArrayOf(atM) else DoubleArray(next.startsM.size) { next.startsM[it] + atM }),
            (if (counts.isEmpty()) intArrayOf(1) else counts) + (if (next.counts.isEmpty()) intArrayOf(1) else next.counts))

    companion object {
        val NONE = RouteLanes(DoubleArray(0), IntArray(0))

        fun of(startsM: DoubleArray, counts: IntArray): RouteLanes {
            val s = ArrayList<Double>()
            val c = ArrayList<Int>()
            for (i in counts.indices) if (c.isEmpty() || c.last() != counts[i]) {
                s += if (c.isEmpty()) 0.0 else startsM[i]
                c += counts[i]
            }
            return if (c.all { it <= 1 }) NONE else RouteLanes(s.toDoubleArray(), c.toIntArray())
        }
    }
}

/** El letrero de una salida: su número ([number], «12» o «12A»), la carretera ([ref], «MEX 57D») y a dónde lleva ([to]). */
class ExitSign(val number: String, val ref: String, val to: String) {
    val empty: Boolean get() = number.isEmpty() && ref.isEmpty() && to.isEmpty()
}

/** Carriles de sobra: más que esto es un dato malo (o una caseta) y no se muestra. */
internal const val MAX_LANES = 8

/** Países (código ISO del id de la región) donde se maneja por la izquierda. */
private val LEFT_HAND = setOf(
    "ag", "ai", "au", "bb", "bd", "bm", "bn", "bs", "bt", "bw", "cy", "dm", "fj", "fk", "gb", "gd", "gg", "gy", "hk", "id",
    "ie", "im", "in", "je", "jm", "jp", "ke", "kn", "ky", "lc", "lk", "ls", "mo", "ms", "mt", "mu", "mv", "mw", "my", "mz",
    "na", "np", "nz", "pg", "pk", "sb", "sc", "sg", "sh", "sr", "sz", "tc", "th", "tl", "to", "tt", "tv", "tz", "ug", "vc",
    "vg", "vi", "ws", "za", "zm", "zw",
)

/** ¿En la región [id] («gb-london», «mx-colima») se maneja por la izquierda? */
fun leftHandRegion(id: String): Boolean = id.substringBefore('-').lowercase() in LEFT_HAND

/**
 * Cómo van los carriles bajo tu auto en la vista Auto (L-D2): en cada punto de la ruta, cuántos hay y en cuál vas. Vas en
 * el de en medio (con un número par, el de la derecha de los dos de en medio); en los últimos [LANE_NEAR_M] antes de la
 * vuelta ([guide] dado por quien la crea), en el que sirve más cercano a ese. [atM] = metros de cada punto de la ruta.
 */
class LaneLayout(private val lanes: RouteLanes, private val atM: DoubleArray, private val turnM: Double, private val guide: LaneGuide?) {
    private val goodLane = guide?.let { g ->
        val mid = g.count / 2
        (0 until g.count).filter { g.isGood(it) }.minByOrNull { kotlin.math.abs(it - mid) }
    }

    /** A cuántos metros de la salida está el punto [point] de la ruta. */
    fun meters(point: Int): Double = if (atM.isEmpty()) 0.0 else atM[point.coerceIn(0, atM.size - 1)]

    /** Del punto [point]: cuántos carriles (bits 8+) y en cuál vas (bits 0–7); 0 = menos de 2, sin rayas. */
    fun pack(point: Int): Int {
        if (atM.isEmpty()) return 0
        val m = atM[point.coerceIn(0, atM.size - 1)]
        val count = lanes.at(m)
        if (count < 2) return 0
        val lane = if (goodLane != null && guide!!.count == count && m <= turnM) goodLane else count / 2
        return (count shl 8) or lane
    }
}

/** Metros antes de la vuelta en los que tu auto ya va en el carril que sirve. */
const val LANE_NEAR_M = 300.0
