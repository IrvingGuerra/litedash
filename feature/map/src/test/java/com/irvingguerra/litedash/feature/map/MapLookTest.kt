package com.irvingguerra.litedash.feature.map

import org.junit.Assert.assertEquals
import org.junit.Test

class MapLookTest {
    @Test
    fun defaultsAreNotWritten() {
        assertEquals("", MapLook().encode())
        assertEquals(MapLook(), MapLook.parse(""))
        // Lo desconocido (de una versión futura) se ignora.
        assertEquals(MapLook(), MapLook.parse("view=globe;other=1"))
    }

    @Test
    fun roundTrip() {
        val look = MapLook(MapOrientation.HEADING, MapZoom.MID, MapStyle.DARK)
        assertEquals(look, MapLook.parse(look.encode()))
        assertEquals(16, MapZoom.MID.level)
        // La clave vieja `tilted` (antes de la 1.4.157) se lee como plano; el 3D de hoy se guarda como `tilt`.
        assertEquals(MapLook(), MapLook.parse("view=tilted"))
        assertEquals(true, MapLook(style = MapStyle.THEME).dark(themeDark = true))
        assertEquals(false, MapLook(style = MapStyle.LIGHT).dark(themeDark = true))
        // El mapa «Completo» ya no existe (después de la 1.5.15): lo guardado con él se lee como el minimalista, con lo demás igual.
        assertEquals(MapLook(), MapLook.parse("detail=minimal"))
        assertEquals(MapLook(zoom = MapZoom.FAR), MapLook.parse("detail=full;zoom=far"))
    }

    @Test
    fun paletteRoundTrip() {
        val look = MapLook(palette = MapPalettes.CUSTOM, custom = 0x1F4FD8, flow = false)
        assertEquals("palette=custom;color=1f4fd8;flow=off", look.encode())
        assertEquals(look, MapLook.parse(look.encode()))
        // De fábrica: la paleta nueva, sin color y con la ruta animada.
        assertEquals(MapPalette.NIGHT, MapLook().colors(themeDark = true, interfaceColor = 0x7A3FE0))
        assertEquals(MapPalette.DAY, MapLook(style = MapStyle.LIGHT).colors(themeDark = true, interfaceColor = null))
        // Propio sin color guardado (no debería pasar): la de fábrica. Un color raro se ignora.
        assertEquals(MapPalette.DAY, MapLook(palette = MapPalettes.CUSTOM).colors(themeDark = false, interfaceColor = null))
        assertEquals(null, MapLook.parse("palette=custom;color=zz").custom)
    }

    @Test
    fun the3dViewIsSavedAndReadBack() {
        val look = MapLook(orientation = MapOrientation.HEADING, tilted = true)
        assertEquals("orientation=heading;view=tilt", look.encode())
        assertEquals(look, MapLook.parse(look.encode()))
        // De fábrica plano: lo guardado antes de la 1.7 no cambia.
        assertEquals(false, MapLook.parse("orientation=heading").tilted)
        assertEquals("", MapLook().encode())
    }

    @Test
    fun yourCarIsSavedAndReadBack() {
        val look = MapLook(car = true)
        assertEquals("you=car", look.encode())
        assertEquals(look, MapLook.parse(look.encode()))
        // De fábrica la flecha: lo guardado antes de la 1.7 no cambia.
        assertEquals(false, MapLook.parse("orientation=heading;view=tilt").car)
    }

    /** D#147: el tamaño de tu auto se guarda y se lee; Grande (lo de siempre) no se escribe. */
    @Test
    fun discussion147_carSizeIsSavedAndReadBack() {
        assertEquals("you=car", MapLook(car = true, carSize = CarSize.LARGE).encode())
        assertEquals("you=car;carsize=small", MapLook(car = true, carSize = CarSize.SMALL).encode())
        assertEquals(CarSize.MEDIUM, MapLook.parse("you=car;carsize=medium").carSize)
        assertEquals(CarSize.LARGE, MapLook.parse("you=car;carsize=raro").carSize)
    }

    /** #70: «Zoom al guiar» se guarda y se lee; Cerca (lo de siempre) no se escribe. */
    @Test
    fun issue70_guideZoomIsSavedAndReadBack() {
        assertEquals("", MapLook(guideZoom = GuideZoom.NEAR).encode())
        assertEquals("guide=far", MapLook(guideZoom = GuideZoom.FAR).encode())
        assertEquals(GuideZoom.MID, MapLook.parse("you=car;guide=mid").guideZoom)
        assertEquals(GuideZoom.NEAR, MapLook.parse("guide=raro").guideZoom)
    }

    @Test
    fun crossStreetsAreOffByDefaultAndSavedWhenOn() {
        assertEquals("", MapLook().encode())
        assertEquals("cross=on", MapLook(cross = true).encode())
        assertEquals(true, MapLook.parse("you=car;cross=on").cross)
        assertEquals(false, MapLook.parse("cross=raro").cross)
    }
}
