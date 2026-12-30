package com.irvingguerra.litedash.feature.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Bluetooth de las Microntek/HCT con `com.microntek.btmusic` (reportes 394FA2, PX5, y D55102, PX3). */
class MicrontekBluetoothTest {
    private fun detect(vararg installed: String) = HeadUnit.detect { it in installed }

    private fun report(vararg extras: Pair<String, Any?>) = BroadcastMeta.parse(MicrontekBluetooth.REPORT, mapOf(*extras))

    private fun state(value: Any?) = BroadcastMeta.parse(MicrontekBluetooth.STATE, mapOf("state" to value))

    @Test
    fun report394FA2_reportD55102_btmusicIsTheMicrontekFamily() {
        // Los dos salían «familia=generic».
        assertEquals(HeadUnit.MICRONTEK, detect("com.microntek.btmusic", "com.microntek.radio"))
        assertEquals(HeadUnit.MICRONTEK, detect("android.microntek.mtcser"))
        assertEquals(HeadUnit.MICRONTEK, detect("com.microntek.bt"))
        // La radio sola no dice la familia, como antes.
        assertEquals(HeadUnit.GENERIC, detect("com.microntek.radio"))
        // El servicio del MCU no toca música: nunca es la app de Bluetooth.
        assertFalse("android.microntek.mtcser" in HeadUnit.bluetoothMusicApps)
    }

    @Test
    fun report394FA2_onlyTheAppsWithKnownNoticesGetTheirButtons() {
        assertEquals("com.microntek.btmusic", MicrontekBluetoothLink.appOf(HeadUnit.MICRONTEK, "com.microntek.btmusic"))
        assertEquals("com.microntek.bluetooth", MicrontekBluetoothLink.appOf(HeadUnit.MICRONTEK, "com.microntek.bluetooth"))
        // `com.microntek.bt` sigue como siempre, y gana si están las dos.
        assertNull(MicrontekBluetoothLink.appOf(HeadUnit.MICRONTEK, "com.microntek.bt"))
        assertEquals("com.microntek.bt", HeadUnit.bluetoothMusicApps.first { it in setOf("com.microntek.btmusic", "com.microntek.bt") })
        assertNull(MicrontekBluetoothLink.appOf(HeadUnit.MICRONTEK, null))
        assertNull(MicrontekBluetoothLink.appOf(HeadUnit.TOPWAY, "com.microntek.btmusic"))
    }

    @Test
    fun report394FA2_musicInfoIsReadLineByLine() {
        fun song(title: String?, artist: String?) = BroadcastMeta(title, artist, null, null, true)
        assertEquals(song("Ojitos Lindos", "Bad Bunny"), report("music_info" to "Ojitos Lindos\nBad Bunny\nUn Verano Sin Ti"))
        assertEquals(song("Ojitos Lindos", "Bad Bunny"), report("music_info" to "Ojitos Lindos\nBad Bunny"))
        assertEquals(song("Ojitos Lindos", null), report("music_info" to "Ojitos Lindos"))
        // Espacios de más y renglones de Windows.
        assertEquals(song("Ojitos Lindos", "Bad Bunny"), report("music_info" to "  Ojitos Lindos \r\n Bad Bunny\r\n"))
        // Sin título, el artista no sube de renglón.
        assertEquals(song(null, "Bad Bunny"), report("music_info" to "\nBad Bunny\n"))
        for (nothing in listOf("", "\n\n", "  \n ", "unknown\nunknown", null, 7)) assertNull("$nothing", report("music_info" to nothing))
    }

    @Test
    fun report394FA2_otherNoticesOfTheSameActionSayNothing() {
        assertNull(report("bt_state" to 1))
        assertNull(report("music_id3_play_time" to 30))
        assertNull(report("phone_mac" to "x", "connect_state" to 1, "phone_number" to "", "connect_avstate" to 1))
    }

    @Test
    fun report394FA2_stateSaysPlayingOrPaused() {
        assertEquals(BroadcastMeta(null, null, true, null, true), state(16))
        assertEquals(BroadcastMeta(null, null, false, null, true), state(17))
        for (other in listOf(0, 1, 3, 15, 18, "16", null)) assertNull("$other", state(other))
        // Canción y estado llegan en avisos aparte: se juntan.
        assertEquals(BroadcastMeta("Ojitos", "BB", false, null, true), report("music_info" to "Ojitos\nBB\nX")!!.over(state(17)))
    }

    @Test
    fun report394FA2_phoneIsConnectedForMusicFromOneUp() {
        fun connected(v: Any?) = MicrontekBluetooth.connected(mapOf("connect_avstate" to v))
        assertEquals(false, connected(0))
        assertEquals(true, connected(1))
        assertEquals(true, connected(3))
        assertNull(connected(null))
        // El de las llamadas no cuenta.
        assertNull(MicrontekBluetooth.connected(mapOf("connect_state" to 1)))
    }

    @Test
    fun report394FA2_commandsKeepTheirNotices() {
        assertEquals("com.microntek.widget.btplaypause", MicrontekBluetoothLink.action(Command.PLAY))
        assertEquals("com.microntek.widget.btplaypause", MicrontekBluetoothLink.action(Command.PAUSE))
        assertEquals("com.microntek.widget.btprev", MicrontekBluetoothLink.action(Command.PREVIOUS))
        // Sin `bt`: así es el de la pantalla.
        assertEquals("com.microntek.widget.next", MicrontekBluetoothLink.action(Command.NEXT))
    }

    @Test
    fun report394FA2_playAndPauseToggleSoTheyGoOnlyIfNeeded() {
        fun goes(command: Command, playing: Boolean?, held: Long? = null) = MicrontekBluetoothLink.commandGoes(command, playing, held)
        assertTrue(goes(Command.PLAY, null) && goes(Command.PLAY, false))
        assertFalse(goes(Command.PLAY, true))
        assertTrue(goes(Command.PAUSE, null) && goes(Command.PAUSE, true))
        assertFalse(goes(Command.PAUSE, false))
        // La persona insiste: quizá el estado era viejo.
        assertTrue(goes(Command.PLAY, true, held = 2_000) && goes(Command.PAUSE, false, held = 2_000))
        assertFalse(goes(Command.PLAY, true, held = NwdBluetoothLink.INSIST_MS))
        assertTrue(goes(Command.NEXT, true) && goes(Command.PREVIOUS, false))
    }

    @Test
    fun report394FA2_factoryAppOpensOnItsMusicScreen() {
        assertEquals("com.microntek.btmusic.MainActivity", bluetoothScreenOf("com.microntek.btmusic"))
        assertEquals("com.microntek.bluetooth.BtMusicActivity", bluetoothScreenOf("com.microntek.bluetooth"))
        assertNull(bluetoothScreenOf("com.microntek.bt"))
    }
}
