package com.irvingguerra.litedash.feature.player

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.os.ConfigurationCompat
import com.irvingguerra.litedash.feature.music.Drives
import com.irvingguerra.litedash.feature.music.Lyrics
import com.irvingguerra.litedash.feature.music.OwnShuffle
import java.util.Locale
import java.util.concurrent.Executors

/** Una canción de la memoria USB o una estación de radio: lo que el reproductor sabe tocar. */
sealed interface Playable {
    val title: String
    val subtitle: String
    val uri: Uri
    /** Clave estable para recordar "lo último que sonó". */
    val key: String
}

/** De dónde viene lo que suena: la memoria USB o la radio por internet. */
enum class PlayerSource { USB, RADIO }

/** Lo que el reproductor está haciendo, como estado de Compose (lo lee la biblioteca). */
data class PlayerState(
    val source: PlayerSource?,
    val queue: List<Playable>,
    val index: Int,
    val playing: Boolean,
    /** Conectando o cargando (la radio tarda unos segundos en arrancar). */
    val buffering: Boolean,
    val error: String?,
) {
    val current: Playable? get() = queue.getOrNull(index)

    companion object {
        val IDLE = PlayerState(null, emptyList(), -1, playing = false, buffering = false, error = null)
    }
}

/** La carátula para la sesión se reduce a la mitad mientras pase del doble de esto (queda en 1024 px por lado o menos). */
private const val ART_SIDE = 512

/** Si en este tiempo no empieza a sonar (o no regresa, si se quedó sin audio), se da por perdido. */
private const val LOAD_TIMEOUT_MS = 25_000L

/** La radio que ya sonaba y se quedó sin señal (túnel, carretera) se sigue intentando este tiempo antes del error. */
private const val RADIO_KEEP_MS = 5 * 60_000L
/** Cuánto esperar antes de cada reintento; los demás, como el último. */
private val RADIO_WAITS_MS = longArrayOf(2_000L, 2_000L, 5_000L, 10_000L)
/** Conecta pero se corta enseguida estas veces seguidas: la falla es de la estación, no de la señal. */
private const val RADIO_BRIEF_CUTS = 3
/** Si sonó al menos esto antes de cortarse, el corte es nuevo: la cuenta empieza otra vez. */
private const val RADIO_STEADY_MS = 30_000L

/** Canciones seguidas que no se pueden tocar antes de parar y avisar (una memoria que falla no recorre toda la lista). */
private const val BROKEN_SONGS = 5
/** Antes de saltar una canción: si lo que pasó es que sacaron la memoria, da tiempo a que Android avise ([Player.stop]). */
private const val BROKEN_SKIP_MS = 500L
/** Si la canción sonó al menos esto, su falla no cuenta como seguida de la anterior. */
private const val SONG_STEADY_MS = 10_000L

/** El volumen mientras otra app habla (la navegación) con el foco "bajar volumen". */
private const val DUCK_VOLUME = 0.2f

/**
 * El reproductor propio de LiteDash: toca las canciones de la memoria USB y las estaciones
 * de radio por internet con [MediaPlayer], publica una sesión de medios (así la pieza Música
 * y la vista en grande lo ven como a cualquier app, y el volante lo controla) y pide el foco
 * de audio como manda Android. Mientras suena, [PlaybackService] lo mantiene en primer plano
 * con su aviso. Uno solo por proceso; no hace nada hasta que algo pide [play].
 * Guarda el contexto de la aplicación (vive lo mismo que el proceso): no es una fuga.
 */
@SuppressLint("StaticFieldLeak")
object Player {
    var state by mutableStateOf(PlayerState.IDLE)
        private set

    /** Sube con cada [play] o [stop]: quien prepara algo en segundo plano sabe si ya pidieron otra cosa. */
    var requests = 0
        private set

    private lateinit var app: Context
    private val main = Handler(Looper.getMainLooper())
    // Abrir el audio fuera del hilo principal, de uno en uno.
    private val io = Executors.newSingleThreadExecutor { Thread(it, "player-io") }
    // Las etiquetas y la carátula en su propio hilo: el logo de una estación (red, segundos) no retrasa el audio de la siguiente.
    private val art = Executors.newSingleThreadExecutor { Thread(it, "player-art") }
    private var player: MediaPlayer? = null
    /** Radio AAC en vivo (lo que MediaPlayer no sabe arrancar); null si suena por [player]. */
    private var aac: AacStream? = null
    private var session: MediaSession? = null
    private var focus: AudioFocusRequest? = null
    private var ducked = false
    /** Se pausó por una llamada o un aviso: al terminar, sigue solo. */
    private var resumeAfterFocus = false
    /** El corte de la radio que se está reintentando; null = no hay. */
    private var cut: RadioCut? = null
    /** La radio que se pausó por una llamada ya había sonado: al volver, también se insiste si no hay señal. */
    private var resumeSounded = false
    /** Qué versión de la cola va cargándose (una carga vieja no debe pisar a la nueva). */
    @Volatile private var load = 0
    private var usbWatcher: BroadcastReceiver? = null
    /**
     * Canciones sin carátula incrustada: no se vuelve a abrir el archivo cada vez que suenan. Por dirección y no por
     * [Playable.key], que no dice la memoria: la misma ruta en la USB y en la carpeta interna son dos archivos.
     */
    private val noArt = HashSet<Uri>()

    /** La letra de lo que suena, si hay un `.lrc` junto a la canción ([lyricsOf]); null = no hay. */
    var lyrics by mutableStateOf<Lyrics?>(null)
        private set
    /** La canción de la que ya se buscó la letra, la haya o no ([Track.key]); null = aún se busca. */
    private var lyricsRead: String? = null

    /**
     * Ya se llamó [init]. Android puede arrancar el proceso solo para [PlaybackService] (un botón del aviso que quedó
     * de antes): ahí aún no hay contexto ni nada sonando.
     */
    internal val ready get() = ::app.isInitialized

    /** Llamar una vez (lo hace el app al arrancar): guarda el contexto y conecta el botón de aleatorio. */
    fun init(context: Context) {
        app = context.applicationContext
        OwnShuffle.attach(PlayerStore(app).shuffle, ::shuffle)
    }

    /** La cola en su orden (la de la carpeta o la lista) cuando la que suena va revuelta; null = no va revuelta. */
    private var ordered: List<Playable>? = null

    /** Suena [queue] desde [index]; si ya es lo mismo, solo sigue. Con aleatorio (USB), lo que sigue va revuelto. */
    fun play(source: PlayerSource, queue: List<Playable>, index: Int) {
        val item = queue.getOrNull(index) ?: return
        requests++
        brokenSongs = 0
        direction = 1
        if (state.current?.key == item.key && (state.queue == queue || ordered == queue)) return resume()
        onPlay?.invoke(source)
        val shuffled = source == PlayerSource.USB && OwnShuffle.on
        ordered = queue.takeIf { shuffled }
        state = if (shuffled) PlayerState(source, shuffledFrom(queue, index), 0, playing = false, buffering = true, error = null)
        else PlayerState(source, queue, index, playing = false, buffering = true, error = null)
        PlayerStore(app).rememberLast(source, item)
        ensureSession()
        start(item)
    }

    fun resume() = resume(cut = null)

    private fun resume(cut: RadioCut?) {
        val item = state.current ?: return
        // Ya suena o va cargando (arrancará solo al estar listo): otro play no la corta ni la reinicia.
        if (state.playing || state.buffering) return
        brokenSongs = 0
        state.source?.let { onPlay?.invoke(it) }
        // La radio en pausa se desconecta: play la vuelve a abrir (igual si se canceló la carga o falló).
        val p = player ?: run {
            update(playing = false, buffering = true)
            return start(item, cut)
        }
        if (!requestFocus()) return noFocus()
        p.start()
        update(playing = true)
    }

    /**
     * Android no dio el foco de audio: sin él se quedaba mudo sin decir nada (reporte DA2107). Se avisa en la pieza
     * (la carga queda lista: play lo vuelve a pedir) y en el registro.
     */
    private fun noFocus() {
        Log.w("LiteDash", "Player: sin foco de audio")
        state = state.copy(playing = false, buffering = false, error = app.getString(R.string.player_no_focus))
        publishState()
        PlaybackService.update(app)
    }

    fun pause() {
        resumeAfterFocus = false
        if (state.buffering || state.current is Station) {
            // Pausar mientras carga (o una radio en vivo) = cortar; play la vuelve a abrir.
            load++
            releaseAudio()
            update(playing = false, buffering = false)
            return
        }
        player?.takeIf { it.isPlaying }?.pause()
        update(playing = false)
    }

    private fun releaseAudio() {
        main.removeCallbacks(loadTimeout)
        player?.release()
        player = null
        aac?.stop()
        aac = null
    }

    fun toggle() = if (state.playing) pause() else resume()

    /** La de [index] primero y las demás revueltas. */
    private fun shuffledFrom(queue: List<Playable>, index: Int): List<Playable> =
        listOf(queue[index]) + queue.filterIndexed { i, _ -> i != index }.shuffled()

    /**
     * Prende o apaga el aleatorio sin cortar lo que suena: prendido, lo que sigue se revuelve; apagado, regresa al orden de
     * la carpeta desde la canción de ahora. Se guarda.
     */
    private fun shuffle(on: Boolean) {
        PlayerStore(app).shuffle = on
        val s = state
        val current = s.current ?: return
        if (s.source != PlayerSource.USB) return
        if (on && ordered == null) {
            ordered = s.queue
            state = s.copy(queue = shuffledFrom(s.queue, s.index), index = 0)
        } else if (!on) {
            val back = ordered ?: return
            ordered = null
            state = s.copy(queue = back, index = back.indexOfFirst { it.key == current.key }.coerceAtLeast(0))
        }
    }

    fun next() = skip(1)
    fun previous() = skip(-1)

    /** Canciones seguidas que no se pudieron tocar; cero al pedir algo o al acabar una bien. */
    private var brokenSongs = 0
    /** Hacia dónde iba la lista (1 o −1): con «anterior», una dañada no regresa a la que ya sonaba. */
    private var direction = 1

    private fun skip(by: Int) {
        val s = state
        if (s.queue.isEmpty()) return
        brokenSongs = 0
        direction = by
        val i = (s.index + by).mod(s.queue.size)
        // Pasar de canción en pausa también la pone a sonar: como play, calla la radio de fábrica.
        if (!s.playing) s.source?.let { onPlay?.invoke(it) }
        state = s.copy(index = i, playing = false, buffering = true, error = null)
        PlayerStore(app).rememberLast(s.source!!, s.queue[i])
        start(s.queue[i])
    }

    /**
     * La canción no se pudo abrir o tronó: se pasa a la que sigue, y tras varias seguidas ([skipsBroken]) se para y avisa.
     * La que se recuerda no cambia hasta que otra suene: si era la memoria, al volver sigue donde iba.
     */
    private fun songBroken(myLoad: Int, soundedMs: Long?) {
        if (soundedMs != null && soundedMs >= SONG_STEADY_MS) brokenSongs = 0
        brokenSongs++
        // En pausa no se pone a sonar otra.
        val goesOn = state.playing || state.buffering
        if (!goesOn || !skipsBroken(brokenSongs, state.queue.size)) return fail(app.getString(R.string.player_cannot_open_track))
        releaseAudio()
        update(playing = false, buffering = true)
        main.postDelayed({
            if (myLoad != load) return@postDelayed
            val i = (state.index + direction).mod(state.queue.size)
            state = state.copy(index = i)
            start(state.queue[i])
        }, BROKEN_SKIP_MS)
    }

    fun seekTo(ms: Long) {
        val p = player ?: return
        // Mientras carga, MediaPlayer aún no deja adelantar.
        if (state.current !is Track || state.buffering) return
        p.seekTo(ms.toInt())
        // La sesión se entera ya (la barra se dibuja con la posición y la hora que publica).
        publishState()
    }

    /** Para del todo: suelta el audio, la sesión y el aviso. */
    fun stop() {
        requests++
        load++
        releaseAudio()
        abandonFocus()
        session?.isActive = false
        session?.release()
        session = null
        shown = null
        ordered = null
        unwatchUsb()
        state = PlayerState.IDLE
        PlaybackService.stop(app)
    }

    /** Qué hacer si se acaba el plazo ([startTimeout]); se quita en cuanto suena ([stopTimeout]) o se suelta el audio. */
    private var onTimeout: () -> Unit = {}
    private val loadTimeout = Runnable { onTimeout() }

    private fun startTimeout(late: () -> Unit) {
        stopTimeout()
        onTimeout = late
        main.postDelayed(loadTimeout, LOAD_TIMEOUT_MS)
    }

    private fun stopTimeout() = main.removeCallbacks(loadTimeout)

    private fun start(item: Playable, cut: RadioCut? = null) {
        val myLoad = ++load
        this.cut = cut
        preparedDuration = -1L
        releaseAudio()
        if (item is Track) watchUsb() else unwatchUsb()
        // Lo mismo otra vez (play tras pausar la radio, que la corta): su carátula y etiquetas ya se tienen; el logo de la
        // estación no se vuelve a bajar.
        val known = shown?.takeIf { it.first.key == item.key && (it.second != null || it.third != null) }
        publishMetadata(item, known?.second, known?.third)
        PlaybackService.update(app)
        if (item is Station) startStation(item, myLoad, cut) else startMediaPlayer(item, myLoad)
        // La carátula aparte (ver [art]): la carga del audio no espera a un logo lento.
        if (known != null && (item !is Track || lyricsRead == item.key)) return
        lyrics = null
        lyricsRead = null
        art.execute {
            if (myLoad != load) return@execute
            if (known == null) {
                // Las canciones de una carpeta o USB solo traen el nombre del archivo: título, artista y álbum de sus etiquetas.
                val tags = (item as? Track)?.let(::tagsOf)
                val art = artworkOf(item)
                main.post {
                    if (myLoad != load) return@post
                    publishMetadata(item, art, tags)
                    // El aviso también con las etiquetas y la carátula (en Android 6–10 pinta su propio título).
                    PlaybackService.update(app)
                }
            }
            // La letra al final: buscarla en una memoria lenta no retrasa el título ni la carátula.
            if (item !is Track || myLoad != load) return@execute
            val words = lyricsOf(app, item, ConfigurationCompat.getLocales(app.resources.configuration)[0] ?: Locale.getDefault())
            main.post {
                if (myLoad != load) return@post
                lyrics = words
                lyricsRead = item.key
            }
        }
    }

    private fun startStation(item: Station, myLoad: Int, cut: RadioCut?) =
        if (item.isAac) startAac(item, myLoad, cut) else startMediaPlayer(item, myLoad, cut)

    /**
     * La estación se cortó o no contestó. Si ya sonó (la red del auto va y viene), se reintenta ([retryAfterCut]) antes de
     * mostrar el error: manejando, eso era tocar la pantalla. [last] = el corte que ya se venía reintentando. [soundedMs] = lo que sonó este intento (null = nada).
     */
    private fun stationCut(item: Station, myLoad: Int, last: RadioCut?, soundedMs: Long?, why: String, @StringRes error: Int = R.string.player_cannot_play) {
        val again = retryAfterCut(last, soundedMs, SystemClock.uptimeMillis())
        cut = again
        Log.w("LiteDash", "Radio: $why${if (again != null) " (otra vez en ${again.waitMs / 1000} s)" else ""}")
        if (again == null) return fail(app.getString(error))
        releaseAudio()
        update(playing = false, buffering = true)
        main.postDelayed({ if (myLoad == load) startStation(item, myLoad, again) }, again.waitMs)
    }

    /** Radio AAC en vivo con el decodificador propio; si el flujo no es AAC, MediaPlayer. */
    private fun startAac(item: Station, myLoad: Int, cut: RadioCut?) {
        if (!requestFocus()) return noFocus()
        // Lo que avise uno ya soltado no cuenta: puede ir otro intento.
        fun ifCurrent(stream: AacStream, block: () -> Unit) = main.post { if (myLoad == load && aac === stream) block() }
        lateinit var stream: AacStream
        stream = AacStream(app, item.url, object : AacStream.Listener {
            override fun onStarted() {
                ifCurrent(stream) {
                    stopTimeout()
                    update(playing = true, buffering = false)
                }
            }
            override fun onNotAac() {
                ifCurrent(stream) {
                    aac = null
                    startMediaPlayer(item, myLoad, cut)
                }
            }
            override fun onError(message: String, soundedMs: Long?) {
                ifCurrent(stream) { stationCut(item, myLoad, cut, soundedMs, message) }
            }
        })
        aac = stream
        // Una vez que suena, quien nota el silencio es la espera de la red de [AacStream].
        startTimeout { stationCut(item, myLoad, cut, null, "no contesta", R.string.player_timeout) }
        if (ducked) stream.setVolume(DUCK_VOLUME)
        stream.start()
    }

    private fun startMediaPlayer(item: Playable, myLoad: Int, cut: RadioCut? = null) {
        val sounded = SoundClock()
        /** No se pudo abrir, tronó o se cortó. */
        fun lost(why: String) {
            if (item is Station) return stationCut(item, myLoad, cut, sounded.ms(SystemClock.elapsedRealtime()), why)
            Log.w("LiteDash", "MediaPlayer: $why ${item.uri}")
            songBroken(myLoad, sounded.ms(SystemClock.elapsedRealtime()))
        }
        fun tooLate() {
            // Una memoria que no contesta tampoco daría la siguiente.
            if (item !is Station) return fail(app.getString(R.string.player_cannot_open_track))
            stationCut(item, myLoad, cut, sounded.ms(SystemClock.elapsedRealtime()), "no contesta", R.string.player_timeout)
        }
        val p = MediaPlayer().apply {
            setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            setOnPreparedListener {
                if (myLoad != load) return@setOnPreparedListener
                // Las canciones de una carpeta o USB no traen duración: la da el reproductor (para la barra de avance).
                if (item is Track && item.durationMs <= 0) {
                    preparedDuration = it.duration.toLong()
                    shown?.let { (i, art, tags) -> publishMetadata(i, art, tags) }
                }
                stopTimeout()
                sounded.started(SystemClock.elapsedRealtime())
                // Se llegó saltando una dañada: ahora sí es la que se recuerda.
                if (brokenSongs > 0) state.source?.let { s -> PlayerStore(app).rememberLast(s, item) }
                if (requestFocus()) {
                    it.start()
                    update(playing = true, buffering = false)
                } else {
                    noFocus()
                }
            }
            // Una estación en vivo no se acaba: si «terminó», la red o el servidor la cortó.
            setOnCompletionListener { if (myLoad == load) { if (item is Station) lost("se cortó") else next() } }
            setOnSeekCompleteListener { if (myLoad == load) publishState() }
            setOnErrorListener { _, what, extra ->
                if (myLoad == load) lost("$what/$extra")
                true
            }
            setOnInfoListener { _, what, _ ->
                if (myLoad == load) when (what) {
                    MediaPlayer.MEDIA_INFO_BUFFERING_START -> {
                        update(buffering = true)
                        // Se quedó sin audio a media estación: también tiene plazo.
                        if (sounded.stalled(SystemClock.elapsedRealtime()) && item is Station) startTimeout(::tooLate)
                    }
                    MediaPlayer.MEDIA_INFO_BUFFERING_END -> {
                        if (sounded.resumed(SystemClock.elapsedRealtime())) stopTimeout()
                        update(buffering = false)
                    }
                }
                false
            }
        }
        // La navegación sigue hablando: la canción que empieza (la siguiente) también va baja.
        if (ducked) p.setVolume(DUCK_VOLUME, DUCK_VOLUME)
        player = p
        startTimeout(::tooLate)
        io.execute {
            try {
                p.setDataSource(app, item.uri)
                p.prepareAsync()
            } catch (x: Exception) {
                // Si ya se soltó (se acabó el plazo y va otro intento), su falla no cuenta.
                main.post { if (myLoad == load && player === p) lost(x.message ?: x.javaClass.simpleName) }
            }
        }
    }

    /** No se pudo: se suelta el audio (play lo vuelve a intentar) y se avisa. */
    private fun fail(message: String) {
        load++
        releaseAudio()
        state = state.copy(playing = false, buffering = false, error = message)
        publishState()
        PlaybackService.update(app)
    }

    private fun update(playing: Boolean = state.playing, buffering: Boolean = state.buffering) {
        state = state.copy(playing = playing, buffering = buffering, error = null)
        publishState()
        PlaybackService.update(app)
    }

    // --- Sesión de medios: lo que ven la pieza, el volante y el aviso. ---

    private fun ensureSession() {
        if (session != null) return
        session = MediaSession(app, "LiteDash").apply {
            // Android 6–7.1 solo manda las teclas de medios (volante, botones) a las sesiones que lo piden; desde la 8
            // todas las reciben y la bandera ya no existe.
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
                @Suppress("DEPRECATION")
                setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS or MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS)
            }
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() = resume()
                override fun onPause() = pause()
                override fun onSkipToNext() = next()
                override fun onSkipToPrevious() = previous()
                override fun onSeekTo(pos: Long) = seekTo(pos)
                override fun onStop() = stop()
            })
            openLiteDash(app)?.let(::setSessionActivity)
            isActive = true
        }
        onSession?.invoke()
    }

    /** La sesión del reproductor (la pieza Música la lee directo: no necesita el permiso de avisos). */
    val sessionToken get() = session?.sessionToken

    /** Se creó la sesión (empezó a sonar algo): la pieza Música la toma. */
    var onSession: (() -> Unit)? = null

    /** Se pidió que suene (play o reanudar) [PlayerSource]: con la USB, la música calla la radio de fábrica. */
    var onPlay: ((PlayerSource) -> Unit)? = null

    /** La duración que dio el reproductor al preparar (−1 = aún no o no se sabe). */
    private var preparedDuration = -1L

    /** Lo último publicado, para volverlo a publicar con la duración. */
    private var shown: Triple<Playable, Bitmap?, Tags?>? = null

    /** Título, artista y carátula de lo que suena como los ve la sesión (con sus etiquetas), para el aviso; null = nada. */
    internal fun nowShown(): Triple<String, String, Bitmap?>? {
        val (item, art, tags) = shown?.takeIf { it.first.key == state.current?.key } ?: return null
        return Triple(tags?.title ?: item.title, tags?.artist ?: item.subtitle, art)
    }

    private fun publishMetadata(item: Playable, art: Bitmap?, tags: Tags? = null) {
        shown = Triple(item, art, tags)
        val duration = (item as? Track)?.durationMs?.takeIf { it > 0 } ?: preparedDuration.takeIf { item is Track && it > 0 } ?: -1L
        session?.setMetadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, tags?.title ?: item.title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, tags?.artist ?: item.subtitle)
                .putString(MediaMetadata.METADATA_KEY_ALBUM, tags?.album ?: (item as? Track)?.album ?: "")
                .putLong(MediaMetadata.METADATA_KEY_DURATION, duration)
                .apply { if (art != null) putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, art) }
                .build(),
        )
        publishState()
    }

    private fun publishState() {
        val s = state
        val p = player
        val track = s.current is Track
        val status = when {
            s.error != null -> PlaybackState.STATE_ERROR
            s.buffering -> PlaybackState.STATE_BUFFERING
            s.playing -> PlaybackState.STATE_PLAYING
            s.current != null -> PlaybackState.STATE_PAUSED
            else -> PlaybackState.STATE_NONE
        }
        val position = if (track && p != null && !s.buffering) runCatching { p.currentPosition.toLong() }.getOrDefault(0L) else 0L
        var actions = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_STOP or
            PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS
        if (track) actions = actions or PlaybackState.ACTION_SEEK_TO
        session?.setPlaybackState(
            PlaybackState.Builder().setActions(actions).setState(status, position, if (s.playing) 1f else 0f)
                .apply { if (s.error != null) setErrorMessage(s.error) }.build(),
        )
    }

    /** Lo que dicen las etiquetas de la canción (null = nada o vacío: se queda lo que ya se sabía). */
    private class Tags(val title: String?, val artist: String?, val album: String?)

    private fun tagsOf(track: Track): Tags? = runCatching {
        // Ya vienen de MediaStore (con artista): no hace falta leer el archivo otra vez.
        if (track.artist.isNotBlank()) return null
        MediaMetadataRetriever().let { r ->
            try {
                r.setDataSource(app, track.uri)
                fun tag(key: Int) = r.extractMetadata(key)?.trim()?.takeIf { it.isNotEmpty() }
                Tags(tag(MediaMetadataRetriever.METADATA_KEY_TITLE), tag(MediaMetadataRetriever.METADATA_KEY_ARTIST), tag(MediaMetadataRetriever.METADATA_KEY_ALBUM))
            } finally {
                r.release()
            }
        }
    }.getOrNull()?.takeIf { it.title != null || it.artist != null }

    /** Carátula del archivo (etiqueta incrustada) o el logo de la estación, reducida (ver [ART_SIDE]). Solo en [art]. */
    private fun artworkOf(item: Playable): Bitmap? = runCatching {
        if (item.uri in noArt) return null
        val bytes = when (item) {
            is Track -> MediaMetadataRetriever().let { r -> try { r.setDataSource(app, item.uri); r.embeddedPicture } finally { r.release() } }
            is Station -> item.logoUrl?.let { Radio.fetchBytes(app, it, maxBytes = 512 * 1024) }
        // Solo las canciones: el logo de una estación pudo no llegar por la red y se vuelve a pedir.
        } ?: return null.also { if (item is Track) noArt += item.uri }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (bounds.outWidth / sample > ART_SIDE * 2 || bounds.outHeight / sample > ART_SIDE * 2) sample *= 2
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }.getOrNull()

    // --- Foco de audio: pausar con llamadas o avisos y bajar el volumen con la navegación. ---

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS -> { pause(); abandonFocus() }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                val resumes = resumesAfterFocus(state)
                val sounded = state.playing || cut != null
                pause()
                resumeAfterFocus = resumes
                resumeSounded = sounded
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> { player?.setVolume(DUCK_VOLUME, DUCK_VOLUME); aac?.setVolume(DUCK_VOLUME); ducked = true }
            AudioManager.AUDIOFOCUS_GAIN -> {
                unduck()
                if (resumeAfterFocus) { resumeAfterFocus = false; resume(if (resumeSounded) RadioCut(SystemClock.uptimeMillis()) else null) }
            }
        }
    }

    private fun requestFocus(): Boolean {
        val audio = app.getSystemService(AudioManager::class.java) ?: return true
        val granted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val request = focus ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setOnAudioFocusChangeListener(focusListener, main)
                .build().also { focus = it }
            audio.requestAudioFocus(request)
        } else {
            @Suppress("DEPRECATION")
            audio.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
        }
        return (granted == AudioManager.AUDIOFOCUS_REQUEST_GRANTED).also { focusGranted = it }
    }

    /** Lo que contestó Android la última vez que se pidió el foco; null = aún no se pide. */
    @Volatile private var focusGranted: Boolean? = null

    /** Para los reportes: qué hace el reproductor, su error y si tiene el foco. */
    fun describe(): String {
        val s = state
        val doing = when {
            s.buffering -> "carga"
            s.playing -> "suena"
            s.current != null -> "en pausa"
            else -> "nada"
        }
        val focus = focusGranted?.let { if (it) "sí" else "no" } ?: "-"
        return "reproductor=$doing${s.source?.let { " (${it.name.lowercase()})" }.orEmpty()} error=${s.error ?: "-"} foco=$focus"
    }

    /** El volumen de siempre, si estaba bajo por la navegación. */
    private fun unduck() {
        if (!ducked) return
        ducked = false
        player?.setVolume(1f, 1f)
        aac?.setVolume(1f)
    }

    private fun abandonFocus() {
        // Sin el foco ya no llega el aviso de subir el volumen: lo siguiente que sonara se quedaba bajo.
        unduck()
        val audio = app.getSystemService(AudioManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) focus?.let { audio.abandonAudioFocusRequest(it) }
        else @Suppress("DEPRECATION") audio.abandonAudioFocus(focusListener)
    }

    // --- Si sacan la memoria de la canción mientras suena, se para (sin ella no hay archivo). ---

    private fun watchUsb() {
        if (usbWatcher != null) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                Drives.changed()
                if (i.action == Intent.ACTION_MEDIA_MOUNTED) return
                // Otra memoria o la SD que no es la de la canción: sigue sonando.
                val track = state.current as? Track ?: return
                if (track.onVolume(i.data?.path)) stop()
            }
        }
        ContextCompat.registerReceiver(app, receiver, Drives.mediaFilter(), ContextCompat.RECEIVER_EXPORTED)
        usbWatcher = receiver
    }

    private fun unwatchUsb() {
        usbWatcher?.let { runCatching { app.unregisterReceiver(it) } }
        usbWatcher = null
    }
}

/** Cuánto sonó de verdad una estación: las pausas para rellenar no cuentan (como en [AacStream]). Horas de reloj en ms. */
internal class SoundClock {
    private var before = 0L
    private var since: Long? = null
    private var begun = false

    fun started(now: Long) {
        begun = true
        since = now
    }

    /** Se quedó sin audio; false si aún no empezaba a sonar (es la carga de siempre). */
    fun stalled(now: Long): Boolean {
        since?.let { before += now - it }
        since = null
        return begun
    }

    /** Volvió a sonar; false si aún no empezaba. */
    fun resumed(now: Long): Boolean {
        if (begun && since == null) since = now
        return begun
    }

    /** null = nunca sonó. */
    fun ms(now: Long): Long? = if (begun) before + (since?.let { now - it } ?: 0) else null
}

/** Un corte de la radio: desde cuándo ([since], ms), cuántos intentos van y cuántos seguidos conectaron y se cortaron. */
internal data class RadioCut(val since: Long, val tries: Int = 0, val brief: Int = 0) {
    /** Cuánto esperar antes de este intento. */
    val waitMs: Long get() = RADIO_WAITS_MS[(tries - 1).coerceIn(0, RADIO_WAITS_MS.lastIndex)]
}

/**
 * El siguiente intento al cortarse la radio; null = ya no, se avisa. [last] = el corte que se venía reintentando;
 * [soundedMs] = lo que sonó este intento (null = nada); [now] en ms. Solo se insiste con una que ya sonó. Sin señal, hasta
 * [RADIO_KEEP_MS]; si conecta y se corta enseguida [RADIO_BRIEF_CUTS] veces seguidas, es la estación. Tras
 * [RADIO_STEADY_MS] sonando se cuenta de cero: tres túneles en todo un viaje no son una estación caída.
 */
internal fun retryAfterCut(last: RadioCut?, soundedMs: Long?, now: Long): RadioCut? {
    if (soundedMs == null && last == null) return null
    val cut = last?.takeIf { soundedMs == null || soundedMs < RADIO_STEADY_MS } ?: RadioCut(now)
    val brief = if (soundedMs == null) 0 else cut.brief + 1
    if (brief >= RADIO_BRIEF_CUTS || now - cut.since >= RADIO_KEEP_MS) return null
    return cut.copy(tries = cut.tries + 1, brief = brief)
}

/** ¿Se pasa a la siguiente tras [broken] canciones seguidas que no se pudieron tocar, en una lista de [songs]? */
internal fun skipsBroken(broken: Int, songs: Int): Boolean = broken < minOf(BROKEN_SONGS, songs)

/** Tras una llamada o un aviso sigue sola: lo que sonaba y la radio que iba conectando; lo que estaba en pausa, no. */
internal fun resumesAfterFocus(state: PlayerState): Boolean =
    state.playing || state.buffering && state.source == PlayerSource.RADIO
