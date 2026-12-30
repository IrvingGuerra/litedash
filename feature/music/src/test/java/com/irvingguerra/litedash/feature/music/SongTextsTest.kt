package com.irvingguerra.litedash.feature.music

import org.junit.Assert.assertEquals
import org.junit.Test

/** Los textos de relleno de `com.tw.bt` (TopWay) sin canción: «Unavailable» y, al volver de la radio, «Desconocido». */
class SongTextsTest {
    private val none = "" to ""

    @Test
    fun topWayBluetoothPlaceholdersAreNotASong() {
        assertEquals(none, songTexts("com.tw.bt", "Desconocido", "Desconocido"))
        assertEquals(none, songTexts("com.tw.bt", "", "Unavailable"))
        for (word in listOf("Unavailable", "UNKNOWN", " desconocido ", "<unknown>", "  ")) {
            assertEquals(word, none, songTexts("com.tw.bt", word, "Soda Stereo"))
        }
    }

    @Test
    fun topWayRealTitleKeepsItsTitleWithoutPlaceholderArtist() {
        for (word in listOf("Unavailable", " Desconocido", "unknown", "<Unknown>")) {
            assertEquals(word, "De música ligera" to "", songTexts("com.tw.bt", "De música ligera", word))
        }
        assertEquals("De música ligera" to "Soda Stereo", songTexts("com.tw.bt", "De música ligera", "Soda Stereo"))
        // La palabra dentro de un título de verdad no lo borra.
        assertEquals("Lo desconocido" to "", songTexts("com.tw.bt", "Lo desconocido", ""))
    }

    @Test
    fun otherAppsKeepASongCalledUnknown() {
        assertEquals("Unknown" to "Unavailable", songTexts("com.spotify.music", "Unknown", "Unavailable"))
        assertEquals("" to "Desconocido", songTexts("com.android.bluetooth", "", "Desconocido"))
    }
}
