package com.irvingguerra.litedash.feature.player

import android.content.SharedPreferences
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Los cambios de comportamiento aprobados de la auditoría 1.15.7 (la prueba lleva su id). */
class Audit1157PlayerTest {
    // —— 09-A3: la carpeta elegida gana si trae música ——

    private val music = mapOf("usb" to listOf("a.mp3"), "folder" to listOf("b.mp3"))
    private fun find(folder: String?, vararg drives: String) = Library.firstWithMusic(folder, drives.toList()) { music[it].orEmpty() }?.first

    @Test
    fun audit09A3_chosenFolderBeatsTheDrives() {
        assertEquals("folder", find("folder", "usb"))
        assertEquals("folder", find("folder"))
    }

    @Test
    fun audit09A3_emptyOrMissingFolderFallsBackToTheDrives() {
        assertEquals("usb", find("empty", "usb"))
        assertEquals("usb", find(null, "bare", "usb"))
        assertNull(find("empty", "bare"))
    }

    // —— 09-A5: tres cortes en un viaje no son una estación caída ——

    @Test
    fun audit09A5_soundingThirtySecondsStartsTheCountAgain() {
        assertEquals(1, retryAfterCut(retry = 2, soundedMs = 30_000))
        assertEquals(1, retryAfterCut(retry = 1, soundedMs = 3_600_000))
        assertNull(retryAfterCut(retry = 2, soundedMs = 29_999))
    }

    @Test
    fun audit09A5_deadStationStillGivesUp() {
        assertNull(retryAfterCut(retry = 0, soundedMs = null))
        assertEquals(1, retryAfterCut(retry = 0, soundedMs = 5_000))
        assertEquals(2, retryAfterCut(retry = 1, soundedMs = null))
        assertNull(retryAfterCut(retry = 2, soundedMs = null))
    }

    // —— 09-A6: una llamada mientras la radio conecta ——

    @Test
    fun audit09A6_callWhileTheRadioLoadsResumesIt() {
        val radio = PlayerState.IDLE.copy(source = PlayerSource.RADIO)
        assertTrue(resumesAfterFocus(radio.copy(buffering = true)))
        assertTrue(resumesAfterFocus(radio.copy(playing = true)))
        assertFalse(resumesAfterFocus(radio))
        // Archivos, como siempre: solo lo que ya sonaba.
        val files = PlayerState.IDLE.copy(source = PlayerSource.USB)
        assertTrue(resumesAfterFocus(files.copy(playing = true)))
        assertFalse(resumesAfterFocus(files.copy(buffering = true)))
    }

    // —— 09-A8: tras reiniciar, la última que sonó ——

    @Test
    fun audit09A8_stationReachedWithNextIsTheOneThatComesBack() {
        fun station(id: String) = Station(id, "FM $id", "https://x/$id", null, "", "", "", "MP3", 0, null, null)
        val store = PlayerStore(memoryPrefs())
        store.rememberLast(PlayerSource.RADIO, station("picked"))
        store.rememberLast(PlayerSource.RADIO, station("next"))
        assertEquals("next", store.lastStation()?.id)
        assertEquals("radio:next", store.last(PlayerSource.RADIO))
    }

    /** Preferencias en memoria: solo textos, lo que usa esta prueba. */
    private fun memoryPrefs(): SharedPreferences {
        val map = HashMap<String, String?>()
        val loader = javaClass.classLoader
        val editor = Proxy.newProxyInstance(loader, arrayOf(SharedPreferences.Editor::class.java)) { self, method, args ->
            if (method.name == "putString") map[args[0] as String] = args[1] as String?
            if (method.name == "apply") null else self
        } as SharedPreferences.Editor
        return Proxy.newProxyInstance(loader, arrayOf(SharedPreferences::class.java)) { _, method, args ->
            when (method.name) {
                "edit" -> editor
                "getString" -> map[args[0] as String] ?: args[1]
                else -> error(method.name)
            }
        } as SharedPreferences
    }
}
