package com.irvingguerra.litedash.feature.music

import org.junit.Assert.assertEquals
import org.junit.Test

class NwdRadioTest {
    @Test
    fun decodesRdsName() {
        // "MIX 106 " en hexadecimal, como lo deja la NWD en nwd_radio_current_ps_data.
        assertEquals("MIX 106", NwdRadio.decodePs("4D49582031303620"))
        assertEquals("", NwdRadio.decodePs(null))
        assertEquals("", NwdRadio.decodePs("zz"))
        assertEquals("", NwdRadio.decodePs("0000000000000000"))
    }

    /** #134, reporte 43BF29: solo la fuente 4 es la radio (se le devuelve si el pitido se la quitó); sin fuente, nada. */
    @org.junit.Test
    fun report43BF29_issue134_onlySource4IsTheRadio() {
        org.junit.Assert.assertEquals(true, NwdRadio.isRadio(4))
        org.junit.Assert.assertEquals(false, NwdRadio.isRadio(0))
        org.junit.Assert.assertEquals(false, NwdRadio.isRadio(8))
        org.junit.Assert.assertNull(NwdRadio.isRadio(null))
    }

    /** Reporte 0DE168: con la radio sonando (fuente 4) y el sintonizador sin correr, se arranca para leer la estación. */
    @Test
    fun report0DE168_aSoundingRadioWakesTheTunerToReadTheStation() {
        assertEquals(true, NwdRadio.wakesToRead(radioOn = true, connected = false, settings = false))
        assertEquals(false, NwdRadio.wakesToRead(radioOn = true, connected = true, settings = false))
        // Si la pantalla da la estación en sus ajustes, se lee de ahí como siempre: no se arranca nada.
        assertEquals(false, NwdRadio.wakesToRead(radioOn = true, connected = false, settings = true))
        // Sin sonar, o sin saberse (la pantalla no anota la fuente), no se arranca nada: podría tomar el audio.
        assertEquals(false, NwdRadio.wakesToRead(radioOn = false, connected = false, settings = false))
        assertEquals(false, NwdRadio.wakesToRead(radioOn = null, connected = false, settings = false))
    }

    /** Reporte 0DE168: el sintonizador recién arrancado puede contestar sin estación; se relee mientras queden intentos. */
    @Test
    fun report0DE168_aTunerWithoutStationIsReadAgain() {
        assertEquals(true, NwdRadio.readsAgain(null, 5))
        assertEquals(true, NwdRadio.readsAgain(0, 1))
        // Con estación, o sin intentos (la lectura de siempre), no se insiste.
        assertEquals(false, NwdRadio.readsAgain(9290, 5))
        assertEquals(false, NwdRadio.readsAgain(0, 0))
    }
}
