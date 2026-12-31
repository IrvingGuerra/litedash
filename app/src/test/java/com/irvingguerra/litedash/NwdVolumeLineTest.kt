package com.irvingguerra.litedash

import org.junit.Assert.assertEquals
import org.junit.Test

/** Reporte 87765A (NWD): la tecla mueve el número de Android y no el del MCU, que es el que se oye. */
class NwdVolumeLineTest {
    @Test
    fun report87765A_theReportSaysWhetherTheChipObeyed() {
        assertEquals(
            "Volumen del chip (NWD): escritura=confirmada, enviados=3, último=14→15 leído 15, servicio=nivel=15",
            nwdVolumeLine(WRITE_OK, 3, "14→15 leído 15", "nivel=15"),
        )
        assertEquals(
            "Volumen del chip (NWD): escritura=sin probar, enviados=0, último=-, servicio=sin abrir",
            nwdVolumeLine(WRITE_UNTRIED, 0, "-", null),
        )
    }

    @Test
    fun report87765A_askingStopsOnlyWhenTheChipNeverObeyed() {
        // Un fallo suelto no cierra nada; dos seguidos sin ningún acierto, sí; tras un acierto, nunca.
        assertEquals(WRITE_UNTRIED, writeVerdict(WRITE_UNTRIED, confirmed = false, misses = 1))
        assertEquals(WRITE_NO, writeVerdict(WRITE_UNTRIED, confirmed = false, misses = 2))
        assertEquals(WRITE_OK, writeVerdict(WRITE_OK, confirmed = false, misses = 5))
    }
}
