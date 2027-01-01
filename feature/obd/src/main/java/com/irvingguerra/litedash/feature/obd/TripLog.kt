package com.irvingguerra.litedash.feature.obd

import android.content.Context
import android.util.Log
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

/** Un viaje ya terminado: lo que se guarda y se exporta (en km, km/h, °C y litros). */
data class TripSummary(
    /** Cuándo empezó (milisegundos desde 1970). */
    val start: Long,
    val seconds: Int,
    val km: Float,
    val maxKmh: Float,
    /** Velocidad promedio en movimiento (sin contar lo parado). */
    val avgKmh: Float,
    val maxRpm: Float,
    val maxCoolant: Float?,
    /** Gasolina que se fue (del gasto 5E o del MAF); null si el auto no da ninguno. */
    val liters: Float?,
    /** Lo que costaba el litro al guardarlo; null si no había precio (o es un viaje de antes de que se guardara). */
    val pricePerLiter: Float? = null,
) {
    val kmPerLiter: Float? get() = liters?.takeIf { it > MIN_LITERS }?.let { km / it }

    /** Lo que costó: con su propio precio y, si no tiene, con [currentPrice]; null sin litros o sin precio. */
    fun cost(currentPrice: Float?): Float? {
        val price = pricePerLiter ?: currentPrice ?: return null
        return liters?.takeIf { it > 0f }?.let { it * price }
    }

    fun toCsv(): String = listOf(
        start, seconds, "%.2f".format(Locale.US, km), "%.0f".format(Locale.US, maxKmh), "%.0f".format(Locale.US, avgKmh),
        "%.0f".format(Locale.US, maxRpm), maxCoolant?.let { "%.0f".format(Locale.US, it) } ?: "",
        liters?.let { "%.2f".format(Locale.US, it) } ?: "", pricePerLiter?.let { "%.4f".format(Locale.US, it) } ?: "",
    ).joinToString(",")

    companion object {
        fun fromCsv(line: String): TripSummary? = runCatching {
            val f = line.split(',')
            TripSummary(
                start = f[0].toLong(), seconds = f[1].toInt(), km = f[2].toFloat(), maxKmh = f[3].toFloat(),
                avgKmh = f[4].toFloat(), maxRpm = f[5].toFloat(), maxCoolant = f[6].toFloatOrNull(), liters = f[7].toFloatOrNull(),
                // Los renglones de antes no traen el precio.
                pricePerLiter = f.getOrNull(8)?.let(::priceOf),
            )
        }.getOrNull()
    }
}

/** Un precio guardado; null si no hay o no es un número con sentido. */
private fun priceOf(text: String): Float? = text.toFloatOrNull()?.takeIf { it.isFinite() && it > 0f }

/** Un salto de la hora más grande que esto es que la pantalla la corrigió (no un ajuste fino). */
private const val CLOCK_JUMP_MS = 60_000L

/** Un hueco más largo que esto entre lecturas no se cuenta (el adaptador se calló). */
private const val MAX_GAP_MS = 5_000L

/**
 * Si los datos vuelven antes de esto es el mismo viaje: el escáner se cayó (con Bluetooth inestable tarda
 * [ObdTiming.FLAKY_PAUSE_MS] en reintentar), la pantalla se reinició al dar marcha o se cargó gasolina.
 */
private const val TRIP_RESUME_MS = 10 * 60_000L

/** Lo mínimo para guardarlo como viaje (prender el auto un momento no cuenta). */
private const val MIN_SECONDS = 60
private const val MIN_KM = 0.2f

/** Menos gasolina que esto no alcanza para sacar km/L (sale un número sin sentido). */
private const val MIN_LITERS = 0.05f

/** Desde esta velocidad cuenta como "en movimiento" para el promedio. */
private const val MOVING_KMH = 3f

/**
 * Lo que gasta el motor ahora (L/h); null si el auto no lo dice. Mejor el gasto de gasolina (5E) si el auto lo da; si no,
 * con el aire que entra. Con el motor parado ([rpm] en 0) no gasta, diga lo que diga el flujo (hay escáneres que repiten
 * el último); sin rpm (null) se le cree al flujo.
 */
private fun litersPerHour(rpm: Float?, maf: Float?, fuelRate: Float?): Float? {
    val flow = fuelRate?.takeIf { it >= 0f } ?: maf?.takeIf { it >= 0f }?.let { it * 3600f * LITERS_PER_GRAM_AIR }
    return if (flow != null && rpm != null && rpm <= 0f) 0f else flow
}

/**
 * Junta las lecturas de un viaje (una por segundo, más o menos) y saca el resumen. La
 * distancia y la gasolina se integran con el tiempo entre lecturas.
 */
class TripRecorder(start: Long) {
    private var start = start
    private var last = start
    /** Con qué inicios pudo quedar en la lista antes de corregirse la hora: esos renglones son este mismo viaje. */
    var oldStarts: Set<Long> = emptySet()
        private set
    /** Lo que cuesta el litro; se guarda con el viaje. */
    var pricePerLiter: Float? = null
    /** La hora menos el tiempo desde que prendió la pantalla: solo cambia si se corrige la hora. No pasa de un arranque a otro. */
    private var clockOffset: Long? = null
    private var seconds = 0f
    private var movingSeconds = 0f
    private var km = 0f
    private var maxKmh = 0f
    private var maxRpm = 0f
    private var maxCoolant: Float? = null
    private var liters = 0f
    private var hasFuel = false

    /**
     * Muchas pantallas prenden con la fecha atrasada y la corrigen a medio viaje: si la hora ([wallMs]) saltó contra el
     * tiempo encendida ([elapsedMs]), el viaje se recorre con ella, con todo lo juntado. True si se recorrió.
     */
    fun syncClock(wallMs: Long, elapsedMs: Long): Boolean {
        val offset = wallMs - elapsedMs
        val jump = offset - (clockOffset ?: offset)
        clockOffset = offset
        if (abs(jump) <= CLOCK_JUMP_MS) return false
        oldStarts = oldStarts + start
        start += jump
        last += jump
        return true
    }

    fun add(now: Long, speedKmh: Float?, rpm: Float?, coolant: Float?, maf: Float?, fuelRate: Float?) {
        val dt = (now - last).coerceAtLeast(0)
        last = now
        if (dt > MAX_GAP_MS) return
        val h = dt / 3_600_000f
        seconds += dt / 1000f
        if (speedKmh != null) {
            km += speedKmh * h
            if (speedKmh >= MOVING_KMH) movingSeconds += dt / 1000f
            maxKmh = max(maxKmh, speedKmh)
        }
        rpm?.let { maxRpm = max(maxRpm, it) }
        coolant?.let { c -> maxCoolant = maxCoolant?.let { max(it, c) } ?: c }
        val litersPerHour = litersPerHour(rpm, maf, fuelRate)
        if (litersPerHour != null) {
            liters += litersPerHour * h
            hasFuel = true
        }
    }

    /** El resumen, o null si fue tan corto que no cuenta como viaje. */
    fun summary(): TripSummary? {
        if (seconds < MIN_SECONDS || km < MIN_KM) return null
        return TripSummary(
            start = start,
            seconds = seconds.toInt(),
            km = km,
            maxKmh = maxKmh,
            avgKmh = if (movingSeconds > 0f) km / (movingSeconds / 3600f) else 0f,
            maxRpm = maxRpm,
            maxCoolant = maxCoolant,
            liters = liters.takeIf { hasFuel },
            pricePerLiter = pricePerLiter,
        )
    }

    /** ¿Lo que llegue a [now] sigue siendo este viaje? Con el reloj atrasado no se sabe: es otro. */
    fun goesOn(now: Long): Boolean = now - last in 0..TRIP_RESUME_MS

    /** Cómo va, en un renglón, para seguirlo si LiteDash o la pantalla se reinician ([decode]). */
    fun encode(): String =
        listOf(
            start, last, seconds, movingSeconds, km, maxKmh, maxRpm, maxCoolant ?: "", if (hasFuel) liters else "",
            pricePerLiter ?: "", oldStarts.joinToString(";"),
        ).joinToString(",")

    companion object {
        /** El viaje de [line]; null si no se entiende (un archivo a medias). */
        fun decode(line: String): TripRecorder? {
            val f = line.trim().split(',')
            // 9 = el que dejó abierto una versión sin precio ni corrección de hora.
            if (f.size != 9 && f.size != 11) return null
            fun number(i: Int) = f[i].toFloatOrNull()?.takeIf { it.isFinite() }
            val start = f[0].toLongOrNull() ?: return null
            return TripRecorder(start).apply {
                last = f[1].toLongOrNull()?.takeIf { it >= start } ?: return null
                seconds = number(2) ?: return null
                movingSeconds = number(3) ?: return null
                km = number(4) ?: return null
                maxKmh = number(5) ?: return null
                maxRpm = number(6) ?: return null
                maxCoolant = number(7)
                number(8)?.let {
                    liters = it
                    hasFuel = true
                }
                pricePerLiter = f.getOrNull(9)?.let(::priceOf)
                oldStarts = f.getOrNull(10).orEmpty().split(';').mapNotNull { it.toLongOrNull() }.toSet()
            }
        }
    }
}

/** Con el motor apagado al menos esto, el viaje que sigue empieza de cero. */
private const val TRIP_RESET_MS = 30 * 60_000L

/**
 * El consumo promedio del viaje en curso (para el medidor "Consumo del viaje"): integra km y litros como
 * [TripRecorder], sin depender de "Registrar viajes". Si pasan [TRIP_RESET_MS] desde la última lectura con
 * el motor andando (el auto estuvo apagado), empieza de cero; un hueco más corto solo no se cuenta.
 */
class TripAverage {
    private var lastSample = -1L
    private var lastRunning = -1L
    private var km = 0f
    private var liters = 0f

    fun add(nowMs: Long, speedKmh: Float?, rpm: Float?, maf: Float?, fuelRate: Float?) {
        val litersPerHour = litersPerHour(rpm, maf, fuelRate)
        if (lastRunning >= 0 && nowMs - lastRunning >= TRIP_RESET_MS) {
            km = 0f
            liters = 0f
            lastSample = -1L
            lastRunning = -1L
        }
        val dt = if (lastSample >= 0) nowMs - lastSample else -1L
        lastSample = nowMs
        if ((litersPerHour ?: 0f) > 0f || (speedKmh ?: 0f) > 0f) lastRunning = nowMs
        if (dt !in 0..MAX_GAP_MS) return
        val h = dt / 3_600_000f
        speedKmh?.takeIf { it >= 0f }?.let { km += it * h }
        litersPerHour?.let { liters += it * h }
    }

    /** km/L del viaje; null mientras sea tan poco que saldría un número sin sentido. */
    fun kmPerLiter(): Float? = if (liters >= MIN_LITERS && km >= MIN_KM) km / liters else null
}

/** Lo que pesa en el rendimiento de la autonomía: más o menos los últimos km manejados. */
const val RANGE_WINDOW_KM = 200f

/** Antes de esto el rendimiento todavía baila (motor frío, un semáforo largo): no se dice la autonomía. */
private const val RANGE_MIN_KM = 5f

/**
 * El rendimiento de largo plazo, para la autonomía: integra km y litros como [TripAverage] pero no empieza de cero en
 * cada viaje; pasados [RANGE_WINDOW_KM] lo viejo va pesando menos. Un tramo sin dato de consumo no cuenta, ni sus km: se
 * prometería de más. [km] y [liters] se guardan entre arranques.
 */
class RangeAverage(km: Float = 0f, liters: Float = 0f) {
    var km = km.takeIf { it.isFinite() && it in 0f..RANGE_WINDOW_KM } ?: 0f
        private set
    var liters = liters.takeIf { it.isFinite() && it >= 0f && this.km > 0f } ?: 0f
        private set
    private var lastSample = -1L

    fun add(nowMs: Long, speedKmh: Float?, rpm: Float?, maf: Float?, fuelRate: Float?) {
        val litersPerHour = litersPerHour(rpm, maf, fuelRate)
        val dt = if (lastSample >= 0) nowMs - lastSample else -1L
        lastSample = nowMs
        if (dt !in 0..MAX_GAP_MS) return
        val h = dt / 3_600_000f
        if (litersPerHour == null) return
        speedKmh?.takeIf { it >= 0f }?.let { km += it * h }
        liters += litersPerHour * h
        if (km > RANGE_WINDOW_KM) {
            val keep = RANGE_WINDOW_KM / km
            km *= keep
            liters *= keep
        }
    }

    /** km/L de lo manejado últimamente; null mientras sea poco. */
    fun kmPerLiter(): Float? = if (liters >= MIN_LITERS && km >= RANGE_MIN_KM) km / liters else null
}

/** Los km que alcanza lo que queda: [fuelPercent] del tanque de [tankLiters] al rendimiento [kmPerLiter]; null = falta algo. */
fun rangeKm(fuelPercent: Float?, tankLiters: Float, kmPerLiter: Float?): Float? {
    if (fuelPercent == null || kmPerLiter == null || tankLiters <= 0f) return null
    return fuelPercent.coerceIn(0f, 100f) / 100f * tankLiters * kmPerLiter
}

/**
 * Los viajes guardados, en un CSV chico dentro de la app (los últimos [KEEP]), y el que va en curso
 * (`trips.csv.open`: muchas pantallas pierden la corriente con la llave, sin avisar). Todo pasa
 * en [Dispatchers.IO]: leer y escribir el archivo no debe trabar la pantalla.
 */
class TripStore internal constructor(private val file: File) {
    constructor(context: Context) : this(File(context.filesDir, "trips.csv"))

    private val open = File(file.path + ".open")

    /** Del más nuevo al más viejo. */
    suspend fun all(): List<TripSummary> = withContext(Dispatchers.IO) { readAll() }

    /**
     * Se escribe a un temporal y luego se le cambia el nombre (de un golpe): el viaje se guarda justo al apagar el
     * auto y, si la corriente se va a media escritura, los viajes de antes siguen completos. Si [trip] ya estaba (siguió
     * tras una pausa), se cambia por como va ahora.
     */
    suspend fun add(trip: TripSummary) = withContext(Dispatchers.IO) {
        disk.withLock { put(trip) }
    }

    /**
     * Anota el viaje en curso ([TripRecorder.encode]) por si la corriente se va; [done] = se pausó o terminó: a la lista,
     * en lugar de los renglones con sus [oldStarts].
     */
    suspend fun keepOpen(state: String, done: TripSummary? = null, oldStarts: Set<Long> = emptySet()) = withContext(Dispatchers.IO) {
        disk.withLock {
            // Primero cómo va: si la corriente se va entre los dos, [leftOpen] termina de guardarlo.
            tryWrite { write(open, state) }
            if (done != null) tryWrite { put(done, oldStarts) }
        }
    }

    /** Al abrir LiteDash: el viaje que quedó en curso, ya en la lista (si los datos vuelven pronto, sigue); null = ninguno. */
    suspend fun leftOpen(): TripRecorder? = withContext(Dispatchers.IO) {
        disk.withLock {
            val left = runCatching { open.readText() }.getOrNull()?.let(TripRecorder::decode)
            left?.summary()?.let { trip -> tryWrite { put(trip, left.oldStarts) } }
            left
        }
    }

    private fun put(trip: TripSummary, oldStarts: Set<Long> = emptySet()) {
        val kept = (readAll().reversed().filter { it.start != trip.start && it.start !in oldStarts } + trip).takeLast(KEEP)
        write(file, (listOf(HEADER) + kept.map { it.toCsv() }).joinToString("\n", postfix = "\n"))
    }

    /** De un golpe y hasta el disco: sin [java.io.FileDescriptor.sync], un corte de corriente puede dejarlo vacío. */
    private fun write(to: File, text: String) {
        val tmp = File(to.path + ".tmp")
        tmp.outputStream().use {
            it.write(text.toByteArray())
            it.fd.sync()
        }
        if (!tmp.renameTo(to)) {
            to.writeText(text)
            tmp.delete()
        }
    }

    /** Sin espacio (o con la memoria fallando) no se guarda, pero LiteDash sigue. */
    private inline fun tryWrite(block: () -> Unit) = try {
        block()
    } catch (e: IOException) {
        Log.w("Trips", "no se pudo guardar el viaje", e)
        Unit
    }

    /** El archivo para exportar, tal cual (con encabezados en inglés). */
    suspend fun csv(): String = withContext(Dispatchers.IO) { runCatching { file.readText() }.getOrDefault(HEADER + "\n") }

    private fun readAll(): List<TripSummary> =
        runCatching { file.readLines() }.getOrDefault(emptyList()).drop(1).mapNotNull(TripSummary::fromCsv).reversed()

    private companion object {
        /** Un viaje a la vez (dos pantallas del Taller pueden tener su propio [TripStore]). */
        val disk = Mutex()
        const val KEEP = 1000
        const val HEADER = "start_ms,seconds,km,max_kmh,avg_kmh,max_rpm,max_coolant_c,liters,price_per_liter"
    }
}

/** En qué va el cronómetro de 0 a 100. */
sealed interface AccelState {
    /** Hay que pararse para empezar. */
    data object WaitStop : AccelState
    /** Parado: arranca solo al moverse. */
    data object Ready : AccelState
    data class Running(val startMs: Long) : AccelState
    data class Done(val seconds: Float) : AccelState
}

/**
 * Cronómetro de aceleración: listo al estar parado, corre desde que se mueve y para al
 * llegar a [targetKmh]. Las lecturas llegan a saltos (OBD o GPS), así que el arranque y
 * la llegada se calculan entre la lectura de antes y la de después.
 */
class AccelTimer(private val targetKmh: Float = 100f) {
    var state: AccelState = AccelState.WaitStop
        private set
    private var prevMs = -1L
    private var prevKmh = 0f

    fun reset() {
        state = AccelState.WaitStop
    }

    fun update(nowMs: Long, kmh: Float) {
        state = when (val s = state) {
            AccelState.WaitStop, is AccelState.Done -> if (kmh < STOPPED_KMH) AccelState.Ready else s
            AccelState.Ready -> if (kmh >= STOPPED_KMH) AccelState.Running(cross(nowMs, kmh, STOPPED_KMH)) else s
            is AccelState.Running -> when {
                kmh >= targetKmh -> AccelState.Done((cross(nowMs, kmh, targetKmh) - s.startMs) / 1000f)
                kmh < STOPPED_KMH -> AccelState.Ready
                else -> s
            }
        }
        prevMs = nowMs
        prevKmh = kmh
    }

    /** El momento (entre la lectura anterior y esta) en que se pasó por [kmh]. */
    private fun cross(nowMs: Long, nowKmh: Float, kmh: Float): Long {
        if (prevMs < 0 || nowKmh <= prevKmh) return nowMs
        val f = ((kmh - prevKmh) / (nowKmh - prevKmh)).coerceIn(0f, 1f)
        return prevMs + ((nowMs - prevMs) * f).toLong()
    }

    companion object {
        const val STOPPED_KMH = 1f
    }
}
