package com.irvingguerra.litedash

import com.irvingguerra.litedash.feature.dashboard.TileTypes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetFlagsTest {
    @Test
    fun flagsDefaultOnAndOnlyOffIsWritten() {
        // Sin nada guardado, todo de fábrica (prendido): los acomodos de antes se ven igual.
        assertTrue(WidgetFlags.on("", WidgetFlags.DATE))
        val off = WidgetFlags.set("", WidgetFlags.DATE, false)
        assertEquals("date=off", off)
        assertFalse(WidgetFlags.on(off, WidgetFlags.DATE))
        // Una opción no toca a las otras, y prender de nuevo borra la marca (no escribe "=on").
        val both = WidgetFlags.set(off, WidgetFlags.WEATHER, false)
        assertTrue(WidgetFlags.on(both, WidgetFlags.GREETING))
        assertEquals("weather=off", WidgetFlags.set(both, WidgetFlags.DATE, true))
        // Una clave que empieza igual que otra no la confunde.
        assertTrue(WidgetFlags.on("days=off", WidgetFlags.DATE))
    }

    @Test
    fun optionsKeepTheirValue() {
        val thick = WidgetFlags.put("", WidgetFlags.BAR, WidgetFlags.BAR_THICK)
        assertEquals("bar=thick", thick)
        assertEquals(WidgetFlags.BAR_THICK, WidgetFlags.value(thick, WidgetFlags.BAR))
        assertEquals("bar=thin", WidgetFlags.put(thick, WidgetFlags.BAR, WidgetFlags.BAR_THIN))
        assertEquals("bar=thin;number=start", WidgetFlags.put("bar=thin", WidgetFlags.NUMBER, WidgetFlags.NUMBER_START))
        // Las opciones no se confunden con claves que empiezan igual, ni con la app del principio.
        assertNull(WidgetFlags.value("bars=thick", WidgetFlags.BAR))
        assertEquals(WidgetFlags.NUMBER_END, WidgetFlags.value("com.app;number=end", WidgetFlags.NUMBER))
    }

    @Test
    fun appKeyLivesBeforeTheOptions() {
        assertEquals("com.app", appKeyOf("com.app;name=off"))
        assertNull(appKeyOf("name=off"))
        assertNull(appKeyOf(""))
        // Cambiar la app conserva las opciones; quitarla deja solo las opciones.
        assertEquals("com.other;name=off", withAppKey("com.app;name=off", "com.other"))
        assertEquals("name=off", withAppKey("com.app;name=off", null))
        assertEquals("com.app", withAppKey("", "com.app"))
        // Las opciones se siguen leyendo con la app al principio.
        assertFalse(WidgetFlags.on("com.app;name=off", WidgetFlags.NAME))
    }

    /** D#119: el auto 3D sin tarjeta de fábrica; prenderla no pisa la presión de las llantas de la pieza. */
    @Test
    fun d119_carCardIsOffByDefaultAndKeepsTires() {
        assertFalse(WidgetFlags.carCard(""))
        assertFalse(WidgetFlags.carCard("tires=on"))
        val on = WidgetFlags.put("tires=on", WidgetFlags.CARD, WidgetFlags.CARD_ON)
        assertTrue(WidgetFlags.carCard(on))
        assertEquals(true, TileTires.parse(on))
        // Cambiar las llantas conserva la tarjeta, y apagarla no deja nada escrito.
        val tires = WidgetFlags.put(on, TileTires.NAME, TileTires.value(false))
        assertTrue(WidgetFlags.carCard(tires))
        assertEquals(false, TileTires.parse(tires))
        assertEquals("", WidgetFlags.put("card=on", WidgetFlags.CARD, null))
    }

    @Test
    fun audit03A2_theCarSeenFromAboveHasNoTirePressureAndKeepsWhatWasSaved() {
        val saved = WidgetFlags.put("", TileTires.NAME, TileTires.value(false))
        assertTrue(WidgetFlags.carriesTires(TileTypes.CAR, saved))
        val top = WidgetFlags.put(saved, WidgetFlags.VIEW, WidgetFlags.VIEW_TOP)
        assertFalse(WidgetFlags.carriesTires(TileTypes.CAR, top))
        // Al regresar al 3D sigue lo que se había elegido.
        val back = WidgetFlags.put(top, WidgetFlags.VIEW, null)
        assertTrue(WidgetFlags.carriesTires(TileTypes.CAR, back))
        assertEquals(false, TileTires.parse(back))
        // Los demás widgets no tienen esa vista.
        assertTrue(WidgetFlags.carriesTires(TileTypes.ROAD, top))
    }
}
