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
}
