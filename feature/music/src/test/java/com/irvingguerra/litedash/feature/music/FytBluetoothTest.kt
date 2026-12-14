package com.irvingguerra.litedash.feature.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Lo que dicen las apps FYT (módulo Bluetooth de `com.syu.ms` y los avisos al launcher) leído como [BroadcastMeta]. */
class FytBluetoothTest {
    private val BT = HeadUnit.FYT_BLUETOOTH

    @Test
    fun moduleNoticesBecomeBluetoothMeta() {
        assertEquals(BroadcastMeta("Ojitos", null, null, BT, true), BluetoothFytMeta.fromModule(BluetoothFytMeta.TITLE, null, " Ojitos "))
        assertEquals(BroadcastMeta(null, "BB", null, BT, true), BluetoothFytMeta.fromModule(BluetoothFytMeta.ARTIST, null, "BB"))
        assertEquals(true, BluetoothFytMeta.fromModule(BluetoothFytMeta.STATE, 1, null)?.playing)
        assertEquals(false, BluetoothFytMeta.fromModule(BluetoothFytMeta.STATE, 2, null)?.playing)
        // Sin celular no suena; conectado (2) no dice nada de la canción.
        assertEquals(false, BluetoothFytMeta.fromModule(BluetoothFytMeta.A2DP, 0, null)?.playing)
        assertNull(BluetoothFytMeta.fromModule(BluetoothFytMeta.A2DP, 2, null))
        assertNull(BluetoothFytMeta.fromModule(26, null, "Álbum"))
        assertNull(BluetoothFytMeta.fromModule(BluetoothFytMeta.STATE, null, null))
    }

    @Test
    fun titleAndArtistArriveApartAndAreJoined() {
        val title = BluetoothFytMeta.fromModule(BluetoothFytMeta.TITLE, null, "Ojitos")!!
        val artist = BluetoothFytMeta.fromModule(BluetoothFytMeta.ARTIST, null, "BB")!!.over(title)
        val playing = BluetoothFytMeta.fromModule(BluetoothFytMeta.STATE, 1, null)!!.over(artist)
        assertEquals(BroadcastMeta("Ojitos", "BB", true, BT, true), playing)
    }

    /** Lo que mostraría la música tras estos avisos del módulo, pasados por [FytSong] y juntados con [BroadcastMeta.over]. */
    private fun shown(song: FytSong, vararg notices: Pair<Int, String>): BroadcastMeta? =
        notices.fold(null as BroadcastMeta?) { prev, (what, text) ->
            song.join(what, BluetoothFytMeta.fromModule(what, null, text)!!).over(prev)
        }

    // Auditoría 1.12.1 (bloque 08, A3): con el artista antes que el título, el artista de la canción nueva se perdía.
    @Test
    fun artistBeforeTitleKeepsTheNewArtist() {
        val t = BluetoothFytMeta.TITLE
        val a = BluetoothFytMeta.ARTIST
        assertEquals(BroadcastMeta("Ojitos", "BB", null, BT, true), shown(FytSong(), t to "Ojitos", a to "BB"))
        // Canción nueva, el artista primero.
        assertEquals(BroadcastMeta("Luna", "Zoé", null, BT, true), shown(FytSong(), t to "Ojitos", a to "BB", a to "Zoé", t to "Luna"))
    }

    @Test
    fun titleFirstStillDropsTheOldArtist() {
        val song = FytSong()
        val t = BluetoothFytMeta.TITLE
        val a = BluetoothFytMeta.ARTIST
        // Canción nueva con el título primero: mientras llega su artista no se queda el de la anterior.
        assertEquals(BroadcastMeta("Luna", null, null, BT, true), shown(song, t to "Ojitos", a to "BB", t to "Luna"))
        val other = FytSong()
        assertEquals(BroadcastMeta("Luna", "Zoé", null, BT, true), shown(other, t to "Ojitos", a to "BB", t to "Luna", a to "Zoé"))
    }

    @Test
    fun onConnectEitherOrderWorks() {
        val t = BluetoothFytMeta.TITLE
        val a = BluetoothFytMeta.ARTIST
        assertEquals(BroadcastMeta("Ojitos", "BB", null, BT, true), shown(FytSong(), a to "BB", t to "Ojitos"))
        // Al cerrar se olvida: al volver, lo que conteste el módulo.
        val song = FytSong()
        shown(song, t to "Ojitos", a to "BB")
        song.reset()
        assertEquals(BroadcastMeta("Luna", "Zoé", null, BT, true), shown(song, a to "Zoé", t to "Luna"))
    }

    @Test
    fun launcherNotices() {
        assertEquals(
            BroadcastMeta("Ojitos", "BB", true, BT, true),
            BluetoothFytMeta.fromLauncher(BluetoothFytMeta.LAUNCHER_BLUETOOTH, mapOf("btav" to "Ojitos", "btav_art" to "BB", "btav_playpause" to "1")),
        )
        assertEquals(false, BluetoothFytMeta.fromLauncher(BluetoothFytMeta.LAUNCHER_BLUETOOTH, mapOf("btav_playpause" to "0"))?.playing)
        assertEquals(
            BroadcastMeta("Canción USB", "Artista", true, BluetoothFytMeta.USB_MUSIC, false),
            BluetoothFytMeta.fromLauncher(BluetoothFytMeta.LAUNCHER_MUSIC, mapOf("title" to "Canción USB", "play_artist" to "Artista", "play_state" to true)),
        )
        // Solo tiempos (o una acción ajena): nada que mostrar.
        assertNull(BluetoothFytMeta.fromLauncher(BluetoothFytMeta.LAUNCHER_BLUETOOTH, mapOf("btav_curtime" to "1000")))
        assertNull(BluetoothFytMeta.fromLauncher("otra.accion", mapOf("title" to "x")))
    }
}
