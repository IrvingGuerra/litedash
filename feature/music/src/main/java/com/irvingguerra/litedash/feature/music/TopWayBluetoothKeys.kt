package com.irvingguerra.litedash.feature.music

import android.content.SharedPreferences
import java.util.concurrent.Executor

/**
 * Los botones de la música del celular en las TopWay con Bluetooth de chip propio (`com.tw.bt`, issue #68, Allwinner
 * A133). Su sesión publica la canción pero no atiende órdenes (su callback solo se pone con `persist.tw.bt.send`), así
 * que play, pausa, siguiente y anterior no le llegaban. Su propia sesión, cuando sí atiende, manda la tecla al MCU por
 * `TWUtil` (`write(513, 1, código)`: 19 siguiente, 20 play/pausa, 21 anterior) y el MCU se la pasa a la fuente que suena;
 * aquí se hace igual. El enlace se abre a la primera orden, en el hilo de los perfiles y con el mismo seguro que la radio
 * ([TopWayRadio.openGuarded]).
 */
internal class TopWayBluetoothKeys(
    private val store: SharedPreferences,
    private val thread: Executor,
    private val trace: (String) -> Unit,
) {
    @Volatile private var link: TopWayRadio? = null
    @Volatile private var failed = false

    /** Hay por dónde mandarla: la pantalla trae el enlace, abrió bien y [OpenGuard] no lo tiene vetado. */
    val usable: Boolean get() = !failed && TopWayRadio.available && !TopWayRadio.crashedBefore(store)

    /** Manda [command] como tecla al MCU (en el hilo de los perfiles). */
    fun send(command: Command) = thread.execute {
        val tw = link ?: TopWayRadio.openGuarded(store, onState = {}, trace = trace).also {
            link = it
            if (it == null) failed = true
        } ?: return@execute
        tw.musicKey(TopWayRadio.musicKeyCode(command))
        trace("${command.label} com.tw.bt: tecla topway ${TopWayRadio.musicKeyCode(command)}")
    }

    /** Para el reporte. */
    fun describe(): String = "Teclas TopWay (com.tw.bt): " + when {
        link != null -> "enlace abierto"
        failed -> "no se pudo abrir el enlace"
        else -> "sin usar"
    }
}
