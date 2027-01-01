package com.irvingguerra.litedash.feature.obd

/**
 * A qué dato propio le toca preguntarse mientras un medidor lo muestra: el que contesta, cada
 * [ObdTiming.SLOW_EVERY_MS]; el que calla o dice que no, cada vez más espaciado ([RETRY_MS] al doble hasta
 * [RETRY_MAX_MS]), porque cada pregunta sin respuesta detiene a los demás medidores.
 */
internal class OwnTurns {
    private class Turn(val at: Long, val misses: Int)

    private val turns = HashMap<OwnPid, Turn>()
    private var carAnswers = true

    /** El de [shown] que lleva más tiempo esperando; null = a ninguno le toca todavía. */
    fun next(shown: List<OwnPid>, now: Long): OwnPid? =
        shown.minByOrNull { turns[it]?.at ?: 0L }?.takeIf { (turns[it]?.at ?: 0L) <= now }

    fun done(p: OwnPid, now: Long, answered: Boolean) {
        val misses = if (answered) 0 else (turns[p]?.misses ?: 0) + 1
        val wait = if (answered) ObdTiming.SLOW_EVERY_MS else (RETRY_MS shl (misses - 1).coerceAtMost(8)).coerceAtMost(RETRY_MAX_MS)
        turns[p] = Turn(now + wait, misses)
    }

    /** Si el auto contesta lo normal: al volver (se encendió), lo que se había espaciado se pregunta ya. */
    fun car(answers: Boolean) {
        if (answers && !carAnswers) turns.values.removeAll { it.misses > 0 }
        carAnswers = answers
    }

    private companion object {
        const val RETRY_MS = 5_000L
        const val RETRY_MAX_MS = 60_000L
    }
}
