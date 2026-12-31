package com.irvingguerra.litedash

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Message
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * El volumen que se oye en una TopWay lo lleva su MCU (0 a 30 en la de los reportes EDEF70 y ACEA7B), no Android: lo
 * avisa por 0x203 al cambiar y cuando se le pregunta, y se le pone con `write(0x203, 1, nivel)`, como su barra de
 * fábrica. Un solo enlace mientras el control de volumen esté a la vista ([acquire]/[release], en el hilo principal).
 * Cada nivel mandado se comprueba con el aviso del chip: si dos seguidos no se confirman sin que ninguno lo haya hecho
 * nunca, ya no se le escribe ([WRITE_NO]) y el volumen queda como antes, por Android.
 */
internal object TopWayVolume {
    /** El nivel del chip mientras el control está a la vista; null = no se sabe o no obedece (se usa el de Android). */
    var chip by mutableStateOf<McuVolume?>(null)
        private set

    @Volatile private var users = 0
    @Volatile private var failure: String? = null
    @Volatile private var heard = 0
    @Volatile private var level = 0
    @Volatile private var max = 0
    @Volatile private var at = 0L
    @Volatile private var written = 0
    @Volatile private var writes = WRITE_UNTRIED
    private var link: TopWayLink? = null
    private var thread: HandlerThread? = null
    private var worker: Handler? = null
    private var app: Context? = null
    private val main = Handler(Looper.getMainLooper())

    /** Lo último que dijo el chip, y lo que se le pidió y aún no confirma (hilo principal). */
    private var said: McuVolume? = null
    private var asked: Int? = null
    private var misses = 0
    private var fallback: (() -> Unit)? = null
    private val verify = Runnable { verified() }

    fun acquire(context: Context) {
        if (users++ > 0 || !TopWayLink.available) return
        val app = context.applicationContext
        this.app = app
        writes = store(app).getString(KEY_WRITES, null) ?: WRITE_UNTRIED
        val thread = HandlerThread("topway-volume").also { it.start() }
        val opened = TopWayLink("litedash-volume", thread.looper, ::heard)
        val worker = Handler(thread.looper)
        this.thread = thread
        this.worker = worker
        link = opened
        // Al abrir se le pregunta el nivel: así se sabe sin esperar a que muevan la perilla.
        worker.post { failure = opened.open(app, intArrayOf(TopWayLink.VOLUME), intArrayOf(TopWayLink.VOLUME)) }
    }

    /** Lo escuchado se queda para el reporte (se manda con el inicio tapado); el nivel a la vista no: ya no se sigue. */
    fun release() {
        if (--users > 0) return
        val thread = thread ?: return
        val old = link
        val worker = worker
        this.thread = null
        this.worker = null
        link = null
        main.removeCallbacks(verify)
        asked = null
        fallback = null
        said = null
        chip = null
        worker?.post {
            old?.close()
            thread.quitSafely()
        }
    }

    /**
     * Pide [target] al chip. Regresa false si no se le puede pedir (entonces el volumen va por Android, como siempre).
     * [otherwise] corre si el chip no lo confirma: el toque no se pierde.
     */
    fun set(target: Int, otherwise: (() -> Unit)? = null): Boolean {
        val now = chip ?: return false
        val opened = link ?: return false
        val wanted = target.coerceIn(0, now.max)
        if (wanted == now.level && asked == null) return true
        asked = wanted
        fallback = otherwise
        chip = McuVolume(wanted, now.max)
        written++
        worker?.post { opened.write(TopWayLink.VOLUME, SET_LEVEL, wanted) }
        main.removeCallbacks(verify)
        main.postDelayed(verify, VERIFY_MS)
        return true
    }

    private fun heard(m: Message) {
        if (m.what != TopWayLink.VOLUME) return
        level = m.arg1
        max = m.arg2
        at = SystemClock.elapsedRealtime()
        heard++
        val read = topWayChip(m.arg1, m.arg2) ?: return
        main.post {
            // Un chip que no obedece no se enseña: la barra movería Android y el número no cambiaría.
            if (users <= 0 || writes == WRITE_NO) return@post
            said = read
            // Mientras se arrastra, los avisos de niveles ya pasados no regresan la barra.
            if (asked == null || asked == read.level) chip = read
        }
    }

    private fun verified() {
        val wanted = asked ?: return
        val confirmed = said?.level == wanted
        val before = writes
        writes = writeVerdict(before, confirmed, if (confirmed) 0 else ++misses)
        if (confirmed) misses = 0
        if (writes != before) app?.let { store(it).edit().putString(KEY_WRITES, writes).apply() }
        asked = null
        val otherwise = fallback
        fallback = null
        if (!confirmed) {
            chip = if (writes == WRITE_NO) null else said
            otherwise?.invoke()
        }
    }

    /** Para el reporte; null si la pantalla no es TopWay. */
    fun describe(): String? = if (!TopWayLink.available) null else
        topWayVolumeLine(failure, heard, level, max, (SystemClock.elapsedRealtime() - at) / 1000, writes, written)

    private fun store(context: Context) = context.getSharedPreferences(STORE, Context.MODE_PRIVATE)

    private const val STORE = "car_bus"
    private const val KEY_WRITES = "topway_volume_writes"
    /** `write(0x203, 1, nivel)`: el 1 es «poner el nivel» (el 0 es el silencio y el 0xFF, preguntar). */
    private const val SET_LEVEL = 1
    /** Lo que se espera a que el chip avise el nivel pedido. */
    private const val VERIFY_MS = 700L
}

internal const val WRITE_UNTRIED = "sin probar"
internal const val WRITE_OK = "confirmada"
internal const val WRITE_NO = "sin confirmar"
/** Fallos seguidos, sin ningún acierto antes, con los que se deja de escribirle al chip. */
private const val WRITE_MISSES = 2

/** El aviso 0x203 leído: nivel y máximo sin el bit 31 (silencio en el nivel; en el máximo llega al girar rápido). */
internal fun topWayChip(arg1: Int, arg2: Int): McuVolume? {
    val max = arg2 and Int.MAX_VALUE
    val level = arg1 and Int.MAX_VALUE
    return if (max !in 1..100 || level > max) null else McuVolume(level, max)
}

/** Qué se sabe de escribirle al chip tras un intento: un acierto vale para siempre; sin aciertos, [misses] fallos lo cierran. */
internal fun writeVerdict(before: String, confirmed: Boolean, misses: Int): String = when {
    confirmed -> WRITE_OK
    before == WRITE_OK -> WRITE_OK
    misses >= WRITE_MISSES -> WRITE_NO
    else -> before
}

/** El renglón del reporte: crudo y leído ([topWayVolume]), cuántos avisos llegaron, hace cuánto el último y si obedece. */
internal fun topWayVolumeLine(
    failure: String?, heard: Int, level: Int, max: Int, seconds: Long, writes: String = WRITE_UNTRIED, written: Int = 0,
): String = "Volumen del chip (TopWay): " + when {
    failure != null -> failure
    heard == 0 -> "sin avisos (llega al mover la perilla con el control de volumen a la vista)"
    else -> "0x203 $level $max = ${topWayVolume(level, max)}, hace $seconds s, avisos=$heard"
} + ", escritura=$writes, enviados=$written"
