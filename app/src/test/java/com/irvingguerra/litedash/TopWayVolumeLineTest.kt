package com.irvingguerra.litedash

import org.junit.Assert.assertEquals
import org.junit.Test

class TopWayVolumeLineTest {
    /** EDEF70: el reporte llegó sin el volumen del chip porque nadie escuchaba al girar la perilla. */
    @Test
    fun reportEDEF70_anyReportCarriesTheLastChipVolume() {
        assertEquals(
            "Volumen del chip (TopWay): 0x203 12 30 = volumen 12 de 30, hace 40 s, avisos=3",
            topWayVolumeLine(null, 3, 12, 30, 40),
        )
    }

    @Test
    fun saysWhenTheChipNeverSpokeOrTheLinkFailed() {
        assertEquals("Volumen del chip (TopWay): sin avisos (llega al mover la perilla con el control de volumen a la vista)", topWayVolumeLine(null, 0, 0, 0, 0))
        assertEquals("Volumen del chip (TopWay): no abre: open = -1", topWayVolumeLine("no abre: open = -1", 0, 0, 0, 0))
    }
}
