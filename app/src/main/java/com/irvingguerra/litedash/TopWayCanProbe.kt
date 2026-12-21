package com.irvingguerra.litedash

import android.annotation.SuppressLint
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
 * como la barra de fábrica.
 */
internal object TopWayCanProbe {
    private const val CLASS = "android.tw.john.TWUtil"
    private val CODES = intArrayOf(0x20B, 0x9F1C, 0x204, 0x505, 0x507, 0x508, 0x509, 0x50C, 0x501, 0x202, 0x9F10, 0x10A)
    private const val LIGHTS = 0x204
    private const val OUTSIDE_TEMP = 0x508
    private const val ASK = 0xFF
    private const val MAX_LINES = 80
    private const val MAX_BYTES = 16
    /** Lo escuchado se queda para el reporte hasta 10 min (se manda al terminar de escribir la nota). */
    private const val KEEP_MS = 10 * 60_000L
    /** Marca de «abriendo»: si se queda puesta, la app se cerró al abrir el enlace y ya no se vuelve a intentar. */
    private const val KEY_OPENING = "topway_can_opening"
    private const val STORE = "car_bus"

    /** La pantalla trae el enlace de TopWay. */
    val available: Boolean by lazy { runCatching { Class.forName(CLASS) }.isSuccess }

    /** Un enlace abierto con su hilo: cada `close()` suelta el suyo, aunque ya se haya abierto otro (abrir y cerrar rápido). */
    private class Session(val thread: HandlerThread) {
        var util: Any? = null
        var listener: Handler? = null
    }

    private var session: Session? = null
    private var startedAt = 0L
    private var stoppedAt = 0L
    private var failure: String? = null
    private val lines = ArrayList<String>()
    private var dropped = 0
    private var last: String? = null

    private fun crashedBefore(context: Context) = store(context).getBoolean(KEY_OPENING, false)

    private fun store(context: Context) = context.getSharedPreferences(STORE, Context.MODE_PRIVATE)

    /** Empieza a escuchar (en su propio hilo). Nada si la pantalla no es TopWay, ya escucha o la app se cerró antes al abrirlo. */
    @Synchronized
    fun start(context: Context) {
        if (!available || session != null) return
        val app = context.applicationContext
        lines.clear(); dropped = 0; last = null; failure = null
        startedAt = SystemClock.elapsedRealtime(); stoppedAt = 0L
        if (crashedBefore(app)) {
            failure = "la app se cerró una vez al abrirlo: ya no se intenta"
            return
        }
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
            close(s)
            s.thread.quitSafely()
        }
    }

    @SuppressLint("ApplySharedPref") // commit a propósito: debe quedar escrito antes de abrir
    private fun open(context: Context, s: Session) {
        val store = store(context)
        store.edit().putBoolean(KEY_OPENING, true).commit()
        runCatching {
            val cls = Class.forName(CLASS)
            // Primero sin argumentos (el de la radio, TWUtil(1), es otro dispositivo y con él no llega lo del auto).
            val u = runCatching { cls.getConstructor().newInstance() }.getOrElse { cls.getConstructor(Int::class.javaPrimitiveType).newInstance(0) }
            val result = cls.getMethod("open", ShortArray::class.java).invoke(u, CODES.map { it.toShort() }.toShortArray()) as Int
            check(result == 0) { "open = $result" }
            cls.getMethod("start").invoke(u)
            val h = object : Handler(s.thread.looper) {
                override fun handleMessage(m: Message) = heard(m)
            }
            cls.getMethod("addHandler", String::class.java, Handler::class.java).invoke(u, "litedash-can", h)
            s.util = u
            s.listener = h
            val write = cls.getMethod("write", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
            for (code in intArrayOf(LIGHTS, OUTSIDE_TEMP)) runCatching { write.invoke(u, code, ASK, 0) }
        }.onFailure {
            synchronized(this) { failure = "no abre: ${it.cause?.message ?: it.message ?: it.javaClass.simpleName}" }
            close(s)
        }
        store.edit().putBoolean(KEY_OPENING, false).apply()
    }

    /** Se suelta en orden (quitar el handler, stop, close): si no, cada vez se acumula otro enlace. */
    private fun close(s: Session) {
        val u = s.util ?: return
        s.util = null
        val h = s.listener
        s.listener = null
        h?.removeCallbacksAndMessages(null)
        if (h != null) runCatching { u.javaClass.getMethod("removeHandler", String::class.java).invoke(u, "litedash-can") }
        runCatching { u.javaClass.getMethod("stop").invoke(u) }
        runCatching { u.javaClass.getMethod("close").invoke(u) }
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
        return String.format(Locale.ROOT, "0x%X %d %d%s", what, arg1, arg2, extra)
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
