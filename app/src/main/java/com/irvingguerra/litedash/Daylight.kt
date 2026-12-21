package com.irvingguerra.litedash

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleStartEffect
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Amanecer y atardecer de hoy con la ecuación de la NOAA (sin internet), con la posición de [place].
 */
object Daylight {
    private const val DEFAULT_LATITUDE = 20.0

    /** Minutos del día (hora local) en que sale y se mete el sol. */
    fun sunTimes(day: Calendar, latitude: Double, longitude: Double): Pair<Double, Double> {
        val gamma = 2 * Math.PI / 365 * (day.get(Calendar.DAY_OF_YEAR) - 1)
        val equation = 229.18 * (0.000075 + 0.001868 * cos(gamma) - 0.032077 * sin(gamma) -
            0.014615 * cos(2 * gamma) - 0.040849 * sin(2 * gamma))
        val declination = 0.006918 - 0.399912 * cos(gamma) + 0.070257 * sin(gamma) -
            0.006758 * cos(2 * gamma) + 0.000907 * sin(2 * gamma) -
            0.002697 * cos(3 * gamma) + 0.00148 * sin(3 * gamma)
        val lat = Math.toRadians(latitude)
        val cosHour = (cos(Math.toRadians(90.833)) / (cos(lat) * cos(declination)) - tan(lat) * tan(declination)).coerceIn(-1.0, 1.0)
        val hour = Math.toDegrees(acos(cosHour))
        val offset = day.timeZone.getOffset(day.timeInMillis) / 60_000.0
        val sunrise = 720 - 4 * (longitude + hour) - equation + offset
        val sunset = 720 - 4 * (longitude - hour) - equation + offset
        return sunrise to sunset
    }

    /**
     * Dónde se calcula el sol: la última ubicación conocida del sistema; sin ella, la última buena que se guardó ([saved],
     * de [keep]); y sin ninguna, la latitud media de México y la longitud de la zona horaria ([PlaceFrom.GUESS]). Hay
     * pantallas donde el sistema nunca guarda una última conocida aunque haya GPS (#133: Suecia salía con el sol del
     * Sahara y el tema nunca cambiaba). Lee la ubicación del sistema (binder).
     */
    fun place(context: Context, saved: String?): Place {
        val granted = context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            val manager = context.getSystemService(LocationManager::class.java)
            val last = manager?.newestLastKnown(runCatching { manager.getProviders(true) }.getOrDefault(emptyList()))
            if (last != null) return Place(last.latitude, last.longitude, PlaceFrom.SYSTEM)
        }
        parsePlace(saved)?.let { return it }
        return Place(DEFAULT_LATITUDE, TimeZone.getDefault().rawOffset / 3_600_000.0 * 15, PlaceFrom.GUESS)
    }

    /** "lat,lon" guardado por [keep]; null si no hay o no se entiende. */
    internal fun parsePlace(saved: String?): Place? {
        val parts = saved?.split(',')?.mapNotNull { it.trim().toDoubleOrNull() } ?: return null
        if (parts.size != 2 || parts[0] !in -90.0..90.0 || parts[1] !in -180.0..180.0) return null
        return Place(parts[0], parts[1], PlaceFrom.SAVED)
    }

    /**
     * Guarda [location] para cuando el sistema no tenga una última conocida (la del clima o la de [locate]). Solo si se
     * movió más de [PLACE_STEP] grados (unos 10 km): para el sol da lo mismo y así no se escribe a cada rato. En el
     * hilo principal (es un ajuste que se ve).
     */
    fun keep(prefs: Preferences, location: Location) {
        val old = parsePlace(prefs.sunPlace)
        if (old != null && abs(old.latitude - location.latitude) < PLACE_STEP && abs(old.longitude - location.longitude) < PLACE_STEP) return
        prefs.sunPlace = String.format(Locale.US, "%.3f,%.3f", location.latitude, location.longitude)
    }

    /** Si es de noche ahora, en cuántos milisegundos cambia (amanecer o atardecer) y con qué posición se calculó. */
    fun state(context: Context, saved: String?, now: Calendar = Calendar.getInstance()): SunState {
        val place = place(context, saved)
        val (sunrise, sunset) = sunTimes(now, place.latitude, place.longitude)
        val minute = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE) + now.get(Calendar.SECOND) / 60.0
        val night = minute < sunrise || minute >= sunset
        val next = when {
            minute < sunrise -> sunrise - minute
            minute < sunset -> sunset - minute
            else -> 24 * 60 - minute + sunrise
        }
        return SunState(night, (next * 60_000).toLong().coerceAtLeast(60_000), place)
    }

    /** Cuándo terminó la última lectura de [locate] (reloj de arranque); 0 = nunca en esta vida de la app. */
    @Volatile private var located = 0L

    /** ¿Toca pedir una ubicación? Nunca con la del sistema; sin ninguna cada 10 min, con la guardada cada hora. */
    fun locateDue(from: PlaceFrom): Boolean {
        if (from == PlaceFrom.SYSTEM) return false
        val every = if (from == PlaceFrom.GUESS) LOCATE_GUESS_MS else LOCATE_SAVED_MS
        return located == 0L || SystemClock.elapsedRealtime() - located >= every
    }

    /** UNA lectura y se guarda; se marca al terminar (con o sin posición): si se cancela a medias, se vuelve a pedir. */
    suspend fun locate(context: Context, prefs: Preferences) {
        val l = locateOnce(context)
        located = SystemClock.elapsedRealtime()
        if (l != null) keep(prefs, l)
    }

    private const val LOCATE_GUESS_MS = 10 * 60_000L
    private const val LOCATE_SAVED_MS = 60 * 60_000L

    /** Unos 10 km: menos que eso no mueve el amanecer ni un minuto que importe. */
    private const val PLACE_STEP = 0.1
}

/** Una posición para el sol y de dónde salió. */
data class Place(val latitude: Double, val longitude: Double, val from: PlaceFrom)

/** La última conocida del sistema, la que guardó LiteDash ([Daylight.keep]) o ninguna (la de la zona horaria). */
enum class PlaceFrom { SYSTEM, SAVED, GUESS }

/** Si es de noche, cuándo cambia y con qué [place] se calculó. */
data class SunState(val night: Boolean, val waitMs: Long, val place: Place)

/**
 * Si es de noche según [source]; sin sensor de luz (o uno que no sirve), por la hora del
 * sol. El sensor solo se escucha si algo usa la noche ([needed]: tema Día y noche o brillo).
 */
@Composable
fun rememberIsNight(prefs: Preferences, needed: Boolean): Boolean {
    // Sin uso, ni el sol se calcula (ni se lee la ubicación).
    if (!needed) return false
    val sun = rememberSunNight(prefs)
    return when (prefs.nightSource) {
        NightSource.SUN -> sun
        NightSource.SENSOR -> rememberSensorNight(sun) ?: sun
        NightSource.LIGHTS -> rememberLightsNight(prefs) ?: sun
    }
}

/**
 * Noche por el sensor de luz: cambia solo si la luz se mantiene un rato (al pasar bajo
 * un puente no). null = no hay sensor o todavía no demuestra que sirve: varias pantallas traen
 * uno "de adorno" que manda un solo 0 al registrarse y nada más; mientras solo haya dado ese 0
 * manda la hora del sol ([initial]). Un sensor real cambia en
 * segundos (el ruido de la luz) y desde ahí se sigue con lo que ya llevaba contado.
 */
@Composable
private fun rememberSensorNight(initial: Boolean): Boolean? {
    val context = LocalContext.current
    val manager = remember { context.getSystemService(SensorManager::class.java) }
    val sensor = remember { manager?.getDefaultSensor(Sensor.TYPE_LIGHT) } ?: return null
    var night by remember { mutableStateOf(initial) }
    var varies by remember { mutableStateOf(false) }
    // Solo mientras LiteDash se ve: detenido, el brillo y el tema no se aplican y el sensor gastaba en balde.
    LifecycleStartEffect(sensor) {
        val light = LightHysteresis(night)
        val handler = Handler(Looper.getMainLooper())
        var lux = 0f
        // El sensor solo avisa cuando la luz cambia: si se queda igual, esta revisión
        // (una sola, al cumplirse el tiempo) confirma el cambio.
        val confirm = object : Runnable {
            override fun run() {
                night = light.update(lux, SystemClock.elapsedRealtime())
                light.waitMs(SystemClock.elapsedRealtime())?.let { handler.postDelayed(this, it) }
            }
        }
        var first: Float? = null
        val listener = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) {
                lux = e.values[0]
                // Uno de adorno manda un 0 y nada más; con luz medida (o un segundo valor) ya es de verdad.
                if (first == null) { first = lux; if (lux > 0f) varies = true } else if (lux != first) varies = true
                handler.removeCallbacks(confirm)
                confirm.run()
            }
            override fun onAccuracyChanged(s: Sensor, accuracy: Int) = Unit
        }
        manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_NORMAL)
        onStopOrDispose {
            manager.unregisterListener(listener)
            handler.removeCallbacks(confirm)
        }
    }
    return if (varies) night else null
}

/**
 * Día o noche con la luz que mide el sensor: oscuro abajo de [DARK_LUX], claro arriba
 * de [BRIGHT_LUX] (entre los dos no cambia), y solo si dura [HOLD_MS].
 */
class LightHysteresis(private var night: Boolean) {
    private var since = 0L
    private var pending: Boolean? = null

    fun update(lux: Float, nowMs: Long): Boolean {
        val wants = when {
            lux < DARK_LUX -> true
            lux > BRIGHT_LUX -> false
            else -> night
        }
        if (wants == night) {
            pending = null
        } else if (pending != wants) {
            pending = wants
            since = nowMs
        } else if (nowMs - since >= HOLD_MS) {
            night = wants
            pending = null
        }
        return night
    }

    /** Cuánto falta para confirmar un cambio pendiente (null = no hay ninguno). */
    fun waitMs(nowMs: Long): Long? = pending?.let { (HOLD_MS - (nowMs - since)).coerceAtLeast(1) }

    companion object {
        const val DARK_LUX = 15f
        const val BRIGHT_LUX = 60f
        const val HOLD_MS = 15_000L
    }
}

/**
 * Si es de noche; se vuelve a calcular justo al amanecer o al atardecer (no revisa cada rato), al
 * volver la app al frente (con la pantalla dormida la espera no avanza), cuando el sistema corrige
 * la hora o la zona horaria ([rememberClockChanges]) y cuando llega una posición nueva ([Preferences.sunPlace]). Si el
 * sistema no tiene una última ubicación conocida, se pide UNA ([locateOnce]) al volver al frente, a lo más cada tanto (#133).
 */
@Composable
private fun rememberSunNight(prefs: Preferences): Boolean {
    val context = LocalContext.current
    // El valor inicial se calcula una vez aquí mismo (una lectura corta de la última ubicación): si
    // esperara a otro hilo, el tema podría brincar de claro a oscuro al abrir.
    val firstSaved = remember { prefs.sunPlace }
    val first = remember { Daylight.state(context, firstSaved) }
    val starts = rememberStarts()
    val clock = rememberClockChanges()
    val saved = prefs.sunPlace
    val night by produceState(first.night, starts, clock, saved) {
        // La primera vez ya se calculó; al volver al frente, al cambiar la hora o con una posición nueva, otra vez (fuera
        // del hilo principal: lee la ubicación).
        var s = if (starts <= 1 && clock == 0 && saved == firstSaved) first
        else withContext(Dispatchers.IO) { Daylight.state(context, saved) }
        // Sin última conocida del sistema (#133): UNA lectura (la red primero), a lo más cada 10 min (1 h con la guardada); al
        // guardarla cambia [saved] y esto vuelve a empezar con la posición real.
        if (Daylight.locateDue(s.place.from)) launch { Daylight.locate(context, prefs) }
        while (true) {
            value = s.night
            delay(s.waitMs + 30_000)
            s = withContext(Dispatchers.IO) { Daylight.state(context, saved) }
        }
    }
    return night
}

/**
 * Cuántas veces el sistema ha cambiado la hora o la zona horaria mientras LiteDash se ve. Las pantallas sin pila de
 * reloj prenden en 1970 o 2015 y la red pone la hora real un minuto después: sin esto, el tema y el brillo se quedaban
 * con la noche de la hora falsa hasta el «amanecer» de ese día. Escucha solo mientras se ve; al volver al frente lo
 * anterior ya se recalcula ([rememberStarts]).
 */
@Composable
private fun rememberClockChanges(): Int {
    val context = LocalContext.current
    var changes by remember { mutableIntStateOf(0) }
    LifecycleStartEffect(Unit) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                changes++
            }
        }
        val filter = IntentFilter(Intent.ACTION_TIME_CHANGED).apply { addAction(Intent.ACTION_TIMEZONE_CHANGED) }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        onStopOrDispose { context.unregisterReceiver(receiver) }
    }
    return changes
}

/** "Buenos días/tardes/noches, [name]" según la hora; null sin nombre. */
@Composable
fun greeting(name: String?): String? {
    if (name.isNullOrBlank()) return null
    val id = when (Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) {
        in 5..11 -> R.string.greeting_morning
        in 12..18 -> R.string.greeting_afternoon
        else -> R.string.greeting_evening
    }
    return stringResource(id, name)
}
