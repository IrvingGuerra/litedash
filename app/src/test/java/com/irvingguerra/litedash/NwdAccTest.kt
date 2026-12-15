package com.irvingguerra.litedash

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** El encendido de las pantallas NWD: `extra_mcu_state` 1 = prendido, 3 = apagado. */
class NwdAccTest {
    @Test fun nwdOnlyOpensWhenTheCarTurnsOn() {
        assertTrue(BootLaunch.nwdAccOn(1.toByte()))
        assertTrue(BootLaunch.nwdAccOn(1))
        assertFalse(BootLaunch.nwdAccOn(3.toByte()))
        assertFalse(BootLaunch.nwdAccOn(0))
        assertFalse(BootLaunch.nwdAccOn(null))
        assertFalse(BootLaunch.nwdAccOn("1"))
    }

    @Test fun nwdIsOneOfTheOpeningActions() {
        assertTrue(BootLaunch.NWD_MCU_STATE in BootLaunch.ACTIONS)
    }
}
