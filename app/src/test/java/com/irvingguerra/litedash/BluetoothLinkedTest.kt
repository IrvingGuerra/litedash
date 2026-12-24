package com.irvingguerra.litedash

import android.bluetooth.BluetoothProfile
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BluetoothLinkedTest {
    /** D#143: en un estéreo el celular no sale como salida de audio; cuenta que esté enlazado para música o llamadas. */
    @Test
    fun d143_aPhoneLinkedForMusicOrCallsShowsTheIcon() {
        val off = BluetoothProfile.STATE_DISCONNECTED
        val on = BluetoothProfile.STATE_CONNECTED
        assertTrue(bluetoothLinked(true, listOf(off, off, on, off)))
        assertTrue(bluetoothLinked(true, listOf(null, null, null, on)))
        assertFalse(bluetoothLinked(true, listOf(off, off, off, off)))
        assertFalse(bluetoothLinked(true, listOf(BluetoothProfile.STATE_CONNECTING, off, off, off)))
        // Sin permiso no se pudo leer nada: no se inventa.
        assertFalse(bluetoothLinked(true, listOf(null, null, null, null)))
        // Bluetooth apagado: lo que diga un perfil es viejo.
        assertFalse(bluetoothLinked(false, listOf(on, on, on, on)))
    }
}
