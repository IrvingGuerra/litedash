package com.irvingguerra.litedash

import com.irvingguerra.litedash.feature.apps.App
import com.irvingguerra.litedash.feature.apps.appOfKey
import com.irvingguerra.litedash.feature.apps.screenName
import org.junit.Assert.assertEquals
import org.junit.Test

/** Una pantalla suelta de otra app puesta en el inicio (widget App con otra actividad). */
class AppScreenTest {
    private fun fromClass(activity: String) = screenName("Car Settings", "Car Settings", activity)

    @Test
    fun ownLabelWins() {
        assertEquals("Ecualizador", screenName(" Ecualizador ", "Car Settings", "com.car.EqActivity"))
    }

    @Test
    fun withoutOwnLabelTheClassIsSplitIntoWords() {
        assertEquals("Equalizer", fromClass("com.car.settings.EqualizerActivity"))
        assertEquals("Camera360 View", fromClass("com.car.Camera360ViewActivity"))
        assertEquals("EQ Settings", fromClass("com.car.EQSettings"))
        assertEquals("Aux in", fromClass("com.car.aux_in"))
        assertEquals("Sound", fromClass("com.car.Main\$SoundActivity"))
        // Sin etiqueta ni en la app, Android da la clase completa.
        assertEquals("Equalizer", screenName("com.car.EqualizerActivity", "com.car", "com.car.EqualizerActivity"))
        assertEquals("Equalizer", screenName("", "", "com.car.EqualizerActivity"))
    }

    @Test
    fun neverEmpty() {
        assertEquals("Activity", fromClass("com.car.Activity"))
        assertEquals("A", fromClass("a"))
        assertEquals("_", fromClass("com.car._"))
    }

    // La clave pasa por los datos del widget con sus opciones y regresa igual, también con clases internas.
    @Test
    fun keySurvivesTheWidgetData() {
        val screen = App("Sound", "com.car", "com.car.Main\$SoundActivity")
        val data = withAppKey("name=0", screen.key)
        assertEquals(screen.copy(name = ""), appKeyOf(data)?.let(::appOfKey))
    }
}
