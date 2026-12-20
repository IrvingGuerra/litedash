package com.irvingguerra.litedash

import android.media.AudioManager
import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VolumeKeyTest {
    @Test
    fun byKeyAlwaysPresses() {
        assertEquals(KeyEvent.KEYCODE_VOLUME_UP, volumeKey(AudioManager.ADJUST_RAISE, byKey = true, before = 5, after = 5))
        assertEquals(KeyEvent.KEYCODE_VOLUME_DOWN, volumeKey(AudioManager.ADJUST_LOWER, byKey = true, before = 5, after = 5))
        assertEquals(KeyEvent.KEYCODE_VOLUME_MUTE, volumeKey(AudioManager.ADJUST_TOGGLE_MUTE, byKey = true, before = 5, after = 5))
    }

    @Test
    fun streamPressesOnlyWhenTheLevelDidNotMove() {
        // Android cambió el nivel: listo, sin tecla.
        assertNull(volumeKey(AudioManager.ADJUST_RAISE, byKey = false, before = 5, after = 6))
        // No se movió (en el tope o la pantalla no deja): la tecla, como el botón físico.
        assertEquals(KeyEvent.KEYCODE_VOLUME_UP, volumeKey(AudioManager.ADJUST_RAISE, byKey = false, before = 15, after = 15))
        // Silenciar no mueve el nivel: nunca manda tecla por eso.
        assertNull(volumeKey(AudioManager.ADJUST_TOGGLE_MUTE, byKey = false, before = 5, after = 5))
    }

    /** #136 (7A828E, Essgoo HCN que sigue el volumen del celular): con «Tecla de volumen» va por tecla aunque Android sí se mueva. */
    @Test
    fun issue136_report7A828E_chosenKeyAlwaysPresses() {
        assertEquals(true, volumeByKey(VolumeKeys.KEY, fixed = false, nwd = false))
        assertEquals(KeyEvent.KEYCODE_VOLUME_UP, volumeKey(AudioManager.ADJUST_RAISE, byKey = true, before = 14, after = 15))
    }

    /** Automático = como antes: tecla solo con el volumen fijo o en NWD; «Volumen de Android» nunca. */
    @Test
    fun autoKeepsTheOldRuleAndAndroidNeverPresses() {
        assertEquals(false, volumeByKey(VolumeKeys.AUTO, fixed = false, nwd = false))
        assertEquals(true, volumeByKey(VolumeKeys.AUTO, fixed = true, nwd = false))
        assertEquals(true, volumeByKey(VolumeKeys.AUTO, fixed = false, nwd = true))
        assertEquals(false, volumeByKey(VolumeKeys.ANDROID, fixed = true, nwd = true))
    }

    /** #136: en Android 14+ la tecla se «envía» pero Android la rechaza; el reporte debe decirlo. */
    @Test
    fun issue136_reportSaysWhenTheKeyNeverArrived() {
        assertEquals("llegó", keyArrival(true))
        assertEquals("NO llegó (Android la rechazó)", keyArrival(false))
    }
}
