package com.irvingguerra.litedash.feature.map

/** Dónde va quien recorre una ruta: el punto, hacia dónde mira (grados desde el norte), a qué paso (m/s) y si ya llegó. */
class DrivePoint(val lat: Double, val lon: Double, val bearingDeg: Float, val speedMps: Float, val arrived: Boolean)

/**
 * Un recorrido de [route] «como si se manejara» (la vista previa de la guía): en cada momento, dónde iría un auto que la
 * sigue al paso que la propia ruta calcula para cada tramo (sus segundos por punto; si no los trae, a [DEFAULT_MPS]). Sin
 * Android: se prueba en la JVM.
 */
class RouteDrive(private val route: Route) {
    private val n = route.pointCount

    /** Los segundos desde la salida hasta cada punto, sin retrocesos. */
    private val at: DoubleArray = run {
        val meters = if (route.atM.size == n) route.atM else DoubleArray(n).also { m -> for (i in 1 until n) m[i] = m[i - 1] + flatMeters(route.points, i - 1, i) }
        val timed = route.atS.size == n && n > 0 && route.atS[n - 1] > 0.0
        DoubleArray(n).also { t ->
            for (i in 1 until n) {
                val step = if (timed) route.atS[i] - route.atS[i - 1] else (meters[i] - meters[i - 1]) / DEFAULT_MPS
                // Ni hacia atrás ni más rápido de lo que anda un auto (un tramo con tiempo cero o mal repartido).
                t[i] = t[i - 1] + maxOf(step, (meters[i] - meters[i - 1]) / MAX_MPS, 0.0)
            }
        }
    }

    /** Lo que dura el recorrido completo. */
    val seconds: Double get() = if (n > 0) at[n - 1] else 0.0

    /** Dónde se va a los [seconds] de haber salido (antes de 0, en la salida; después del final, en la llegada). */
    fun at(seconds: Double): DrivePoint {
        val p = route.points
        if (n == 0) return DrivePoint(0.0, 0.0, 0f, 0f, arrived = true)
        if (n == 1 || seconds >= this.seconds) {
            return DrivePoint(p[2 * n - 2] / 1e6, p[2 * n - 1] / 1e6, heading((n - 2).coerceAtLeast(0)), 0f, arrived = true)
        }
        val t = seconds.coerceAtLeast(0.0)
        // El último punto al que ya se llegó.
        var lo = 0
        var hi = n - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) / 2
            if (at[mid] <= t) lo = mid else hi = mid - 1
        }
        val i = lo.coerceAtMost(n - 2)
        val span = at[i + 1] - at[i]
        val f = if (span > 0.0) ((t - at[i]) / span).coerceIn(0.0, 1.0) else 0.0
        val lat = (p[2 * i] + (p[2 * i + 2] - p[2 * i]) * f) / 1e6
        val lon = (p[2 * i + 1] + (p[2 * i + 3] - p[2 * i + 1]) * f) / 1e6
        val speed = if (span > 0.0) (flatMeters(p, i, i + 1) / span).coerceIn(MIN_MPS, MAX_MPS) else MIN_MPS
        return DrivePoint(lat, lon, heading(i), speed.toFloat(), arrived = false)
    }

    /** Hacia dónde se va al salir del punto [i]: el rumbo a un punto unos metros adelante (un tramo de centímetros apunta a cualquier lado). */
    private fun heading(i: Int): Float {
        if (n < 2) return 0f
        val from = i.coerceIn(0, n - 2)
        var to = from + 1
        while (to < n - 1 && flatMeters(route.points, from, to) < HEADING_REACH_M) to++
        return ((bearing(route.points, from, to) % 360.0 + 360.0) % 360.0).toFloat()
    }

    private companion object {
        /** Sin tiempos en la ruta: 50 km/h. */
        const val DEFAULT_MPS = 13.9
        const val MIN_MPS = 1.0
        /** Ningún tramo se recorre a más de 160 km/h. */
        const val MAX_MPS = 44.4
        const val HEADING_REACH_M = 6.0
    }
}
