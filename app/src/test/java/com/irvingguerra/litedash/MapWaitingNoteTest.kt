package com.irvingguerra.litedash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MapWaitingNoteTest {
    /** 71B2B2 (NWD K2401): GPS prendido, permiso preciso y más de una hora sin puntos ni satélites. */
    @Test
    fun report71B2B2_noSatellitesExplainsAntenna() {
        assertEquals(MapWaitingNote.NO_SIGNAL, mapWaitingNote(permitted = true, locationOn = true, precise = true, stale = true))
        // Los primeros minutos, solo «Buscando tu ubicación…».
        assertNull(mapWaitingNote(permitted = true, locationOn = true, precise = true, stale = false))
    }

    /** Lo que se arregla con un botón va antes que la antena (ABE48D). */
    @Test
    fun fixableCausesComeFirst() {
        assertEquals(MapWaitingNote.LOCATION_OFF, mapWaitingNote(permitted = true, locationOn = false, precise = false, stale = true))
        assertEquals(MapWaitingNote.NOT_PRECISE, mapWaitingNote(permitted = true, locationOn = true, precise = false, stale = true))
        assertNull(mapWaitingNote(permitted = false, locationOn = false, precise = false, stale = true))
    }
}
