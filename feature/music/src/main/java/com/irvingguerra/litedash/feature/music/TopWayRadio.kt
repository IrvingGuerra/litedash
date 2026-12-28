package com.irvingguerra.litedash.feature.music

import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.SystemClock
import java.lang.reflect.Method

/**
 * La radio FM de las pantallas TopWay (TS7, TS10, TS18; app de fábrica `com.tw.radio`), que no
 * publica sesión ni receptor del botón de play. Se le habla como su propia app: por
 * `android.tw.john.TWUtil`, el enlace del firmware con el sintonizador (por reflexión: en otras
 * pantallas no existe). Da la estación (frecuencia y nombre RDS), siguiente/anterior y play/pausa sin
 * abrir su app: se le pide el audio como lo hace ella al abrirse ("actividad" 0x9E00, fuente de audio
 * 769 y foco 0x9E11). Lo que dice el sintonizador va al registro para los reportes.
 */
internal class TopWayRadio(
    private val store: SharedPreferences,
    onState: (BroadcastMeta) -> Unit,
    private val trace: (String) -> Unit,
) : BaseFactoryRadio(onState) {
    override val tag = "topway"
    private var util: Any? = null
    private var write3: Method? = null
    private var write2: Method? = null

    /** FM en centésimas de MHz (9110 = 91.1), AM en kHz; 0 = no ha dicho. */
    private var frequency = 0
    private var band = 0
    /** "FM 91.1"; null si no ha dicho. */
    override val station get() = stationText(band == BAND_AM, frequency)
    /**
     * El número de la radio en "actividad" y fuente: 1 en las TS18, 10 en otras; se aprende de lo que manda su app y se
     * guarda (el perfil se vuelve a armar cada vez que LiteDash regresa a la vista y pedía otra vez el 1, reporte 22B193).
     */
    private var source = savedSource(store)
    /**
     * Que la pantalla conteste «769 1» solo dice que aceptó: la del 22B193 también aceptaba el 1 y no sonaba. Mientras su
     * app no haya dicho que ese es su número se pregunta (una vez), y con cualquier otro que el 1, también.
     */
    override val unsure get() = source != SOURCE_RADIO || !store.contains(KEY_SOURCE)
    override var deniedAt = 0L
        private set

    /** Hasta cuándo lo que pida la app de radio, recién abierta por LiteDash, enseña su número; y el que ya pidió. */
    private var learnUntil = 0L
    private var candidate = 0

    override fun learnFor(ms: Long) {
        learnUntil = SystemClock.elapsedRealtime() + ms
        candidate = 0
    }

    override fun recipes(hint: String?): List<String> = profiles(learned(store), hint)

    override fun use(recipe: String) {
        source = Recipes.number(recipe) ?: SOURCE_RADIO
    }

    override fun takeLearned(): Boolean {
        val number = learned(store) ?: return false
        if (number == store.getInt(KEY_TRIED, SOURCE_RADIO)) return false
        store.edit().putInt(KEY_TRIED, number).apply()
        return true
    }

    override fun confirmed() {
        if (source != SOURCE_RADIO && learned(store) == null) store.edit().putInt(KEY_SOURCE, source).putInt(KEY_TRIED, source).apply()
    }

    private val seen = HashSet<Int>()

    private val handler = object : Handler(Looper.getMainLooper()) {
        override fun handleMessage(m: Message) {
            // La primera vez de cada mensaje (y lo del audio siempre) al registro: así se aprende qué manda cada pantalla.
            // Las presintonías (1026, una por botón) no: llenaban el registro.
            if ((m.what != STATION && seen.add(m.what * 1000 + m.arg1)) || m.what == AUDIO || m.what == ACTIVITY) trace("topway ${m.what} ${m.arg1} ${m.arg2}${(m.obj as? String)?.let { " \"$it\"" } ?: ""}")
            when {
                m.what == RADIO && m.arg1 == 1 -> band = m.arg2
                m.what == RADIO && m.arg1 == 2 -> frequency = m.arg2
                m.what == RDS -> name = (m.obj as? String)?.trim().orEmpty()
                m.what == AUDIO -> {
                    // Su app pidió un número que no se conoce y la pantalla le dio el audio con él: ese es.
                    if (candidate != 0 && m.arg1 == candidate) learn(candidate)
                    on = holdsAudio(m.arg1, source)
                    if (on == true) audioAt = SystemClock.elapsedRealtime() else deniedAt = SystemClock.elapsedRealtime()
                }
                // Actividad: el número de la radio al entrar (1 o 0x0A) y con 0x80 al salir (0x81 o 0x8A).
                m.what == ACTIVITY -> {
                    onActivity?.invoke(m.arg1)
                    val now = SystemClock.elapsedRealtime()
                    val radio = m.arg1 == SOURCE_RADIO || m.arg1 == SOURCE_RADIO_ALT || m.arg1 == source
                    val echo = m.arg1 == wrote && now - wroteAt < FACTORY_ANSWER_MS
                    if (!echo && now < reclaimUntil && letGo(m.arg1, source)) {
                        trace("topway: su app soltó la radio al irse, se vuelve a pedir")
                        takeAudio()
                        publish()
                        return
                    }
                    if (radio && !echo) {
                        learn(m.arg1)
                        // Ya lo dijo: lo que pida otra app después no es la radio.
                        learnUntil = 0
                    }
                    candidate = if (!radio && !echo && now < learnUntil && couldBeRadio(m.arg1)) m.arg1 else 0
                    on = radio
                }
                else -> return
            }
            publish()
        }
    }

    override val open get() = util != null

    private fun learn(number: Int) {
        candidate = 0
        source = number
        if (number == learned(store)) return
        store.edit().putInt(KEY_SOURCE, number).apply()
        trace("topway: la radio es la fuente $number")
    }

    /** Cada "actividad" que manda el MCU (quién tiene el audio), en el hilo principal; la usa la receta del Bluetooth. */
    var onActivity: ((Int) -> Unit)? = null

    /** Se conecta al sintonizador y le pide la estación. False si la pantalla no lo deja. */
    override fun open(): Boolean {
        if (util != null) return true
        return runCatching {
            val cls = Class.forName(CLASS)
            val u = runCatching { cls.getConstructor(Int::class.javaPrimitiveType).newInstance(1) }.getOrElse { cls.getConstructor().newInstance() }
            // Pocos códigos por conexión: con muchos, la app de la pantalla se cae.
            val codes = intArrayOf(RADIO, STATION, RDS, AUDIO, ACTIVITY).map { it.toShort() }.toShortArray()
            val result = cls.getMethod("open", ShortArray::class.java).invoke(u, codes) as Int
            check(result == 0) { "open = $result" }
            // Desde aquí, si algo falla, [close] lo suelta.
            util = u
            cls.getMethod("start").invoke(u)
            // Algunas pantallas solo entregan los mensajes de la radio a quien se llame "radio".
            cls.getMethod("addHandler", String::class.java, Handler::class.java).invoke(u, "radio", handler)
            write3 = cls.getMethod("write", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
            write2 = runCatching { cls.getMethod("write", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType) }.getOrNull()
            trace("topway abierto")
            refresh()
            true
        }.getOrElse {
            trace("topway no abre: ${it.cause?.message ?: it.message ?: it.javaClass.simpleName}")
            close()
            false
        }
    }

    override fun close() {
        val u = util ?: return
        util = null
        handler.removeCallbacksAndMessages(null)
        runCatching { u.javaClass.getMethod("stop").invoke(u) }
        runCatching { u.javaClass.getMethod("close").invoke(u) }
    }

    /** Pide banda, frecuencia y nombre (llegan como mensajes). */
    override fun refresh() {
        write(RADIO, 255, 0)
        write(RDS, 255, 0)
    }

    override fun next() = write(RADIO, 1, 0)
    override fun previous() = write(RADIO, 1, 1)

    /** Play sin abrir su app: pide el audio para la radio, como ella al abrirse, y la estación. */
    override fun takeAudio() {
        reclaimUntil = 0
        activity(source)
        // Fuente de audio y foco (TS18).
        write(AUDIO, 0xC0, source)
        write(FOCUS, 0xC0, source)
        refresh()
    }

    /** Pausa: suelta el audio de la radio, como su app al cerrarse. */
    override fun releaseAudio() {
        reclaimUntil = 0
        activity(source or RELEASE)
        write(FOCUS, 0xC0, source or RELEASE)
        on = false
        publish()
    }

    /**
     * La música del Bluetooth de TopWay (`com.tw.bt`, con chip propio): el MCU solo la deja pasar a las bocinas
     * con su fuente (8), y eso lo pide la app de fábrica al entrar a su Música. Se pide igual que ella: actividad,
     * fuente de audio y foco (visto en el Lancer de Irving, 2026-11-13: `40448 8`, `769 8`).
     */
    fun takeBluetooth() {
        activity(SOURCE_BT)
        write(AUDIO, 0xC0, SOURCE_BT)
        write(FOCUS, 0xC0, SOURCE_BT)
        trace("topway bluetooth: fuente $SOURCE_BT")
    }

    /** Suelta la fuente del Bluetooth (como la radio al pausar): el MCU regresa al audio de Android. */
    fun releaseBluetooth() {
        activity(SOURCE_BT or RELEASE)
        write(FOCUS, 0xC0, SOURCE_BT or RELEASE)
        trace("topway bluetooth: suelta")
    }

    /** Una tecla de música al MCU ([musicKeyCode]), como la sesión de `com.tw.bt` (#68): el MCU la pasa a la fuente que suena. */
    fun musicKey(code: Int) = write(KEY, 1, code)

    /** La "actividad" va con write de dos números (como la radio de fábrica); si no existe, con tres. */
    private fun activity(value: Int) {
        val u = util ?: return
        wrote = value
        wroteAt = SystemClock.elapsedRealtime()
        write2?.let { m -> runCatching { m.invoke(u, ACTIVITY, value) }.onFailure { trace("topway write $ACTIVITY falló") } } ?: write(ACTIVITY, value, 0)
    }

    /** Se dio play abriendo su app: suena hasta que el sintonizador diga otra cosa. */
    override fun started() {
        on = true
        publish()
        refresh()
    }

    /**
     * Hasta cuándo, tras regresar de su app, que ella suelte la radio no es una pausa: en la del 22B193 la soltaba al irse
     * al fondo (`40448 138`, reporte 91743A) y la radio que se acababa de prender quedaba muda hasta otro play.
     */
    private var reclaimUntil = 0L

    override fun returned() {
        started()
        reclaimUntil = SystemClock.elapsedRealtime() + RECLAIM_MS
    }

    private fun write(what: Int, a1: Int, a2: Int) {
        val u = util ?: return
        runCatching { write3?.invoke(u, what, a1, a2) }.onFailure { trace("topway write $what falló") }
    }

    companion object {
        /**
         * La última "actividad" que escribió LiteDash y cuándo: el enlace la reparte de vuelta y de esa no se aprende. De
         * todos los enlaces (la radio, el Bluetooth y sus teclas tienen cada uno el suyo y oyen lo de los demás).
         */
        @Volatile private var wrote = 0
        @Volatile private var wroteAt = 0L

        /** La app de radio de fábrica. */
        const val PACKAGE = "com.tw.radio"
        /** Marca de "abriendo TopWay" en el store de música: si se queda puesta, la app se cerró (o se cortó la corriente) al abrirlo. */
        private const val KEY_OPENING = "topway_opening"
        /** El número de la radio que se aprendió en esta pantalla ([SOURCE_RADIO] si no hay). */
        private const val KEY_SOURCE = "topway_radio_source"
        /** El último número con el que ya se calibró ([SOURCE_RADIO] si no hay): con otro se vuelve a calibrar. */
        private const val KEY_TRIED = "topway_radio_source_tried"
        private const val CLASS = "android.tw.john.TWUtil"
        private const val RADIO = 1025
        private const val STATION = 1026
        private const val RDS = 1028
        private const val AUDIO = 769
        private const val ACTIVITY = 0x9E00
        private const val FOCUS = 0x9E11
        private const val SOURCE_RADIO = 1
        /** El número de la radio en otras TopWay. */
        private const val SOURCE_RADIO_ALT = 0x0A
        /** La música del Bluetooth de fábrica (`com.tw.bt`). */
        const val SOURCE_BT = 8
        private const val RELEASE = 0x80
        private const val RECLAIM_MS = 3_000L
        private const val BAND_AM = 2
        /** Las teclas que el MCU pasa a la fuente que suena (`com.tw.bt` las manda así desde su sesión). */
        private const val KEY = 513

        /** El código de tecla de cada orden (de la sesión de `com.tw.bt`, #68): play y pausa son la misma tecla. */
        internal fun musicKeyCode(command: Command): Int = when (command) {
            Command.PLAY, Command.PAUSE -> 20
            Command.NEXT -> 19
            Command.PREVIOUS -> 21
        }

        private fun savedSource(store: SharedPreferences) = learned(store) ?: SOURCE_RADIO

        /** El número que dijo su app en esta pantalla; null = aún no lo dice. */
        private fun learned(store: SharedPreferences): Int? = store.getInt(KEY_SOURCE, 0).takeIf { it != 0 }

        /** ¿La "actividad" [value] es que alguien soltó la radio de número [source]? */
        internal fun letGo(value: Int, source: Int) = value == source or RELEASE

        /** Un número que puede ser de la radio: ni el silencio, ni el Bluetooth, ni los de salir ([RELEASE]). */
        internal fun couldBeRadio(value: Int) = value in 1 until RELEASE && value != SOURCE_BT

        /**
         * Con qué número dar play: el que dijo su app ([learned]); si aún no lo dice, el que les sirvió a pantallas iguales
         * ([hint], del catálogo) y luego el de fábrica.
         */
        internal fun profiles(learned: Int?, hint: String?): List<String> =
            if (learned != null) listOf(Recipes.profile(learned.takeIf { it != SOURCE_RADIO }))
            else listOfNotNull(hint?.takeIf { Recipes.number(it)?.let(::couldBeRadio) == true }, Recipes.PROFILE).distinct()

        /** «Calibrar otra vez»: el enlace se vuelve a intentar aunque la app se haya cerrado al abrirlo. */
        fun tryAgain(store: SharedPreferences) = OpenGuard(store, KEY_OPENING).end()

        /**
         * ¿La fuente de audio [value] (mensaje 769) es la radio? El 1, como siempre; otro solo en las pantallas donde la
         * radio es ese ([source]): ahí el play por el perfil nunca se confirmaba y se abría su app (reporte 22B193).
         */
        internal fun holdsAudio(value: Int, source: Int) =
            value == SOURCE_RADIO || value == source

        /** La pantalla trae el enlace de TopWay. */
        val available: Boolean by lazy { runCatching { Class.forName(CLASS) }.isSuccess }

        /** La app se cerró al abrir el enlace y por ahora no se vuelve a intentar ([OpenGuard]). */
        fun crashedBefore(store: SharedPreferences) = OpenGuard(store, KEY_OPENING).blocked

        /**
         * Para los reportes (si la pantalla trae el enlace): el perfil abierto ([radio]), si la app se cerró alguna vez al
         * abrirlo y si se pidió la fuente del Bluetooth ([bluetoothRecipe] = la receta aplicada).
         */
        fun describe(store: SharedPreferences, radio: TopWayRadio?, bluetoothRecipe: String?): String =
            "TopWay: abierto=${yes(radio?.open == true)} estación=${radio?.station ?: "-"} " +
                "nombre=${radio?.name?.ifEmpty { "-" } ?: "-"} audio=${radio?.on?.let(::yes) ?: "?"} " +
                "fuente radio=${learned(store) ?: "$SOURCE_RADIO (sin confirmar)"} se cerró=${yes(crashedBefore(store))} " +
                "fuente bluetooth=${if (bluetoothRecipe == Recipes.TW_SOURCE8) "pedida" else "no"}"

        /**
         * Abre un enlace con seguro: se marca antes de abrir (y queda escrito ya) y se quita al terminar; si el
         * firmware tumba la app a medio abrir, la marca se queda y [OpenGuard] dice si se vuelve a intentar. null si no
         * abre. En el hilo de los perfiles (reflexión y disco).
         */
        fun openGuarded(store: SharedPreferences, onState: (BroadcastMeta) -> Unit, trace: (String) -> Unit): TopWayRadio? {
            if (crashedBefore(store)) {
                trace("topway apagado: la app se cerró al abrirlo")
                return null
            }
            val guard = OpenGuard(store, KEY_OPENING)
            guard.begin()
            val tw = TopWayRadio(store, onState, trace)
            val opened = tw.open()
            guard.end()
            return tw.takeIf { opened }
        }
    }
}
