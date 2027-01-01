package com.irvingguerra.litedash

import android.Manifest
import androidx.core.location.LocationManagerCompat
import androidx.compose.runtime.remember
import android.provider.Settings
import android.content.Intent
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.runtime.LaunchedEffect
import android.location.GnssStatus
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.annotation.RequiresApi
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.location.LocationListenerCompat
import kotlin.concurrent.thread
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import com.irvingguerra.litedash.core.ui.Button
import com.irvingguerra.litedash.core.ui.Divider
import com.irvingguerra.litedash.core.ui.Card
import com.irvingguerra.litedash.core.ui.Icon
import com.irvingguerra.litedash.core.ui.Icons
import com.irvingguerra.litedash.core.ui.Label
import com.irvingguerra.litedash.core.ui.LocalColors
import com.irvingguerra.litedash.core.ui.TilePadding
import com.irvingguerra.litedash.core.ui.Typography
import com.irvingguerra.litedash.core.ui.fitFont
import com.irvingguerra.litedash.core.vehicle.Signal
import com.irvingguerra.litedash.core.vehicle.Source
import com.irvingguerra.litedash.core.vehicle.VehicleBus
import com.irvingguerra.litedash.core.vehicle.watch
import com.irvingguerra.litedash.feature.obd.ObdState
import kotlinx.coroutines.delay

/** Un punto del GPS de hace menos que esto manda sobre la red. */
private const val GPS_FRESH_MS = 5_000L

/**
 * Un viaje termina tras este rato sin avanzar (estacionado, apagado o con la pantalla dormida): el
 * siguiente empieza en cero. Una parada a comer no lo corta; la noche estacionado, sí.
 */
internal const val TRIP_IDLE_MS = 3 * 3_600_000L

/** Cada cuánto se anota en disco el viaje en curso. */
private const val TRIP_KEEP_MS = 60_000L

/** Más lento que esto (km/h) entre dos puntos es estar parado: ese rato no cuenta para el tiempo ni el promedio. */
private const val MOVING_KMH = 3.0

/**
 * Un paso de más de [JUMP_METERS] que además pide ir a más de [JUMP_KMH] es un salto del GPS y no se suma. El piso en
 * metros es porque el reloj es el de llegada: dos puntos buenos que llegan pegados parecerían ir rapidísimo.
 */
private const val JUMP_KMH = 300.0
private const val JUMP_METERS = 500.0

/**
 * El viaje en curso, sin Android: metros, tiempo en movimiento y los relojes de arranque del primer y
 * del último punto en movimiento ([startedAt] y [lastAt]; 0 = aún no empieza).
 */
internal data class TripLeg(val meters: Double = 0.0, val movingMs: Long = 0L, val startedAt: Long = 0L, val lastAt: Long = 0L) {
    /** Ya terminó: pasó [TRIP_IDLE_MS] sin avanzar. */
    fun over(now: Long) = lastAt != 0L && now - lastAt > TRIP_IDLE_MS

    /**
     * Un punto en movimiento a [now], a [step] metros del anterior. El rato desde el anterior solo cuenta si se
     * avanzó a más de [MOVING_KMH] (un semáforo o el auto estacionado con la app cerrada, no). Si el viaje no
     * había empezado o ya terminó, este punto empieza uno nuevo.
     */
    fun moved(now: Long, step: Double): TripLeg {
        if (lastAt == 0L || over(now)) return TripLeg(startedAt = now, lastAt = now)
        val dt = now - lastAt
        // Un salto del GPS (un punto malo a kilómetros de ahí) no es camino recorrido: el viaje sigue desde el punto nuevo.
        if (step > JUMP_METERS && step / dt.coerceAtLeast(1L) * 3_600.0 > JUMP_KMH) return copy(lastAt = now)
        // m/ms × 3 600 = km/h.
        val moving = dt > 0 && step / dt * 3_600.0 > MOVING_KMH
        return copy(meters = meters + step, movingMs = movingMs + if (moving) dt else 0L, lastAt = now)
    }

    /** km/h de promedio en movimiento; null mientras hay poco que promediar (un minuto y 100 m). */
    fun averageKmh(): Double? = if (movingMs >= 60_000 && meters >= 100) meters / movingMs * 3_600.0 else null
}

/**
 * La última ubicación conocida más reciente de [providers] (null si ninguno tiene). Es una llamada al
 * sistema: fuera del hilo principal. Quien llama revisa antes el permiso.
 */
@SuppressLint("MissingPermission")
internal fun LocationManager.newestLastKnown(providers: List<String>): Location? =
    providers.mapNotNull { p ->
        try {
            getLastKnownLocation(p)
        } catch (e: IllegalArgumentException) {
            null // el proveedor no existe en esta pantalla
        } catch (e: SecurityException) {
            null // se quitó el permiso
        }
    }.maxByOrNull { it.time }

/**
 * Velocidad (al bus), rumbo y distancia del viaje con el GPS. Solo escucha mientras algo
 * lo pide ([acquire]/[release]): las piezas, con la app al frente, para no gastar batería de más; «Encuentra tu
 * auto» ([wirePhoneSpot]), también en segundo plano mientras el celular esté conectado y lo pida. Con solo la
 * ubicación aproximada (o en pantallas sin antena GPS) usa la red: mueve el punto del mapa, pero no da velocidad ni rumbo ni suma al viaje.
 */
class TripRepository(private val context: Context, private val bus: VehicleBus) {
    /** km/h del GPS; null = sin señal todavía. Las piezas leen la velocidad del bus (el OBD gana). */
    private var speedKmh: Float? = null
    var bearing by mutableStateOf<Float?>(null)
        private set
    /** La última posición (la lee el mapa); se queda aunque el GPS se apague. */
    var position by mutableStateOf<Location?>(null)
        private set
    /** El viaje tal como va (puede haber terminado: ver [current]). */
    internal var leg by mutableStateOf(TripLeg())
        private set

    /** Los viajes guardados; al tocarlo por primera vez, lo que quedó en curso la vez pasada pasa al historial. */
    internal val past by lazy { TripHistory(context).also { it.closeLeftOpen() } }

    /** ¿Se guardan los viajes? (interruptor de Ajustes → Celular y celular vinculado; lo pone la app y se pregunta en cada viaje). */
    internal var keepsHistory: () -> Boolean = { false }

    // Primero el interruptor: tocar [past] abre el historial (y su hilo) aunque esté apagado.
    private fun history() = if (keepsHistory()) past else null

    /** Reloj de arranque de la última vez que se anotó el viaje en curso (para no escribir en cada punto del GPS). */
    private var keptAt = 0L

    /** [done] ya terminó (pasó mucho sin avanzar, o se puso en cero): si cuenta como viaje, al historial. */
    private fun close(done: TripLeg) {
        val trip = done.finished(SystemClock.elapsedRealtime(), System.currentTimeMillis()) ?: return
        history()?.add(trip)
    }

    /** El viaje a la hora [now] (reloj de arranque): vacío si ya terminó por llevar mucho sin avanzar. */
    internal fun current(now: Long = SystemClock.elapsedRealtime()) = leg.takeUnless { it.over(now) } ?: TripLeg()

    val meters get() = current().meters

    /** Reloj de arranque del primer punto en movimiento del viaje (0 = todavía no arranca). */
    val startedAt get() = current().startedAt

    /**
     * Si hay permiso de ubicación. Es estado: al darlo desde un widget, todos los que lo piden lo ven a
     * la vez. Se pone al día con [refreshPermission] (al responder el diálogo y al volver a la app).
     */
    var permitted by mutableStateOf(hasPermission())
        private set

    /** Con la ubicación precisa (con solo la aproximada no hay velocidad ni viaje). Estado, como [permitted]. */
    var precise by mutableStateOf(granted(Manifest.permission.ACCESS_FINE_LOCATION))
        private set

    private val users = GpsUsers()

    /** ¿Alguien escucha el GPS ahora (un widget, el mapa, la guía)? Lo pregunta «Apagar pantalla» para no soltarlo. */
    internal val inUse get() = users.count > 0

    /** Cuántas veces se ha pedido el GPS. Estado: quien lo soltó por estar quieto se entera de que otro lo empezó a usar. */
    internal var starts by mutableIntStateOf(0)
        private set
    private val watch = GpsWatch(Build.VERSION.SDK_INT)
    private val listening get() = watch.listening
    /** Los proveedores que sí quedaron escuchando y la última falla al registrarlos (para el reporte). */
    private var registered = emptyList<String>()
    private var failure: String? = null
    private var last: Location? = null
    /** Reloj de arranque de cuando dejó de escuchar (0 = nunca). */
    private var releasedAt = 0L
    private val manager by lazy { context.getSystemService(LocationManager::class.java) }
    // Compat: en Android 6–10 LocationListener tiene más métodos abstractos que el lambda no
    // implementa (AbstractMethodError al perder el GPS o apagar la ubicación).
    private val listener = LocationListenerCompat { update(it) }

    private fun granted(permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    /** Ubicación precisa o aproximada (en Android 12+ el usuario puede dar solo la aproximada). */
    private fun hasPermission() = granted(Manifest.permission.ACCESS_FINE_LOCATION) || granted(Manifest.permission.ACCESS_COARSE_LOCATION)

    fun refreshPermission() {
        val wasPrecise = precise
        permitted = hasPermission()
        precise = granted(Manifest.permission.ACCESS_FINE_LOCATION)
        // Ya escuchando (p. ej. la guía tiene el GPS) y cambió la precisa: se vuelve a registrar con los proveedores de ahora.
        // También si alguien lo quiere y antes no quedó ninguno (p. ej. solo la aproximada en una pantalla sin red).
        if (precise != wasPrecise && (listening || (inUse && permitted))) registerAgain()
    }

    /** Suelta el GPS y lo vuelve a pedir, sin olvidar la velocidad ni el punto. */
    private fun registerAgain() {
        // Primero los satélites y luego las lecturas: al revés, en Android 14 el servicio del sistema se puede trabar.
        unwatchSatellites()
        runCatching { manager.removeUpdates(listener) }
        listen()
    }

    /** Programa la siguiente revisión del GPS, si toca vigilarlo (ver [GpsWatch.retryIn]). */
    private fun scheduleCheck() {
        main.removeCallbacks(checkGps)
        val wait = watch.retryIn(SystemClock.elapsedRealtime(), users.count)
        checking = wait != null
        if (wait != null) main.postDelayed(checkGps, wait)
    }

    /**
     * Con la precisa, el GPS y también la red: muchas pantallas no traen antena GPS (o no está
     * conectada) y Google Maps las ubica por Wi-Fi; sin la red, el mapa se quedaba buscando para
     * siempre. Con la aproximada, solo la red. Con la precisa también el pasivo: los puntos que ya pidan Waze, Android
     * Auto u otra app llegan gratis (pasan por el mismo filtro que los nuestros, ver [fixUse]).
     */
    private fun providers(): List<String> {
        val wanted = if (granted(Manifest.permission.ACCESS_FINE_LOCATION)) listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)
            else listOf(LocationManager.NETWORK_PROVIDER)
        val existing = manager.allProviders
        return wanted.filter { it in existing }
    }

    /**
     * Alguien quiere el GPS. Empieza a escuchar si aún no lo hace y ya hay permiso, aunque otros lo
     * hayan pedido antes sin permiso (el que lo pidió primero no lo deja apagado para siempre).
     */
    fun acquire() {
        // Volvió antes del retiro: el GPS nunca se apagó, nada que olvidar ni que registrar.
        val kept = users.acquire()
        starts++
        if (kept) {
            main.removeCallbacks(stopLater)
            scheduleCheck()
        }
        // Tras un buen rato sin escuchar (estacionado, en otra app) el último rumbo ya no es de ahora: no se sigue
        // mostrando. Un cambio de pantalla (soltar y volver a pedir enseguida) lo conserva.
        if (!kept && users.count == 1 && releasedAt != 0L && SystemClock.elapsedRealtime() - releasedAt > BEARING_STALE_MS) bearing = null
        refreshPermission()
        if (!listening && permitted) listen()
    }

    @SuppressLint("MissingPermission") // se revisa con permitted
    private fun listen() {
        // La falla de antes no se queda en el reporte si esta vez sale bien.
        failure = null
        val providers = providers()
        registered = providers.filter { provider ->
            try {
                manager.requestLocationUpdates(provider, 1_000L, 0f, listener, Looper.getMainLooper())
                true
            } catch (e: IllegalArgumentException) {
                failure = "$provider: ${e.message}"
                false
            } catch (e: SecurityException) {
                failure = "$provider: sin permiso"
                false
            }
        }
        // Sin ningún proveedor no se está escuchando: el siguiente que lo pida lo intenta otra vez.
        watch.registered(SystemClock.elapsedRealtime(), registered.isNotEmpty())
        if (LocationManager.GPS_PROVIDER in registered && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) watchSatellites()
        // Mientras llega el primer punto, la última conocida (el mapa no espera en blanco). Es una
        // llamada al sistema: fuera del hilo principal (el estado se puede escribir desde ahí).
        if (position == null) thread(name = "last-location") {
            val last = manager.newestLastKnown(providers)
            // En el principal: si mientras tanto llegó un punto, no se pisa con uno más viejo.
            if (last != null && (last.latitude != 0.0 || last.longitude != 0.0)) main.post { if (position == null) position = last }
        }
    }

    /**
     * Alguien deja el GPS. Si ya nadie lo usa se apaga [GPS_GRACE_MS] después, no enseguida: abrir el cajón o una app
     * y volver lo quitaba y ponía cada vez (en Android 14 hacerlo seguido puede trabar la ubicación del sistema) y al
     * volver se perdía la posición. [now] = apagarlo ya (p. ej. 10 min quieto con la pantalla apagada).
     */
    fun release(now: Boolean = false) {
        if (!users.release()) return
        main.removeCallbacks(stopLater)
        if (now) stopLater.run() else main.postDelayed(stopLater, GPS_GRACE_MS)
    }

    /** Apaga el GPS de verdad y olvida la velocidad y el punto del rumbo. */
    private fun stop() {
        main.removeCallbacks(checkGps)
        checking = false
        if (listening) {
            unwatchSatellites()
            manager.removeUpdates(listener)
            registered = emptyList()
        }
        watch.stopped()
        satellitesReported = false
        main.removeCallbacks(checkSilence)
        silenceWatched = false
        speedSilent = false
        speedKmh = null
        releasedAt = SystemClock.elapsedRealtime()
        // Al volver (quizá horas después y en otro lugar), el rumbo no se calcula desde el punto de antes.
        courseFrom = null
        advance = null
        bus.publish(Signal.SPEED, null, Source.GPS)
    }

    fun reset() {
        close(leg)
        leg = TripLeg()
        last = null
    }

    /**
     * Satélites que ve el GPS ahora (null = sin dato: GPS suelto, Android 6 o la pantalla no lo da) y cuántos usa en la
     * posición. Solo se escuchan con el GPS pedido (Android 7+).
     */
    var satellites by mutableStateOf<Int?>(null)
        private set
    private var satellitesUsed = 0
    /** Si la pantalla avisó de satélites alguna vez desde que se pidió el GPS (para el reporte). */
    private var satellitesReported = false
    /** El oyente de satélites registrado (un [SatelliteWatch]; Any para no nombrar GnssStatus en Android 6). */
    private var satelliteWatch: Any? = null

    @RequiresApi(Build.VERSION_CODES.N)
    @SuppressLint("MissingPermission") // solo con el GPS ya registrado (precisa)
    private fun watchSatellites() {
        val callback = SatelliteWatch { seen, used ->
            satellitesReported = true
            satellitesUsed = used
            satellites = seen
        }
        try {
            @Suppress("DEPRECATION") // la versión con Executor es de Android 11; esta sirve de 7 en adelante
            if (manager.registerGnssStatusCallback(callback, main)) satelliteWatch = callback
        } catch (e: RuntimeException) {
            // Algunas pantallas truenan con el estado del GNSS: sin satélites en el reporte, nada más.
        }
    }

    private fun unwatchSatellites() {
        val callback = satelliteWatch ?: return
        satelliteWatch = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) runCatching { manager.unregisterGnssStatusCallback(callback as GnssStatus.Callback) }
        satellites = null
        satellitesUsed = 0
    }

    /** Para el reporte técnico: qué proveedores escuchan, satélites, quién lo usa, desde cuándo, el último punto y la última falla al registrarlos. */
    fun describe(): String {
        val now = SystemClock.elapsedRealtime()
        val sky = satellites?.let { " · satélites $satellitesUsed/$it (usados/vistos)" }
            ?: if (!satellitesReported && LocationManager.GPS_PROVIDER in registered && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) " · satélites: nunca avisó" else ""
        val since = if (listening) " desde hace ${(now - watch.startedAt) / 1000} s" else ""
        val use = " · lo usan ${users.count}$since · vuelto a registrar ${watch.repeats} veces"
        val lastFix = if (lastFixAt == 0L) " · sin puntos" else " · último punto $lastFixProvider hace ${(now - lastFixAt) / 1000} s"
        return "GPS: " + (if (listening) "escucha ${registered.ifEmpty { listOf("ninguno") }.joinToString()}$sky" else "sin escuchar") +
            use + lastFix + (failure?.let { " · falló $it" } ?: "")
    }

    /** De dónde llegó el último punto que se usó (gps, network, fused…) y su reloj de arranque (0 = ninguno). */
    private var lastFixProvider: String? = null
    internal val lastFixAt get() = clocks.at
    private val clocks = FixClocks()

    /**
     * El último punto del GPS (nunca de red) y su reloj de arranque (0 = ninguno). Si la velocidad viene del GPS, con este
     * reloj se sabe si es reciente: los puntos de red mueven [lastFixAt], pero no traen velocidad.
     */
    internal var lastGps: Location? = null
        private set
    internal val lastGpsAt get() = clocks.gpsAt
    private val main = Handler(Looper.getMainLooper())

    /** El GPS lleva [SPEED_SILENT_MS] sin dar puntos: su última velocidad ya no se enseña (reporte 6D31DC). */
    var speedSilent by mutableStateOf(false)
        private set
    private var silenceWatched = false

    // Una revisión cada 10 s mientras llegan puntos, no una por punto.
    private val checkSilence: Runnable = object : Runnable {
        override fun run() {
            val left = SPEED_SILENT_MS - (SystemClock.elapsedRealtime() - lastGpsAt)
            if (left > 0) main.postDelayed(this, left) else {
                silenceWatched = false
                speedSilent = true
            }
        }
    }

    // El repositorio vive lo que la app (un solo objeto): el retiro pendiente no retiene nada que deba morir antes.
    private val stopLater = Runnable { if (users.due()) stop() }

    /** Si hay una revisión del GPS programada. */
    private var checking = false
    private val checkGps: Runnable = Runnable {
        if (watch.retryIn(SystemClock.elapsedRealtime(), users.count) == 0L) {
            watch.retried()
            registerAgain()
        }
        scheduleCheck()
    }

    /** Donde se midió el último rumbo calculado con el avance (para cuando el GPS no da uno confiable). */
    private var courseFrom: Location? = null

    /** Yendo sin velocidad del GPS: cuándo se tomó [courseFrom] y el último avance ([Advance]), por nuestro reloj de llegada. */
    private var courseAt = 0L
    private var advance: Advance? = null

    /**
     * Hacia dónde vas ahora mismo, para saber por qué calle; null = detenido o no se sabe. Sirve también sin velocidad del
     * GPS y con la hora del punto mal puesta ([headingNow]).
     */
    internal fun headingNow(): Float? {
        val now = SystemClock.elapsedRealtime()
        val gpsAge = if (lastGpsAt == 0L) Long.MAX_VALUE else now - lastGpsAt
        return headingNow(bearing, lastGps?.takeIf { it.hasSpeed() }?.speed, gpsAge, advance, now)
    }

    /**
     * Hacia dónde vas: el rumbo del GPS si es confiable; si no lo trae o viene impreciso (algunas pantallas mandan 0°),
     * el del avance entre lecturas (a partir de [COURSE_METERS]). Así el mapa siempre mira hacia adelante, como Waze.
     */
    private fun heading(l: Location): Float? {
        val from = courseFrom
        val moved = if (from != null && from.distanceTo(l) >= COURSE_METERS) ((from.bearingTo(l) + 360f) % 360f).also { courseFrom = l } else null
        if (from == null) courseFrom = l
        val trusted = l.hasBearing() && (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || !l.hasBearingAccuracy() || l.bearingAccuracyDegrees <= MAX_BEARING_ERROR)
        return pickHeading(if (trusted) l.bearing else null, moved)
    }

    /**
     * Sin velocidad del GPS (algunas pantallas no la mandan) el rumbo sale solo del avance, y solo con lecturas buenas y
     * seguidas: estacionado, el punto «camina» unos metros y el mapa giraría solo.
     */
    private fun courseWithoutSpeed(l: Location): Float? {
        val from = courseFrom
        val now = SystemClock.elapsedRealtime()
        return when (courseStep(from?.distanceTo(l), l.accuracy, from?.elapsedRealtimeNanos ?: 0L, l.elapsedRealtimeNanos)) {
            CourseStep.START_OVER -> {
                courseFrom = l.takeIf { it.accuracy <= COURSE_ACCURACY }
                courseAt = now
                null
            }
            CourseStep.WAIT -> null
            CourseStep.TURN -> {
                advance = Advance(from!!.distanceTo(l) * 1_000f / (now - courseAt).coerceAtLeast(1L), now)
                courseFrom = l
                courseAt = now
                (from.bearingTo(l) + 360f) % 360f
            }
        }
    }

    private fun update(l: Location) {
        // Sin señal, algunas pantallas mandan 0,0 como si fuera un punto (el mapa se iba al mar): se ignora.
        if (l.latitude == 0.0 && l.longitude == 0.0) return
        val now = SystemClock.elapsedRealtime()
        // Un punto del pasivo dice de dónde viene de verdad (gps, network, fused): pasa por el mismo filtro.
        val gps = l.provider == LocationManager.GPS_PROVIDER
        // Por nuestro reloj de llegada (el del punto viene mal en algunas pantallas).
        val use = clocks.take(gps, now)
        if (use == FixUse.SKIP) return
        lastFixProvider = l.provider
        if (watch.fix(now, gps) || !checking) scheduleCheck()
        if (use == FixUse.MAP) {
            // La red solo mueve el punto del mapa: no trae velocidad ni rumbo y no cuenta para el viaje
            // (sin GPS, el velocímetro se queda con lo último en vez de apagarse en un túnel).
            position = l
            return
        }
        lastGps = l
        speedSilent = false
        if (!silenceWatched) {
            silenceWatched = true
            main.postDelayed(checkSilence, SPEED_SILENT_MS)
        }
        position = l
        speedKmh = if (l.hasSpeed()) l.speed * 3.6f else null
        bus.publish(Signal.SPEED, speedKmh, Source.GPS)
        // Bastian (Facebook, 2026-12-02): el mapa no miraba hacia donde iba; sin velocidad del GPS no giraba nunca.
        val kmh = speedKmh
        if (kmh == null) courseWithoutSpeed(l)?.let { bearing = it } else if (kmh > 3f) heading(l)?.let { bearing = it }
        // Solo puntos buenos y en movimiento: parado, el GPS "camina" solo unos metros.
        if (l.accuracy <= 30f && (speedKmh ?: 0f) > 3f) {
            // El de antes ya había terminado (horas sin avanzar): este punto empieza otro y aquel se guarda.
            if (leg.over(now)) close(leg)
            leg = leg.moved(now, last?.distanceTo(l)?.toDouble() ?: 0.0)
            last = l
            // El que va en curso se anota cada minuto: si la pantalla se apaga con el auto, no se pierde.
            if (now - keptAt >= TRIP_KEEP_MS) {
                keptAt = now
                leg.finished(now, System.currentTimeMillis())?.let { history()?.keepOpen(it) }
            }
        }
    }
}

/**
 * El inicio está tapado del todo por algo opaco (estacionado, el auto o Llantas ya en grande; el tablero también
 * con la música o el mapa en grande): no se dibuja y lo que gasta (GPS, mapa, avisos del sistema) descansa.
 */
val LocalHomeCovered = compositionLocalOf { false }

/** Escucha el GPS mientras la pieza se ve (sin nada encima) y la app está al frente. */
@Composable
fun KeepTripRunning(trip: TripRepository) {
    // Tapado (el auto en grande, Llantas o estacionado encima), el GPS descansa.
    if (LocalHomeCovered.current) return
    LifecycleStartEffect(trip) {
        trip.acquire()
        onStopOrDispose { trip.release() }
    }
}

/**
 * La velocidad al día en el bus mientras esto exista, sin enseñarla: del escáner si está conectado y, si no, del GPS (solo
 * con su permiso ya dado; no pide nada ni conecta el escáner). Para saber si el auto va en marcha.
 */
@Composable
internal fun KeepSpeed(d: Dependencies) {
    if (d.obdIfCreated()?.state != ObdState.ON && d.trip.precise) KeepTripRunning(d.trip)
    d.bus.watch(Signal.SPEED)
}

/** Cuál de los ocho puntos cardinales ([R.array.compass_points], desde el norte) es el rumbo [bearing] en grados. */
internal fun compassIndex(bearing: Float): Int = (((bearing % 360f + 360f) % 360f + 22.5f) / 45f).toInt() % 8

/** La distancia en la unidad del usuario, con un decimal ("12.3"); la unidad con [distanceUnit]. */
@Composable
fun distanceText(meters: Double, miles: Boolean): String = String.format(currentLocale(), "%.1f", meters.metersToDistance(miles))

@Composable
private fun distanceUnit(miles: Boolean) = stringResource(if (miles) R.string.unit_mi else R.string.unit_km)

/** La velocidad sin decimales en la unidad del usuario (sin dato, 0); la unidad con [speedUnit]. */
@Composable
fun speedText(kmh: Float?, miles: Boolean): String = String.format(currentLocale(), "%.0f", (kmh ?: 0f).toMiles(miles))

@Composable
fun speedUnit(miles: Boolean) = stringResource(if (miles) R.string.unit_mph else R.string.unit_kmh)

/** Lo del viaje ya en texto, para la pieza Viaje y la carretera. [distanceWithUnit] = las dos juntas en el orden del idioma. */
class TripStats(val distance: String, val unit: String, val distanceWithUnit: String, val time: String, val average: String?, val heading: String?)

/**
 * Los datos del viaje en la unidad del usuario. El tiempo es el que llevas en movimiento y el promedio no cuenta
 * lo parado; un viaje que ya terminó ([TRIP_IDLE_MS] sin avanzar) se ve en cero aunque no llegue ningún punto.
 */
@Composable
fun rememberTripStats(trip: TripRepository, miles: Boolean): TripStats {
    val leg = trip.leg
    // Con la pantalla dormida la espera no avanza: al volver a la app se revisa otra vez.
    val starts = rememberStarts()
    val over by produceState(leg.over(SystemClock.elapsedRealtime()), leg, starts) {
        while (true) {
            val now = SystemClock.elapsedRealtime()
            value = leg.over(now)
            if (value || leg.lastAt == 0L) break
            delay(leg.lastAt + TRIP_IDLE_MS - now + 1)
        }
    }
    val shown = if (over) TripLeg() else leg
    val minutes = (shown.movingMs / 60_000).toInt()
    val locale = currentLocale()
    val points = stringArrayResource(R.array.compass_points)
    // Un viaje que ya terminó no tiene rumbo (el último se quedaba aunque ya no avanzaras).
    val heading = trip.bearing?.takeUnless { over }?.let { points[compassIndex(it)] }
    val average = shown.averageKmh()?.let { stringResource(R.string.value_with_unit, speedText(it.toFloat(), miles), speedUnit(miles)) }
    val distance = distanceText(shown.meters, miles)
    val unit = distanceUnit(miles)
    return TripStats(
        distance = distance,
        unit = unit,
        distanceWithUnit = stringResource(R.string.value_with_unit, distance, unit),
        time = String.format(locale, "%d:%02d", minutes / 60, minutes % 60),
        average = average,
        heading = heading,
    )
}

/**
 * Pieza Viaje: solo lo del viaje (la velocidad ya está en el velocímetro y la carretera): la
 * distancia en grande, el tiempo, la velocidad promedio y el rumbo. Sin permiso, el botón para activarla.
 */
@Composable
fun TripTile(d: Dependencies, time: Boolean = true, average: Boolean = true, heading: Boolean = true, service: Boolean = true) {
    val c = LocalColors.current
    val trip = d.trip
    val miles = d.prefs.units.miles
    val (granted, ask) = rememberGpsPermission(d)
    if (!granted) return ShortcutTile(Icons.location, stringResource(R.string.tile_trip), stringResource(R.string.tap_to_enable), ask)
    KeepTripRunning(trip)
    val stats = rememberTripStats(trip, miles)
    // Cada dato es una opción del widget (la distancia siempre va).
    val shownTime = stats.time.takeIf { time }
    val shownAverage = stats.average?.takeIf { average }
    val shownHeading = stats.heading?.takeIf { heading }
    val shownService = if (service) rememberServiceLeft(d) else null
    val locale = currentLocale()
    Card(Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxSize().padding(TilePadding)) {
            val width = maxWidth
            val height = maxHeight
            val tall = height > 120.dp
            // La distancia del tamaño que quepa (en un widget chico no se corta; en uno grande luce).
            val distanceSize = fitFont(stats.distance, width * 0.75f, height, if (tall) 0.3f else 0.5f, min = 24f, max = if (tall) 72f else 40f, extraChars = 1.5f)
            if (!tall) {
                // Una fila: la distancia y, a un lado, tiempo, promedio y rumbo en chico.
                Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    BigValue(stats.distance, stats.unit, distanceSize.toInt())
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        val line = if (shownTime != null && shownHeading != null) stringResource(R.string.two_parts, shownTime, shownHeading) else shownTime ?: shownHeading ?: ""
                        if (line.isNotEmpty()) Label(line, Typography.body, maxLines = 1)
                        if (shownAverage != null) Label(shownAverage, Typography.small, c.textMuted, maxLines = 1)
                        if (shownService != null) Label(
                            if (shownService.due) stringResource(R.string.service_distance_due) else stringResource(R.string.engine_service_left, shownService.distance),
                            Typography.small, if (shownService.due) c.danger else c.textMuted, maxLines = 1,
                        )
                    }
                }
            } else {
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Label(stringResource(R.string.tile_trip).uppercase(locale), Typography.label, c.textMuted, maxLines = 1, modifier = Modifier.weight(1f))
                        if (shownHeading != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Icon(Icons.navigate, c.accent, 14.dp)
                            Label(shownHeading, Typography.subtitle, c.accent, maxLines = 1)
                        }
                    }
                    BigValue(stats.distance, stats.unit, distanceSize.toInt())
                    // Tiempo y promedio bajo una línea fina, cada uno con su nombre arriba.
                    val stat = listOfNotNull(shownTime?.let { R.string.trip_time to it }, shownAverage?.let { R.string.trip_average to it })
                    if (stat.isNotEmpty() || shownService != null || width > 340.dp) Column {
                        Divider()
                        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(if (width > 340.dp) 28.dp else 16.dp)) {
                            for ((name, value) in stat) TripStat(stringResource(name), value)
                            if (shownService != null) TripStat(stringResource(R.string.reminder_service), shownService.distance, if (shownService.due) c.danger else c.text)
                            Spacer(Modifier.weight(1f))
                            if (width > 340.dp) ResetTripButton(trip)
                        }
                    }
                }
            }
        }
    }
}

/**
 * En las opciones de Velocímetro y Viaje: sin la ubicación precisa (Android 12+ deja dar solo la aproximada) la
 * velocidad y el viaje se quedan en 0. Nota con «Permitir» y, ya negada, «Permisos» (los ajustes de LiteDash).
 */
@Composable
internal fun PreciseLocationNote(trip: TripRepository, message: Int = R.string.precise_location_missing) {
    val context = LocalContext.current
    var denied by rememberSaveable { mutableStateOf(false) }
    // Se pide junto con la aproximada: en Android 12+ pedir solo la precisa se ignora.
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        trip.refreshPermission()
        denied = !trip.precise
    }
    // Al volver de los ajustes de Android ya puede estar dada.
    LifecycleResumeEffect(trip) {
        trip.refreshPermission()
        onPauseOrDispose { }
    }
    if (trip.precise) return
    Label(stringResource(message), Typography.small, LocalColors.current.warning)
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Button(stringResource(R.string.local_network_allow), { launcher.launch(LOCATION_PERMISSIONS) }, primary = true)
        if (denied) Button(stringResource(R.string.local_network_settings), { openAppSettings(context) })
    }
}

/**
 * «Buscando tu ubicación…» del mapa (widget y guía). Si no llega nada por algo que se puede arreglar, lo dice con su
 * botón (reporte ABE48D, Mi Pad 4 con Android 8.1: solo la aproximada y la red de Android sin dar nada): con la ubicación
 * de Android apagada, a sus ajustes; con solo la aproximada, pedir la precisa. Sin alto para los botones, solo el texto.
 */
@Composable
internal fun MapWaiting(trip: TripRepository, modifier: Modifier) {
    val context = LocalContext.current
    val c = LocalColors.current
    var locationOn by remember { mutableStateOf(true) }
    // Al volver de los ajustes de Android ya puede estar prendida (no se escucha nada mientras tanto).
    LifecycleResumeEffect(trip) {
        locationOn = context.getSystemService(LocationManager::class.java)?.let(LocationManagerCompat::isLocationEnabled) ?: true
        trip.refreshPermission()
        onPauseOrDispose { }
    }
    BoxWithConstraints(modifier) {
        val room = maxHeight >= MAP_WAITING_BUTTONS
        Column(Modifier.align(Alignment.Center).padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            // Con dato de satélites, cuántos ve (cambia solo cuando cambia la cuenta).
            val seen = trip.satellites
            val waiting = if (seen != null) pluralStringResource(R.plurals.map_waiting_satellites, seen, seen) else stringResource(R.string.map_waiting)
            Label(waiting, Typography.body, c.textMuted, maxLines = 2)
            // Con todo en orden y minutos sin un solo punto, lo que queda es la antena o un lugar techado (71B2B2).
            var stale by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) {
                delay(MAP_NO_SIGNAL_MS)
                stale = true
            }
            if (room) when (mapWaitingNote(trip.permitted, locationOn, trip.precise, stale)) {
                MapWaitingNote.LOCATION_OFF -> {
                    Label(stringResource(R.string.map_location_off), Typography.small, c.warning, maxLines = 2)
                    Button(stringResource(R.string.sys_location), { openSystemScreen(context, Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }, primary = true)
                }
                MapWaitingNote.NOT_PRECISE -> PreciseLocationNote(trip, R.string.map_precise_missing)
                MapWaitingNote.NO_SIGNAL -> Label(stringResource(R.string.map_no_signal), Typography.small, c.warning, maxLines = 3)
                null -> Unit
            }
        }
    }
}

/** Desde este alto caben el aviso y su botón bajo «Buscando tu ubicación…». */
private val MAP_WAITING_BUTTONS = 150.dp
/** Cuánto se espera un primer punto, con todo en orden, antes de sugerir revisar la antena. */
private const val MAP_NO_SIGNAL_MS = 3 * 60_000L

/** Lo que se dice bajo «Buscando tu ubicación…» cuando no llega ningún punto. */
internal enum class MapWaitingNote { LOCATION_OFF, NOT_PRECISE, NO_SIGNAL }

/**
 * Qué avisar mientras el mapa espera su primer punto: primero lo que se arregla con un botón (la ubicación de Android
 * apagada, solo la aproximada) y, con todo en orden y ya [stale] (minutos sin un punto), la antena o el cielo abierto
 * (71B2B2: GPS prendido, permiso preciso y más de una hora sin puntos ni satélites). Sin permiso, nada: eso lo pide el mapa.
 */
internal fun mapWaitingNote(permitted: Boolean, locationOn: Boolean, precise: Boolean, stale: Boolean): MapWaitingNote? = when {
    !permitted -> null
    !locationOn -> MapWaitingNote.LOCATION_OFF
    !precise -> MapWaitingNote.NOT_PRECISE
    stale -> MapWaitingNote.NO_SIGNAL
    else -> null
}

/** «Reiniciar» el viaje (en el widget ancho y en las opciones de Viaje y Carretera): no se deshace, se confirma. */
@Composable
internal fun ResetTripButton(trip: TripRepository) {
    Confirmed(
        stringResource(R.string.trip_reset), stringResource(R.string.trip_reset_question), stringResource(R.string.trip_reset),
        message = stringResource(R.string.trip_reset_message), action = trip::reset,
    )
}

/** Un número grande con su unidad en chico a un lado (como el reloj). */
@Composable
private fun BigValue(value: String, unit: String, size: Int) {
    Row(verticalAlignment = Alignment.Bottom) {
        Label(value, Typography.clock.copy(fontSize = size.sp), maxLines = 1)
        Label(unit, Typography.subtitle, LocalColors.current.textMuted, maxLines = 1, modifier = Modifier.padding(start = 6.dp, bottom = (size / 7).dp))
    }
}

/** Un dato del viaje: su nombre en chico arriba y el valor. */
@Composable
private fun TripStat(name: String, value: String, color: Color = LocalColors.current.text) {
    Column {
        Label(name, Typography.small, LocalColors.current.textMuted, maxLines = 1)
        Label(value, Typography.subtitle, color, maxLines = 1)
    }
}

/** Tras soltar el último el GPS, esto sigue prendido por si vuelve (cambio de pantalla, cajón de apps). */
private const val GPS_GRACE_MS = 4_000L

/** Sin puntos del GPS más que esto, su última velocidad deja de enseñarse (puentes y túneles cortos caben). */
internal const val SPEED_SILENT_MS = 10_000L

/** La velocidad que se enseña: la del GPS no cuenta si ya calló ([silent]); la del escáner, siempre. */
internal fun heardKmh(kmh: Float?, fromGps: Boolean, silent: Boolean): Float? = kmh.takeUnless { fromGps && silent }

/** Sin velocidad que enseñar: una raya, no «0» (parecería que vas parado). */
internal const val NO_SPEED = "—"

/** La velocidad del bus para enseñarla: null si viene del GPS y este calló. */
@Composable
fun watchShownSpeed(d: Dependencies): Float? =
    heardKmh(d.bus.watch(Signal.SPEED), d.bus.source(Signal.SPEED) == Source.GPS, d.trip.speedSilent)

/**
 * Quién usa el GPS, sin Android: [count] usuarios y si el retiro está pendiente (nadie lo usa, pero sigue prendido
 * hasta que se cumpla [GPS_GRACE_MS]).
 */
internal class GpsUsers {
    var count = 0
        private set
    private var stopPending = false

    /** Alguien lo pide; true = había un retiro pendiente y se cancela (sigue prendido). */
    fun acquire(): Boolean {
        count++
        return stopPending.also { stopPending = false }
    }

    /** Alguien lo suelta; true = ya nadie lo usa y hay que programar el retiro. */
    fun release(): Boolean {
        count = (count - 1).coerceAtLeast(0)
        if (count > 0) return false
        stopPending = true
        return true
    }

    /** Llegó la hora del retiro: true = nadie volvió y se apaga. */
    fun due(): Boolean = (stopPending && count == 0).also { stopPending = false }
}

/** Desde Android 10 no se vigila el GPS: soltarlo y pedirlo seguido puede trabar la ubicación del sistema (Android 14). */
private const val GPS_WATCH_MAX_API = 28

/** Cuánto sin puntos antes de volver a pedir el GPS, según los intentos ya hechos; el último se repite. */
private val GPS_RETRY_MS = longArrayOf(45_000L, 90_000L, 180_000L, 300_000L)

/**
 * Vigila que sigan llegando puntos, sin Android (reporte 6D31DC, Autochips 8227L: dejaron de llegar y el mapa y el
 * velocímetro se quedaron congelados). Los relojes son de arranque; 0 = nunca.
 */
internal class GpsWatch(private val api: Int) {
    /** Si quedó escuchando algún proveedor. */
    var listening = false
        private set

    /** Desde cuándo se pide el GPS sin que todos lo suelten. */
    var startedAt = 0L
        private set
    private var registeredAt = 0L
    private var fixAt = 0L

    /** Ya llegó un punto de GPS desde que se pidió: los de red dejan de contar (seguirían llegando con el GPS congelado). */
    private var gpsSeen = false

    /** Intentos desde el último punto. */
    private var attempts = 0

    /** Veces que se volvió a registrar por falta de puntos desde que abrió la app (para el reporte). */
    var repeats = 0
        private set

    /** Se intentó registrar; [any] = quedó al menos un proveedor. */
    fun registered(now: Long, any: Boolean) {
        listening = any
        registeredAt = now
        if (startedAt == 0L) startedAt = now
    }

    /** Llegó un punto ([gps] = del GPS, no de red); true = había intentos y la espera vuelve a la primera. */
    fun fix(now: Long, gps: Boolean): Boolean {
        if (gps) gpsSeen = true else if (gpsSeen) return false
        fixAt = now
        return (attempts > 0).also { attempts = 0 }
    }

    /**
     * En cuánto hay que volver a registrar (0 = ya); null = nada que vigilar: Android más nuevo, nadie lo usa o todavía
     * no llega el primer punto (buscando satélites, no congelado).
     */
    fun retryIn(now: Long, users: Int): Long? {
        if (api > GPS_WATCH_MAX_API || users == 0 || startedAt == 0L || fixAt < startedAt) return null
        val wait = GPS_RETRY_MS[attempts.coerceAtMost(GPS_RETRY_MS.lastIndex)]
        return (maxOf(fixAt, registeredAt) + wait - now).coerceAtLeast(0L)
    }

    /** Se va a registrar otra vez: la siguiente espera es más larga. */
    fun retried() {
        attempts++
        repeats++
    }

    /** Nadie lo usa y se apagó. */
    fun stopped() {
        listening = false
        startedAt = 0L
        attempts = 0
        gpsSeen = false
    }
}

/** Cuenta los satélites que ve el GPS y los que usa en la posición. */
@RequiresApi(Build.VERSION_CODES.N)
private class SatelliteWatch(private val onCount: (seen: Int, used: Int) -> Unit) : GnssStatus.Callback() {
    override fun onSatelliteStatusChanged(status: GnssStatus) {
        val seen = status.satelliteCount
        var used = 0
        for (i in 0 until seen) if (status.usedInFix(i)) used++
        onCount(seen, used)
    }
}

/** Dos puntos del mismo tipo que llegan a menos de esto son el mismo: el pasivo repite los nuestros. */
private const val SAME_FIX_MS = 500L

/**
 * ¿Este punto ya se usó? Si llegó a menos de [SAME_FIX_MS] del anterior de su tipo ([sinceLastMs]): el pasivo entrega
 * otra vez el nuestro, o una app que pide más seguido.
 */
internal fun isRepeatFix(sinceLastMs: Long): Boolean = sinceLastMs in 0 until SAME_FIX_MS

/** Qué se hace con un punto: nada, solo mover el mapa (red, fused) o todo (GPS: velocidad, rumbo y viaje). */
internal enum class FixUse { SKIP, MAP, FULL }

/**
 * El filtro de puntos, igual para los nuestros y los del pasivo: un repetido no cuenta; uno de [gps] cuenta todo; uno de
 * red o fused solo mueve el mapa, y solo si el último de GPS tiene [sinceGpsMs] ≥ [GPS_FRESH_MS] (nunca pisa uno bueno reciente).
 */
internal fun fixUse(gps: Boolean, repeat: Boolean, sinceGpsMs: Long): FixUse = when {
    repeat -> FixUse.SKIP
    gps -> FixUse.FULL
    sinceGpsMs >= GPS_FRESH_MS -> FixUse.MAP
    else -> FixUse.SKIP
}

/** Los relojes de llegada (de arranque; 0 = nunca) de los puntos que se aceptan, por separado los del GPS. */
internal class FixClocks {
    /** El último de cualquier tipo, el último del GPS y el último de otro (red, fused). */
    var at = 0L
        private set
    var gpsAt = 0L
        private set
    private var otherAt = 0L

    /** Llega un punto a las [now]: qué se hace con él ([fixUse]); si no se salta, queda anotado. */
    fun take(gps: Boolean, now: Long): FixUse {
        val use = fixUse(gps, isRepeatFix(now - if (gps) gpsAt else otherAt), now - gpsAt)
        if (use == FixUse.SKIP) return use
        at = now
        if (gps) gpsAt = now else otherAt = now
        return use
    }
}

/** ¿El último punto (que llegó a las [fixAt], 0 = ninguno) es de hace no más de [within]? */
internal fun recentFix(fixAt: Long, now: Long, within: Long): Boolean = fixAt != 0L && now - fixAt <= within

/** Sin escuchar más que esto, el último rumbo se olvida. */
private const val BEARING_STALE_MS = 5 * 60_000L

/** Avance mínimo para calcular el rumbo con dos lecturas (menos, el error del GPS lo voltea). */
private const val COURSE_METERS = 8f

/** Más imprecisión que esto (grados) y el rumbo del GPS no se usa. */
private const val MAX_BEARING_ERROR = 20f

/** Sin velocidad del GPS: lecturas con más error que esto (metros) no cuentan para el rumbo. */
private const val COURSE_ACCURACY = 20f

/** Sin velocidad del GPS: dos lecturas más separadas que esto (segundos) no dan rumbo (sería deriva de estacionado). */
private const val COURSE_MAX_SECONDS = 10.0

/**
 * El rumbo que se usa: el del GPS, salvo 0° exacto, que algunas pantallas mandan siempre (el mapa se quedaba al norte);
 * ahí, el del avance, y sin avance aún, ninguno (se queda el último). Ir justo al norte da casi lo mismo por el avance.
 */
internal fun pickHeading(gps: Float?, moved: Float?): Float? = gps?.takeUnless { it == 0f } ?: moved

/** Qué hacer con una lectura sin velocidad del GPS: empezar a medir desde ella, esperar más avance o girar el mapa. */
internal enum class CourseStep { START_OVER, WAIT, TURN }

/**
 * Sin velocidad del GPS: [meters] desde la lectura de antes (null = no hay), el error de esta en metros y los relojes de
 * las dos (nanos de arranque; 0 = la pantalla no lo da). Imprecisa o muy separada de la anterior: se vuelve a empezar;
 * avance menor a [COURSE_METERS] o a 1.5 veces el error: se espera (estacionado, el punto «camina» solo).
 */
internal fun courseStep(meters: Float?, accuracy: Float, fromNanos: Long, nanos: Long): CourseStep = when {
    meters == null || accuracy > COURSE_ACCURACY -> CourseStep.START_OVER
    fromNanos != 0L && nanos != 0L && (nanos - fromNanos) / 1e9 > COURSE_MAX_SECONDS -> CourseStep.START_OVER
    meters < maxOf(COURSE_METERS, accuracy * 1.5f) -> CourseStep.WAIT
    else -> CourseStep.TURN
}
