package com.irvingguerra.litedash

import android.content.Context
import android.location.Location
import android.os.SystemClock
import androidx.compose.runtime.snapshotFlow
import androidx.core.content.edit
import com.irvingguerra.litedash.core.vehicle.Signal
import com.irvingguerra.litedash.core.vehicle.Source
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
    link.onSpotOff = { phoneScope.launch(Dispatchers.IO) { SpotStore.clear(context) } }
    phoneScope.launch {
        // Sobrevive a un corte del enlace: si se cae justo al estacionarse, al volver todavía se guarda el punto.
        val rule = SpotRule()
        var toldDenied = false
        snapshotFlow {
            when {
                !link.connected -> SpotNeed.UNLINKED
                !link.wantsSpot -> SpotNeed.OFF
                // Con solo la aproximada no hay velocidad ni un punto que sirva.
                !deps().trip.precise -> SpotNeed.DENIED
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
                SpotNeed.ON -> {
                    // Ya dieron el permiso: que el celular quite su aviso sin esperar a la primera parada.
                    if (toldDenied) {
                        toldDenied = false
                        link.sendSpot(JSONObject().put("why", "ok"))
                    }
                    followSpot(link, context, deps(), rule)
                }
            }
        }
    }
}

private enum class SpotNeed { UNLINKED, OFF, DENIED, ON }

/**
 * Manda el punto guardado y sigue al auto hasta que se cancele; el GPS y la velocidad se piden y se sueltan aquí. Quieto un
 * buen rato, suelta el GPS y sigue mirando lo que llegue sin él ([SpotRest]).
 */
private suspend fun followSpot(link: PhoneLink, context: Context, d: Dependencies, rule: SpotRule) {
    val trip = d.trip
    val rest = SpotRest()
    var holding = false
    fun hold(on: Boolean) {
        if (on == holding) return
        holding = on
        if (on) {
            trip.acquire()
            rest.seen(trip.starts)
        } else {
            trip.release(now = true)
        }
    }
    hold(true)
    // El escáner solo lee lo que alguien pide: sin esto su última velocidad se quedaría fija y le ganaría a la del GPS.
    d.bus.want(Signal.SPEED)
    var spot: SavedSpot? = null
    fun keep(next: SavedSpot) {
        spot = next
        SpotStore.write(context, next)
        next.message(System.currentTimeMillis())?.let(link::sendSpot)
    }
    /** [moved] = no se le vio parar ahí. La hora es la del punto: puede ser la última señal antes de un sótano. */
    fun save(fix: SpotFix, now: Long, moved: Boolean = false) =
        keep(SavedSpot(fix.lat, fix.lon, System.currentTimeMillis() - (now - fix.at).coerceAtLeast(0), fix.accuracy?.roundToInt(), moved))
    // La pantalla avisa que el auto se apagó: el punto pendiente se guarda ya, antes de que se quede sin corriente.
    val stopListening = listenAccOff(context) { off, label ->
        if (off == false) return@listenAccOff
        val now = SystemClock.elapsedRealtime()
        val fix = if (off == true) rule.ignitionOff(now, d.placeToKeep(now, trip.spotFix())) else null
        fix?.let { save(it, now) }
        SpotStore.noteOff(context, label, saved = fix != null, understood = off != null)
    }
    try {
        // Si el aviso de apagado ya guardó uno mientras se leía, ese es el bueno.
        withContext(Dispatchers.IO) { SpotStore.read(context) }?.let {
            if (spot == null) {
                spot = it
                rule.restore(SpotFix(it.lat, it.lon, it.accuracy?.toFloat(), at = 0))
            }
        }
        spot?.message(System.currentTimeMillis())?.let(link::sendSpot)
        snapshotFlow { Triple(d.bus.value(Signal.SPEED), trip.position, trip.starts) }.collectLatest { (kmh, position) ->
            while (true) {
                val now = SystemClock.elapsedRealtime()
                val fix = trip.spotFix(position)
                // Un escáner en demostración (o uno que se quedó en 0) no debe tapar que el GPS dice que el auto va andando.
                // Solo cuentan los puntos del GPS: los de red siguen llegando bajo techo y no dicen a qué velocidad va.
                val fresh = recentFix(trip.lastGpsAt, now, SpotRule.FIX_FRESH_MS)
                val gpsKmh = trip.lastGps?.takeIf { it.hasSpeed() && fresh }?.let { it.speed * 3.6f }
                // Sin señal, el bus se queda con la última velocidad del GPS: esa ya no dice nada (la del escáner sí).
                val busKmh = kmh.takeUnless { !fresh && d.bus.source(Signal.SPEED) == Source.GPS }
                val speed = spotSpeed(busKmh, gpsKmh)
                val parked = rule.step(now, speed, d.placeToKeep(now, fix))
                val before = spot
                if (parked != null) {
                    // Sin velocidad no se le vio parar: se fue la señal andando y pudo seguir (otra app al frente).
                    save(parked, now, moved = speed == null)
                } else if (before != null && !before.moved && leftSpot(before, now, speed, fix)) {
                    keep(before.copy(moved = true))
                }
                // Solo se suelta si el escáner o el auto dan la velocidad: sin ellos nadie avisaría que volvió a moverse.
                val wakes = busKmh != null && d.bus.source(Signal.SPEED) != Source.GPS
                hold(rest.step(now, speed, trip.starts, wakes))
                // Quieto, la velocidad puede no volver a cambiar: se revisa al cumplirse el rato.
                delay(listOfNotNull(rule.waitMs(now), rest.waitMs(now)).minOrNull() ?: break)
            }
        }
    } finally {
        stopListening()
        rule.pause()
        d.bus.unwant(Signal.SPEED)
        if (holding) trip.release()
    }
}

/** El punto [position] para la regla. Por el reloj de llegada (el del punto viene mal en algunas pantallas); 0 = es la última conocida, no una nueva. */
private fun TripRepository.spotFix(position: Location? = this.position): SpotFix? = position?.takeIf { lastFixAt != 0L }
    ?.let { SpotFix(it.latitude, it.longitude, if (it.hasAccuracy()) it.accuracy else null, lastFixAt) }

/** El punto que se guardaría ahora: [fix] (el último de cualquiera) o el último del GPS, según [spotToKeep]. */
private fun Dependencies.placeToKeep(now: Long, fix: SpotFix?): SpotFix? {
    val scanner = bus.value(Signal.SPEED) != null && bus.source(Signal.SPEED) != Source.GPS
    val gps = trip.lastGps?.let { SpotFix(it.latitude, it.longitude, if (it.hasAccuracy()) it.accuracy else null, trip.lastGpsAt) }
    return spotToKeep(scanner, gps, fix, now)
}

/**
 * Sin escáner, al perderse la señal el punto bueno es el último del GPS ([gps]), no uno de red de después. Con [scanner] se
 * sabe cuándo para de verdad y vale el más nuevo ([any]); también si el del GPS ya pasó de [SpotRule.GPS_KEEP_MS].
 */
internal fun spotToKeep(scanner: Boolean, gps: SpotFix?, any: SpotFix?, now: Long): SpotFix? =
    gps?.takeIf { !scanner && recentFix(it.at, now, SpotRule.GPS_KEEP_MS) } ?: any

/** La velocidad para la regla: la mayor entre la del bus (el escáner gana ahí) y la del GPS; null = nadie la sabe. */
internal fun spotSpeed(bus: Float?, gps: Float?): Float? = if (bus == null || gps == null) bus ?: gps else maxOf(bus, gps)

/** Un punto del GPS: grados, precisión en metros (null = no la dio) y a qué hora llegó (reloj de arranque). */
internal data class SpotFix(val lat: Double, val lon: Double, val accuracy: Float?, val at: Long) {
    /** Sirve para decir dónde está el auto. */
    val good get() = validSpot(lat, lon) && (accuracy == null || accuracy <= SpotRule.ACCURACY_MAX_M)
}

private fun metersBetween(aLat: Double, aLon: Double, bLat: Double, bLon: Double) = distanceKm(aLat, aLon, bLat, bLon) * 1000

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
                // Despacio pero lejos del punto guardado (de la caseta al cajón) también es haber manejado.
                val away = saved?.let { fix != null && nowMs - fix.at <= FIX_FRESH_MS && metersBetween(it, fix) > AWAY_M } == true
                if (kmh >= DRIVEN_KMH || away) driven = true
                return null
            }
            // Venía manejando y se fue la señal (un sótano, otra app al frente): queda el último punto que sí la tuvo.
            return fix?.takeIf { driven && nowMs - it.at > FIX_FRESH_MS && it.good }?.let { keep(it, nowMs) }
        }
        val since = stillSince ?: nowMs.also { stillSince = it }
        // Sin un punto bueno la parada sigue pendiente: se guarda con el primero que llegue mientras siga quieto.
        // Un punto viejo también vale: con el escáner se sabe que paró aunque el GPS ya no tenga señal (la entrada del sótano).
        if (nowMs - since < STILL_MS || !pending(nowMs) || fix == null || !fix.good) return null
        val before = saved
        val parked = driven || before == null || metersBetween(before, fix) > MANEUVER_M
        if (parked) return keep(fix, nowMs)
        // Esta parada ya se atendió: quieto, el punto «camina» unos metros y no cuenta como otra maniobra.
        driven = false
        moved = false
        return null
    }

    /**
     * El auto se apagó: la parada pendiente se guarda ya, sin esperar a los 3 s quieto; null si no hay ninguna pendiente
     * (el punto guardado es el bueno) o no hay un punto que sirva. Si el aviso fue falso, la siguiente parada lo corrige.
     */
    fun ignitionOff(nowMs: Long, fix: SpotFix?): SpotFix? {
        if (!pending(nowMs) || fix == null || !fix.good) return null
        val before = saved
        return if (driven || before == null || metersBetween(before, fix) > MANEUVER_M) keep(fix, nowMs) else null
    }

    /** El punto guardado de antes de reiniciarse la app, para medir contra él; si la regla ya tiene el suyo, ese es el bueno. */
    fun restore(fix: SpotFix) {
        if (saved == null) saved = fix
    }

    /** [fix] pasa a ser el punto guardado; null si ya lo era. */
    private fun keep(fix: SpotFix, nowMs: Long): SpotFix? {
        driven = false
        moved = false
        if (fix == saved) return null
        saved = fix
        savedAt = nowMs
        return fix
    }

    private fun metersBetween(a: SpotFix, b: SpotFix) = metersBetween(a.lat, a.lon, b.lat, b.lon)

    /** Cuánto falta para revisar otra vez aunque no llegue nada nuevo; null = no hace falta. */
    fun waitMs(nowMs: Long): Long? {
        val since = stillSince
        // Manejando, sin señal no llega nada nuevo: se revisa cada tanto por si se perdió.
        if (since == null) return if (driven) LOST_CHECK_MS else null
        return (since + STILL_MS - nowMs).takeIf { it > 0 && pending(nowMs) }
    }

    /** Se deja de mirar: el rato quieto ya no es seguido. */
    fun pause() {
        stillSince = null
    }

    private fun pending(nowMs: Long) = driven || (moved && saved != null && nowMs - savedAt <= MANEUVER_MS)

    companion object {
        const val DRIVEN_KMH = 10f
        const val STILL_KMH = 3f
        const val STILL_MS = 3_000L
        const val ACCURACY_MAX_M = 50f
        const val FIX_FRESH_MS = 10_000L
        const val GPS_KEEP_MS = 60_000L
        const val MANEUVER_MS = 60_000L
        const val MANEUVER_M = 10.0
        const val AWAY_M = 50.0
        const val LOST_CHECK_MS = 5_000L
    }
}

/**
 * ¿El auto ya no está en [spot]? Va manejando, o un punto de ahora lo pone lejos (lo movieron sin el celular). A la
 * distancia se le quita lo que puedan errar los dos puntos: bajo techo, estacionado, el GPS brinca.
 */
internal fun leftSpot(spot: SavedSpot, nowMs: Long, kmh: Float?, fix: SpotFix?): Boolean {
    if (kmh != null && kmh >= SpotRule.DRIVEN_KMH) return true
    if (fix == null || !fix.good || nowMs - fix.at > SpotRule.FIX_FRESH_MS) return false
    val doubt = (fix.accuracy ?: 0f) + (spot.accuracy ?: 0)
    return metersBetween(spot.lat, spot.lon, fix.lat, fix.lon) > SpotRule.AWAY_M + doubt
}

/**
 * Cuándo sostiene el GPS «Encuentra tu auto»: lo suelta tras [REST_MS] seguidos quieto, solo si hay quien avise sin él que
 * el auto volvió a moverse (el escáner), y lo vuelve a pedir entonces o si alguien más empieza a usar la ubicación.
 * Sin saber la velocidad no se cuenta como quieto: con otra app al frente Android puede no dar ubicación, y va manejando.
 */
internal class SpotRest {
    private var resting = false
    private var stillSince: Long? = null
    private var starts = 0

    /** Las veces que se ha pedido la ubicación ([TripRepository.starts]), contando la de uno mismo. */
    fun seen(starts: Int) {
        this.starts = starts
    }

    /** ¿Se sostiene el GPS a las [nowMs] (reloj de arranque)? [wakes] = la velocidad llega sin el GPS. */
    fun step(nowMs: Long, kmh: Float?, starts: Int, wakes: Boolean): Boolean {
        val moving = kmh != null && kmh > SpotRule.STILL_KMH
        if (moving || !wakes || starts != this.starts) {
            resting = false
            stillSince = null
        }
        this.starts = starts
        if (kmh == null || moving || !wakes) {
            stillSince = null
        } else {
            val since = stillSince ?: nowMs.also { stillSince = it }
            if (nowMs - since >= REST_MS) resting = true
        }
        return !resting
    }

    /** Cuánto falta para soltarlo si nada cambia; null = no hay nada que esperar. */
    fun waitMs(nowMs: Long): Long? = stillSince?.takeUnless { resting }?.let { (it + REST_MS - nowMs).coerceAtLeast(1) }

    companion object {
        const val REST_MS = 10 * 60_000L
    }
}

/** Dentro de rango y no 0,0 (lo que mandan algunas pantallas sin señal). */
internal fun validSpot(lat: Double, lon: Double) = abs(lat) <= 90 && abs(lon) <= 180 && (lat != 0.0 || lon != 0.0)

/**
 * El punto guardado; [at] = hora de la pantalla (puede estar mal: solo sirve para sacar cuánto hace); [moved] = el auto ya
 * se fue de ahí ([leftSpot]) o no se le vio parar.
 */
internal data class SavedSpot(val lat: Double, val lon: Double, val at: Long, val accuracy: Int?, val moved: Boolean = false) {
    /**
     * El mensaje `spot` sin su `t`. Si el punto no se debe mandar (reloj cambiado, muy viejo o coordenadas malas), solo que
     * el auto ya se movió, o null si no.
     */
    fun message(now: Long): JSONObject? {
        val age = now - at
        val message = JSONObject()
        if (moved) message.put("moved", true)
        if (age !in 0..SPOT_AGE_MAX_MS || !validSpot(lat, lon)) return message.takeIf { moved }
        return message.put("lat", lat).put("lon", lon).put("age", age / 1000).also { if (accuracy != null) it.put("acc", accuracy) }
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
    private const val MOVED = "moved"
    private const val OFF = "off"
    private const val OFF_AT = "off_at"
    private const val OFF_SAVED = "off_saved"
    private const val OFF_UNDERSTOOD = "off_understood"
    private const val OFF_REPEAT_MS = 60_000L

    private fun prefs(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun read(context: Context): SavedSpot? {
        val p = prefs(context)
        if (!p.contains(AT)) return null
        return SavedSpot(
            Double.fromBits(p.getLong(LAT, 0)), Double.fromBits(p.getLong(LON, 0)), p.getLong(AT, 0),
            p.getInt(ACCURACY, -1).takeIf { it >= 0 }, p.getBoolean(MOVED, false),
        )
    }

    fun clear(context: Context) = prefs(context).edit { clear() }

    fun write(context: Context, spot: SavedSpot) = prefs(context).edit {
        putLong(LAT, spot.lat.toRawBits())
        putLong(LON, spot.lon.toRawBits())
        putLong(AT, spot.at)
        putInt(ACCURACY, spot.accuracy ?: -1)
        putBoolean(MOVED, spot.moved)
    }

    /**
     * El último aviso de auto apagado ([label], nunca el lugar), si se entiende y si con él se guardó el punto. Repetido en
     * el mismo apagado ya no hay nada que guardar: se queda anotado el que sí guardó.
     */
    fun noteOff(context: Context, label: String, saved: Boolean, understood: Boolean) {
        val p = prefs(context)
        val now = System.currentTimeMillis()
        if (!saved && p.getBoolean(OFF_SAVED, false) && now - p.getLong(OFF_AT, 0) in 0..OFF_REPEAT_MS) return
        p.edit {
            putString(OFF, label)
            putLong(OFF_AT, now)
            putBoolean(OFF_SAVED, saved)
            putBoolean(OFF_UNDERSTOOD, understood)
        }
    }

    /** Para el reporte; null si nunca avisó. */
    fun offLine(context: Context, now: Long): String? {
        val p = prefs(context)
        val label = p.getString(OFF, null) ?: return null
        val result = when {
            p.getBoolean(OFF_SAVED, false) -> "guardó el punto"
            p.getBoolean(OFF_UNDERSTOOD, false) -> "nada pendiente o sin punto bueno"
            else -> "no se entiende, no hizo nada"
        }
        return "$label hace ${(now - p.getLong(OFF_AT, 0)) / 60_000} min, $result"
    }
}

/** Para el reporte (en IO), nunca con el lugar; null si el celular no lo pide y no hay punto. */
internal fun spotInfo(context: Context, wanted: Boolean, permitted: Boolean): String? {
    val now = System.currentTimeMillis()
    return spotLine(wanted, permitted, SpotStore.read(context), now)?.let { "$it\nAuto apagado: ${SpotStore.offLine(context, now) ?: "sin avisos"}" }
}

internal fun spotLine(wanted: Boolean, permitted: Boolean, spot: SavedSpot?, now: Long): String? {
    if (!wanted && spot == null) return null
    return "Dónde quedó: pedido=${if (wanted) "sí" else "no"}" + (if (permitted) "" else ", sin permiso") +
        (spot?.let { ", punto guardado hace ${(now - it.at) / 60_000} min" + (it.accuracy?.let { m -> ", precisión $m m" } ?: "") + if (it.moved) ", última conocida" else "" } ?: ", sin punto guardado")
}
