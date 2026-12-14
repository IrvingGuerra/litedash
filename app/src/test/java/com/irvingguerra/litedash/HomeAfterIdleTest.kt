package com.irvingguerra.litedash

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeAfterIdleTest {
    // Reporte 2B67D7: tras unos minutos sin tocar, el cajón y Ajustes regresan solos al inicio.
    @Test
    fun report2B67D7_drawerAndSettingsGoBackHome() {
        for (panel in listOf(Panel.Drawer, Panel.Settings, Panel.AppsSettings, Panel.Workshop, Panel.Report, Panel.PhoneSettings)) {
            assertTrue(panel.toString(), returnsHomeWhenIdle(2, panel, editing = false, keyboard = false))
        }
    }

    // Con «Nunca» (de fábrica) no corre nada.
    @Test
    fun report2B67D7_neverMeansNever() {
        assertFalse(returnsHomeWhenIdle(0, Panel.Drawer, editing = false, keyboard = false))
        assertFalse(returnsHomeWhenIdle(0, Panel.Settings, editing = false, keyboard = false))
    }

    // Ni acomodando, ni escribiendo, ni a medio elegir app, widget o sus opciones, ni ya en el inicio.
    @Test
    fun report2B67D7_neverInterruptsWork() {
        assertFalse(returnsHomeWhenIdle(1, Panel.Settings, editing = true, keyboard = false))
        assertFalse(returnsHomeWhenIdle(1, Panel.Drawer, editing = false, keyboard = true))
        val busy = listOf(
            null, Panel.AddTile, Panel.Templates, Panel.Designs, Panel.Wallpaper, Panel.BarSettings,
            Panel.PickApp(null), Panel.PickWidget(null), Panel.PickGauge("g"), Panel.CustomizeWidget("w"),
            Panel.CustomizeGauge("g"), Panel.CustomizeImage("i"), Panel.CustomizeMap("m"), Panel.CustomizeCar("c"),
        )
        for (panel in busy) assertFalse(panel.toString(), returnsHomeWhenIdle(5, panel, editing = false, keyboard = false))
    }
}
