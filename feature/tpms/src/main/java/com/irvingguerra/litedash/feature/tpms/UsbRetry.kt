package com.irvingguerra.litedash.feature.tpms

/*
 * Reporte 3A24D4: el receptor USB «a veces no conecta y hay que hacerlo manual». Lo que decide cuándo se vuelve a
 * intentar solo, sin Android de por medio para poder probarlo.
 */

/** Cuánto se espera antes de cada intento solo; después se queda quieto hasta que se enchufe algo o toquen «Reintentar». */
private val RETRY_DELAYS_MS = longArrayOf(2_000, 5_000, 15_000, 60_000)

/** Conectado menos que esto no cuenta como «ya quedó»: un cable flojo que abre y se cae no debe reintentar sin fin. */
private const val STEADY_MS = 60_000L

/** La espera antes del intento número [turn] (desde 0); null = ya no se intenta. */
internal fun usbRetryDelayMs(turn: Int): Long? = RETRY_DELAYS_MS.getOrNull(turn)

/** Los intentos solos de una caída del receptor. */
internal class UsbRetry {
    /** Turnos gastados de esta caída. */
    var turn = 0
        private set
    /** Veces que de verdad se abrió el cable solo desde que vive la app (para el reporte: sigue ahí tras recuperarse). */
    var opened = 0
        private set

    /** Falló o faltó: cuánto esperar para el siguiente intento (gasta un turno), o null si ya fueron todos. */
    fun next(): Long? = usbRetryDelayMs(turn)?.also { turn++ }

    /** Se cayó tras estar conectado [heldMs]: si había quedado bien, la cuenta empieza de nuevo. */
    fun lost(heldMs: Long) {
        if (heldMs >= STEADY_MS) reset()
    }

    /** Se va a abrir el cable sin que nadie lo pidiera. */
    fun opening() {
        opened++
    }

    /** Se enchufó, lo pidió la persona o Llantas paró. */
    fun reset() {
        turn = 0
    }
}

/** Un cable USB, con lo justo para saber si es el mismo. */
internal data class UsbCable(val name: String, val vendorId: Int, val productId: Int)

/**
 * ¿Se puede abrir [found] sin que nadie lo pida? Solo con el permiso ya dado ([permitted]: un intento solo nunca muestra
 * el diálogo) y si es el receptor que se cayó ([lost]). Si Android le cambió el nombre basta el mismo modelo, salvo que
 * el cable del OBD ([obdIds]) también lo sea: podría ser el suyo.
 */
internal fun canReopenAlone(found: UsbCable, lost: UsbCable?, obdIds: Pair<Int, Int>?, permitted: Boolean): Boolean {
    if (!permitted || lost == null) return false
    val ids = found.vendorId to found.productId
    return ids == lost.vendorId to lost.productId && (found.name == lost.name || ids != obdIds)
}

/** El permiso USB que Android está preguntando (uno a la vez). */
internal class PendingPermission {
    private var device: String? = null
    private var cancel: (() -> Unit)? = null

    val waiting: Boolean get() = cancel != null

    fun ask(device: String, cancel: () -> Unit) {
        this.device = device
        this.cancel = cancel
    }

    fun answered() {
        device = null
        cancel = null
    }

    /** Deja de esperar la respuesta. */
    fun drop() {
        cancel?.invoke()
        answered()
    }

    /** Desenchufaron [name]: si era el del diálogo ya nadie va a contestar, y se podrá preguntar otra vez. */
    fun detached(name: String): Boolean {
        if (!waiting || device != name) return false
        drop()
        return true
    }
}

/** «No» de la persona. Al desenchufar el cable Android cierra el diálogo y también contesta que no: ese no cuenta. */
internal fun permissionDenied(granted: Boolean, stillPlugged: Boolean): Boolean = !granted && stillPlugged

/** Un fallo ("dónde: Clase: mensaje") y cuándo pasó ([atMs], reloj desde el arranque). */
internal class TpmsFailure(private val text: String, private val atMs: Long) {
    fun describe(nowMs: Long) = "$text (hace ${(nowMs - atMs) / 1000} s)"
}

/** Para el reporte: las veces que se abrió solo y por qué turno va la caída de ahora. */
internal fun describeRetries(r: UsbRetry) = "intentos solos=${r.opened} (turno ${r.turn}/${RETRY_DELAYS_MS.size})"
