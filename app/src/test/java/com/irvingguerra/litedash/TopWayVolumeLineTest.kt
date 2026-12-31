package com.irvingguerra.litedash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TopWayVolumeLineTest {
    /** EDEF70: el reporte llegó sin el volumen del chip porque nadie escuchaba al girar la perilla. */
    @Test
    fun reportEDEF70_anyReportCarriesTheLastChipVolume() {
        assertEquals(
            "Volumen del chip (TopWay): 0x203 12 30 = volumen 12 de 30, hace 40 s, avisos=3, escritura=sin probar, enviados=0",
            topWayVolumeLine(null, 3, 12, 30, 40),
        )
    }

    @Test
    fun saysWhenTheChipNeverSpokeOrTheLinkFailed() {
        assertEquals("Volumen del chip (TopWay): sin avisos (llega al mover la perilla con el control de volumen a la vista), escritura=sin probar, enviados=0", topWayVolumeLine(null, 0, 0, 0, 0))
        assertEquals("Volumen del chip (TopWay): no abre: open = -1, escritura=sin probar, enviados=0", topWayVolumeLine("no abre: open = -1", 0, 0, 0, 0))
    }

    /** ACEA7B: al girar rápido el máximo llega con el bit 31 puesto (−2147483618 = 30) y el nivel con él es silencio. */
    @Test
    fun reportACEA7B_theChipLevelIsReadWithoutTheTopBit() {
        assertEquals(McuVolume(14, 30), topWayChip(14, 30))
        assertEquals(McuVolume(14, 30), topWayChip(14, -2147483618))
        assertEquals(McuVolume(7, 30), topWayChip(7 or Int.MIN_VALUE, 30))
        assertNull(topWayChip(14, 0))
        assertNull(topWayChip(31, 30))
        assertNull(topWayChip(5, 4000))
    }

    /** ACEA7B: el chip solo se sigue usando si confirma el nivel pedido; dos fallos sin ningún acierto lo cierran. */
    @Test
    fun reportACEA7B_writingStopsOnlyWhenTheChipNeverConfirmed() {
        assertEquals(WRITE_OK, writeVerdict(WRITE_UNTRIED, true, 0))
        assertEquals(WRITE_UNTRIED, writeVerdict(WRITE_UNTRIED, false, 1))
        assertEquals(WRITE_NO, writeVerdict(WRITE_UNTRIED, false, 2))
        assertEquals(WRITE_OK, writeVerdict(WRITE_OK, false, 5))
        assertEquals(WRITE_OK, writeVerdict(WRITE_NO, true, 0))
        assertEquals(
            "Volumen del chip (TopWay): 0x203 15 30 = volumen 15 de 30, hace 2 s, avisos=4, escritura=confirmada, enviados=3",
            topWayVolumeLine(null, 4, 15, 30, 2, WRITE_OK, 3),
        )
    }
}
