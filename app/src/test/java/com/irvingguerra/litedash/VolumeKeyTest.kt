package com.irvingguerra.litedash

import android.media.AudioManager
import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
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
        assertEquals("no regresó a LiteDash (el sistema la atendió antes o Android la descartó)", keyArrival(false))
    }

    /**
     * #136 (E0CFB3, Autochips 8227L): con + y − el número sube y el sonido no; arrastrar la barra (poner el nivel) sí lo
     * cambia. Ahí el + y el − ponen el nivel que sigue; en el tope, en 0 o al silenciar se sigue como siempre.
     */
    @Test
    fun issue136_reportE0CFB3_plusAndMinusSetTheNextLevel() {
        assertEquals(5, steppedLevel(AudioManager.ADJUST_RAISE, before = 4, max = 30))
        assertEquals(3, steppedLevel(AudioManager.ADJUST_LOWER, before = 4, max = 30))
        assertNull(steppedLevel(AudioManager.ADJUST_RAISE, before = 30, max = 30))
        assertNull(steppedLevel(AudioManager.ADJUST_LOWER, before = 0, max = 30))
        assertNull(steppedLevel(AudioManager.ADJUST_TOGGLE_MUTE, before = 4, max = 30))
        // Solo en esa familia, sin ir por tecla y sin estar silenciado (ahí «subir uno» regresa al volumen que había).
        assertEquals(true, setsLevel("autochips", byKey = false, muted = false))
        assertEquals(false, setsLevel("autochips", byKey = true, muted = false))
        assertEquals(false, setsLevel("autochips", byKey = false, muted = true))
        assertEquals(false, setsLevel("nwd", byKey = false, muted = false))
        assertEquals(false, setsLevel("generic", byKey = false, muted = false))
    }

    @Test
    fun issue136_chosenKeyShowsTheAndroidLevel() {
        // Tecla elegida a mano: el número de Android sigue a la tecla (la perilla lo mueve), se enseña.
        assertTrue(showsAndroidLevel(VolumeKeys.KEY, volumeFixed = false, nwd = false))
        // Donde Android no lleva nivel o lo lleva el MCU, como antes; y en Automático o Android nada cambia.
        assertFalse(showsAndroidLevel(VolumeKeys.KEY, volumeFixed = true, nwd = false))
        assertFalse(showsAndroidLevel(VolumeKeys.KEY, volumeFixed = false, nwd = true))
        assertFalse(showsAndroidLevel(VolumeKeys.AUTO, volumeFixed = false, nwd = false))
        assertFalse(showsAndroidLevel(VolumeKeys.ANDROID, volumeFixed = false, nwd = false))
    }
}
