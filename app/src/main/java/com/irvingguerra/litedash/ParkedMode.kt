package com.irvingguerra.litedash

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** Más rápido que esto, va manejando (el modo estacionado espera). */
private const val MOVING_KMH = 8f

/**
 * ¿Va andando? Sin velocidad (null: el GPS se soltó o una lectura no la trae) no se sabe y vale lo último que se supo:
 * no es lo mismo que ir a 0. Si nunca se ha sabido (sin GPS ni OBD), cuenta como quieto.
 */
internal class CarMotion {
    private var moving = false

    fun update(kmh: Float?): Boolean {
        if (kmh != null) moving = kmh > MOVING_KMH
        return moving
    }
}

/**
 * Con la velocidad de estas lecturas, avisa en [onParked] si toca el modo estacionado: solo tras [wait] quieto sin
 * interrupción (un semáforo no basta: al avanzar, la cuenta empieza de cero), y se quita solo en cuanto el auto avanza.
 */
internal suspend fun Flow<Float?>.watchParked(motion: CarMotion, wait: suspend () -> Unit, onParked: (Boolean) -> Unit) =
    map(motion::update).distinctUntilChanged().collectLatest { moving ->
        onParked(false)
        if (moving) return@collectLatest
        wait()
        onParked(true)
    }
