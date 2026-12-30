package com.irvingguerra.litedash

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.util.Log
import androidx.core.content.ContextCompat

/** El encendido de las HCN: una sola acción para prendido y apagado, con el booleano [HCN_ACC_EXTRA]. */
internal const val HCN_ACC = "android.mcu.device.action.ACC"
internal const val HCN_ACC_EXTRA = "AccStatus"

/** Los avisos de auto apagado; las de una sola cara no llevan nada que interpretar. */
internal val ACC_OFF_ACTIONS = setOf(
    "com.fyt.boot.ACCOFF",   // FYT
    "com.qf.action.ACC_OFF", // QF / TS10
    HCN_ACC,                 // HCN (solo con AccStatus = false)
)

/** ¿El aviso [action] dice que el auto se apagó? [value] = el [HCN_ACC_EXTRA] de las HCN; null = no se entiende (solo se anota). */
internal fun accTurnedOff(action: String?, value: Any?): Boolean? = when (action) {
    HCN_ACC -> (value as? Boolean)?.not()
    in ACC_OFF_ACTIONS -> true
    else -> null
}

/** El dato de una HCN, o null si no viene o no se deja leer. */
internal fun Intent.hcnAcc(): Any? = runCatching { extras?.get(HCN_ACC_EXTRA) }.getOrNull()

/** El dato de una HCN tal como llegó, para el reporte (con su tipo: hay que confirmar qué manda). */
internal fun hcnAccLabel(value: Any?): String = "$HCN_ACC_EXTRA=" + (value?.let { "${it.toString().take(24)} (${it.javaClass.simpleName})" } ?: "no viene")

/**
 * Cuándo el aviso de una HCN cuenta como encendido: solo al pasar de apagado a prendido. No sabemos si su MCU repite
 * «prendido» con el auto andando, y cada repetición pondría a LiteDash encima de lo que la persona esté usando.
 */
internal class HcnAccOn {
    private var wasOff = false

    fun turnedOn(value: Any?): Boolean {
        val on = value as? Boolean ?: return false
        return (on && wasOff).also { wasOff = !on }
    }
}

/**
 * Escucha los avisos de auto apagado; [heard] (hilo principal) recibe la acción, si de verdad dice apagado (null = no se
 * entiende) y el aviso como va en el reporte. Devuelve cómo dejar de escuchar.
 */
internal fun listenAccOff(context: Context, heard: (off: Boolean?, label: String) -> Unit): () -> Unit {
    val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val value = if (i.action == HCN_ACC) i.hcnAcc() else null
            heard(accTurnedOff(i.action, value), i.action + if (i.action == HCN_ACC) " ${hcnAccLabel(value)}" else "")
        }
    }
    val filter = IntentFilter().apply { ACC_OFF_ACTIONS.forEach(::addAction) }
    // Exportado: los manda el sistema de la pantalla, no LiteDash.
    runCatching { ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_EXPORTED) }
        .onFailure { Log.w(LOG_TAG, "No se pudo escuchar el apagado", it) }
    // Si no se pudo registrar, soltarlo falla y no pasa nada.
    return { runCatching { context.unregisterReceiver(receiver) } }
}
