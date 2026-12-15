package com.irvingguerra.litedash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Volumen del MCU de las pantallas NWD (`mcu_system_volume` de `mcu_max_volume`). */
class McuVolumeTest {
    @Test
    fun readsTheLevelAndItsMax() {
        assertEquals(McuVolume(15, 40), McuVolume.of("15", "40"))
        assertEquals(McuVolume(7, 30), McuVolume.of(" 7 ", "30"))
    }

    @Test
    fun withoutTheSettingNothingChanges() {
        assertNull(McuVolume.of(null, "40"))
        assertNull(McuVolume.of("alto", "40"))
    }

    @Test
    fun aMissingOrBadMaxIsFortyAndTheLevelStaysInside() {
        assertEquals(McuVolume(15, 40), McuVolume.of("15", null))
        assertEquals(McuVolume(15, 40), McuVolume.of("15", "0"))
        assertEquals(McuVolume(40, 40), McuVolume.of("55", "40"))
        assertEquals(McuVolume(0, 40), McuVolume.of("-3", "40"))
    }
}
