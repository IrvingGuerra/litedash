package com.irvingguerra.litedash.feature.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FactoryRadioTest {
    // #58 (8227L): `com.ts.MainUI` trae radio y Bluetooth y en el cajón solo pone el Bluetooth; «play» en Radio abría esa.
    @Test
    fun issue58_tsMainUiOpensItsRadioScreen() {
        assertEquals("com.ts.main.radio.RadioMainActivity", radioScreenOf("com.ts.MainUI"))
        // Solo esa familia: las demás radios se abren como siempre.
        for (other in listOf("com.ts.radio", "com.android.fmradio", "com.hcn.autoradio", "com.ts.bt")) assertNull(radioScreenOf(other))
    }

    // #58 y #81 (reporte 2DF5C6): `com.ts.MainUI` se llama como el Bluetooth y la adivinanza por nombre no la ve; la pieza
    // Radio se quedaba sin app (la gente instalaba un atajo de otra tienda). Se reconoce por su pantalla de radio.
    @Test
    fun issue58_issue81_tsMainUiIsGuessedAsTheRadioByItsScreen() {
        assertEquals("com.ts.MainUI", radioScreenApp { pkg, screen -> pkg == "com.ts.MainUI" && screen == "com.ts.main.radio.RadioMainActivity" })
        // Sin la pantalla, o que no se pueda abrir desde fuera: ninguna (no se adivina nada).
        assertNull(radioScreenApp { _, _ -> false })
    }

    // Reporte 5D6B0F (TopWay A133): `com.tw.radio` no trae receptor del botón de play y nadie la enlazaba; la pieza Radio
    // se quedaba sin app y el Bluetooth le quitaba el audio a la FM. Se enlaza sola, solo en pantallas con el enlace TopWay.
    @Test
    fun report5D6B0F_topWayRadioIsLinkedWithoutAPlayReceiver() {
        assertEquals("com.tw.radio", topWayRadioApp(link = true, system = setOf("com.tw.radio", "com.tw.bt")))
        // Sin el enlace (otra marca con una app del mismo nombre) o sin la app: nada.
        assertNull(topWayRadioApp(link = false, system = setOf("com.tw.radio")))
        assertNull(topWayRadioApp(link = true, system = setOf("com.tw.bt", "com.android.fmradio")))
    }

    // Reporte 5D6B0F: si Android no contesta qué apps hay, la búsqueda no se da por hecha (la radio se quedaba sin enlazar
    // para siempre).
    @Test
    fun report5D6B0F_aFailedQueryIsTriedAgain() {
        assertEquals(false, topWayGuessDone(link = true, system = emptySet()))
        assertEquals(true, topWayGuessDone(link = true, system = setOf("com.android.settings")))
        assertEquals(true, topWayGuessDone(link = false, system = emptySet()))
    }

    // Las radios de fábrica de otras familias: solo con la señal de su familia y si son una app del sistema con pantalla.
    private fun linksOnlyInItsFamily(family: FamilyRadio, signal: String, radio: String) {
        assertEquals(signal, family.signal)
        assertEquals(radio, familyRadioApp(family, present = true, system = setOf(radio, "com.android.settings")))
        // Sin la señal de la familia (otra marca con una app del mismo nombre): nada.
        assertNull(familyRadioApp(family, present = false, system = setOf(radio)))
        // La radio la instaló el usuario o no tiene pantalla: no está entre las del sistema que se abren.
        assertNull(familyRadioApp(family, present = true, system = setOf("com.android.settings", "com.android.fmradio")))
    }

    // Reporte 71B2B2 (NWD): `com.nwd.radio` no trae receptor del botón de play; unas 40 pantallas la enlazaron a mano.
    @Test
    fun report71B2B2_nwdRadioIsLinkedWithoutAPlayReceiver() = linksOnlyInItsFamily(FamilyRadio.NWD, "com.nwd.kernel", "com.nwd.radio")

    // Reporte 17CF2A (HCN, Brasil): tiene receptor, pero ni `autoradio` ni «Rádio» son la palabra «radio».
    @Test
    fun report17CF2A_hcnRadioIsLinkedWhateverItsNameSays() = linksOnlyInItsFamily(FamilyRadio.HCN, "com.hcn.autoradio", "com.hcn.autoradio")

    // Reporte 916506 (Jancar, 8227L).
    @Test
    fun report916506_jancarRadioIsLinkedWithoutAPlayReceiver() = linksOnlyInItsFamily(FamilyRadio.JANCAR, "com.jancar.bluetooth", "com.jancar.radio")

    // Reporte AC04AE (FYT, uis8581a).
    @Test
    fun reportAC04AE_fytRadioIsLinkedWithoutAPlayReceiver() = linksOnlyInItsFamily(FamilyRadio.FYT, "com.syu.ms", "com.syu.radio")

    @Test
    fun report71B2B2_eachFamilyIsSearchedOnlyOnce() {
        val store = MemoryPrefs()
        assertEquals(FamilyRadio.entries.toList(), FamilyRadio.pending(store))
        store.edit().putBoolean("nwd_radio_guessed", true).apply()
        assertEquals(listOf(FamilyRadio.HCN, FamilyRadio.JANCAR, FamilyRadio.FYT), FamilyRadio.pending(store))
        for (family in FamilyRadio.entries) store.edit().putBoolean(family.key, true).apply()
        assertEquals(emptyList<FamilyRadio>(), FamilyRadio.pending(store))
    }

    @Test
    fun audit01A6_theBrandRadioIsSearchedBeforeGuessingByName() {
        val store = MemoryPrefs()
        assertEquals(listOf(RadioGuess.FAMILY, RadioGuess.TOPWAY, RadioGuess.SCREEN, RadioGuess.NAME), RadioGuess.pending(store))
        // Las que ya se hicieron no se repiten y el orden de las demás no cambia.
        store.edit().putBoolean(KEY_TOPWAY_RADIO_GUESSED, true).apply()
        assertEquals(listOf(RadioGuess.FAMILY, RadioGuess.SCREEN, RadioGuess.NAME), RadioGuess.pending(store))
        for (family in FamilyRadio.entries) store.edit().putBoolean(family.key, true).apply()
        assertEquals(listOf(RadioGuess.SCREEN, RadioGuess.NAME), RadioGuess.pending(store))
        for (key in listOf(KEY_RADIO_SCREEN_GUESSED, KEY_SOURCES_GUESSED)) store.edit().putBoolean(key, true).apply()
        assertEquals(emptyList<RadioGuess>(), RadioGuess.pending(store))
    }

    @Test
    fun report71B2B2_aLinkedRadioIsNeverReplaced() {
        assertEquals("com.nwd.radio", radioToLink("com.nwd.radio", linked = false))
        assertNull(radioToLink("com.nwd.radio", linked = true))
        assertNull(radioToLink(null, linked = false))
    }

    @Test
    fun fmInHundredths() = assertEquals("FM 91.1", stationText(am = false, frequency = 9110))

    @Test
    fun fmHighFrequency() = assertEquals("FM 104.5", stationText(am = false, frequency = 10450))

    // NWD: FM en decenas de kHz (9810 = 98.1), igual que las centésimas de MHz de TopWay.
    @Test
    fun nwdFmInTensOfKhz() = assertEquals("FM 98.1", stationText(am = false, frequency = 9810))

    @Test
    fun amInKhz() = assertEquals("AM 1220", stationText(am = true, frequency = 1220))

    @Test
    fun nothingWithoutFrequency() = assertNull(stationText(am = false, frequency = 0))

    // HCN: según el firmware, kHz (87500) o decenas de kHz (8750); AM en kHz. Lo demás (banda 0–3, IsAS 0/1) no es frecuencia.
    @Test
    fun hcnFrequencies() {
        assertEquals("FM 87.5", HcnRadio.hcnFrequency(87_500)?.let { (am, f) -> stationText(am, f) })
        assertEquals("FM 107.9", HcnRadio.hcnFrequency(10_790)?.let { (am, f) -> stationText(am, f) })
        assertEquals("AM 1220", HcnRadio.hcnFrequency(1_220)?.let { (am, f) -> stationText(am, f) })
        for (notFrequency in listOf(0, 1, 3, -1, 200_000)) assertNull(HcnRadio.hcnFrequency(notFrequency))
    }

    // HCN: el contrato se distingue SOLO leyendo: la 19 es la frecuencia en el de 31; en el de 25 es IsAS (0/1) y la
    // frecuencia es la 18 (que en el de 31 es la banda 0–3).
    private fun contract(tries: Int = 1, pauses: IntArray = IntArray(1), reads: (attempt: Int, code: Int) -> Int?): Int {
        var attempt = 0
        return HcnRadio.contractOf(tries, { attempt++; pauses[0]++ }) { code -> reads(attempt, code) }
    }

    @Test
    fun hcnContractOf31() = assertEquals(31, contract { _, code -> mapOf(19 to 87_500, 18 to 2)[code] })

    @Test
    fun hcnContractOf25() = assertEquals(25, contract { _, code -> mapOf(19 to 1, 18 to 9_810)[code] })

    @Test
    fun hcnUnknownContract() {
        // Sin frecuencia creíble, o la pantalla no tiene esas llamadas: ninguno (el perfil se cierra).
        assertEquals(0, contract { _, code -> mapOf(19 to 0, 18 to 3)[code] })
        assertEquals(0, contract { _, _ -> null })
    }

    @Test
    fun hcnJustCreatedRetries() {
        val pauses = IntArray(1)
        // Recién arrancado aún no sintoniza (0); a la segunda ya da la frecuencia.
        assertEquals(31, contract(tries = 3, pauses = pauses) { attempt, code -> if (attempt == 0) 0 else mapOf(19 to 98_100)[code] })
        assertEquals(1, pauses[0])
        val none = IntArray(1)
        assertEquals(0, contract(tries = 3, pauses = none) { _, _ -> 0 })
        assertEquals(2, none[0])
    }

    /** #17: el reporte dice cómo se podría callar la HCN, sin llamar nada; solo métodos de silencio con parámetros. */
    @Test
    fun issue17_hcnReportListsOnlyMuteMethods() {
        val methods = listOf(
            "setMute" to listOf("boolean"),
            "getMute" to emptyList(),
            "setVolume" to listOf("int"),
            "setChannelMute" to listOf("int", "boolean"),
            "setMute" to listOf("boolean"),
            "setSilence" to listOf("int"),
        )
        assertEquals(
            "setChannelMute(int,boolean) setMute(boolean) setSilence(int)",
            HcnRadio.muteMethods(methods),
        )
        assertEquals("", HcnRadio.muteMethods(listOf("toString" to emptyList())))
    }
}
