package com.irvingguerra.litedash.feature.music

import java.util.concurrent.Executor

/**
 * Los botones de la música del celular en las TopWay con Bluetooth de chip propio (`com.tw.bt`, issue #68, Allwinner
 * A133). Su sesión publica la canción pero no atiende órdenes (su callback solo se pone con `persist.tw.bt.send`), así
 * que play, pausa, siguiente y anterior no le llegaban. Su propia sesión, cuando sí atiende, manda la tecla al MCU por
 * `TWUtil` (`write(513, 1, código)`: 19 siguiente, 20 play/pausa, 21 anterior) y el MCU se la pasa a la fuente que suena;
 * aquí se hace igual. El enlace se abre a la primera orden, en el hilo de los perfiles y con el mismo seguro que la radio
 * ([TopWayRadio.openGuarded]).
 *
 * Si no abre (al arrancar el auto TWUtil a veces aún no contesta), se vuelve a intentar solo cada [RETRY_MS], a lo más
 * [MAX_RETRIES] veces. Mientras no abra, [usable] es falso y los botones van por el camino de siempre (su sesión, su
 * receptor o el sistema): ningún reintento se queda con una orden.
 */
internal class TopWayBluetoothKeys(
    /** La pantalla trae el enlace y [OpenGuard] no lo tiene vetado. */
    private val allowed: () -> Boolean,
    /** Abre el enlace y devuelve cómo mandarle una tecla; null = no abrió. En [thread]. */
    private val open: () -> ((Int) -> Unit)?,
    private val thread: Executor,
    /** Corre algo pasados tantos milisegundos. */
    private val later: (Long, () -> Unit) -> Unit,
    private val trace: (String) -> Unit,
) {
    @Volatile private var link: ((Int) -> Unit)? = null
    @Volatile private var failed = false
    /** Reintentos ya pedidos (solo en [thread]; el reporte lo lee). */
    @Volatile private var retries = 0
    /** Hay un reintento esperando su turno (solo en [thread]). */
    private var waiting = false

    /** Hay por dónde mandarla: el enlace ya abrió o aún no se ha intentado, y se puede. */
    val usable: Boolean get() = (link != null || !failed) && allowed()

    /** Manda [command] como tecla al MCU (en el hilo de los perfiles). */
    fun send(command: Command) = thread.execute {
        val key = link ?: connect() ?: return@execute
        key(TopWayRadio.musicKeyCode(command))
        trace("${command.label} com.tw.bt: tecla topway ${TopWayRadio.musicKeyCode(command)}")
    }

    private fun connect(): ((Int) -> Unit)? {
        val opened = open()
        link = opened
        failed = opened == null
        if (opened == null) retryLater()
        return opened
    }

    private fun retryLater() {
        // Vetado (la app se cerró al abrirlo): en este encendido ya no.
        if (waiting || retries >= MAX_RETRIES || !allowed()) return
        waiting = true
        retries++
        later(RETRY_MS) {
            thread.execute {
                waiting = false
                if (link == null && connect() != null) trace("teclas topway: el enlace abrió al reintento $retries")
            }
        }
    }

    /** Para el reporte. */
    fun describe(): String = "Teclas TopWay (com.tw.bt): " + when {
        link != null -> "enlace abierto"
        failed -> "no se pudo abrir el enlace"
        else -> "sin usar"
    } + if (retries > 0) " (reintentos: $retries)" else ""

    companion object {
        const val RETRY_MS = 30_000L
        const val MAX_RETRIES = 3
    }
}
