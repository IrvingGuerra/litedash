package com.irvingguerra.litedash

import android.content.Context
import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import com.irvingguerra.litedash.core.ui.Button
import com.irvingguerra.litedash.core.ui.Icons
import com.irvingguerra.litedash.core.ui.Label
import com.irvingguerra.litedash.core.ui.LocalColors
import com.irvingguerra.litedash.core.ui.Segmented
import com.irvingguerra.litedash.core.ui.SwitchRow
import com.irvingguerra.litedash.core.ui.Typography
import com.irvingguerra.litedash.core.vehicle.Signal
import com.irvingguerra.litedash.feature.obd.ObdState
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.delay

/** Con menos rpm que esto el motor está apagado (algunos autos dan 0 o un número suelto con la llave puesta). */
private const val RUNNING_RPM = 300f

/** Un hueco más largo entre lecturas (pantalla dormida, escáner que se trabó) no se cuenta. */
private const val MAX_STEP_MS = 5_000L

/** Cada cuánto de motor encendido se guarda en el archivo (si Android mata la app, se pierde a lo más esto). */
private const val SAVE_EVERY_MS = 60_000L

/** «Recordarme después» en el aviso del servicio: lo esconde por estas horas de motor. */
private const val SNOOZE_MS = 10 * 3_600_000L

/** Las opciones de «Servicio cada» (horas de motor); 0 = sin aviso. */
internal val ENGINE_SERVICE_HOURS = listOf(0, 100, 150, 200, 250)

internal fun engineRunning(rpm: Float?) = rpm != null && rpm >= RUNNING_RPM

/** Lo que se suma entre dos lecturas: nada si el motor no anda o si pasó demasiado tiempo. */
internal fun engineStep(dtMs: Long, rpm: Float?) = if (dtMs in 1..MAX_STEP_MS && engineRunning(rpm)) dtMs else 0L

/** Ya toca el servicio: pasaron [everyH] horas de motor desde el último y no se pospuso. */
internal fun engineServiceDue(ms: Long, serviceAtMs: Long, everyH: Int, snoozeUntilMs: Long) =
    everyH > 0 && ms - serviceAtMs >= everyH * 3_600_000L && ms >= snoozeUntilMs

/** Horas que faltan para el servicio (0 si ya toca). */
internal fun engineServiceLeftMs(ms: Long, serviceAtMs: Long, everyH: Int) = (serviceAtMs + everyH * 3_600_000L - ms).coerceAtLeast(0L)

/**
 * Las horas de motor contadas por LiteDash (no las del auto: casi ningún auto las da por OBD) y el último servicio. Un
 * archivo de ajustes propio, que solo se abre con el horómetro prendido.
 */
class EngineHoursStore private constructor(context: Context) {
    private val p = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** Motor encendido en total, en ms. */
    var ms by mutableLongStateOf(p.getLong(KEY_MS, 0L))
        private set

    /** Cuándo se empezó a contar (hora del reloj); 0 = aún nada. */
    var since by mutableLongStateOf(p.getLong(KEY_SINCE, 0L))
        private set

    var serviceAtMs by mutableLongStateOf(p.getLong(KEY_SERVICE_AT, 0L))
        private set

    var snoozeUntilMs by mutableLongStateOf(p.getLong(KEY_SNOOZE, 0L))
        private set

    fun add(step: Long) {
        if (step <= 0L) return
        if (since == 0L) since = System.currentTimeMillis()
        ms += step
    }

    fun save() = p.edit {
        putLong(KEY_MS, ms)
        putLong(KEY_SINCE, since)
        putLong(KEY_SERVICE_AT, serviceAtMs)
        putLong(KEY_SNOOZE, snoozeUntilMs)
    }

    /** «Servicio hecho»: el siguiente se cuenta desde ahora. */
    fun serviceDone() {
        serviceAtMs = ms
        snoozeUntilMs = 0L
        save()
    }

    /** Al elegir otro intervalo, el siguiente servicio se cuenta desde ahora (no avisa de golpe con horas de antes). */
    fun newInterval() = serviceDone()

    fun later() {
        snoozeUntilMs = ms + SNOOZE_MS
        save()
    }

    companion object {
        private const val FILE = "engine_hours"
        private const val KEY_MS = "ms"
        private const val KEY_SINCE = "since"
        private const val KEY_SERVICE_AT = "service_at_ms"
        private const val KEY_SNOOZE = "snooze_until_ms"

        @Volatile private var instance: EngineHoursStore? = null

        // Se crea perezoso desde la composición que lo pide (con Snapshot.global esa misma composición tronaba al
        // leerlo). Solo se escribe desde efectos y toques, en el hilo principal.
        fun get(context: Context): EngineHoursStore = instance ?: synchronized(this) {
            instance ?: EngineHoursStore(context.applicationContext).also { instance = it }
        }
    }
}

@Composable
private fun rememberEngineHours(): EngineHoursStore {
    val context = LocalContext.current
    return remember { EngineHoursStore.get(context) }
}

/**
 * Cuenta las horas con el horómetro prendido y el escáner conectado: pide las rpm y suma cada segundo con el motor
 * andando. Vive en el inicio (como el registro de viajes), así sigue contando con otra app al frente.
 */
@Composable
fun EngineHoursEffect(d: Dependencies) {
    val on = d.prefs.engineHours
    val obd = rememberObd(d, on)
    if (!on || obd?.state != ObdState.ON) return
    val store = rememberEngineHours()
    DisposableEffect(Unit) {
        d.bus.want(Signal.RPM)
        onDispose {
            d.bus.unwant(Signal.RPM)
            store.save()
        }
    }
    LaunchedEffect(obd) {
        var last = SystemClock.elapsedRealtime()
        var unsaved = 0L
        while (true) {
            delay(1_000)
            val now = SystemClock.elapsedRealtime()
            val step = if (obd.carSilent) 0L else engineStep(now - last, d.bus.value(Signal.RPM))
            last = now
            store.add(step)
            unsaved += step
            if (unsaved >= SAVE_EVERY_MS) {
                store.save()
                unsaved = 0L
            }
        }
    }
}

/** «123.4 h». */
@Composable
private fun hoursText(ms: Long): String {
    val locale = currentLocale()
    return stringResource(R.string.value_with_unit, String.format(locale, "%.1f", ms / 3_600_000f), stringResource(R.string.unit_hours))
}

/** Las horas en la barra de arriba: solo se vuelve a dibujar cada décima de hora (redondeada como en el Taller); en rojo si toca el servicio. */
@Composable
internal fun EngineHoursDatum(d: Dependencies) {
    val store = rememberEngineHours()
    val every = d.prefs.engineServiceH
    val tenths by remember(store) { derivedStateOf { (store.ms + 180_000L) / 360_000L } }
    val due by remember(store, every) { derivedStateOf { engineServiceDue(store.ms, store.serviceAtMs, every, store.snoozeUntilMs) } }
    TopDatum(Icons.engine, String.format(currentLocale(), "%.1f", tenths / 10f), stringResource(R.string.unit_hours), due)
}

/** Taller → Viajes y horas: prender el horómetro, ver las horas y el servicio cada N horas. */
@Composable
internal fun EngineHoursCard(d: Dependencies, show: Boolean = false, onShown: () -> Unit = {}) {
    // Llegaron tocando las horas de la barra de arriba: la tarjeta (queda debajo de los viajes) se trae a la vista una vez.
    val intoView = remember { BringIntoViewRequester() }
    if (show) LaunchedEffect(Unit) {
        // Un cuadro después: la tarjeta ya tiene su lugar en la lista.
        withFrameNanos { }
        intoView.bringIntoView()
        onShown()
    }
    Box(Modifier.bringIntoViewRequester(intoView)) { EngineHoursCardBody(d) }
}

@Composable
private fun EngineHoursCardBody(d: Dependencies) {
    val c = LocalColors.current
    val prefs = d.prefs
    SettingsCard(stringResource(R.string.engine_hours)) {
        SwitchRow(stringResource(R.string.engine_hours_count), prefs.engineHours, { prefs.engineHours = it }, stringResource(R.string.engine_hours_help))
        if (!prefs.engineHours) return@SettingsCard
        val store = rememberEngineHours()
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Label(hoursText(store.ms), Typography.title)
            if (store.since > 0L) {
                val locale = currentLocale()
                val date = remember(store.since, locale) { DateFormat.getDateInstance(DateFormat.MEDIUM, locale).format(Date(store.since)) }
                Label(stringResource(R.string.engine_hours_since, date), Typography.small, c.textMuted)
            }
        }
        Label(stringResource(R.string.engine_service_every), Typography.label, c.textMuted)
        val never = stringResource(R.string.home_after_idle_never)
        val hours = stringResource(R.string.unit_hours)
        Segmented(
            ENGINE_SERVICE_HOURS.map { it to if (it == 0) never else stringResource(R.string.value_with_unit, it.toString(), hours) },
            prefs.engineServiceH,
            { if (it != prefs.engineServiceH) { prefs.engineServiceH = it; if (it > 0) store.newInterval() } },
        )
        // El otro servicio (por fecha) vive en Recordatorios: que se sepa que son dos.
        Label(stringResource(R.string.engine_service_by_date), Typography.small, c.textMuted)
        val every = prefs.engineServiceH
        if (every <= 0) return@SettingsCard
        val due = engineServiceDue(store.ms, store.serviceAtMs, every, 0L)
        Label(
            if (due) stringResource(R.string.engine_service_due) else stringResource(R.string.engine_service_left, hoursText(engineServiceLeftMs(store.ms, store.serviceAtMs, every))),
            Typography.body,
            if (due) c.danger else c.text,
        )
        Confirmed(
            stringResource(R.string.engine_service_done),
            stringResource(R.string.engine_service_done_question),
            stringResource(R.string.reminder_done),
            primary = due,
            destructive = false,
        ) { store.serviceDone() }
    }
}

/** ¿Puede salir el aviso del servicio? Con el módulo OBD apagado no (06-A1): su ajuste vive en el Taller, que no se ve. */
internal fun engineServiceBannerAllowed(obdModule: Boolean, hoursOn: Boolean, every: Int) = obdModule && hoursOn && every > 0

/** Aviso en el inicio cuando toca el servicio por horas; «Hecho» empieza a contar otra vez. */
@Composable
fun EngineServiceBanner(d: Dependencies) {
    val every = d.prefs.engineServiceH
    if (!engineServiceBannerAllowed(d.obdModule, d.prefs.engineHours, every)) return
    val store = rememberEngineHours()
    // Solo se vuelve a dibujar cuando cambia «toca o no», no con cada segundo contado.
    val due by remember(store, every) { derivedStateOf { engineServiceDue(store.ms, store.serviceAtMs, every, store.snoozeUntilMs) } }
    if (!due) return
    Notice(stringResource(R.string.engine_service_due), Icons.engine) {
        Button(stringResource(R.string.reminder_later), { store.later() })
        Button(stringResource(R.string.reminder_done), { store.serviceDone() }, primary = true)
    }
}
