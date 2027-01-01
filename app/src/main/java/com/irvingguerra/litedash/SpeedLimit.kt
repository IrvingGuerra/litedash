package com.irvingguerra.litedash

import android.content.Context
import android.location.Location
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.ToneGenerator
import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.irvingguerra.litedash.core.vehicle.Signal
import com.irvingguerra.litedash.core.vehicle.Source
import com.irvingguerra.litedash.core.vehicle.watch
import com.irvingguerra.litedash.feature.map.MapPacks
import com.irvingguerra.litedash.feature.map.RoadHere
import com.irvingguerra.litedash.feature.map.besideTheRoad
import com.irvingguerra.litedash.feature.music.NwdRadioSource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * El límite de velocidad de la calle por la que vas (km/h; null = no se sabe), uno para toda la app. Lo pone
 * [SpeedLimitEngine] y lo enseña [SpeedLimitSign].
 */
internal object RoadLimit {
    var kmh by mutableStateOf<Int?>(null)
        private set

    private val filter = LimitFilter()

    /** Lo que dice la ruta (sobre ella se sabe por qué calle vas: sin dudas). */
    fun fromRoute(limit: Int) {
        filter.reset(limit)
        kmh = limit.takeIf { it > 0 }
    }

    /** Lo que se halló en las calles bajadas (null = ninguna calle ahí) yendo a [speedKmh] (null = no se sabe). */
    fun heard(road: RoadHere?, speedKmh: Float?) {
        kmh = filter.heard(road, speedKmh)
    }

    fun clear() {
        filter.reset(0)
        kmh = null
    }
}

/**
 * Para que el letrero no brinque: un límite nuevo se cree a la segunda lectura que lo confirma (o al momento si es la misma
 * calle) y se quita tras [MISSES] lecturas sin calle.
 */
internal class LimitFilter {
    private var shown = 0
    private var edge = -1
    private var candidate = 0
    private var misses = 0

    fun reset(limit: Int) {
        shown = limit
        edge = -1
        candidate = 0
        misses = 0
    }

    /** La calle de ahora yendo a [speedKmh]; una lateral ([besideTheRoad]) no cuenta: se queda el límite de antes. */
    fun heard(road: RoadHere?, speedKmh: Float?): Int? =
        if (besideTheRoad(road?.roadClass, speedKmh)) shown.takeIf { it > 0 } else next(road?.edge, road?.limitKmh)

    /** La lectura de ahora: el tramo ([road], null = ninguno) y su límite; da el límite a enseñar (null = ninguno). */
    fun next(road: Int?, limit: Int?): Int? {
        if (road == null || limit == null) {
            if (++misses >= MISSES) shown = 0
            candidate = 0
            return shown.takeIf { it > 0 }
        }
        misses = 0
        if (road == edge || limit == shown || limit == candidate || shown == 0) {
            shown = limit
            candidate = 0
        } else {
            candidate = limit
        }
        edge = road
        return shown.takeIf { it > 0 }
    }

    private companion object {
        const val MISSES = 3
    }
}

/**
 * Busca el límite de la calle por la que vas con cada lectura del GPS (no prende el GPS: solo escucha mientras alguien lo
 * usa). Guiando sobre la ruta, el de la ruta; si no, en tus mapas bajados (a lo más una vez por segundo). Detenido (sin
 * rumbo) se queda el último: en un cruce la calle más cercana puede ser la otra. Con «Mostrar el límite» apagado, nada.
 * Sin velocidad del GPS no se sabe si estás detenido: si ya te alejaste [LOOK_AGAIN_M], se busca aunque no haya rumbo.
 */
@Composable
internal fun SpeedLimitEngine(d: Dependencies) {
    val on = d.prefs.speedLimit
    val context = LocalContext.current
    val packs = remember(context) { MapPacks.get(context) }
    val last = remember { longArrayOf(0L) }
    val lookedAt = remember { arrayOfNulls<Location>(1) }
    // Se sigue la lectura sin esperar a que el inicio se vuelva a dibujar: con «Apagar pantalla» el límite se sigue
    // buscando (y el pitido avisando), como la guía.
    LaunchedEffect(on) {
        if (!on) return@LaunchedEffect RoadLimit.clear()
        snapshotFlow { d.trip.position }.collect { here ->
            val p = here ?: return@collect
            val session = Driving.session
            val s = session?.state
            if (s != null && !s.offRoute && session.route.limits.known) return@collect RoadLimit.fromRoute(session.route.limits.at(s.doneM))
            val now = SystemClock.elapsedRealtime()
            if (now - last[0] < LOOK_GAP_MS) return@collect
            last[0] = now
            val speed = if (p.hasSpeed()) p.speed else null
            val heading = d.trip.headingNow()
            val left = speed == null && p === d.trip.lastGps && (lookedAt[0]?.distanceTo(p) ?: 0f) > LOOK_AGAIN_M
            if (heading == null && RoadLimit.kmh != null && !left) return@collect
            lookedAt[0] = p
            if (packs.installed.none { it.contains(p.latitude, p.longitude) }) return@collect RoadLimit.heard(null, null)
            RoadLimit.heard(withContext(Dispatchers.IO) { packs.roadAt(p.latitude, p.longitude, heading) }, speed?.let { it * 3.6f })
        }
    }
    SpeedBeep(d)
}

/** Cada cuánto se busca la calle (las lecturas del GPS llegan cada segundo o más seguido). */
private const val LOOK_GAP_MS = 1_000L

/** Sin velocidad ni rumbo: a más de esto de donde se buscó, el límite ya puede ser el de otra calle. */
private const val LOOK_AGAIN_M = 100f

/** Cuánto te pasas del límite antes de que el letrero se ponga rojo (o nunca). Se guarda su nombre. */
internal enum class SpeedAlert(val kmh: Int, val mph: Int) {
    OFF(-1, -1), AT(0, 0), SMALL(5, 3), BIG(10, 6);

    companion object {
        fun of(stored: String?) = entries.firstOrNull { it.name == stored } ?: SMALL
    }
}

/** El límite en las unidades que se enseñan (mph redondeado al entero: en OSM vienen de 5 en 5). */
internal fun limitShown(limitKmh: Int, miles: Boolean): Int = if (miles) (limitKmh / KM_PER_MILE).roundToInt() else limitKmh

/** ¿Vas más rápido que el límite más lo que dice [alert] (y [extra])? Todo en las unidades que se enseñan. */
internal fun overLimit(speedKmh: Float?, limitKmh: Int, alert: SpeedAlert, miles: Boolean, extra: Int = 0): Boolean {
    if (speedKmh == null || limitKmh <= 0 || alert == SpeedAlert.OFF) return false
    val speed = speedKmh.toMiles(miles)
    return speed > limitShown(limitKmh, miles) + (if (miles) alert.mph else alert.kmh) + extra + OVER_MARGIN
}

/**
 * Cuándo pita «Pitar al pasarte»: uno cuando el letrero se pone rojo y, si sigues [WAY_OVER_KMH] (o [WAY_OVER_MPH]) más
 * arriba de eso, otro cada [REPEAT_MS]. Si bajas y vuelves a pasarte enseguida, no pita de nuevo antes de [REARM_MS]
 * (al ir justo en el límite el letrero puede prenderse y apagarse). Con [quietMs] > 0, tras ese tiempo seguido pasado deja
 * de pitar hasta que bajes y te vuelvas a pasar.
 */
internal class OverBeep {
    private var wasOver = false
    private var lastAt = Long.MIN_VALUE / 2
    private var overSince = 0L

    /** La lectura de ahora ([now] en ms): true = pitar. [quietMs] = «Dejar de pitar tras» (0 = nunca). */
    fun next(over: Boolean, wayOver: Boolean, now: Long, quietMs: Long = 0): Boolean {
        val starts = over && !wasOver
        if (starts) overSince = now
        val beep = when {
            !over -> false
            starts -> now - lastAt >= REARM_MS
            quietMs > 0 && now - overSince >= quietMs -> false
            else -> wayOver && now - lastAt >= REPEAT_MS
        }
        wasOver = over
        if (beep) lastAt = now
        return beep
    }

    companion object {
        const val REPEAT_MS = 5_000L
        const val REARM_MS = 10_000L
    }
}

/**
 * ¿Hay un punto reciente para pitar? Si la velocidad viene del GPS ([fromGps]) cuenta solo el último del GPS ([gpsAt]): con
 * puntos de red esa velocidad ya está congelada. Con el escáner basta el de cualquiera ([fixAt]), que ubica la calle.
 */
internal fun placedToBeep(fromGps: Boolean, gpsAt: Long, fixAt: Long, now: Long): Boolean =
    recentFix(if (fromGps) gpsAt else fixAt, now, FIX_RECENT_MS)

/** Sin ubicación por más de esto, el límite puede ser el de otra calle: no se pita. */
internal const val FIX_RECENT_MS = 15_000L

/** Cuánto más arriba del rojo pita una y otra vez. */
internal const val WAY_OVER_KMH = 5
internal const val WAY_OVER_MPH = 3

/** Por dónde suena el pitido: como música (de fábrica, sin pedir el foco) o como navegación (con foco). Se guarda su nombre. */
internal enum class BeepPath {
    MUSIC, NAVIGATION;

    companion object {
        fun of(stored: String?) = entries.firstOrNull { it.name == stored } ?: MUSIC
    }
}

/** «Dejar de pitar tras» [ms] seguidos pasado del límite (0 = nunca). Se guarda su nombre. */
internal enum class BeepQuiet(val ms: Long) {
    NEVER(0), S30(30_000), S60(60_000);

    companion object {
        fun of(stored: String?) = entries.firstOrNull { it.name == stored } ?: NEVER
    }
}

/**
 * El pitido: corto y a volumen medio, por la salida de la música o como navegación ([BeepPath]). Sigue con «Apagar pantalla»
 * mientras esa pantalla sostiene el GPS (el límite se sigue poniendo al día); con otra app encima, no.
 */
@Composable
private fun SpeedBeep(d: Dependencies) {
    if (!d.prefs.speedLimit || !d.prefs.speedBeep) return
    // La cuenta vive mientras el pitido esté prendido: si el letrero se va un momento (túnel, cruce) no se olvida y al
    // volver no pita antes de tiempo. Sin letrero cuenta como «no vas pasado».
    val beeper = remember { OverBeep() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val context = LocalContext.current.applicationContext
    val path = BeepPath.of(d.prefs.speedBeepPath)
    // Todo se sigue sin esperar a que el inicio se dibuje (con la pantalla apagada no se dibuja).
    LaunchedEffect(d.bus, path) {
        snapshotFlow { RoadLimit.kmh != null }.collectLatest { known ->
            if (!known) return@collectLatest
            // La velocidad (y el tono) solo con letrero: al irse se sueltan, como antes.
            d.bus.want(Signal.SPEED)
            val tone = lazy { beepSound(context, path) }
            try {
                snapshotFlow {
                    val limit = RoadLimit.kmh ?: 0
                    val kmh = d.bus.value(Signal.SPEED)
                    val miles = d.prefs.units.miles
                    val alert = SpeedAlert.of(d.prefs.speedAlert)
                    overLimit(kmh, limit, alert, miles) to overLimit(kmh, limit, alert, miles, if (miles) WAY_OVER_MPH else WAY_OVER_KMH)
                }.collectLatest { (over, wayOver) ->
                    while (true) {
                        // Con otra app encima el letrero ya no se pone al día: no se pita con una lectura vieja.
                        val awake = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) || ScreenOffActivity.holdingGps
                        // Ni contra el límite de una calle que quizá ya dejaste (el GPS se apagó y la velocidad sigue por el OBD).
                        val placed = placedToBeep(
                            d.bus.source(Signal.SPEED) == Source.GPS, d.trip.lastGpsAt, d.trip.lastFixAt, SystemClock.elapsedRealtime(),
                        )
                        val quiet = BeepQuiet.of(d.prefs.speedBeepQuiet).ms
                        if (awake && placed && beeper.next(over, wayOver, SystemClock.elapsedRealtime(), quiet)) {
                            tone.value?.beepKeepingRadio(context, d.prefs.speedBeepMargin.toLong()) ?: BeepTrace.missing(path)
                        }
                        if (!over) break
                        delay(1_000)
                    }
                }
            } finally {
                d.bus.unwant(Signal.SPEED)
                if (tone.isInitialized()) tone.value?.release()
            }
        }
    }
}

private const val BEEP_VOLUME = 80
private const val BEEP_MS = 250

/** Un pitido que se puede tocar varias veces y se suelta al final. */
private interface BeepSound {
    /** Por dónde suena, para el reporte. */
    val path: BeepPath

    /** false = la pantalla no dio el tono (solo para el reporte). */
    suspend fun beep(): Boolean
    fun release()
}

private fun beepSound(context: Context, path: BeepPath): BeepSound? = when (path) {
    BeepPath.MUSIC -> runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, BEEP_VOLUME) }.getOrNull()?.let(::MusicBeep)
    BeepPath.NAVIGATION -> NavigationBeep(context)
}

/** Por la salida de la música y sin pedir el foco (así se oye hoy en todas las pantallas). */
private class MusicBeep(private val tone: ToneGenerator) : BeepSound {
    override val path get() = BeepPath.MUSIC
    override suspend fun beep() = tone.startTone(ToneGenerator.TONE_PROP_BEEP2, BEEP_MS)

    override fun release() = tone.release()
}

/**
 * Como navegación: pide el foco (la música baja), espera a que la pantalla cambie de canal, toca un tono sintetizado con
 * el audio de indicaciones de navegación y suelta el foco. Para pantallas donde la radio o el Bluetooth de fábrica suenan
 * por fuera de Android y el pitido como música no se oye.
 */
private class NavigationBeep(context: Context) : BeepSound {
    private val focus = NavigationFocus(context, AudioAttributes.CONTENT_TYPE_SONIFICATION)
    private var track: AudioTrack? = null
    override val path get() = BeepPath.NAVIGATION

    override suspend fun beep() = wholeBeep {
        val t = withContext(Dispatchers.Default) { track ?: navigationTrack(focus.attributes)?.also { track = it } } ?: return@wholeBeep false
        focus.grab()
        try {
            delay(CHANNEL_SWITCH_MS)
            val played = withContext(Dispatchers.Default) {
                runCatching {
                    if (t.playState != AudioTrack.PLAYSTATE_STOPPED) t.stop()
                    t.reloadStaticData()
                    t.play()
                }.isSuccess
            }
            delay(BEEP_MS + 50L)
            played
        } finally {
            focus.release()
        }
    }

    override fun release() {
        track?.release()
        track = null
    }

    private companion object {
        /** Lo que se espera tras pedir el foco: hay pantallas que cambian de canal y se comían el principio. */
        const val CHANNEL_SWITCH_MS = 260L
    }
}

private const val BEEP_RATE = 44_100
private const val BEEP_HZ = 1_200.0
private const val BEEP_FADE_MS = 15
private const val BEEP_LEVEL = 0.5

/** Una senoidal de [BEEP_MS] con entrada y salida suaves (sin chasquido), en memoria; null si la pantalla no la acepta. */
private fun navigationTrack(attributes: AudioAttributes): AudioTrack? = runCatching {
    val n = BEEP_RATE * BEEP_MS / 1000
    val fade = BEEP_RATE * BEEP_FADE_MS / 1000
    val pcm = ShortArray(n) { i ->
        val ramp = minOf(1.0, i.toDouble() / fade, (n - 1 - i).toDouble() / fade)
        (sin(2 * PI * BEEP_HZ * i / BEEP_RATE) * ramp * BEEP_LEVEL * Short.MAX_VALUE).toInt().toShort()
    }
    val track = AudioTrack.Builder()
        .setAudioAttributes(attributes)
        .setAudioFormat(
            AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(BEEP_RATE)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build(),
        )
        .setBufferSizeInBytes(n * 2)
        .setTransferMode(AudioTrack.MODE_STATIC)
        .build()
    // Si write truena, la pista ya creada se suelta igual (auditoría 1.12.1, 07-A2).
    val ok = try {
        track.write(pcm, 0, n) == n && track.state == AudioTrack.STATE_INITIALIZED
    } catch (e: Exception) {
        false
    }
    if (!ok) {
        track.release()
        null
    } else track
}.getOrNull()

/**
 * Un pitido empezado termina aunque llegue otra lectura: `collectLatest` cancela el bloque al cambiar el par, y como
 * navegación el pitido tarda ~0.6 s (foco + espera + tono); cortado, el foco se pedía sin sonar nada y [OverBeep] ya lo
 * había contado (auditoría 1.12.1, 07-A1). `collectLatest` espera a que termine antes de seguir: no se enciman.
 */
internal suspend fun <T> wholeBeep(block: suspend () -> T): T = withContext(NonCancellable) { block() }

/**
 * El pitido sin dejar callada la radio de fábrica de las NWD (#134, reporte 43BF29): su MCU le quita la fuente a la radio
 * para que suene Android y no se la devuelve. Solo en la familia NWD: si oía la radio antes del pitido y después ya no, se
 * le devuelve como al dar play (se revisa dos veces aparte, sin detener al que pita: el MCU tarda en cambiar).
 *
 * Con la radio sonando ese primer pitido no se oye (reporte 78E675: un segundo de silencio): el MCU tarda más en pasar a
 * Android que lo que dura el tono. Si al acabar el tono sigue oyendo la radio, se espera a que la suelte ([leftWithin])
 * y se pita otra vez; si no la suelta, nada.
 * Hay pantallas donde el MCU ya cambió de fuente y la bocina todavía no (#134): con [marginMs], lo que se aprendió en
 * «Probar el pitido» ([BeepWay]), se espera eso después de que la suelta y siempre se repite.
 * Todo dentro de [wholeBeep]: la consulta de antes del pitido se podía cancelar con otra lectura y el pitido ya contado
 * por [OverBeep] no sonaba.
 */
private suspend fun BeepSound.beepKeepingRadio(context: Context, marginMs: Long) = wholeBeep<Unit> {
    val trace = BeepTrace(path, SystemClock.elapsedRealtime(), marginMs)
    BeepTrace.last = trace
    val radio = withContext(Dispatchers.IO) {
        trace.nwd = SystemVolume.nwd(context)
        trace.before = NwdRadioSource.source(context)
        trace.nwd && NwdRadioSource.heard(context)
    }
    trace.noTone = !beep()
    if (!radio) return@wholeBeep
    // Que acabe el primer tono: si para entonces el MCU ya soltó la radio, se oyó (o casi) y no se repite.
    delay(BEEP_MS.toLong())
    val waited = withContext(Dispatchers.IO) {
        trace.afterTone = NwdRadioSource.source(context)
        leftWithin(RADIO_LEAVE_MS, RADIO_POLL_MS) { NwdRadioSource.heard(context) }.also { trace.afterWait = NwdRadioSource.source(context) }
    }
    trace.leftMs = waited ?: BeepTrace.NEVER
    if (waited != null && (waited > 0 || marginMs > 0)) {
        delay(marginMs)
        // La fuente se lee aparte: preguntar antes de pitar atrasaría el pitido.
        radioGuard.launch { trace.beforeSecond = NwdRadioSource.source(context) }
        if (!beep()) trace.noTone = true
        trace.second = true
        radioGuard.launch {
            delay(BEEP_MS.toLong())
            trace.afterSecond = NwdRadioSource.source(context)
        }
    }
    radioGuard.launch {
        var sinceMs = 0L
        for (wait in RADIO_CHECKS_MS) {
            delay(wait)
            sinceMs += wait
            trace.checks += "${sinceMs} ms: fuente ${NwdRadioSource.source(context) ?: "?"}"
            if (NwdRadioSource.giveBackIfTaken(context)) {
                trace.gaveBackMs = sinceMs
                return@launch
            }
        }
    }
}

/**
 * Lo que pasó con el último pitido, para el reporte (#134, reporte C82622: en una NWD con la FM sonando el pitido sigue
 * sin oírse y el reporte no decía nada de él): por dónde sonó, qué fuente oía el MCU antes y después, cuánto tardó en
 * soltar la radio, si hubo segundo pitido (y qué fuente oía antes y después de él), si la pantalla no dio el tono y
 * cuándo se le devolvió la radio. Solo se anota; no cambia nada de cómo suena.
 */
internal class BeepTrace(val path: BeepPath, val atMs: Long, val marginMs: Long = 0) {
    @Volatile var nwd = false
    @Volatile var before: Int? = null
    @Volatile var afterTone: Int? = null
    @Volatile var afterWait: Int? = null
    /** Lo que tardó el MCU en soltar la radio tras el primer tono; [NEVER] = no la soltó; null = no se esperó. */
    @Volatile var leftMs: Long? = null
    @Volatile var second = false
    @Volatile var beforeSecond: Int? = null
    @Volatile var afterSecond: Int? = null
    /** La pantalla no dejó crear o tocar el tono: no sonó nada. */
    @Volatile var noTone = false
    @Volatile var gaveBackMs: Long? = null
    val checks = java.util.concurrent.CopyOnWriteArrayList<String>()

    fun describe(nowMs: Long): String = buildString {
        append("Pitido: último hace ${(nowMs - atMs) / 1000} s, como ${if (path == BeepPath.MUSIC) "música" else "navegación"}")
        if (noTone) append("; la pantalla no dio el tono")
        if (!nwd) return@buildString
        append("; NWD, fuente antes=${before ?: "?"}")
        val left = leftMs ?: return@buildString
        append(", al acabar el tono=${afterTone ?: "?"}; ")
        append(
            when (left) {
                NEVER -> "no soltó la radio en $RADIO_LEAVE_MS ms"
                0L -> "ya había soltado la radio"
                else -> "soltó la radio a los $left ms (fuente ${afterWait ?: "?"})"
            },
        )
        append("; segundo pitido=${if (second) "sí" else "no"}")
        if (marginMs > 0) append(" (espera aprendida: $marginMs ms)")
        if (second && (beforeSecond != null || afterSecond != null)) append(", fuente antes=${beforeSecond ?: "?"} y al acabar=${afterSecond ?: "?"}")
        if (checks.isNotEmpty()) append("; después: ${checks.joinToString(", ")}")
        append("; radio devuelta=${gaveBackMs?.let { "a los $it ms" } ?: "no"}")
    }

    companion object {
        const val NEVER = -1L
        @Volatile var last: BeepTrace? = null

        /** Tocaba pitar por [path] y ni siquiera se pudo crear el tono. */
        fun missing(path: BeepPath) {
            last = BeepTrace(path, SystemClock.elapsedRealtime()).apply { noTone = true }
        }

        /** El renglón del reporte; null si no ha pitado en esta sesión. */
        fun describe(): String? = last?.describe(SystemClock.elapsedRealtime())
    }
}

/**
 * Espera a que [heard] deje de ser cierto, preguntando cada [pollMs] y a lo más [capMs]. Lo que esperó (0 si ya no lo
 * era al llegar), o null si no dejó de serlo a tiempo.
 */
internal suspend fun leftWithin(capMs: Long, pollMs: Long, heard: () -> Boolean): Long? {
    var waited = 0L
    while (heard()) {
        if (waited >= capMs) return null
        delay(pollMs)
        waited += pollMs
    }
    return waited
}

/** Cuánto se espera a que el MCU de las NWD suelte la radio tras el primer pitido, y cada cuánto se pregunta. */
private const val RADIO_LEAVE_MS = 1_500L
private const val RADIO_POLL_MS = 100L

/** Donde corre la revisión de la fuente tras el pitido o la voz (unos segundos, en otro hilo). */
internal val radioGuard = CoroutineScope(SupervisorJob() + Dispatchers.IO)

/** Cuándo revisar si el MCU le devolvió la fuente a la radio tras el pitido o la voz (uno tras otro). */
internal val RADIO_CHECKS_MS = longArrayOf(1_000, 1_500)

/** «Probar el pitido» de Ajustes ([BeepTest]): un pitido igual al de verdad, de la forma [way]; se suelta al terminar. */
internal suspend fun testBeep(context: Context, way: BeepWay) {
    val sound = beepSound(context, way.path) ?: return BeepTrace.missing(way.path)
    try {
        sound.beepKeepingRadio(context, way.marginMs)
        delay(BEEP_MS + 150L)
    } finally {
        sound.release()
    }
}

/** Medio km/h (o mph) de gracia: el velocímetro redondea y «50» no debe salir rojo en un límite de 50. */
private const val OVER_MARGIN = 0.5f

/**
 * El letrero del límite de velocidad, de [size]: redondo con aro rojo (en EUA, el rectangular «SPEED LIMIT»); rojo con
 * el número en blanco si vas más rápido (sin animarse). Nada si no se sabe el límite o si está apagado.
 */
@Composable
internal fun SpeedLimitSign(d: Dependencies, size: Dp, modifier: Modifier = Modifier) {
    val limit = RoadLimit.kmh ?: return
    if (!d.prefs.speedLimit) return
    val miles = d.prefs.units.miles
    val kmh = d.bus.watch(Signal.SPEED)
    val over = overLimit(kmh, limit, SpeedAlert.of(d.prefs.speedAlert), miles)
    val shown = limitShown(limit, miles)
    val us = miles && androidx.compose.ui.text.intl.Locale.current.region in US_SIGN_COUNTRIES
    val label = stringResource(R.string.speed_limit_sign, stringResource(R.string.value_with_unit, shown.toString(), speedUnit(miles)))
    val measurer = rememberTextMeasurer()
    Canvas(modifier.size(size, if (us) size * US_SIGN_ASPECT else size).semantics { contentDescription = label }) {
        val w = this.size.width
        val ink = if (over) Color.White else Color.Black
        val face = if (over) SIGN_RED else Color.White
        val text = shown.toString()
        if (us) {
            val corner = CornerRadius(w * 0.12f)
            val h = this.size.height
            drawRoundRect(face, cornerRadius = corner)
            val inset = w * 0.06f
            drawRoundRect(ink, Offset(inset, inset), Size(w - 2 * inset, h - 2 * inset), CornerRadius(w * 0.08f), style = Stroke(w * 0.035f))
            val small = measurer.measure("SPEED\nLIMIT", TextStyle(color = ink, fontSize = (w * 0.15f).toSp(), fontWeight = FontWeight.Bold, lineHeight = (w * 0.16f).toSp()))
            drawText(small, topLeft = Offset((w - small.size.width) / 2f, h * 0.1f))
            val big = measurer.measure(text, TextStyle(color = ink, fontSize = (w * if (text.length > 2) 0.34f else 0.42f).toSp(), fontWeight = FontWeight.Bold))
            drawText(big, topLeft = Offset((w - big.size.width) / 2f, h * 0.88f - big.size.height))
        } else {
            val ring = w * 0.11f
            drawCircle(face)
            drawCircle(SIGN_RED, radius = w / 2f - ring / 2f, style = Stroke(ring))
            val big = measurer.measure(text, TextStyle(color = ink, fontSize = (w * if (text.length > 2) 0.32f else 0.4f).toSp(), fontWeight = FontWeight.Bold))
            drawText(big, topLeft = Offset((w - big.size.width) / 2f, (w - big.size.height) / 2f))
        }
    }
}

/** Dónde el letrero es el rectangular blanco («SPEED LIMIT»), con millas. */
private val US_SIGN_COUNTRIES = setOf("US", "PR")

/** El rojo de los letreros (límite, alto, tope). */
internal val SIGN_RED = Color(0xFFD62828)

/** El letrero de EUA es más alto que ancho: alto = ancho × esto. */
private const val US_SIGN_ASPECT = 1.2f

/** El letrero en la guía y el mapa en grande; en tarjetas compactas y el widget, el chico. */
internal val LIMIT_SIGN = 60.dp
internal val LIMIT_SIGN_SMALL = 46.dp

/** La distancia de la frase de «Probar la voz». */
private const val VOICE_TEST_M = 200.0

/** Ajustes → Navegación → Guía: el letrero del límite, cuándo se pone rojo, la voz y los avisos del camino. */
@Composable
internal fun GuideSettings(d: Dependencies) {
    SettingsCard(stringResource(R.string.speed_limit_title), stringResource(R.string.speed_limit_help)) {
        com.irvingguerra.litedash.core.ui.SwitchRow(stringResource(R.string.speed_limit_show), d.prefs.speedLimit, { d.prefs.speedLimit = it })
        if (d.prefs.speedLimit) {
            val miles = d.prefs.units.miles
            val unit = speedUnit(miles)
            com.irvingguerra.litedash.core.ui.Label(stringResource(R.string.speed_alert_title), com.irvingguerra.litedash.core.ui.Typography.label, com.irvingguerra.litedash.core.ui.LocalColors.current.textMuted)
            val options = SpeedAlert.entries.map {
                it to when (it) {
                    SpeedAlert.OFF -> stringResource(R.string.speed_alert_off)
                    SpeedAlert.AT -> stringResource(R.string.speed_alert_at)
                    else -> "+" + stringResource(R.string.value_with_unit, (if (miles) it.mph else it.kmh).toString(), unit)
                }
            }
            com.irvingguerra.litedash.core.ui.Segmented(options, SpeedAlert.of(d.prefs.speedAlert), { d.prefs.speedAlert = it.name }, Modifier.fillMaxWidth(), check = true)
            if (SpeedAlert.of(d.prefs.speedAlert) != SpeedAlert.OFF) {
                val way = stringResource(R.string.value_with_unit, (if (miles) WAY_OVER_MPH else WAY_OVER_KMH).toString(), unit)
                com.irvingguerra.litedash.core.ui.SwitchRow(
                    stringResource(R.string.speed_beep), d.prefs.speedBeep, { d.prefs.speedBeep = it },
                    help = stringResource(R.string.speed_beep_help, way),
                )
                if (d.prefs.speedBeep) {
                    val muted = com.irvingguerra.litedash.core.ui.LocalColors.current.textMuted
                    val path = BeepPath.of(d.prefs.speedBeepPath)
                    com.irvingguerra.litedash.core.ui.Label(stringResource(R.string.speed_beep_path), com.irvingguerra.litedash.core.ui.Typography.label, muted)
                    val paths = listOf(BeepPath.MUSIC to stringResource(R.string.music), BeepPath.NAVIGATION to stringResource(R.string.tab_navigation))
                    com.irvingguerra.litedash.core.ui.Segmented(paths, path, { d.prefs.speedBeepPath = it.name }, Modifier.fillMaxWidth(), check = true)
                    com.irvingguerra.litedash.core.ui.Label(stringResource(R.string.speed_beep_path_help), com.irvingguerra.litedash.core.ui.Typography.small, muted)
                    com.irvingguerra.litedash.core.ui.Label(stringResource(R.string.speed_beep_quiet), com.irvingguerra.litedash.core.ui.Typography.label, muted)
                    val quiets = listOf(
                        BeepQuiet.NEVER to stringResource(R.string.speed_beep_keep),
                        BeepQuiet.S30 to stringResource(R.string.ago_seconds, 30),
                        BeepQuiet.S60 to stringResource(R.string.ago_minutes, 1),
                    )
                    com.irvingguerra.litedash.core.ui.Segmented(quiets, BeepQuiet.of(d.prefs.speedBeepQuiet), { d.prefs.speedBeepQuiet = it.name }, Modifier.fillMaxWidth(), check = true)
                    BeepTest(d)
                    com.irvingguerra.litedash.core.ui.Label(stringResource(R.string.speed_beep_test_help), com.irvingguerra.litedash.core.ui.Typography.small, muted)
                }
            }
        }
    }
    // El interruptor se llama como la función («Guía por voz»): también dice los radares sin ruta, no solo «al guiar».
    SettingsCard {
        com.irvingguerra.litedash.core.ui.SwitchRow(stringResource(R.string.voice_guide), d.prefs.voiceGuide, { d.prefs.voiceGuide = it }, help = stringResource(R.string.voice_guide_help))
        // Sin motor de voz la guía se queda callada (#88): se dice aquí y se lleva a instalar o elegir uno.
        val context = LocalContext.current
        val engines = remember { mutableStateOf(true) }
        val scope = androidx.compose.runtime.rememberCoroutineScope()
        // Al prenderla y al volver de los ajustes de Android se pregunta otra vez (fuera del hilo principal: es el
        // PackageManager); apagada no se pregunta, el aviso no se ve.
        val on = d.prefs.voiceGuide
        androidx.lifecycle.compose.LifecycleResumeEffect(on) {
            val asking = if (on) scope.launch { engines.value = withContext(Dispatchers.IO) { voiceEngines(context) }.isNotEmpty() } else null
            onPauseOrDispose { asking?.cancel() }
        }
        if (on && engines.value) {
            // Una vuelta de verdad, como la dice la guía.
            val say = rememberVoiceTest()
            val locale = currentLocale()
            val line = "${spokenDistance(context, VOICE_TEST_M, d.prefs.units.miles, locale)}, ${guideResources().getString(R.string.guide_right)}"
            com.irvingguerra.litedash.core.ui.Button(stringResource(R.string.voice_guide_test), { say(line) })
        }
        if (on && !engines.value) {
            com.irvingguerra.litedash.core.ui.Label(stringResource(R.string.voice_guide_no_engine), com.irvingguerra.litedash.core.ui.Typography.small, com.irvingguerra.litedash.core.ui.LocalColors.current.danger)
            // Pantallas con Ajustes recortados no traen la de texto a voz: entonces, los Ajustes de Android.
            com.irvingguerra.litedash.core.ui.Button(stringResource(R.string.voice_guide_engine_settings), {
                if (!openSystemScreen(context, android.content.Intent(VOICE_SETTINGS))) openSystemScreen(context, android.content.Intent(android.provider.Settings.ACTION_SETTINGS))
            })
        }
    }
    SettingsCard(stringResource(R.string.guide_lanes), stringResource(R.string.guide_lanes_help)) {
        com.irvingguerra.litedash.core.ui.SwitchRow(stringResource(R.string.guide_lanes_on), d.prefs.guideLanes, { d.prefs.guideLanes = it })
    }
    RoadAlertSettings(d)
}
