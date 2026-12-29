package com.irvingguerra.litedash

import android.content.Context
import android.os.SystemClock
import androidx.compose.runtime.snapshotFlow
import androidx.core.content.edit
import com.irvingguerra.litedash.core.vehicle.Signal
import com.irvingguerra.litedash.feature.link.PhoneLink
import com.irvingguerra.litedash.feature.map.distanceKm
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * «Dónde quedó tu auto» de LiteDash Connect (PROTOCOLO_LINK.md §5p): mientras el celular está conectado y lo pide, sigue
 * la velocidad y el GPS, guarda el punto donde el auto se detiene y se lo manda. Sin eso no corre nada ni usa el GPS.
 */
internal fun wirePhoneSpot(link: PhoneLink, context: Context, deps: () -> Dependencies) {
    link.onSpotOff = { SpotStore.clear(context) }
    phoneScope.launch {
        // Sobrevive a un corte del enlace: si se cae justo al estacionarse, al volver todavía se guarda el punto.
        val rule = SpotRule()
        var toldDenied = false
        snapshotFlow {
            when {
                !link.connected -> SpotNeed.UNLINKED
                !link.wantsSpot -> SpotNeed.OFF
                !deps().trip.permitted -> SpotNeed.DENIED
                else -> SpotNeed.ON
            }
        }.collectLatest { need ->
            when (need) {
                SpotNeed.UNLINKED -> toldDenied = false
                SpotNeed.OFF -> Unit
                SpotNeed.DENIED -> if (!toldDenied) {
                    toldDenied = true
                    link.sendSpot(JSONObject().put("why", "permission"))
                }
                SpotNeed.ON -> followSpot(link, context, deps(), rule)
            }
        }
    }
}

private enum class SpotNeed { UNLINKED, OFF, DENIED, ON }

/** Manda el punto guardado y sigue al auto hasta que se cancele; el GPS y la velocidad se piden y se sueltan aquí. */
private suspend fun followSpot(link: PhoneLink, context: Context, d: Dependencies, rule: SpotRule) {
    val trip = d.trip
    trip.acquire()
    // El escáner solo lee lo que alguien pide: sin esto su última velocidad se quedaría fija y le ganaría a la del GPS.
    d.bus.want(Signal.SPEED)
    try {
        withContext(Dispatchers.IO) { SpotStore.read(context) }?.message(System.currentTimeMillis())?.let(link::sendSpot)
        snapshotFlow { d.bus.value(Signal.SPEED) to trip.position }.collectLatest { (kmh, position) ->
            while (true) {
                val now = SystemClock.elapsedRealtime()
                // Por el reloj de llegada (el del punto viene mal en algunas pantallas); 0 = es la última conocida, no una nueva.
                val fix = position?.takeIf { trip.lastFixAt != 0L }
                    ?.let { SpotFix(it.latitude, it.longitude, if (it.hasAccuracy()) it.accuracy else null, trip.lastFixAt) }
                // Un escáner en demostración (o uno que se quedó en 0) no debe tapar que el GPS dice que el auto va andando.
                val gpsKmh = position?.takeIf { it.hasSpeed() && now - trip.lastFixAt <= SpotRule.FIX_FRESH_MS }?.let { it.speed * 3.6f }
                rule.step(now, spotSpeed(kmh, gpsKmh), fix)?.let {
                    val spot = SavedSpot(it.lat, it.lon, System.currentTimeMillis(), it.accuracy?.roundToInt())
                    SpotStore.write(context, spot)
                    spot.message(spot.at)?.let(link::sendSpot)
                }
                // Quieto, la velocidad puede no volver a cambiar: se revisa al cumplirse el rato.
                delay(rule.waitMs(now) ?: break)
            }
        }
    } finally {
        rule.pause()
        d.bus.unwant(Signal.SPEED)
        trip.release()
    }
}

/** La velocidad para la regla: la mayor entre la del bus (el escáner gana ahí) y la del GPS; null = nadie la sabe. */
internal fun spotSpeed(bus: Float?, gps: Float?): Float? = if (bus == null || gps == null) bus ?: gps else maxOf(bus, gps)

/** Un punto del GPS: grados, precisión en metros (null = no la dio) y a qué hora llegó (reloj de arranque). */
internal data class SpotFix(val lat: Double, val lon: Double, val accuracy: Float?, val at: Long)

/** Cuándo se guarda dónde quedó el auto (§5p): al detenerse tras manejar, o al acomodarlo justo después. */
internal class SpotRule {
    /** Llegó a [DRIVEN_KMH] desde la última parada. */
    private var driven = false
    /** Se movió desde la última parada, aunque sea despacio. */
    private var moved = false
    private var stillSince: Long? = null
    private var saved: SpotFix? = null
    private var savedAt = 0L

    /** Lo que se sabe a las [nowMs] (reloj de arranque): el punto a guardar, o null. */
    fun step(nowMs: Long, kmh: Float?, fix: SpotFix?): SpotFix? {
        if (kmh == null || kmh > STILL_KMH) {
            stillSince = null
            if (kmh != null) {
                moved = true
                if (kmh >= DRIVEN_KMH) driven = true
            }
            return null
        }
        val since = stillSince ?: nowMs.also { stillSince = it }
        // Sin un punto bueno la parada sigue pendiente: se guarda con el primero que llegue mientras siga quieto.
        if (nowMs - since < STILL_MS || !pending(nowMs) || fix == null || !usable(fix, nowMs)) return null
        val before = saved
        val parked = driven || before == null || distanceKm(before.lat, before.lon, fix.lat, fix.lon) * 1000 > MANEUVER_M
        // Esta parada ya se atendió: quieto, el punto «camina» unos metros y no cuenta como otra maniobra.
        driven = false
        moved = false
        if (!parked) return null
        saved = fix
        savedAt = nowMs
        return fix
    }

    /** Cuánto falta para revisar otra vez aunque no llegue nada nuevo; null = no hace falta. */
    fun waitMs(nowMs: Long): Long? =
        stillSince?.takeIf { pending(nowMs) }?.let { it + STILL_MS - nowMs }?.takeIf { it > 0 }

    /** Se deja de mirar: el rato quieto ya no es seguido. */
    fun pause() {
        stillSince = null
    }

    private fun pending(nowMs: Long) = driven || (moved && saved != null && nowMs - savedAt <= MANEUVER_MS)

    private fun usable(fix: SpotFix, nowMs: Long) =
        validSpot(fix.lat, fix.lon) && nowMs - fix.at <= FIX_FRESH_MS && (fix.accuracy == null || fix.accuracy <= ACCURACY_MAX_M)

    companion object {
        const val DRIVEN_KMH = 10f
        const val STILL_KMH = 3f
        const val STILL_MS = 3_000L
        const val ACCURACY_MAX_M = 50f
        const val FIX_FRESH_MS = 10_000L
        const val MANEUVER_MS = 60_000L
        const val MANEUVER_M = 10.0
    }
}

/** Dentro de rango y no 0,0 (lo que mandan algunas pantallas sin señal). */
internal fun validSpot(lat: Double, lon: Double) = abs(lat) <= 90 && abs(lon) <= 180 && (lat != 0.0 || lon != 0.0)

/** El punto guardado; [at] = hora de la pantalla (puede estar mal: solo sirve para sacar cuánto hace). */
internal data class SavedSpot(val lat: Double, val lon: Double, val at: Long, val accuracy: Int?) {
    /** El mensaje `spot` sin su `t`; null si no se debe mandar (reloj cambiado, muy viejo o coordenadas malas). */
    fun message(now: Long): JSONObject? {
        val age = now - at
        if (age !in 0..SPOT_AGE_MAX_MS || !validSpot(lat, lon)) return null
        return JSONObject().put("lat", lat).put("lon", lon).put("age", age / 1000).also { if (accuracy != null) it.put("acc", accuracy) }
    }
}

private const val SPOT_AGE_MAX_MS = 30L * 24 * 60 * 60 * 1000

/** Dónde quedó el auto: un solo punto, en su almacén propio. No viaja en ningún respaldo. */
private object SpotStore {
    private const val FILE = "spot"
    private const val LAT = "lat"
    private const val LON = "lon"
    private const val AT = "at"
    private const val ACCURACY = "acc"

    private fun prefs(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun read(context: Context): SavedSpot? {
        val p = prefs(context)
        if (!p.contains(AT)) return null
        return SavedSpot(
            Double.fromBits(p.getLong(LAT, 0)), Double.fromBits(p.getLong(LON, 0)), p.getLong(AT, 0),
            p.getInt(ACCURACY, -1).takeIf { it >= 0 },
        )
    }

    fun clear(context: Context) = prefs(context).edit { clear() }

    fun write(context: Context, spot: SavedSpot) = prefs(context).edit {
        putLong(LAT, spot.lat.toRawBits())
        putLong(LON, spot.lon.toRawBits())
        putLong(AT, spot.at)
        putInt(ACCURACY, spot.accuracy ?: -1)
    }
}

/** Para el reporte (en IO), nunca con el lugar; null si el celular no lo pide y no hay punto. */
internal fun spotInfo(context: Context, wanted: Boolean, permitted: Boolean): String? =
    spotLine(wanted, permitted, SpotStore.read(context), System.currentTimeMillis())

internal fun spotLine(wanted: Boolean, permitted: Boolean, spot: SavedSpot?, now: Long): String? {
    if (!wanted && spot == null) return null
    return "Dónde quedó: pedido=${if (wanted) "sí" else "no"}" + (if (permitted) "" else ", sin permiso") +
        (spot?.let { ", punto guardado hace ${(now - it.at) / 60_000} min" + (it.accuracy?.let { m -> ", precisión $m m" } ?: "") } ?: ", sin punto guardado")
}
