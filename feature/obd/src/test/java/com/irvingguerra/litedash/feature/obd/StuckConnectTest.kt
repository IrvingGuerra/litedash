package com.irvingguerra.litedash.feature.obd

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** OBD por Bluetooth clásico que se quedaba en «Conectando» para siempre (connect() sin tope, 1.14.10). */
class StuckConnectTest {
    @Test fun unIntentoLargoSeRehace() {
        assertTrue(stuckConnecting(connecting = true, startedAt = 1_000, now = 1_000 + ObdTiming.BT_STUCK_MS + 1))
    }

    @Test fun unoRecienteNoSeToca() {
        assertFalse(stuckConnecting(connecting = true, startedAt = 1_000, now = 1_000 + ObdTiming.BT_STUCK_MS))
    }

    @Test fun conectadoOSinIntentoNoSeToca() {
        assertFalse(stuckConnecting(connecting = false, startedAt = 1_000, now = 1_000_000))
        assertFalse(stuckConnecting(connecting = true, startedAt = 0, now = 1_000_000))
    }

    @Test fun elTopeDelSocketVaAntesQueElVigilante() {
        // El socket se corta solo a los 20 s; wake solo atrapa lo que de todos modos se quedara colgado.
        assertTrue(3 * ObdTiming.BT_CONNECT_MS + ObdTiming.REOPEN_GAP_MS < ObdTiming.BT_STUCK_MS)
    }
}
