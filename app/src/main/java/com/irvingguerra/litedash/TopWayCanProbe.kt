package com.irvingguerra.litedash

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.Message
import android.os.SystemClock
import java.util.Locale

/**
 * Diagnóstico del CAN de las pantallas TopWay (etapa C0 de PLAN_CANBUS), solo para el reporte de «Día y noche /
 * faros»: mientras esa pantalla del reporte está abierta, escucha lo que manda el MCU por `android.tw.john.TWUtil`
 * (el mismo enlace de la radio) y lo anota tal cual. No prende nada más ni se queda escuchando al salir.
 *
 * Códigos de otros firmwares TopWay, sin confirmar en TS10/TS18 (por eso se anotan crudos): reversa 0x20B y 0x9F1C,
 * faros 0x204 (1 = noche), puertas 0x505, radar 0x507, temperatura exterior 0x508, clima 0x509, voltaje 0x50C, trama del
 * canbox 0x501, latido 0x202, apagado 0x9F10 y versión del MCU 0x10A. Solo se piden (write con 255) faros y temperatura,
 * como la barra de fábrica. El volumen (0x203) solo se escucha: llega al mover la perilla y se anota también leído
 * ([topWayVolume]); escribirle a ese código podría cambiar el volumen.
 */
internal object TopWayCanProbe {
    private val CODES = intArrayOf(0x20B, 0x9F1C, 0x204, 0x505, 0x507, 0x508, 0x509, 0x50C, 0x501, 0x202, 0x9F10, 0x10A, TopWayLink.VOLUME)
    private const val OUTSIDE_TEMP = 0x508
    private const val MAX_LINES = 80
    private const val MAX_BYTES = 16
    /** Lo escuchado se queda para el reporte hasta 10 min (se manda al terminar de escribir la nota). */
    private const val KEEP_MS = 10 * 60_000L

    /** La pantalla trae el enlace de TopWay. */
    val available: Boolean get() = TopWayLink.available

    /** Un enlace abierto con su hilo: cada `close()` suelta el suyo, aunque ya se haya abierto otro (abrir y cerrar rápido). */
    private class Session(val thread: HandlerThread) {
        val link = TopWayLink("litedash-can", thread.looper, ::heard)
    }

    private var session: Session? = null
    private var startedAt = 0L
    private var stoppedAt = 0L
    private var failure: String? = null
    private val lines = ArrayList<String>()
    private var dropped = 0
    private var last: String? = null

    /** Empieza a escuchar (en su propio hilo). Nada si la pantalla no es TopWay, ya escucha o la app se cerró antes al abrirlo. */
    @Synchronized
    fun start(context: Context) {
        if (!available || session != null) return
        val app = context.applicationContext
        lines.clear(); dropped = 0; last = null; failure = null
        startedAt = SystemClock.elapsedRealtime(); stoppedAt = 0L
        val s = Session(HandlerThread("topway-can").also { it.start() })
        session = s
        Handler(s.thread.looper).post { open(app, s) }
    }

    /** Deja de escuchar; lo anotado se queda para el reporte. */
    @Synchronized
    fun stop() {
        val s = session ?: return
        session = null
        stoppedAt = SystemClock.elapsedRealtime()
        Handler(s.thread.looper).post {
            s.link.close()
            s.thread.quitSafely()
        }
    }

    private fun open(context: Context, s: Session) {
        val error = s.link.open(context, CODES, intArrayOf(TopWayLink.LIGHTS, OUTSIDE_TEMP))
        if (error != null) synchronized(this) { failure = error }
    }

    @Synchronized
    private fun heard(m: Message) {
        val text = line(m.what, m.arg1, m.arg2, m.obj)
        // El latido y lo que se repite igual no llenan el reporte.
        if (text == last) return
        last = text
        val seconds = (SystemClock.elapsedRealtime() - startedAt) / 1000
        if (lines.size < MAX_LINES) lines += "${seconds}s $text" else dropped++
    }

    /** Una línea legible: código en hex, arg1, arg2 y los bytes de obj (o el texto). */
    internal fun line(what: Int, arg1: Int, arg2: Int, obj: Any?): String {
        val extra = when (obj) {
            is ByteArray -> " [" + obj.take(MAX_BYTES).joinToString(" ") { "%02X".format(it) } + (if (obj.size > MAX_BYTES) " …${obj.size}" else "") + "]"
            is String -> " \"${obj.take(40)}\""
            null -> ""
            else -> " (${obj.javaClass.simpleName})"
        }
        // Locale.ROOT: con el sistema en árabe o persa los %d salían con otros dígitos.
        val volume = if (what == TopWayLink.VOLUME) " = " + topWayVolume(arg1, arg2) else ""
        return String.format(Locale.ROOT, "0x%X %d %d%s%s", what, arg1, arg2, extra, volume)
    }

    /** Para el reporte: lo escuchado en la última vez (hasta [KEEP_MS] después de dejar de escuchar), o null si no aplica. */
    @Synchronized
    fun describe(): String? {
        if (!available || startedAt == 0L) return null
        val end = if (session != null) SystemClock.elapsedRealtime() else stoppedAt
        if (session == null && SystemClock.elapsedRealtime() - stoppedAt > KEEP_MS) return null
        val head = "CAN TopWay (${(end - startedAt) / 1000} s escuchando)"
        failure?.let { return "$head: $it" }
        if (lines.isEmpty()) return "$head: no llegó nada"
        return "$head:\n" + lines.joinToString("\n") { "  $it" } + if (dropped > 0) "\n  … $dropped más" else ""
    }
}

/**
 * Lo que dice el MCU TopWay de su volumen (0x203), para el reporte: el nivel va en [arg1] y el máximo en [arg2], sin su
 * bit más alto, que en el nivel marca silencio. Leído de la barra de fábrica, sin confirmar en una pantalla: por eso el
 * reporte lleva también los números crudos.
 */
internal fun topWayVolume(arg1: Int, arg2: Int): String {
    val muted = if (arg1 < 0) ", silencio" else ""
    return "volumen ${arg1 and Int.MAX_VALUE} de ${arg2 and Int.MAX_VALUE}$muted"
}
