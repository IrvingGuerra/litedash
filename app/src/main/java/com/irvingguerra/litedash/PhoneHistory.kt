package com.irvingguerra.litedash

import android.os.SystemClock
import android.util.Log
import com.irvingguerra.litedash.feature.link.PhoneLink
import com.irvingguerra.litedash.feature.tpms.TireSample
import com.irvingguerra.litedash.feature.tpms.TpmsSource
import com.irvingguerra.litedash.feature.tpms.Wheel
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * El historial de tu auto para LiteDash Connect (PROTOCOLO_LINK.md §5i): cuando el celular lo pide, los viajes
 * guardados desde la fecha que dice, las llantas de la última semana (por hora), los códigos del motor de ahora y los
 * recordatorios. Solo lee lo que ya existe (nunca prende un módulo); a lo más una respuesta cada [HISTORY_GAP_MS].
 */
internal fun wirePhoneHistory(link: PhoneLink, deps: () -> Dependencies) {
    var busy = false
    var lastAt = 0L
    link.onHistory = history@{ since ->
        val now = SystemClock.elapsedRealtime()
        if (busy || (lastAt != 0L && now - lastAt < HISTORY_GAP_MS)) return@history
        busy = true
        lastAt = now
        phoneScope.launch {
            try {
                link.sendHistory(readHistory(deps(), since))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(LOG_TAG, "No se pudo armar el historial para el celular", e)
            } finally {
                busy = false
            }
        }
    }
}

private suspend fun readHistory(d: Dependencies, since: Long): JSONObject {
    val history = JSONObject().put("since", since)
    // Los viajes, aunque el interruptor esté apagado ahora: son los que ya se guardaron con él prendido.
    val trips = historyPage(withContext(Dispatchers.IO) { d.trip.past.since(since) })
    history.put("trips", JSONArray(trips.map(::tripJson)))
    // La Demostración inventa presiones: no van como si fueran del auto (igual que en `state`).
    val tpms = d.tpmsIfCreated()?.takeIf { it.source != null && it.source != TpmsSource.DEMO }
    if (tpms != null) {
        val from = System.currentTimeMillis() - TIRE_DAYS_MS
        // Las muestras se leen aquí (el historial vive en el hilo principal); agruparlas por hora va aparte.
        val samples = Wheel.ROAD.map { it to tpms.history(it, from) }
        val wheels = withContext(Dispatchers.Default) {
            JSONArray().apply {
                for ((w, list) in samples) {
                    val points = hourly(list)
                    if (points.isNotEmpty()) put(JSONObject().put("pos", w.key).put("pts", JSONArray(points.map { JSONArray().put(it.first).put(it.second) })))
                }
            }
        }
        if (wheels.length() > 0) history.put("tires", wheels)
    }
    d.obdIfCreated()?.takeIf { d.obdModule }?.lastReport?.codes?.let { codes ->
        history.put("codes", JSONArray(codes.take(HISTORY_CODES)))
    }
    val reminders = d.reminders.all.sortedBy { it.date }.take(HISTORY_REMINDERS)
    if (reminders.isNotEmpty()) {
        history.put("reminders", JSONArray(reminders.map { JSONObject().put("type", it.type.stored).put("date", it.date.toString()) }))
    }
    return history
}

/**
 * Una respuesta de viajes: los [HISTORY_TRIPS] MÁS VIEJOS de [trips] (que vienen del más viejo al más nuevo). El
 * celular vuelve a pedir desde el inicio del último que recibió; con los más nuevos se saltaría los de en medio.
 */
internal fun historyPage(trips: List<PastTrip>): List<PastTrip> = trips.take(HISTORY_TRIPS)

/** Un viaje para el celular: inicio y fin (hora de pared, ms), km con un decimal y minutos en movimiento. */
internal fun tripJson(trip: PastTrip): JSONObject = JSONObject()
    .put("s", trip.start)
    .put("e", trip.end)
    .put("km", (trip.meters / 100.0).roundToInt() / 10.0)
    .put("min", (trip.movingMs / 60_000).toInt())

/**
 * Las lecturas de una llanta por hora: (hora en segundos de pared, kPa promedio con un decimal), de la más vieja a la
 * más nueva. Una semana cabe en 168 puntos por llanta.
 */
internal fun hourly(samples: List<TireSample>): List<Pair<Long, Double>> =
    samples.groupBy { it.atMillis / HOUR_MS }.toSortedMap().map { (hour, all) ->
        hour * HOUR_MS / 1000 to (all.map { it.kpa }.average() * 10).roundToInt() / 10.0
    }

private const val HOUR_MS = 3_600_000L
private const val TIRE_DAYS_MS = 7 * 24 * HOUR_MS
private const val HISTORY_GAP_MS = 10_000L
/** Lo más que viaja en una respuesta (el celular vuelve a pedir desde el último que recibió). */
internal const val HISTORY_TRIPS = 400
private const val HISTORY_CODES = 40
private const val HISTORY_REMINDERS = 40
