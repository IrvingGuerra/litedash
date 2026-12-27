package com.irvingguerra.litedash.feature.music

import org.junit.Assert.assertEquals
import org.junit.Test

/** Órdenes al servicio de Bluetooth NWD (`com.bt.BTFeature`, código 23). */
class NwdBluetoothLinkTest {
    @Test
    fun musicCommandsKeepTheirNumbers() {
        assertEquals(0, NwdBluetoothLink.musicCode(Command.PLAY))
        assertEquals(1, NwdBluetoothLink.musicCode(Command.PAUSE))
        assertEquals(2, NwdBluetoothLink.musicCode(Command.NEXT))
        assertEquals(3, NwdBluetoothLink.musicCode(Command.PREVIOUS))
    }

    @Test
    fun onlyNwdGetsItsSoundRecipeAndItGoesFirst() {
        assertEquals(listOf(Recipes.NWD_APP_BT, Recipes.PLAIN, Recipes.OPEN_FACTORY), HeadUnit.NWD.bluetoothRecipes)
        for (family in HeadUnit.entries - HeadUnit.NWD) assertEquals(family.name, false, Recipes.NWD_APP_BT in family.bluetoothRecipes)
    }

    /** Su «play» alterna: con el celular ya sonando lo pausaba y luego se preguntaba «¿Se escucha?». */
    @Test
    fun reportsA3C776andAF35B0_playNeverPausesAPhoneThatIsAlreadyPlaying() {
        assertEquals(false, NwdBluetoothLink.playGoes(playing = true, before = null, heldMs = null))
        assertEquals(false, NwdBluetoothLink.playGoes(playing = true, before = Command.NEXT, heldMs = null))
        // En pausa, o si el servicio no sabe contestar: como siempre.
        assertEquals(true, NwdBluetoothLink.playGoes(playing = false, before = null, heldMs = null))
        assertEquals(true, NwdBluetoothLink.playGoes(playing = null, before = null, heldMs = null))
    }

    @Test
    fun aWrongAnswerNeverLeavesPlayDead() {
        // Lo acabamos de pausar: el servicio puede tardar en enterarse.
        assertEquals(true, NwdBluetoothLink.playGoes(playing = true, before = Command.PAUSE, heldMs = null))
        // La persona insiste.
        assertEquals(true, NwdBluetoothLink.playGoes(playing = true, before = Command.PLAY, heldMs = 3_000))
        assertEquals(false, NwdBluetoothLink.playGoes(playing = true, before = Command.PLAY, heldMs = NwdBluetoothLink.INSIST_MS))
    }
}
