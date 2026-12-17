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
}
