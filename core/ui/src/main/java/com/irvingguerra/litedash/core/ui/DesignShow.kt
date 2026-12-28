package com.irvingguerra.litedash.core.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.delay

/** Si el widget se está viendo en la vista previa de sus opciones: ahí lo que se mueve se enseña moviéndose. */
val LocalWidgetPreview = staticCompositionLocalOf { false }

/**
 * La demostración al aplicar un Diseño: unos segundos en los que los widgets se mueven solos (la aguja sube y baja,
 * las ondas de la música bailan) para ver el Diseño completo. [level] va de 0 a 1 y regresa; null = sin demostración.
 */
object DesignShow {
    var level by mutableStateOf<Float?>(null)
        private set

    /** Cambia con cada Diseño aplicado: el inicio la corre ([play]). */
    var runs by mutableIntStateOf(0)
        private set

    fun start() {
        runs++
    }

    private var played = 0

    /** Si hay una demostración pedida y sin correr (una sola vez: al recrearse el inicio no se repite). */
    fun take(): Boolean = (runs > played).also { played = runs }

    /** Qué tanto va en el milisegundo [ms]: sube en [RISE_MS], se queda [HOLD_MS] y baja; null al acabar. */
    fun levelAt(ms: Long): Float? {
        val x = when {
            ms < 0 -> return null
            ms < RISE_MS -> ms / RISE_MS.toFloat()
            ms < RISE_MS + HOLD_MS -> 1f
            ms < RISE_MS * 2 + HOLD_MS -> 1f - (ms - RISE_MS - HOLD_MS) / RISE_MS.toFloat()
            else -> return null
        }
        return x * x * (3f - 2f * x)
    }

    /** ¿El auto va en marcha con [kmh]? Sin dato cuenta como detenido. */
    private fun moving(kmh: Float?) = (kmh ?: 0f) > STILL_KMH

    /** La corre completa; con el auto en marcha ([kmh], la velocidad de ahora) no empieza, y si arranca a la mitad se quita. */
    suspend fun play(kmh: () -> Float?) {
        try {
            // Que el panel de Diseños termine de cerrarse.
            delay(WAIT_MS)
            var start = 0L
            var last = 0L
            while (!moving(kmh())) {
                val done = withFrameNanos { now ->
                    if (start == 0L) start = now
                    if (now - last < FRAME_NS) return@withFrameNanos false
                    last = now
                    level = levelAt((now - start) / 1_000_000)
                    level == null
                }
                if (done) break
            }
        } finally {
            level = null
        }
    }

    /** Hasta esta velocidad está detenido (el GPS quieto brinca un poco). */
    private const val STILL_KMH = 5f
    private const val WAIT_MS = 500L
    private const val RISE_MS = 1300L
    private const val HOLD_MS = 400L
    private const val FRAME_NS = 33_000_000L
}
