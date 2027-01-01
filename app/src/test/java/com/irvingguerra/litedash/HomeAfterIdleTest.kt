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

    // Auditoría 1.12.1 (15-A1): Taller (sensores, gráficas, 0–100) y Llantas se dejan abiertos mirando, sin tocar.
    @Test
    fun report2B67D7_notInWorkshopOrTires() {
        // Da igual cómo se abrió: desde el menú de Ajustes o desde su widget, cuenta la sección que se ve.
        for (panel in listOf(Panel.Settings, Panel.Workshop, Panel.TiresSettings)) {
            assertFalse(returnsHomeWhenIdle(1, panel, editing = false, keyboard = false, section = SettingsSection.WORKSHOP))
            assertFalse(returnsHomeWhenIdle(1, panel, editing = false, keyboard = false, section = SettingsSection.TIRES))
        }
        // Y al cambiar del Taller a otra sección, vuelve a contar.
        assertTrue(returnsHomeWhenIdle(1, Panel.Workshop, editing = false, keyboard = false, section = SettingsSection.APPS))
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
            Panel.PickApp(null), Panel.PickScreen(), Panel.PickWidget(null), Panel.PickGauge("g"), Panel.CustomizeWidget("w"),
            Panel.CustomizeGauge("g"), Panel.CustomizeImage("i"), Panel.CustomizeMap("m"), Panel.CustomizeCar("c"),
        )
        for (panel in busy) assertFalse(panel.toString(), returnsHomeWhenIdle(5, panel, editing = false, keyboard = false))
    }

    // Auditoría 1.12.1 (A1): con otra pantalla encima (el selector de fotos, guardar un archivo, un permiso) no cuenta,
    // así no se cierra Ajustes ni se pierde lo elegido; al volver al frente, cuenta otra vez.
    @Test
    fun report2B67D7_notWhileInBackground() {
        assertFalse(returnsHomeWhenIdle(1, Panel.Settings, editing = false, keyboard = false, inFront = false))
        assertFalse(returnsHomeWhenIdle(1, Panel.Drawer, editing = false, keyboard = false, inFront = false))
        assertTrue(returnsHomeWhenIdle(1, Panel.Settings, editing = false, keyboard = false, inFront = true))
    }

    // Auditoría 1.12.1 (A3): con una confirmación abierta encima de Ajustes no cuenta (sus toques no llegan al inicio).
    @Test
    fun report2B67D7_notWhileAlertOpen() {
        assertFalse(returnsHomeWhenIdle(1, Panel.Settings, editing = false, keyboard = false, inFront = true, alert = true))
        assertTrue(returnsHomeWhenIdle(1, Panel.Settings, editing = false, keyboard = false, inFront = true, alert = false))
    }
}
