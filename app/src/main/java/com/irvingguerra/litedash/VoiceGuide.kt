package com.irvingguerra.litedash

import android.app.Activity
import android.content.Context
import android.content.res.Resources
import android.content.ContextWrapper
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalContext
import com.irvingguerra.litedash.feature.map.LaneGuide
import com.irvingguerra.litedash.feature.map.MapPacks
import com.irvingguerra.litedash.feature.map.RoadMark
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.cos
import com.irvingguerra.litedash.feature.map.LaneSource
import com.irvingguerra.litedash.feature.map.AlertKind
import com.irvingguerra.litedash.feature.map.GuidanceState
import com.irvingguerra.litedash.feature.map.RoadAlert
import com.irvingguerra.litedash.feature.map.Route
import java.util.Locale
import kotlin.math.roundToInt

/** Lo que toca decir: una vuelta ([distanceM] = «en tantos metros»; null = ya, «gira…»), la llegada o un aviso. */
internal sealed interface VoiceCue {
    data class Turn(val maneuver: Int, val distanceM: Double?) : VoiceCue
    data object Arrive : VoiceCue
    data class Alert(val alert: RoadAlert) : VoiceCue
}

/**
 * Cuándo hablar, con cada lectura del GPS: cada vuelta dos veces (de lejos con la distancia, ~[FAR_S] s antes, y ya
 * encima, ~[NEAR_S] s antes), la llegada una vez y cada aviso del camino una vez. Fuera de la ruta, nada; una vuelta
 * ya dicha tampoco, aunque la guía regrese a ella. Sin Android:
 * se prueba en la JVM.
 */
internal class VoiceCues {
    private var route: Route? = null
    private var maneuver = -1
    private var farSaid = false
    private var nearSaid = false
    /** Las vueltas de esta ruta cuyo aviso de lejos y de encima ya se dijo (o ya no tocaba). */
    private val farDone = HashSet<Int>()
    private val nearDone = HashSet<Int>()
    private var arrivedSaid = false
    /** Los avisos del camino ya dichos en esta ruta: con un tope antes de la caseta, la caseta se decía otra vez al pasarlo. */
    private val alertsDone = HashSet<RoadAlert>()

    fun next(route: Route, s: GuidanceState, speedMps: Float?, alert: RoadAlert?): VoiceCue? {
        if (route !== this.route) {
            this.route = route
            maneuver = -1
            farDone.clear()
            nearDone.clear()
            alertsDone.clear()
        }
        if (s.offRoute) return null
        if (s.arrived) {
            if (arrivedSaid) return null
            arrivedSaid = true
            return VoiceCue.Arrive
        }
        arrivedSaid = false
        // Una vuelta ya dicha no se repite: entrando despacio a una glorieta (o esperando para dar vuelta) el GPS baila
        // alrededor del punto y «la próxima» regresa a la anterior una y otra vez (reporte 46DF96: la salida se decía 4 veces;
        // en vivo, también el aviso de lejos de la vuelta siguiente).
        if (s.next != maneuver) {
            maneuver = s.next
            // Solo lo que ya se dijo: si el GPS brincó adelante sin que se dijera, al volver sí se dice.
            farSaid = maneuver in farDone
            nearSaid = maneuver in nearDone
        }
        val v = maxOf(speedMps ?: 0f, MIN_SPEED_MPS).toDouble()
        val near = maxOf(NEAR_MIN_M, v * NEAR_S)
        val far = (v * FAR_S).coerceIn(FAR_MIN_M, FAR_MAX_M)
        if (!nearSaid && s.toNextM <= near) {
            nearSaid = true
            farSaid = true
            nearDone += maneuver
            farDone += maneuver
            return VoiceCue.Turn(maneuver, null)
        }
        // De lejos solo si falta bastante para el «ya» (si no, se encimarían).
        if (!farSaid && s.toNextM <= far) {
            farSaid = true
            farDone += maneuver
            if (s.toNextM > near + FAR_GAP_M) return VoiceCue.Turn(maneuver, s.toNextM)
        }
        if (alert != null && alertsDone.add(alert)) return VoiceCue.Alert(alert)
        return null
    }

    private companion object {
        /** Más lento que esto (o sin velocidad) se cuenta como 30 km/h: parado igual hay que avisar a tiempo. */
        const val MIN_SPEED_MPS = 8.33f
        const val NEAR_S = 7.0
        const val NEAR_MIN_M = 60.0
        const val FAR_S = 25.0
        const val FAR_MIN_M = 250.0
        const val FAR_MAX_M = 1500.0
        const val FAR_GAP_M = 80.0
    }
}

private const val KM_FROM_M = 1250.0

/** La distancia como se dice: en metros de 50 en 50 (de 10 en 10 cerca), en km con medio; en pies de 100 en 100, millas con décima. */
internal fun spokenDistance(context: Context, meters: Double, miles: Boolean, locale: Locale): String = if (miles) {
    val ft = meters * 3.28084
    if (ft < 1000) context.getString(R.string.voice_in_ft, (ft / 100).roundToInt().coerceAtLeast(1) * 100)
    else context.getString(R.string.voice_in_mi, decimal(meters / 1609.344, 10, locale))
} else {
    // Hasta 1250 m en metros: los km salen siempre con decimal («1.5»), sin «1 kilómetros» y con la forma de plural que
    // va con un decimal en todos los idiomas (la voz avisa a lo más 1.5 km antes).
    if (meters < KM_FROM_M) context.getString(R.string.voice_in_m, roundMeters(meters))
    else context.getString(R.string.voice_in_km, decimal(meters / 1000, 2, locale))
}

internal fun roundMeters(m: Double): Int = if (m < 100) ((m / 10).roundToInt() * 10).coerceAtLeast(10) else (m / 50).roundToInt() * 50

/** [value] redondeado a 1/[steps] y sin «.0»: «2», «1.5» (con la coma o el punto de [locale]). */
internal fun decimal(value: Double, steps: Int, locale: Locale): String {
    val r = (value * steps).roundToInt() / steps.toDouble()
    return if (r == r.toLong().toDouble()) r.toLong().toString() else String.format(locale, "%.1f", r)
}

/**
 * La guía por voz: habla con la voz de la pantalla (Texto a voz de Android) lo que dice [VoiceCues], bajando la música
 * mientras habla. Vive mientras hay guía y «Guía por voz» está prendida; sin voz instalada, calla. Sigue cada lectura de
 * la guía sin esperar a que la pantalla se vuelva a dibujar: con «Apagar pantalla» también habla.
 */
@Composable
internal fun VoiceGuide(d: Dependencies, session: DriveSession) {
    if (!d.prefs.voiceGuide) return
    val context = LocalContext.current
    val locale = currentLocale()
    val voice = remember(context, locale) { Voice(context.applicationContext, locale) }
    DisposableEffect(voice) { onDispose { voice.close() } }
    val cues = remember(session) { VoiceCues() }
    // Los textos, como los de la pantalla (mismo idioma, mismas palabras).
    val res = guideResources()
    LaunchedEffect(session, voice, res) {
        snapshotFlow { session.state }.collect { s ->
            s ?: return@collect
            val route = session.route
            val alert = nextRoadAlert(route.alerts, s.doneM) { d.prefs.alertOn(it) }?.first
            val speed = d.trip.position?.takeIf { it.hasSpeed() }?.speed
            val line = when (val cue = cues.next(route, s, speed, alert) ?: return@collect) {
                is VoiceCue.Turn -> s.takeIf { !it.arrived && !it.offRoute && it.next in route.maneuvers.indices }
                    ?.let { route.maneuvers[it.next] }
                    ?.let { m ->
                        val t = maneuverText(res, m, session)
                        // De lejos, el carril (solo con flechas de verdad: del mapa o de la ruta en línea).
                        val lane = cue.distanceM?.takeIf { d.prefs.guideLanes }?.let { laneHint(res, m.lanes) }
                        val said = if (lane != null) "$t, $lane" else t
                        cue.distanceM?.let { "${spokenDistance(context, it, d.prefs.units.miles, locale)}, $said" } ?: said
                    }
                VoiceCue.Arrive -> arrivedText(res, session)
                is VoiceCue.Alert -> res.getString(voiceAlertText(cue.alert.kind))
            } ?: return@collect
            // Con la pantalla dividida (Maps u otra app a un lado) habla la de al lado: la nuestra calla (Irving, 2026-12-08).
            if (inSplitScreen(context)) return@collect
            voice.say(line)
        }
    }
}

/**
 * Sin ruta (D#131): con «Radares», «Guía por voz» y «Decir los radares sin ruta» prendidos, dice «Radar de velocidad adelante» al acercarte a uno de tus
 * mapas bajados ([FreeCameraWatch]). Solo escucha el GPS mientras alguien lo usa (no lo prende); guiando, calla (lo dice
 * [VoiceGuide]). La voz se prende hasta el primer aviso. Busca los radares de alrededor solo al moverte [CAMERA_REFRESH_M].
 */
@Composable
internal fun FreeCameraVoice(d: Dependencies) {
    if (!d.prefs.voiceGuide || !d.prefs.alertCameras || !d.prefs.alertCamerasFree) return
    val context = LocalContext.current
    val locale = currentLocale()
    val packs = remember(context) { MapPacks.get(context) }
    val holder = remember(context, locale) { arrayOfNulls<Voice>(1) }
    DisposableEffect(holder) { onDispose { holder[0]?.close() } }
    val res = guideResources()
    // Fuera del efecto: si cambia la configuración (giro, modo noche) no repite el radar que ya dijo.
    val watch = remember { FreeCameraWatch() }
    LaunchedEffect(packs, holder, res) {
        var near = emptyList<RoadMark>()
        var at: DoubleArray? = null
        var seen: Any? = null
        var last = 0L
        snapshotFlow { d.trip.position }.collect { p ->
            p ?: return@collect
            // Guiando habla la guía: esta voz se suelta (no dos motores a la vez) y se vuelve a crear al hacer falta.
            if (Driving.session != null) {
                holder[0]?.close()
                holder[0] = null
                return@collect
            }
            val now = SystemClock.elapsedRealtime()
            if (now - last < CAMERA_LOOK_MS) return@collect
            last = now
            val speed = if (p.hasSpeed()) p.speed else null
            val age = (SystemClock.elapsedRealtimeNanos() - p.elapsedRealtimeNanos) / 1_000_000
            val heading = reliableHeading(d.trip.bearing, speed, age) ?: return@collect
            val lat = p.latitude
            val lon = p.longitude
            val q = at
            val installed = packs.installed
            // Otra vez al moverte, o si bajaste o borraste un mapa (la lista cambia).
            if (q == null || installed !== seen || abs(lat - q[0]) * M_PER_DEG > CAMERA_REFRESH_M ||
                abs(lon - q[1]) * M_PER_DEG * cos(Math.toRadians(lat)) > CAMERA_REFRESH_M
            ) {
                at = doubleArrayOf(lat, lon)
                seen = installed
                // La caja va centrada adelante, en tu rumbo: con muchos radares el tope deja los que vienen.
                val h = Math.toRadians(heading.toDouble())
                val k = cos(Math.toRadians(lat)).coerceAtLeast(0.1)
                val cLat = lat + CAMERA_AHEAD_M * cos(h) / M_PER_DEG
                val cLon = lon + CAMERA_AHEAD_M * kotlin.math.sin(h) / (M_PER_DEG * k)
                val dLat = CAMERA_BOX_M / M_PER_DEG
                val dLon = dLat / k
                near = if (installed.none { it.contains(lat, lon) }) emptyList()
                else withContext(Dispatchers.IO) { packs.marksIn(cLat - dLat, cLat + dLat, cLon - dLon, cLon + dLon, CAMERAS, CAMERA_MAX) }
            }
            watch.next(lat, lon, heading, near) ?: return@collect
            if (inSplitScreen(context)) return@collect
            (holder[0] ?: Voice(context.applicationContext, locale).also { holder[0] = it }).say(res.getString(R.string.voice_alert_camera))
        }
    }
}

private val CAMERAS = setOf(AlertKind.CAMERA)
private const val CAMERA_LOOK_MS = 1_000L
private const val CAMERA_BOX_M = 1_500.0
private const val CAMERA_REFRESH_M = 500.0
private const val CAMERA_AHEAD_M = 500.0
private const val CAMERA_MAX = 60

/**
 * Qué carril decir (L-D1: solo con datos reales, no deducidos): «usa los N carriles de la derecha/izquierda» si los que
 * sirven están juntos a un lado y no son todos; null si no hay nada que decir.
 */
internal fun laneHint(res: Resources, lanes: LaneGuide?): String? {
    if (lanes == null || lanes.source == LaneSource.GUESS || lanes.all) return null
    val n = lanes.goodCount
    return when (lanes.side) {
        1 -> if (n == 1) res.getString(R.string.guide_lanes_keep_right) else res.getString(R.string.guide_lanes_keep_right_n, n)
        -1 -> if (n == 1) res.getString(R.string.guide_lanes_keep_left) else res.getString(R.string.guide_lanes_keep_left_n, n)
        else -> null
    }
}

/**
 * «Probar la voz» de Ajustes: dice [line] por el mismo camino que la guía (foco, audio de navegación, silencio antes). La
 * voz se prende al primer toque y se apaga al salir de la pantalla.
 */
@Composable
internal fun rememberVoiceTest(): (String) -> Unit {
    val context = LocalContext.current
    val locale = currentLocale()
    val holder = remember(context, locale) { arrayOfNulls<Voice>(1) }
    DisposableEffect(holder) { onDispose { holder[0]?.close() } }
    return remember(holder) {
        { line -> (holder[0] ?: Voice(context.applicationContext, locale).also { holder[0] = it }).say(line) }
    }
}

/** ¿LiteDash comparte la pantalla con otra app (pantalla dividida)? */
private fun inSplitScreen(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false
    var c: Context? = context
    while (c is ContextWrapper) {
        if (c is Activity) return c.isInMultiWindowMode
        c = c.baseContext
    }
    return false
}

private fun voiceAlertText(kind: AlertKind) = when (kind) {
    AlertKind.STOP -> R.string.voice_alert_stop
    AlertKind.BUMP -> R.string.voice_alert_bump
    AlertKind.CAMERA -> R.string.voice_alert_camera
    AlertKind.TOLL -> R.string.voice_alert_toll
}

/**
 * Los motores de texto a voz que trae la pantalla (sus paquetes). Vacío = la guía no puede hablar (#88: muchas pantallas
 * de auto vienen sin ninguno) y Ajustes lo dice.
 */
internal fun voiceEngines(context: Context): List<String> = runCatching {
    context.packageManager.queryIntentServices(Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE), 0).map { it.serviceInfo.packageName }
}.getOrDefault(emptyList())

/** Para el reporte técnico: si la guía por voz está prendida, con qué motores cuenta y qué pasó con la última frase. */
internal fun voiceInfo(context: Context, on: Boolean): String =
    "Voz: guía=${if (on) "sí" else "no"}, motores=${voiceEngines(context).ifEmpty { listOf("ninguno") }.joinToString()}, " +
        "última frase=${LastLine.state.label}" + NwdVoiceReturn.describe()?.let { "\n$it" }.orEmpty()

/** Qué pasó con la última frase dicha (guía o «Probar la voz»), para el reporte: solo en memoria. */
internal sealed class LastLine(val label: String) {
    data object Never : LastLine("nunca")
    data object Started : LastLine("empezó")
    data object Done : LastLine("terminó")
    data class Failed(val code: Int) : LastLine("error ($code)")

    companion object {
        @Volatile var state: LastLine = Never

        /**
         * Lo que avisa el motor de [utteranceId] ([code] solo en un error; null = arrancó o terminó según [done]). El
         * silencio de antes de la frase no cuenta: devuelve si era la frase.
         */
        fun heard(utteranceId: String?, done: Boolean, code: Int? = null): Boolean {
            if (utteranceId != VOICE_UTTERANCE) return false
            state = when {
                code != null -> Failed(code)
                done -> Done
                else -> Started
            }
            return true
        }
    }
}

/** El id de la frase de la guía; el silencio de antes lleva [VOICE_SILENCE]. */
internal const val VOICE_UTTERANCE = "guide"
internal const val VOICE_SILENCE = "guide-silence"

/** Código propio para el reporte cuando `speak` ni siquiera aceptó la frase (los del motor son negativos desde −1). */
internal const val SPEAK_REJECTED = -100

/** Cada cuánto, a lo más, se vuelve a prender la voz que no arrancó (#88); solo cuando hay algo que decir. */
internal const val VOICE_RETRY_MS = 30_000L

/** ¿Toca volver a prender la voz? Solo si el arranque falló y pasaron [VOICE_RETRY_MS] desde el último intento. */
internal fun voiceRetryDue(failed: Boolean, lastTryAt: Long, now: Long): Boolean = failed && now - lastTryAt >= VOICE_RETRY_MS

/** Los ajustes de texto a voz de Android (la acción no está en el SDK, pero es la misma desde Android 4). */
internal const val VOICE_SETTINGS = "com.android.settings.TTS_SETTINGS"

/**
 * La voz: Texto a voz de Android en [locale], con el audio de «indicaciones de navegación» y pidiendo que la música baje
 * (no que se pause) mientras habla. Se prende al crearse; lo que se pide antes de estar lista se dice al estarlo (solo lo
 * último).
 */
private class Voice(private val appContext: Context, private val locale: Locale) {
    private val focus = NavigationFocus(appContext, AudioAttributes.CONTENT_TYPE_SPEECH)

    private val main = Handler(Looper.getMainLooper())
    private val giveBack = Runnable { release() }

    @Volatile private var ready = false
    @Volatile private var pending: String? = null
    private var closed = false

    /** Cuál arranque cuenta (#88): la respuesta de un motor ya soltado no prepara nada. */
    @Volatile private var generation = 0
    @Volatile private var failed = false
    private var startedAt = SystemClock.elapsedRealtime()
    private var tts: TextToSpeech = start()

    init {
        NwdVoiceReturn.prepare(appContext)
    }

    /** Prende un motor; si no arranca (sin motor instalado o activo) queda [failed] y [say] lo vuelve a intentar. */
    private fun start(): TextToSpeech {
        val mine = ++generation
        return TextToSpeech(appContext) { status ->
            if (closed || mine != generation) return@TextToSpeech
            if (status != TextToSpeech.SUCCESS) failed = true else setUp()
        }
    }

    private fun setUp() {
        val ok = tts.setLanguage(locale)
        // Sin la voz de ese idioma, la del idioma sin región (es-MX → es); si tampoco hay, la de fábrica del motor.
        if (ok == TextToSpeech.LANG_MISSING_DATA || ok == TextToSpeech.LANG_NOT_SUPPORTED) tts.setLanguage(Locale(locale.language))
        tts.setAudioAttributes(focus.attributes)
        // Solo la frase suelta la música; el silencio de antes no.
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                LastLine.heard(utteranceId, done = false)
            }
            override fun onDone(utteranceId: String?) {
                if (LastLine.heard(utteranceId, done = true)) release()
            }
            override fun onError(utteranceId: String?, errorCode: Int) {
                if (LastLine.heard(utteranceId, done = true, code = errorCode)) release()
            }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                if (LastLine.heard(utteranceId, done = true, code = TextToSpeech.ERROR)) release()
            }
        })
        ready = true
        pending?.let { pending = null; say(it) }
    }

    fun say(text: String) {
        if (closed) return
        if (!ready) {
            pending = text
            // Si se instaló o activó un motor con la guía en curso (#88), se prueba otra vez con lo que hay que decir.
            val now = SystemClock.elapsedRealtime()
            if (voiceRetryDue(failed, startedAt, now)) {
                failed = false
                startedAt = now
                runCatching { tts.shutdown() }
                tts = start()
            }
            return
        }
        NwdVoiceReturn.before()
        focus.grab()
        // Si la voz se cae a media frase no avisa que terminó: la música regresa sola de todos modos.
        main.removeCallbacks(giveBack)
        main.postDelayed(giveBack, SILENCE_MS + (GIVE_BACK_MIN_MS + text.length * GIVE_BACK_PER_CHAR_MS).coerceAtMost(GIVE_BACK_MAX_MS))
        // Primero un silencio: hay pantallas que cambian de canal al dar el foco y se comían el principio de la frase.
        // Si el motor no acepta el silencio, la frase va sola como antes.
        val silent = tts.playSilentUtterance(SILENCE_MS, TextToSpeech.QUEUE_FLUSH, VOICE_SILENCE) == TextToSpeech.SUCCESS
        val queue = if (silent) TextToSpeech.QUEUE_ADD else TextToSpeech.QUEUE_FLUSH
        if (tts.speak(text, queue, null, VOICE_UTTERANCE) != TextToSpeech.SUCCESS) {
            LastLine.state = LastLine.Failed(SPEAK_REJECTED)
            release()
        }
    }

    private fun release() {
        main.removeCallbacks(giveBack)
        focus.release()
        NwdVoiceReturn.after()
    }

    fun close() {
        closed = true
        ready = false
        tts.stop()
        tts.shutdown()
        release()
    }

    private companion object {
        /** El silencio antes de cada frase. */
        const val SILENCE_MS = 300L

        /** Lo más que se espera a que la voz diga que terminó: 2 s más ~150 ms por letra, a lo más 12 s (más el silencio). */
        const val GIVE_BACK_MIN_MS = 2_000L
        const val GIVE_BACK_PER_CHAR_MS = 150L
        const val GIVE_BACK_MAX_MS = 12_000L
    }
}

/**
 * El foco de audio de las indicaciones de navegación: pide que la música baje (no que se pause) y lo suelta. Lo comparten
 * la voz y el pitido del límite (cuando suena como navegación).
 */
internal class NavigationFocus(context: Context, contentType: Int) {
    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    val attributes: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(contentType)
        .build()
    private val listener = AudioManager.OnAudioFocusChangeListener { }
    private val request: AudioFocusRequest? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(attributes).setOnAudioFocusChangeListener(listener).build()
    } else null

    @Suppress("DEPRECATION")
    fun grab() {
        if (request != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) audio.requestAudioFocus(request)
        else audio.requestAudioFocus(listener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
    }

    @Suppress("DEPRECATION")
    fun release() {
        if (request != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) audio.abandonAudioFocusRequest(request)
        else audio.abandonAudioFocus(listener)
    }
}
