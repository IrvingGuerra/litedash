package com.irvingguerra.litedash

import android.content.ActivityNotFoundException
import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.irvingguerra.litedash.core.ui.Button
import com.irvingguerra.litedash.core.ui.Https
import com.irvingguerra.litedash.core.ui.Label
import com.irvingguerra.litedash.core.ui.LocalColors
import com.irvingguerra.litedash.core.ui.SwitchRow
import com.irvingguerra.litedash.core.ui.TextInput
import com.irvingguerra.litedash.core.ui.Typography
import com.irvingguerra.litedash.core.vehicle.Signal
import com.irvingguerra.litedash.core.vehicle.Source
import com.irvingguerra.litedash.core.vehicle.watch
import com.irvingguerra.litedash.feature.obd.AccelState
import com.irvingguerra.litedash.feature.dashboard.TileTypes
import com.irvingguerra.litedash.feature.obd.AccelTimer
import com.irvingguerra.litedash.feature.obd.DerivedSignals
import com.irvingguerra.litedash.feature.obd.ObdState
import com.irvingguerra.litedash.feature.obd.Pids
import com.irvingguerra.litedash.feature.obd.RangeAverage
import com.irvingguerra.litedash.feature.obd.TripAverage
import com.irvingguerra.litedash.feature.obd.rangeKm
import com.irvingguerra.litedash.feature.obd.TripRecorder
import com.irvingguerra.litedash.feature.obd.TripStore
import com.irvingguerra.litedash.feature.obd.TripSummary
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.text.DateFormat
import java.text.NumberFormat
import java.util.Date
import kotlin.math.roundToInt

/** Hasta dos señales en la misma gráfica (la segunda en azul, con su propia escala). */
private const val MAX_CHART_SIGNALS = 2
private val Second = Color(0xFF4CA6FF)

/** Qué tan lejos están dos colores en el círculo de tonos (0–180°). */
private fun hueDistance(a: Color, b: Color): Float {
    fun hue(c: Color) = FloatArray(3).also { android.graphics.Color.colorToHSV(c.toArgb(), it) }[0]
    val d = kotlin.math.abs(hue(a) - hue(b))
    return minOf(d, 360f - d)
}

/** Las señales que da este auto (las calculadas y el voltaje incluidos). */
@Composable
internal fun readableSignals(d: Dependencies): List<String> =
    remember(d.obd.supported, d.obd.engineLiters) { (Pids.map { it.signal } + DerivedSignals.map { it.signal }).distinct().filter(d.obd::canRead) }

/**
 * Gráficas en vivo: una o dos señales de los últimos [SERIES_SECONDS] segundos. Al tocar
 * (o arrastrar) la gráfica se ve el valor de ese momento; al soltar, otra vez el de ahora.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LiveCharts(d: Dependencies) {
    val c = LocalColors.current
    val signals = readableSignals(d)
    val chosen = remember { mutableStateListOf<String>() }
    // Otro auto puede no dar las de antes: se sueltan (si no, se seguirían pidiendo al bus).
    LaunchedEffect(signals) {
        chosen.retainAll(signals)
        if (chosen.isEmpty()) chosen += listOf(Signal.RPM, Signal.SPEED).filter { it in signals }
    }
    // Dónde se está tocando la gráfica (0–1 del ancho); null = sin tocar.
    var touch by remember { mutableStateOf<Float?>(null) }
    SettingsCard(stringResource(R.string.obd_charts), stringResource(R.string.obd_charts_help)) {
        val locale = currentLocale()
        val units = d.prefs.units
        // Con llave: al quitar la primera, la otra conserva su historial.
        val series = chosen.map { signal -> signal to key(signal) { rememberSeries(d, signal) } }
        // La segunda serie no puede parecerse a la primera (con un azul o cian elegido): entonces va en ámbar.
        val colors = listOf(c.accent, if (hueDistance(c.accent, Second) < 40f) c.warning else Second)
        for ((i, pair) in series.withIndex()) {
            val (signal, points) = pair
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(colors[i]))
                Label(stringResource(sensorName(signal, d.obd.airEstimated)), Typography.body, maxLines = 1, modifier = Modifier.weight(1f))
                // Tocando: el valor de ese momento ("—" donde aún no hay datos); si no, el de ahora.
                val at = touch
                val shown = if (at != null) pointAt(points, at) else points.lastOrNull()
                val min = points.minOrNull()
                val max = points.maxOrNull()
                if (min != null && max != null) {
                    Label(
                        stringResource(R.string.obd_chart_range, sensorText(signal, min, units, locale), sensorText(signal, max, units, locale)),
                        Typography.small, c.textMuted, maxLines = 1,
                    )
                    Label(shown?.let { sensorText(signal, it, units, locale) } ?: "—", Typography.subtitle, colors[i], maxLines = 1)
                }
            }
        }
        val grid = c.line
        val cursor = c.textMuted
        Canvas(Modifier.fillMaxWidth().height(220.dp).chartTouch { touch = it }) {
            chartGrid(grid)
            val at = touch
            for ((i, pair) in series.withIndex()) {
                val points = pair.second
                if (points.size < 2) continue
                // Cada señal con su propia escala (rpm y km/h no caben en la misma).
                val lo = points.min()
                val hi = points.max().let { if (it - lo < 1e-3f) lo + 1f else it }
                fun yOf(v: Float) = size.height * (1 - (v - lo) / (hi - lo)) * 0.9f + size.height * 0.05f
                drawPath(seriesPath(points, size.width, SERIES_POINTS, ::yOf), colors[i], style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                val v = at?.let { pointAt(points, it) } ?: continue
                chartDot(Offset(size.width * at, yOf(v)), colors[i])
            }
            if (at != null) chartCursor(size.width * at, cursor)
        }
        // Primero la gráfica (que se vea sin bajar) y luego qué datos mostrar.
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            for (s in signals) Button(stringResource(sensorName(s, d.obd.airEstimated)), {
                when {
                    s in chosen -> chosen.remove(s)
                    chosen.size < MAX_CHART_SIGNALS -> chosen += s
                    else -> { chosen.removeAt(0); chosen += s }
                }
            }, primary = s in chosen)
        }
    }
}

/**
 * El valor que había en [fraction] del ancho de la gráfica (null si ahí todavía no hay datos): lo más nuevo va a
 * la derecha y caben [capacity] puntos.
 */
internal fun pointAt(points: List<Float>, fraction: Float, capacity: Int = SERIES_POINTS): Float? {
    val k = (fraction * (capacity - 1)).roundToInt() - (capacity - points.size)
    return points.getOrNull(k)
}

/**
 * Le pasa la velocidad a [timer] solo cuando cambia (así llega del bus: parado, el 0 no se repite). Una lectura vieja
 * seguía valiendo hasta ahora: se renueva antes de la nueva, si no el arranque se interpolaría contra el primer 0 de
 * hace un minuto y el tiempo saldría inflado.
 */
internal class AccelFeed(private val timer: AccelTimer) {
    private var lastMs = -1L
    private var lastKmh = 0f

    fun update(nowMs: Long, kmh: Float) {
        if (lastMs >= 0 && nowMs - lastMs > ACCEL_FRESH_MS) timer.update(nowMs, lastKmh)
        timer.update(nowMs, kmh)
        lastMs = nowMs
        lastKmh = kmh
    }
}

/** Más vieja que esto, la lectura anterior ya no sirve para interpolar el cruce (GPS/OBD mandan ~1 por segundo). */
private const val ACCEL_FRESH_MS = 1_500L

/** Cronómetro de 0 a 100 km/h (o 0 a 60 mph) con la velocidad del OBD o del GPS. */
@Composable
internal fun AccelTimerCard(d: Dependencies) {
    val c = LocalColors.current
    val units = d.prefs.units
    val target = if (units.miles) 60f * KM_PER_MILE else 100f
    val timer = remember(target) { AccelTimer(target) }
    val feed = remember(timer) { AccelFeed(timer) }
    var state by remember { mutableStateOf(timer.state) }
    var now by remember { mutableIntStateOf(0) }
    val best = if (units.miles) d.prefs.bestAccelMph else d.prefs.bestAccel
    fun saveBest(seconds: Float) { if (units.miles) d.prefs.bestAccelMph = seconds else d.prefs.bestAccel = seconds }
    val speed = d.bus.watch(Signal.SPEED)
    LaunchedEffect(speed) {
        if (speed == null) return@LaunchedEffect
        feed.update(SystemClock.elapsedRealtime(), speed)
        state = timer.state
        (state as? AccelState.Done)?.let { done ->
            if (best <= 0f || done.seconds < best) saveBest(done.seconds)
        }
    }
    // Mientras corre, el reloj avanza aunque la velocidad tarde en llegar.
    LaunchedEffect(state) { while (state is AccelState.Running) { now++; delay(50) } }
    val locale = currentLocale()
    SettingsCard(stringResource(if (units.miles) R.string.accel_title_mph else R.string.accel_title), stringResource(R.string.accel_help)) {
        val shown = when (val s = state) {
            is AccelState.Running -> { now; (SystemClock.elapsedRealtime() - s.startMs) / 1000f }
            is AccelState.Done -> s.seconds
            else -> 0f
        }
        Label(String.format(locale, "%.2f s", shown), Typography.clock.copy(fontSize = 96.sp), if (state is AccelState.Done) c.accent else c.text, maxLines = 1)
        Label(
            stringResource(
                when (state) {
                    AccelState.WaitStop -> R.string.accel_wait_stop
                    AccelState.Ready -> R.string.accel_ready
                    is AccelState.Running -> R.string.accel_running
                    is AccelState.Done -> R.string.accel_done
                },
            ),
            Typography.subtitle, maxLines = 2,
        )
        val speedText = speed?.let { sensorText(Signal.SPEED, it, units, locale) } ?: "—"
        val source = when (d.bus.source(Signal.SPEED)) {
            Source.GPS -> R.string.speed_from_gps
            Source.OBD -> R.string.speed_from_obd
            Source.CAN -> R.string.speed_from_can
            else -> null
        }
        Label(source?.let { stringResource(it, speedText) } ?: speedText, Typography.body, c.textMuted, maxLines = 1)
        if (best > 0f) Label(stringResource(R.string.accel_best, String.format(locale, "%.2f s", best)), Typography.body, c.accent)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(stringResource(R.string.accel_reset), { timer.reset(); state = timer.state })
            if (best > 0f) Button(stringResource(R.string.accel_clear_best), { saveBest(0f) })
        }
    }
}

/** Ajustes → Taller → Viajes: guardar cada viaje, la lista y exportarla. */
@Composable
internal fun TripsCard(d: Dependencies) {
    val c = LocalColors.current
    val context = LocalContext.current
    val store = remember { TripStore(context) }
    // null mientras se lee el archivo (para no mostrar "sin viajes" un instante).
    val loaded by produceState<List<TripSummary>?>(null, d.prefs.tripLog, tripsRevision.intValue) { value = store.all() }
    val scope = rememberCoroutineScope()
    // Si no se pudo escribir el archivo, se dice.
    var exportFailed by remember { mutableStateOf(false) }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            exportFailed = !withContext(Dispatchers.IO) { writeCsv(context, uri, store.csv()) }
        }
    }
    val locale = currentLocale()
    val units = d.prefs.units
    SettingsCard(stringResource(R.string.trips_title)) {
        SwitchRow(stringResource(R.string.trips_record), d.prefs.tripLog, { d.prefs.tripLog = it }, stringResource(R.string.trips_help))
        if (d.prefs.tripLog || !loaded.isNullOrEmpty()) FuelPriceField(d.prefs, units.pricePerGallon, locale)
        val trips = loaded ?: return@SettingsCard
        if (trips.isEmpty()) {
            Label(stringResource(R.string.trips_none), Typography.small, c.textMuted)
            return@SettingsCard
        }
        Button(stringResource(R.string.trips_export), {
            try {
                export.launch("litedash-trips.csv")
            } catch (_: ActivityNotFoundException) {
                // Pantalla recortada sin selector de archivos.
                exportFailed = true
            }
        }, primary = true)
        if (exportFailed) Label(stringResource(R.string.trips_export_failed), Typography.small, c.danger)
        val price = fuelPriceFor(d.prefs.fuelPrice)
        val money = remember(locale) { moneyFormat(locale) }
        val costs = remember(trips, price, locale) { tripCosts(trips, price, System.currentTimeMillis(), locale) }
        if (costs != null) CostTotals(costs, money)
        val dates = remember(locale) { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, locale) }
        for (t in trips.take(30)) TripRow(t, dates, units, locale, t.cost(price)?.let(money::format))
    }
}

/** Lo que cuesta la gasolina, por litro o por galón; se guarda por litro. Lo escrito se queda tal cual aunque aún no valga. */
@Composable
private fun FuelPriceField(prefs: Preferences, perGallon: Boolean, locale: java.util.Locale) {
    val c = LocalColors.current
    var text by remember(perGallon) { mutableStateOf(fuelPriceText(prefs.fuelPrice, perGallon, locale)) }
    Label(stringResource(R.string.fuel_price), Typography.label, c.textMuted)
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextInput(
            text,
            { t ->
                val cut = t.take(PRICE_TEXT_MAX)
                text = cut
                prefs.fuelPrice = parseFuelPrice(cut, perGallon) ?: 0f
            },
            stringResource(R.string.fuel_price_hint),
            Modifier.width(160.dp),
            number = true,
        )
        Spacer(Modifier.width(12.dp))
        Label(stringResource(if (perGallon) R.string.fuel_price_per_gallon else R.string.fuel_price_per_liter), Typography.body, c.text)
    }
    Label(stringResource(R.string.fuel_price_help), Typography.small, c.textMuted)
}

/** Lo más que se escribe en el campo del precio ("23500.999"). */
private const val PRICE_TEXT_MAX = 9

@Composable
private fun CostTotals(costs: TripCosts, money: NumberFormat) {
    val c = LocalColors.current
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        for ((name, cost) in listOf(R.string.cost_today to costs.today, R.string.cost_week to costs.week, R.string.cost_month to costs.month)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Label(stringResource(name), Typography.small, c.textMuted, maxLines = 1)
                Label(money.format(cost), Typography.subtitle, maxLines = 1)
            }
        }
    }
}

/** Escribe [text] en el archivo que eligió el usuario; falso si no se pudo (se anota). */
private fun writeCsv(context: Context, uri: Uri, text: String): Boolean = try {
    context.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray()) } != null
} catch (e: IOException) {
    Log.w("Trips", "no se pudo exportar", e)
    false
} catch (e: SecurityException) {
    Log.w("Trips", "no se pudo exportar", e)
    false
}

@Composable
private fun TripRow(t: TripSummary, dates: DateFormat, units: UnitChoice, locale: java.util.Locale, cost: String?) {
    val c = LocalColors.current
    val km = stringResource(R.string.value_with_unit, String.format(locale, "%.1f", if (units.miles) t.km.toMiles(true) else t.km), stringResource(if (units.miles) R.string.unit_mi else R.string.unit_km))
    val minutes = t.seconds / 60
    val time = stringResource(R.string.trip_hours, String.format(locale, "%d:%02d", minutes / 60, minutes % 60))
    val extras = buildList {
        add(stringResource(R.string.trip_avg, sensorText(Signal.SPEED, t.avgKmh, units, locale)))
        add(stringResource(R.string.trip_max, sensorText(Signal.SPEED, t.maxKmh, units, locale)))
        if (t.maxRpm > 0f) add(stringResource(R.string.value_with_unit, String.format(locale, "%.0f", t.maxRpm), stringResource(R.string.unit_rpm)))
        t.maxCoolant?.let { add(sensorText(Signal.COOLANT, it, units, locale)) }
        t.kmPerLiter?.let { add(sensorText(Signal.CONSUMPTION, it, units, locale)) }
        cost?.let { add(it) }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Label(dates.format(Date(t.start)), Typography.body, maxLines = 1, modifier = Modifier.weight(1f))
            Label("$km · $time", Typography.subtitle, c.accent, maxLines = 1)
        }
        Label(extras.joinToString(" · "), Typography.small, c.textMuted, maxLines = 2)
    }
}

/** El consumo del viaje en curso: vive con el proceso (cambiar de página o quitar el medidor no lo reinicia). */
private val tripAverage = TripAverage()

/**
 * El medidor "Consumo del viaje": mientras haya uno en cualquier página o en la barra de arriba (no solo en la que se ve: si no, el viaje
 * dejaría de contar en otra página o en Ajustes) y el OBD esté conectado, sin depender de "Registrar viajes". Pide
 * la velocidad, las rpm y el gasto (o el MAF), junta una lectura por segundo y publica el promedio; con el auto apagado no
 * junta nada (el reinicio tras 30 min lo decide [TripAverage]).
 */
@Composable
fun TripAverageEffect(d: Dependencies) {
    val placed by remember {
        derivedStateOf {
            Signal.TRIP_CONSUMPTION in d.prefs.topCarData ||
                d.dashboard.allTiles.any { it.type == TileTypes.GAUGE && signalOf(it.data) == Signal.TRIP_CONSUMPTION }
        }
    }
    if (!placed) return
    val obd = d.obdIfCreated()?.takeIf { d.obdModule }
    if (obd?.state != ObdState.ON) return
    val fuel = if (obd.canRead(Signal.FUEL_RATE)) Signal.FUEL_RATE else Signal.MAF
    // Se sigue pidiendo con el auto apagado: soltar y volver a pedir haría que el lector dudara si está apagado.
    DisposableEffect(fuel) {
        // Las rpm se piden aquí: si las dejó otro medidor, el bus se queda con la última y un 0 viejo no sumaría nada.
        val signals = listOf(Signal.SPEED, Signal.RPM, fuel)
        for (s in signals) d.bus.want(s)
        onDispose { for (s in signals) d.bus.unwant(s) }
    }
    LaunchedEffect(obd) {
        d.bus.publish(Signal.TRIP_CONSUMPTION, tripAverage.kmPerLiter(), Source.OBD)
        while (true) {
            delay(1_000)
            if (!obd.carSilent) {
                tripAverage.add(
                    SystemClock.elapsedRealtime(),
                    d.bus.value(Signal.SPEED), d.bus.value(Signal.RPM), d.bus.value(Signal.MAF), d.bus.value(Signal.FUEL_RATE),
                )
            }
            d.bus.publish(Signal.TRIP_CONSUMPTION, tripAverage.kmPerLiter(), Source.OBD)
        }
    }
    // Al dejar de mostrarse o desconectarse, nadie más lo publica: que no quede un valor viejo en el bus.
    DisposableEffect(Unit) { onDispose { d.bus.publish(Signal.TRIP_CONSUMPTION, null, Source.OBD) } }
}

/** Cada cuánto se guarda lo juntado para la autonomía (y al dejar de contarse). */
private const val RANGE_SAVE_MS = 60_000L

/**
 * El medidor «Autonomía»: mientras haya uno en cualquier página o en la barra de arriba y el OBD esté conectado, junta el
 * rendimiento de lo manejado ([RangeAverage], guardado entre arranques) y publica los km que alcanza la gasolina que
 * queda. Sin medidor puesto no corre nada; sin el tamaño del tanque no hay número.
 */
@Composable
fun RangeEffect(d: Dependencies) {
    val placed by remember {
        derivedStateOf {
            Signal.RANGE in d.prefs.topCarData || d.dashboard.allTiles.any { it.type == TileTypes.GAUGE && signalOf(it.data) == Signal.RANGE }
        }
    }
    if (!placed) return
    val obd = d.obdIfCreated()?.takeIf { d.obdModule }
    if (obd?.state != ObdState.ON || !obd.canShow(Signal.RANGE)) return
    val fuel = if (obd.canRead(Signal.FUEL_RATE)) Signal.FUEL_RATE else Signal.MAF
    DisposableEffect(fuel) {
        val signals = listOf(Signal.SPEED, Signal.RPM, fuel, Signal.FUEL)
        for (s in signals) d.bus.want(s)
        onDispose { for (s in signals) d.bus.unwant(s) }
    }
    val average = remember { RangeAverage(d.prefs.rangeKm, d.prefs.rangeLiters) }
    fun save() {
        d.prefs.rangeKm = average.km
        d.prefs.rangeLiters = average.liters
    }
    LaunchedEffect(obd) {
        var saved = SystemClock.elapsedRealtime()
        while (true) {
            val now = SystemClock.elapsedRealtime()
            if (!obd.carSilent) average.add(now, d.bus.value(Signal.SPEED), d.bus.value(Signal.RPM), d.bus.value(Signal.MAF), d.bus.value(Signal.FUEL_RATE))
            d.bus.publish(Signal.RANGE, rangeKm(d.bus.value(Signal.FUEL), rangeTank(d.prefs.fuelTankL), average.kmPerLiter()), Source.OBD)
            if (now - saved >= RANGE_SAVE_MS) {
                saved = now
                save()
            }
            delay(1_000)
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            save()
            d.bus.publish(Signal.RANGE, null, Source.OBD)
        }
    }
}

/** Sube cuando se guarda un viaje, para que la lista se vuelva a leer. */
private val tripsRevision = mutableIntStateOf(0)

/**
 * Lo que se lee para el registro de viajes (y solo mientras se está grabando). De consumo,
 * un solo PID: el gasto (5E) si el auto lo da; si no, el aire (MAF) para calcularlo.
 */
private fun tripSignals(d: Dependencies): List<String> =
    listOf(Signal.SPEED, Signal.RPM, Signal.COOLANT, if (d.obd.canRead(Signal.FUEL_RATE)) Signal.FUEL_RATE else Signal.MAF)

/**
 * Para guardar el viaje al terminar: vive con el proceso, no con la pantalla (el guardado
 * pasa justo cuando el composable sale, y su propio scope ya estaría cancelado).
 */
private val tripSaveScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

/** Cada cuánto se anota el viaje en curso: es lo más que se pierde si la pantalla se queda sin corriente. */
private const val TRIP_KEEP_MS = 30_000L

/** El viaje que se graba: vive con el proceso, así sigue siendo el mismo si el escáner se cae un momento. */
private object CurrentTrip {
    private var trip: TripRecorder? = null
    private val reading = Mutex()
    private var read = false

    /** Una vez por proceso: el que quedó a medias la vez pasada pasa a la lista. */
    suspend fun readLeftOpen(store: TripStore) = reading.withLock {
        if (read) return@withLock
        trip = store.leftOpen()
        read = true
        if (trip != null) tripsRevision.intValue++
    }

    /** El de antes si sigue siendo el mismo viaje ([TripRecorder.goesOn]); si no, uno nuevo. */
    suspend fun resume(store: TripStore): TripRecorder {
        readLeftOpen(store)
        val now = System.currentTimeMillis()
        val elapsed = SystemClock.elapsedRealtime()
        // La hora se corrigió durante la pausa: el de antes se recorre también en la lista (pero nunca hacia una hora imposible).
        trip?.let {
            if (!Https.clockLooksWrong(now) && it.syncClock(now, elapsed)) {
                store.keepOpen(it.encode(), it.summary(), it.oldStarts)
                tripsRevision.intValue++
            }
        }
        val current = trip?.takeIf { it.goesOn(now) } ?: TripRecorder(now).also { trip = it }
        current.syncClock(now, elapsed)
        return current
    }
}

/**
 * Graba el viaje mientras el OBD esté conectado y "Registrar viajes" prendido: una lectura
 * por segundo; al desconectarse o al apagar el auto (el adaptador sigue conectado pero el auto no contesta:
 * [ObdRepository.carSilent]) se guarda el resumen; al volver los datos sigue el mismo viaje si fue pronto
 * ([TripRecorder.goesOn]) y si no empieza otro. Mientras, se anota cada [TRIP_KEEP_MS]. Vive en el inicio,
 * como las alertas, así sigue grabando con Waze o la música al frente.
 */
@Composable
fun TripRecorderEffect(d: Dependencies) {
    val context = LocalContext.current
    val store = remember { TripStore(context.applicationContext) }
    val recording = d.prefs.tripLog && d.obdModule
    LaunchedEffect(recording) { if (recording) CurrentTrip.readLeftOpen(store) }
    val obd = rememberObd(d, d.prefs.tripLog)
    if (obd?.state != ObdState.ON) return
    val silent = obd.carSilent
    // Con el auto apagado se sigue pidiendo lo mínimo (las rpm): si nadie más pide señales, sin esto el lector se
    // quedaba sin plan y [ObdRepository.carSilent] nunca volvía a false (el viaje de mañana no se grababa).
    DisposableEffect(silent) {
        val signals = if (silent) listOf(Signal.RPM) else tripSignals(d)
        for (s in signals) d.bus.want(s)
        onDispose { for (s in signals) d.bus.unwant(s) }
    }
    if (silent) return
    val recorder by produceState<TripRecorder?>(null) { value = CurrentTrip.resume(store) }
    val trip = recorder ?: return
    LaunchedEffect(trip) {
        var kept = SystemClock.elapsedRealtime()
        // El precio que ya traía si es la continuación de un viaje: vale mientras no haya uno puesto.
        val ownPrice = trip.pricePerLiter
        while (true) {
            delay(1_000)
            val wall = System.currentTimeMillis()
            val now = SystemClock.elapsedRealtime()
            val moved = trip.syncClock(wall, now)
            trip.pricePerLiter = fuelPriceFor(d.prefs.fuelPrice) ?: ownPrice
            trip.add(
                wall,
                d.bus.value(Signal.SPEED), d.bus.value(Signal.RPM), d.bus.value(Signal.COOLANT),
                d.bus.value(Signal.MAF), d.bus.value(Signal.FUEL_RATE),
            )
            if (moved || now - kept >= TRIP_KEEP_MS) {
                kept = now
                store.keepOpen(trip.encode())
            }
        }
    }
    // Al desconectarse (o salir de LiteDash del todo) se guarda lo que se juntó.
    DisposableEffect(trip) {
        onDispose {
            val state = trip.encode()
            val summary = trip.summary()
            val oldStarts = trip.oldStarts
            tripSaveScope.launch {
                store.keepOpen(state, done = summary, oldStarts)
                if (summary != null) tripsRevision.intValue++
            }
        }
    }
}
