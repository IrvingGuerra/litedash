package com.irvingguerra.litedash

import android.content.Context
import android.os.SystemClock
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.lifecycle.compose.LifecycleStartEffect
import com.irvingguerra.litedash.core.ui.Button
import com.irvingguerra.litedash.core.ui.Icons
import com.irvingguerra.litedash.core.ui.Label
import com.irvingguerra.litedash.core.ui.LocalColors
import com.irvingguerra.litedash.core.ui.Segmented
import com.irvingguerra.litedash.core.ui.TextInput
import com.irvingguerra.litedash.core.ui.Typography
import com.irvingguerra.litedash.core.vehicle.Signal
import com.irvingguerra.litedash.core.vehicle.Source
import com.irvingguerra.litedash.core.vehicle.VehicleBus
import com.irvingguerra.litedash.feature.obd.ObdState
import com.irvingguerra.litedash.feature.obd.ownSignalName
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlinx.coroutines.delay

/** Las opciones de «Servicio cada», en km: unas para quien usa kilómetros y otras (millas redondas) para quien usa millas. 0 = sin aviso. */
internal val SERVICE_KM = listOf(0, 5_000, 7_500, 10_000, 15_000)
internal val SERVICE_KM_FOR_MILES = listOf(0, 4_828, 8_047, 12_070, 16_093)

/** Más lento que esto no cuenta: parado, el GPS da velocidades sueltas. */
private const val MOVING_KMH = 3f

/** Más rápido que esto no es un auto: una lectura mala no suma. */
private const val MAX_KMH = 300f

/** Un hueco más largo entre lecturas (pantalla dormida, GPS perdido) no se cuenta con la velocidad. */
private const val MAX_SPEED_STEP_MS = 5_000L

/** Lo más que se cree de un brinco del contador del auto entre dos lecturas; más es otro auto o un dato malo. */
private const val MAX_CAR_STEP_KM = 3_000

/** Ya conectado y con el auto contestando, lo que se espera a su contador antes de darlo por perdido. */
private const val CAR_COUNTER_WAIT_MS = 30_000L

/** «Recordarme después»: el aviso regresa tras recorrer esto. */
private const val SNOOZE_M = 200_000.0

/** Cada cuánto recorrido se guarda en el archivo (si Android mata la app, se pierde a lo más esto). */
private const val SAVE_EVERY_M = 500.0

/** Lo más que se escribe en el campo del recorrido ("123456"). */
private const val DISTANCE_TEXT_MAX = 6

/** Metros recorridos entre dos lecturas de la velocidad; nada parado, con un dato absurdo o tras un hueco largo. */
internal fun speedStepM(dtMs: Long, kmh: Float?): Double =
    if (kmh != null && dtMs in 1..MAX_SPEED_STEP_MS && kmh >= MOVING_KMH && kmh <= MAX_KMH) kmh / 3.6 * dtMs / 1000.0 else 0.0

/** El contador del auto llega hasta aquí y muchos se quedan fijos en ese tope: ya no sirve para contar. */
internal const val CAR_COUNTER_FULL_KM = 65_535

/** Ya conectado, entre dos lecturas seguidas el contador sube a lo más esto; más (o bajar) es otra computadora contestando. */
private const val MAX_LIVE_STEP_KM = 5

/** Si el contador bajó (se borraron los códigos), se cuenta lo que lleva solo si es poco; si no, es otro auto. */
private const val MAX_AFTER_RESET_KM = 100

/**
 * Km que sumar al pasar el contador del auto (distancia desde que se borraron los códigos) de [lastKm] a [nowKm].
 * Sin lectura anterior, nada (ahí empieza). En la primera lectura tras conectar ([first]) cuenta lo que avanzó, también
 * con LiteDash cerrada; si bajó, se borraron los códigos y cuenta lo poco que lleva desde entonces; un brinco enorme es
 * otro auto: nada. Ya conectado solo cuenta subidas chicas: un brinco o una bajada es otra computadora del auto
 * contestando con su propio contador.
 */
internal fun carStepKm(lastKm: Int?, nowKm: Int, first: Boolean): Int {
    if (lastKm == null || nowKm < 0) return 0
    val step = nowKm - lastKm
    return when {
        !first -> if (step in 0..MAX_LIVE_STEP_KM) step else 0
        step >= 0 -> if (step <= MAX_CAR_STEP_KM) step else 0
        else -> if (nowKm <= MAX_AFTER_RESET_KM) nowKm else 0
    }
}

/**
 * El contador del auto que se guarda tras leer [nowKm]. Ya conectado, una bajada chica no lo mueve: con dos computadoras
 * que difieren por poco y se turnan, cada regreso a la mayor sumaría km que nadie recorrió.
 */
internal fun keptCarKm(lastKm: Int?, nowKm: Int, first: Boolean): Int =
    if (!first && lastKm != null && lastKm - nowKm in 1..MAX_LIVE_STEP_KM) lastKm else nowKm

/**
 * Cuándo se da por perdido el contador del auto. Solo cuenta el tiempo en que el auto sí contesta otra cosa: con el motor
 * apagado calla todo y el contador se conserva, para sumar al volver lo andado con LiteDash cerrada.
 */
internal class CarCounterWait(private var since: Long) {
    /** Llegó el contador. */
    fun seen(now: Long) {
        since = now
    }

    /** No llegó: ¿ya se da por perdido? [given] = este auto dice darlo; [answers] = contesta algún otro dato. */
    fun lost(now: Long, given: Boolean, answers: Boolean): Boolean {
        if (given && !answers) since = now
        return now - since > CAR_COUNTER_WAIT_MS
    }
}

/**
 * El auto contesta algo de lo que se le pide (sin contar lo que sale del adaptador o de LiteDash, que sigue con el motor
 * apagado, ni los datos propios, que pueden estar mal escritos). Si no se le pide nada más
 * que su contador no hay con qué saberlo: cuenta como que contesta, y la espera corre.
 */
private fun carAnswers(bus: VehicleBus): Boolean {
    val others = bus.wanted.filter { it != Signal.VOLTAGE && it != Signal.TRIP_CONSUMPTION && it != Signal.RANGE && it != Signal.DISTANCE_CLEARED && ownSignalName(it) == null }
    return others.isEmpty() || others.any { bus.value(it) != null && bus.source(it) == Source.OBD }
}

/** Ya toca: se recorrieron [everyKm] desde el último servicio y no se pospuso. */
internal fun serviceDistanceDue(meters: Double, everyKm: Int, snoozeUntilM: Double) =
    everyKm > 0 && meters >= everyKm * 1000.0 && meters >= snoozeUntilM

/** Metros que faltan para el servicio (0 si ya toca). */
internal fun serviceDistanceLeftM(meters: Double, everyKm: Int) = (everyKm * 1000.0 - meters).coerceAtLeast(0.0)

/** Lo escrito en el campo del recorrido (en la unidad del usuario), en metros; null = no es un número. */
internal fun parseDistanceM(text: String, miles: Boolean): Double? =
    text.trim().toIntOrNull()?.takeIf { it >= 0 }?.let { it * (if (miles) KM_PER_MILE else 1f) * 1000.0 }

/**
 * Lo recorrido desde el último servicio, contado por LiteDash. Un archivo de ajustes propio, que solo se abre con el
 * aviso por kilometraje elegido.
 */
class ServiceDistanceStore private constructor(context: Context) {
    private val p = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** Metros desde el último servicio. */
    var meters by mutableDoubleStateOf(p.getLong(KEY_M, 0L).toDouble())
        private set

    var snoozeUntilM by mutableDoubleStateOf(p.getLong(KEY_SNOOZE, 0L).toDouble())
        private set

    /** La última lectura del contador del auto, en km; null = este auto no lo da (o aún no se lee). */
    var carKm: Int? = p.getInt(KEY_CAR_KM, -1).takeIf { it >= 0 }
        private set

    fun add(m: Double) {
        if (m > 0.0) meters += m
    }

    /** Llegó el contador del auto: suma lo que avanzó desde la lectura anterior. true = cambió algo que guardar. */
    fun carReads(km: Int, first: Boolean): Boolean {
        val kept = keptCarKm(carKm, km, first)
        if (kept == carKm) return false
        add(carStepKm(carKm, km, first) * 1000.0)
        carKm = kept
        return true
    }

    /** El contador del auto dejó de llegar: la siguiente lectura (si vuelve) empieza de nuevo, sin sumar el brinco. */
    fun forgetCar() {
        carKm = null
        save()
    }

    fun save() = p.edit {
        putLong(KEY_M, meters.roundToLong())
        putLong(KEY_SNOOZE, snoozeUntilM.roundToLong())
        putInt(KEY_CAR_KM, carKm ?: -1)
    }

    /** El usuario corrige lo recorrido (o «Servicio hecho» = 0): un «después» pendiente ya no aplica. */
    fun set(m: Double) {
        meters = m
        snoozeUntilM = 0.0
        save()
    }

    fun later() {
        snoozeUntilM = meters + SNOOZE_M
        save()
    }

    companion object {
        private const val FILE = "service_distance"
        private const val KEY_M = "m"
        private const val KEY_SNOOZE = "snooze_until_m"
        private const val KEY_CAR_KM = "car_km"

        @Volatile private var instance: ServiceDistanceStore? = null

        // Perezoso, desde la composición que lo pide (igual que el horómetro). Solo se escribe en el hilo principal.
        fun get(context: Context): ServiceDistanceStore = instance ?: synchronized(this) {
            instance ?: ServiceDistanceStore(context.applicationContext).also { instance = it }
        }
    }
}

@Composable
private fun rememberServiceDistance(): ServiceDistanceStore {
    val context = LocalContext.current
    return remember { ServiceDistanceStore.get(context) }
}

/**
 * Cuenta lo recorrido con el aviso por kilometraje elegido. Con el escáner conectado usa el contador del auto (PID 31:
 * también trae lo andado con LiteDash cerrada); si el auto no lo da, la velocidad del escáner. Sin escáner, la del GPS,
 * que aquí se prende mientras el inicio está en pantalla. Vive en el inicio, como el horómetro.
 */
@Composable
fun ServiceDistanceEffect(d: Dependencies) {
    val on = d.prefs.serviceKm > 0
    val obd = rememberObd(d, on)
    if (!on) return
    val store = rememberServiceDistance()
    val scanner = d.obdAuto
    // Sin escáner guardado la velocidad sale del GPS: se pide (si ya hay permiso; aquí no se pregunta).
    if (!scanner) KeepTripRunning(d.trip)
    val connected = obd?.state == ObdState.ON
    // Con el escáner: por la velocidad solo si el auto no da su contador (nunca se ha leído, o ya no llega).
    var bySpeed by remember(connected) { mutableStateOf(store.carKm == null) }
    DisposableEffect(connected) {
        if (connected) d.bus.want(Signal.DISTANCE_CLEARED)
        onDispose {
            if (connected) d.bus.unwant(Signal.DISTANCE_CLEARED)
            store.save()
        }
    }
    DisposableEffect(connected && bySpeed) {
        val wants = connected && bySpeed
        if (wants) d.bus.want(Signal.SPEED)
        onDispose { if (wants) d.bus.unwant(Signal.SPEED) }
    }
    LaunchedEffect(connected, scanner) {
        val start = SystemClock.elapsedRealtime()
        val counter = CarCounterWait(start)
        var carSeen = false
        var last = start
        var unsaved = 0.0
        while (true) {
            delay(1_000)
            val now = SystemClock.elapsedRealtime()
            val dt = now - last
            last = now
            val car = d.bus.value(Signal.DISTANCE_CLEARED)
                ?.takeIf { connected && d.bus.source(Signal.DISTANCE_CLEARED) == Source.OBD && it < CAR_COUNTER_FULL_KM }
            when {
                car != null -> {
                    bySpeed = false
                    counter.seen(now)
                    if (store.carReads(car.roundToInt(), first = !carSeen)) unsaved = SAVE_EVERY_M
                    carSeen = true
                }
                // Daba su contador y ya no llega (otro auto, otro adaptador o se llenó): se olvida y se sigue con la velocidad.
                connected && !bySpeed -> if (counter.lost(now, given = obd?.canRead(Signal.DISTANCE_CLEARED) == true, answers = carAnswers(d.bus))) {
                    store.forgetCar()
                    bySpeed = true
                }
                // Este auto da su contador y el escáner aún no conecta: al conectar llega todo junto; con la velocidad se contaría doble.
                scanner && !connected && store.carKm != null -> Unit
                else -> {
                    // La velocidad del GPS solo vale con puntos recientes del GPS: sin señal se queda con la última, aunque la red
                    // siga dando puntos.
                    val gps = d.bus.source(Signal.SPEED) == Source.GPS
                    val stale = gps && !recentFix(d.trip.lastGpsAt, now, MAX_SPEED_STEP_MS)
                    val silent = connected && obd?.carSilent == true
                    val step = if (stale || silent) 0.0 else speedStepM(dt, d.bus.value(Signal.SPEED))
                    store.add(step)
                    unsaved += step
                }
            }
            if (unsaved >= SAVE_EVERY_M) {
                store.save()
                unsaved = 0.0
            }
        }
    }
}

/** «5,000 km» / «3,000 mi»: [meters] redondeado en la unidad del usuario. */
@Composable
private fun distanceWithUnit(meters: Double, miles: Boolean): String = stringResource(
    R.string.value_with_unit,
    String.format(currentLocale(), "%,d", (meters / 1000.0 / (if (miles) KM_PER_MILE else 1f)).roundToLong()),
    stringResource(if (miles) R.string.unit_mi else R.string.unit_km),
)

/** Ajustes → Tu auto → Recordatorios: el servicio cada tantos km, lo recorrido (se puede corregir) y «Servicio hecho». */
@Composable
internal fun ServiceDistanceCard(d: Dependencies) {
    val c = LocalColors.current
    val prefs = d.prefs
    val miles = prefs.units.miles
    SettingsCard(stringResource(R.string.service_distance), stringResource(R.string.service_distance_help)) {
        Label(stringResource(R.string.engine_service_every), Typography.label, c.textMuted)
        val never = stringResource(R.string.home_after_idle_never)
        val options = (if (miles) SERVICE_KM_FOR_MILES else SERVICE_KM).map { it to if (it == 0) never else distanceWithUnit(it * 1000.0, miles) }
        val every = prefs.serviceKm
        // Elegido en la otra unidad (se cambió de km a millas o al revés): se marca la opción más cercana.
        val chosen = if (every <= 0) 0 else options.filter { it.first > 0 }.minBy { kotlin.math.abs(it.first - every) }.first
        Segmented(options, chosen, { prefs.serviceKm = it })
        if (every <= 0) return@SettingsCard
        val store = rememberServiceDistance()
        Label(stringResource(R.string.service_distance_since), Typography.label, c.textMuted)
        val shown = (store.meters / 1000.0 / (if (miles) KM_PER_MILE else 1f)).roundToLong()
        // Lo que el usuario teclea se queda como lo dejó; lo que va sumando el auto lo refresca solo cuando no está escribiendo.
        var text by remember { mutableStateOf(shown.toString()) }
        var typed by remember { mutableStateOf(false) }
        if (!typed && text != shown.toString()) text = shown.toString()
        // Se guarda al terminar («Listo», soltar el campo o salir), no con cada tecla; vacío = se queda lo que había.
        val save by rememberUpdatedState {
            if (typed) {
                typed = false
                parseDistanceM(text, miles)?.let(store::set)
            }
        }
        LifecycleStartEffect(Unit) { onStopOrDispose { save() } }
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextInput(
                text,
                { t ->
                    text = t.filter(Char::isDigit).take(DISTANCE_TEXT_MAX)
                    typed = true
                },
                "0",
                Modifier.width(160.dp).onFocusChanged { if (!it.hasFocus) save() },
                onDone = { save() },
                number = true,
            )
            Spacer(Modifier.width(12.dp))
            Label(stringResource(if (miles) R.string.unit_mi else R.string.unit_km), Typography.body, c.text)
        }
        val due = serviceDistanceDue(store.meters, every, 0.0)
        Label(
            if (due) stringResource(R.string.service_distance_due) else stringResource(R.string.engine_service_left, distanceWithUnit(serviceDistanceLeftM(store.meters, every), miles)),
            Typography.body,
            if (due) c.danger else c.text,
        )
        Confirmed(
            stringResource(R.string.engine_service_done),
            stringResource(R.string.service_distance_done_question),
            stringResource(R.string.reminder_done),
            primary = due,
            destructive = false,
        ) {
            typed = false
            store.set(0.0)
        }
    }
}

/** Lo que falta para el servicio, para el widget Viaje: la distancia con su unidad y si ya toca. */
internal class ServiceLeft(val distance: String, val due: Boolean)

/** Lo que falta ya redondeado a la unidad que se ve ([units]) y si ya toca ([due]). */
internal data class RoundedServiceLeft(val units: Long, val due: Boolean)

/**
 * Lo que falta con [meters] recorridos, en unidades de [unitM] metros. [RoundedServiceLeft.due] sale de los metros reales,
 * como en el aviso del inicio y en Ajustes: a 400 m del servicio se ve 0, pero todavía no toca.
 */
internal fun roundedServiceLeft(meters: Double, everyKm: Int, unitM: Double) =
    RoundedServiceLeft((serviceDistanceLeftM(meters, everyKm) / unitM).roundToLong(), serviceDistanceDue(meters, everyKm, 0.0))

/**
 * Cuánto falta para el servicio por kilometraje (D#143), o null con el recordatorio apagado. Redondeado a la unidad:
 * solo se vuelve a dibujar cuando cambia el número que se ve o si ya toca, no con cada metro contado.
 */
@Composable
internal fun rememberServiceLeft(d: Dependencies): ServiceLeft? {
    val every = d.prefs.serviceKm
    if (every <= 0) return null
    val miles = d.prefs.units.miles
    val store = rememberServiceDistance()
    val unitM = 1000.0 * (if (miles) KM_PER_MILE else 1f)
    val left by remember(store, every, unitM) { derivedStateOf { roundedServiceLeft(store.meters, every, unitM) } }
    return ServiceLeft(distanceWithUnit(left.units * unitM, miles), left.due)
}

/** ¿Toca mostrar el aviso del servicio por kilometraje? Con el recordatorio apagado no abre su archivo. */
@Composable
internal fun rememberServiceDistanceDue(d: Dependencies): Boolean {
    val every = d.prefs.serviceKm
    if (every <= 0) return false
    val store = rememberServiceDistance()
    // Solo se vuelve a dibujar cuando cambia «toca o no», no con cada metro contado.
    val due by remember(store, every) { derivedStateOf { serviceDistanceDue(store.meters, every, store.snoozeUntilM) } }
    return due
}

/** Aviso en el inicio cuando toca el servicio por kilometraje; «Hecho» empieza a contar otra vez. */
@Composable
fun ServiceDistanceBanner(d: Dependencies) {
    if (!rememberServiceDistanceDue(d)) return
    val store = rememberServiceDistance()
    Notice(stringResource(R.string.service_distance_due), Icons.bell) {
        Button(stringResource(R.string.reminder_later), { store.later() })
        Button(stringResource(R.string.reminder_done), { store.set(0.0) }, primary = true)
    }
}
