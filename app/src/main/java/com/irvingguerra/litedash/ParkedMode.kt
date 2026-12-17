package com.irvingguerra.litedash

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.LifecycleStartEffect

/**
 * Cuándo sale el modo estacionado (#132): tras [waitMs] con el auto quieto SIN interrupción, y se quita solo en cuanto
 * avanza. Antes bastaba una lectura lenta tras los minutos sin tocar (un semáforo manejando) y al avanzar ya no se
 * quitaba. Avanzar = más de [MOVING_KMH] por [confirmMs] seguidos (un brinco del GPS en el garaje no cuenta). Sin
 * velocidad (null: el GPS se soltó, o ni GPS ni OBD) vale lo último que se supo, no «0 km/h»; si nunca se supo, cuenta
 * como quieto (sale solo por no tocar, como siempre). Todo con el reloj que le pasen.
 */
internal class ParkedTimer(private val waitMs: Long, private val confirmMs: Long = MOVE_CONFIRM_MS) {
    private var moving = false

    /** Desde cuándo está quieto sin interrupción; null = va andando. */
    private var stillSince: Long? = 0L

    /** Desde cuándo va rápido sin confirmar todavía que avanza. */
    private var fastSince: Long? = null

    /** Un toque (o algo que reinicia la cuenta): desde ahora, si está quieto. */
    fun restart(nowMs: Long) {
        update(nowMs)
        stillSince = if (moving) null else nowMs
    }

    /** Una lectura de velocidad. */
    fun speed(kmh: Float?, nowMs: Long) {
        if (kmh == null) return
        if (kmh > MOVING_KMH) {
            if (!moving && fastSince == null) fastSince = nowMs
        } else {
            fastSince = null
            if (moving) {
                moving = false
                stillSince = nowMs
            }
        }
        update(nowMs)
    }

    fun parked(nowMs: Long): Boolean {
        update(nowMs)
        return stillSince?.let { nowMs - it >= waitMs } == true
    }

    /** En cuánto puede cambiar [parked] sin otra lectura; null si nada (va andando, o ya salió y nada pendiente). */
    fun next(nowMs: Long): Long? {
        update(nowMs)
        val confirm = fastSince?.let { confirmMs - (nowMs - it) }
        val park = stillSince?.let { waitMs - (nowMs - it) }?.takeIf { it > 0 }
        return listOfNotNull(confirm, park).minOrNull()?.coerceAtLeast(1)
    }

    /** Rápido el rato suficiente: ya avanza. */
    private fun update(nowMs: Long) {
        val since = fastSince ?: return
        if (nowMs - since < confirmMs) return
        moving = true
        stillSince = null
        fastSince = null
    }

    private companion object {
        /** Más rápido que esto, va manejando. */
        const val MOVING_KMH = 8f

        /** Cuánto debe ir rápido seguido para contar que avanza. */
        const val MOVE_CONFIRM_MS = 3_000L
    }
}

/**
 * Mientras se ve el modo estacionado, que siga llegando la velocidad del GPS si el inicio ya lo usaba al taparse (sus
 * widgets lo sueltan; esto no gasta más que el inicio a la vista), para quitarlo al avanzar. La del OBD la pide la cuenta
 * del inicio. Sin GPS en uso no se prende ninguno nuevo.
 */
@Composable
internal fun KeepGpsWhileParked(d: Dependencies) {
    // Se lee al taparse: los widgets todavía no sueltan el GPS en esta misma vuelta.
    val gps = remember { d.trip.inUse }
    if (gps) LifecycleStartEffect(d.trip) {
        d.trip.acquire()
        onStopOrDispose { d.trip.release() }
    }
}
