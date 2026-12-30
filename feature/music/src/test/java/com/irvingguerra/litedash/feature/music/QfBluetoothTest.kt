package com.irvingguerra.litedash.feature.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Bluetooth de las pantallas QF (`com.qf.bluetooth`), con el protocolo de su app de fábrica. */
class QfBluetoothTest {
    @Test
    fun commandsKeepTheirNumbers() {
        assertEquals(1, QfBluetoothLink.musicCode(Command.PREVIOUS))
        assertEquals(2, QfBluetoothLink.musicCode(Command.NEXT))
        assertEquals(4, QfBluetoothLink.musicCode(Command.PLAY))
        assertEquals(5, QfBluetoothLink.musicCode(Command.PAUSE))
    }

    @Test
    fun itsSongNoticeIsReadAsBluetoothPlaying() {
        val meta = BroadcastMeta.parse(QfBluetooth.INFO, mapOf("songName" to " Ojitos ", "songSinger" to "BB"))
        assertEquals(BroadcastMeta("Ojitos", "BB", true, null, true), meta)
        // "Not Provided" (lo que manda cuando el celular no dice) no es canción.
        assertNull(BroadcastMeta.parse(QfBluetooth.INFO, mapOf("songName" to "Not Provided")))
        // Su errata cuando no hay canción: tampoco.
        assertNull(BroadcastMeta.parse(QfBluetooth.INFO, mapOf("songName" to "unknow")))
    }

    @Test
    fun aQfScreenIsQfOnlyByItsBluetoothApp() {
        assertEquals(HeadUnit.QF, HeadUnit.detect { it == "com.qf.bluetooth" })
        // Con el Bluetooth de otra marca, esa marca sigue ganando (QF va al final).
        assertEquals(HeadUnit.TOPWAY, HeadUnit.detect { it == "com.qf.bluetooth" || it == "com.tw.bt" })
        assertEquals(listOf(Recipes.PLAIN, Recipes.OPEN_FACTORY), HeadUnit.QF.bluetoothRecipes)
        assertEquals("com.qf.bluetooth.MusicActivity", bluetoothScreenOf("com.qf.bluetooth"))
        assertNull(bluetoothScreenOf("com.tw.bt"))
    }
}
