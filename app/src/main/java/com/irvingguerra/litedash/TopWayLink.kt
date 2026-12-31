package com.irvingguerra.litedash

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.Message
import com.irvingguerra.litedash.feature.music.OpenGuard

/**
 * Un enlace con el MCU de las pantallas TopWay para lo del auto (`android.tw.john.TWUtil`, el mismo de la radio): lo usan
 * los faros ([TopWayLights]) y el diagnóstico del reporte ([TopWayCanProbe]). Se abre y se cierra en el hilo de [looper].
 */
internal class TopWayLink(private val tag: String, private val looper: Looper, private val heard: (Message) -> Unit) {
    private var util: Any? = null
    private var listener: Handler? = null

    /** Escucha [codes] y pide el estado de [ask]. Regresa por qué no abrió, o null si quedó abierto. */
    fun open(context: Context, codes: IntArray, ask: IntArray): String? = synchronized(OPENING) {
        val guard = guard(context)
        if (guard.blocked) return@synchronized "la app se cerró una vez al abrirlo: ya no se intenta"
        guard.begin()
        val failure = runCatching {
            val cls = Class.forName(CLASS)
            // Primero sin argumentos (el de la radio, TWUtil(1), es otro dispositivo y con él no llega lo del auto).
            val u = runCatching { cls.getConstructor().newInstance() }.getOrElse { cls.getConstructor(Int::class.javaPrimitiveType).newInstance(0) }
            val result = cls.getMethod("open", ShortArray::class.java).invoke(u, codes.map { it.toShort() }.toShortArray()) as Int
            check(result == 0) { "open = $result" }
            util = u
            cls.getMethod("start").invoke(u)
            val h = object : Handler(looper) {
                override fun handleMessage(m: Message) = heard(m)
            }
            listener = h
            cls.getMethod("addHandler", String::class.java, Handler::class.java).invoke(u, tag, h)
            val write = cls.getMethod("write", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
            for (code in ask) runCatching { write.invoke(u, code, ASK, 0) }
        }.exceptionOrNull()
        if (failure != null) close()
        guard.end()
        failure?.let { "no abre: ${it.cause?.message ?: it.message ?: it.javaClass.simpleName}" }
    }

    /** Una orden al MCU, en el hilo de [looper]; sin enlace abierto no hace nada. */
    fun write(code: Int, first: Int, second: Int) {
        val u = util ?: return
        runCatching {
            u.javaClass.getMethod("write", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
                .invoke(u, code, first, second)
        }
    }

    /** Se suelta en orden (quitar el handler, stop, close): si no, cada vez se acumula otro enlace. */
    fun close() {
        val u = util ?: return
        util = null
        val h = listener
        listener = null
        h?.removeCallbacksAndMessages(null)
        if (h != null) runCatching { u.javaClass.getMethod("removeHandler", String::class.java).invoke(u, tag) }
        runCatching { u.javaClass.getMethod("stop").invoke(u) }
        runCatching { u.javaClass.getMethod("close").invoke(u) }
    }

    companion object {
        private const val CLASS = "android.tw.john.TWUtil"
        const val LIGHTS = 0x204
        /** El volumen del MCU: lo avisa al cambiar y al preguntarle ([topWayVolume]); se pone desde [TopWayVolume]. */
        const val VOLUME = 0x203
        private const val ASK = 0xFF

        /** Se abren de uno en uno: comparten la marca de «abriendo». */
        private val OPENING = Any()

        /** Marca de «abriendo» ([OpenGuard]). */
        private const val KEY_OPENING = "topway_can_opening"
        private const val STORE = "car_bus"

        /** La pantalla trae el enlace de TopWay. */
        val available: Boolean by lazy { runCatching { Class.forName(CLASS) }.isSuccess }

        private fun guard(context: Context) = OpenGuard(context.getSharedPreferences(STORE, Context.MODE_PRIVATE), KEY_OPENING)
    }
}
