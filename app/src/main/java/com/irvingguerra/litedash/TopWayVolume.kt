package com.irvingguerra.litedash

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.Message
import android.os.SystemClock

/**
 * Lo último que el MCU de una TopWay avisó de su volumen (0x203), para cualquier reporte: solo lo dice al mover la perilla
 * y no lo guarda en ningún ajuste, así que hay que estar escuchando en ese momento (reporte EDEF70: se mandó después de
 * girarla y llegó sin el dato). Un solo enlace mientras el control de volumen esté a la vista ([acquire]/[release], en el
 * hilo principal). Solo escucha: nunca pide ni escribe (escribirle a ese código podría mover el volumen).
 */
internal object TopWayVolume {
    @Volatile private var users = 0
    @Volatile private var failure: String? = null
    @Volatile private var heard = 0
    @Volatile private var level = 0
    @Volatile private var max = 0
    @Volatile private var at = 0L
    private var link: TopWayLink? = null
    private var thread: HandlerThread? = null

    fun acquire(context: Context) {
        if (users++ > 0 || !TopWayLink.available) return
        val app = context.applicationContext
        val worker = HandlerThread("topway-volume").also { it.start() }
        val opened = TopWayLink("litedash-volume", worker.looper, ::heard)
        thread = worker
        link = opened
        Handler(worker.looper).post { failure = opened.open(app, intArrayOf(TopWayLink.VOLUME), intArrayOf()) }
    }

    /** Lo último escuchado se queda: el reporte se manda con el inicio tapado. */
    fun release() {
        if (--users > 0) return
        val worker = thread ?: return
        val old = link
        thread = null
        link = null
        Handler(worker.looper).post {
            old?.close()
            worker.quitSafely()
        }
    }

    private fun heard(m: Message) {
        if (m.what != TopWayLink.VOLUME) return
        level = m.arg1
        max = m.arg2
        at = SystemClock.elapsedRealtime()
        heard++
    }

    /** Para el reporte; null si la pantalla no es TopWay. */
    fun describe(): String? = if (!TopWayLink.available) null else
        topWayVolumeLine(failure, heard, level, max, (SystemClock.elapsedRealtime() - at) / 1000)
}

/** El renglón del reporte: crudo y leído ([topWayVolume]), cuántos avisos llegaron y hace cuánto el último. */
internal fun topWayVolumeLine(failure: String?, heard: Int, level: Int, max: Int, seconds: Long): String = "Volumen del chip (TopWay): " + when {
    failure != null -> failure
    heard == 0 -> "sin avisos (llega al mover la perilla con el control de volumen a la vista)"
    else -> "0x203 $level $max = ${topWayVolume(level, max)}, hace $seconds s, avisos=$heard"
}
