package com.irvingguerra.litedash.feature.music

import android.content.Context
import android.content.Intent

/**
 * Las órdenes a la música del celular en las pantallas QF: un aviso `com.qf.action.BT.MUSIC.CONTROL` a su app de
 * Bluetooth con `command` (1 anterior, 2 siguiente, 4 play, 5 pausa). Sin
 * abrir su app ni conectarse a nada. Solo se crea en la familia QF con su app instalada ([of]); sin probar en una QF real.
 */
internal class QfBluetoothLink private constructor(private val context: Context, private val trace: (String) -> Unit) {
    @Volatile private var sent = 0

    /** Play, pausa, siguiente o anterior ([Command]). */
    fun music(command: Command) {
        val code = musicCode(command)
        runCatching { context.sendBroadcast(Intent(ACTION).setPackage(PACKAGE).putExtra(EXTRA, code)) }
            .onSuccess { sent++ }
            .onFailure { trace("bluetooth qf: aviso $code falló (${it.javaClass.simpleName})") }
    }

    /** Para el reporte. */
    fun describe(): String = "Bluetooth QF ($PACKAGE): órdenes por aviso, mandadas=$sent"

    companion object {
        const val PACKAGE = "com.qf.bluetooth"
        private const val ACTION = "com.qf.action.BT.MUSIC.CONTROL"
        private const val EXTRA = "command"

        /** El número de cada orden en [EXTRA]. */
        internal fun musicCode(command: Command): Int = when (command) {
            Command.PREVIOUS -> 1
            Command.NEXT -> 2
            Command.PLAY -> 4
            Command.PAUSE -> 5
        }

        /** Solo en la familia QF con su app instalada; si no, null. Consulta al instalador. */
        fun of(context: Context, family: HeadUnit, trace: (String) -> Unit): QfBluetoothLink? =
            if (family == HeadUnit.QF && context.hasPackage(PACKAGE)) QfBluetoothLink(context, trace) else null
    }
}
