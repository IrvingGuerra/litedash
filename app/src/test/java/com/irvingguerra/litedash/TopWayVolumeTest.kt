package com.irvingguerra.litedash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TopWayVolumeTest {
    /** El nivel y el máximo van sin su bit más alto; en el nivel ese bit es silencio. */
    @Test
    fun levelMaxAndMute() {
        assertEquals("volumen 12 de 30", topWayVolume(12, 30))
        assertEquals("volumen 12 de 30, silencio", topWayVolume(12 or Int.MIN_VALUE, 30))
        assertEquals("volumen 0 de 30", topWayVolume(0, 30 or Int.MIN_VALUE))
    }

    /** El reporte lleva los números crudos y, al lado, lo leído. */
    @Test
    fun theReportLineKeepsTheRawNumbers() {
        assertEquals("0x203 12 30 = volumen 12 de 30", TopWayCanProbe.line(0x203, 12, 30, null))
        assertEquals("0x204 1 0", TopWayCanProbe.line(0x204, 1, 0, null))
    }

    /** 701CE5 (TopWay): «no coincide el valor mostrado con el real»; del sistema solo se anotan los ajustes de volumen o del chip. */
    @Test
    fun report701CE5_onlyVolumeSettingsAreListed() {
        assertTrue(speaksOfVolume("system/mcu_system_volume"))
        assertTrue(speaksOfVolume("system/av_volume="))
        assertFalse(speaksOfVolume("system/volume_music_speaker"))
        assertFalse(speaksOfVolume("global/volte_vt_enabled"))
        assertTrue(speaksOfVolume("global/Av_Mute"))
        assertFalse(speaksOfVolume("system/notification_sound"))
        assertFalse(speaksOfVolume("secure/android_id"))
    }

    @Test
    fun report701CE5_serialNumbersAndIdsAreLeftOut() {
        for (name in listOf("mcu_serial", "mcuSerialNumber", "mcu_uuid", "mcu_sn", "sn_mcu", "mcu_sn_code", "mcu_id", "id_mcu", "mcuId", "McuSN")) {
            assertFalse(name, speaksOfVolume("system/$name"))
        }
        for (name in listOf("mcu_volume", "mcu_volume_idle", "android_volume", "mcu_version", "volume_side", "mcu_volume_snap")) {
            assertTrue(name, speaksOfVolume("system/$name"))
        }
    }
}
