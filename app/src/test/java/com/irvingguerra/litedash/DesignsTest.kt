package com.irvingguerra.litedash

import com.irvingguerra.litedash.feature.car.StageColor
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.irvingguerra.litedash.core.ui.CardStyle
import com.irvingguerra.litedash.core.ui.MIN_OPACITY
import com.irvingguerra.litedash.feature.car.CarColors
import com.irvingguerra.litedash.feature.dashboard.DESIGN_TEMPLATES
import com.irvingguerra.litedash.feature.dashboard.Grid
import com.irvingguerra.litedash.feature.dashboard.PageBackground
import com.irvingguerra.litedash.feature.dashboard.PageSnapshot
import com.irvingguerra.litedash.feature.dashboard.Template
import com.irvingguerra.litedash.feature.map.MapLook
import com.irvingguerra.litedash.feature.map.MapOrientation
import com.irvingguerra.litedash.feature.map.MapPalettes
import com.irvingguerra.litedash.feature.map.MapStyle
import com.irvingguerra.litedash.feature.map.MapZoom
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class DesignsTest {
    /** Lo de fábrica de toda la app (lo de una instalación nueva). */
    private val factory = DesignLook(ThemeMode.DARK, null, null, CardStyle.GLASS, MIN_OPACITY, null, BarStyle.FLOATING, CarColors[0].toArgb())

    /** Lo de alguien que ya personalizó todo. */
    private val mine = DesignLook(ThemeMode.LIGHT, 0xFF30D158.toInt(), 0xFF1F4FD8.toInt(), CardStyle.GLASS, 0.8f, "orientation=heading;zoom=mid;flow=off", BarStyle.FULL, 0xFF123456.toInt())

    @Test
    fun designsWithTheirOwnLayoutsAndClassicFirst() {
        assertEquals(
            listOf("classic", "simple", "route", "zenith", "mosaic", "ring", "round", "boardwalk", "cockpit", "horizon"),
            DESIGNS.map { it.id },
        )
        // Los de un solo modo, con el suyo; solo Malecón pone la plataforma del auto.
        assertEquals(listOf("boardwalk" to ThemeMode.DARK), DESIGNS.filter { it.fixedTheme }.map { it.id to it.theme })
        assertEquals(listOf("boardwalk"), DESIGNS.filter { it.stage != null }.map { it.id })
        // Cada uno con su acomodo, en el orden de las plantillas de Diseño (Columna se queda sin Diseño y Bosque solo lo
        // usa el de Navidad, que va aparte: las páginas que ya las tienen se siguen armando con ellas; la de Arena es
        // ahora la de Esmeralda).
        assertEquals(DESIGN_TEMPLATES.filter { t -> DESIGNS.any { it.template == t } }, DESIGNS.map { it.template })
        assertEquals(
            listOf(Template.DESIGN_COLUMN, Template.DESIGN_FOREST),
            DESIGN_TEMPLATES.filter { t -> (DESIGNS + RETIRED_DESIGNS).none { it.template == t } },
        )
        assertEquals(DESIGNS.size, DESIGNS.map { it.id }.toSet().size)
        assertEquals("classic", FACTORY_DESIGN.id)
        // Todos con su fondo de litedash.dev menos los tres principales y Aro (lisos).
        assertEquals(listOf("classic", "simple", "route", "ring", "cockpit"), DESIGNS.filter { it.wallpaper == null }.map { it.id })
        assertEquals(listOf("classic", "simple", "route", "ring", "cockpit"), DESIGNS.filter { it.bare }.map { it.id })
    }

    @Test
    fun theHolidayDesignIsApartAndKeepsWorkingAfterTheSeason() {
        // Fuera de la lista de siempre (la bienvenida y el orden no cambian), pero quien lo puso lo conserva.
        assertTrue(DESIGNS.none { it.id == HOLIDAY_DESIGN.id })
        assertEquals(HOLIDAY_DESIGN, designOf("christmas"))
        assertEquals(Template.DESIGN_FOREST, HOLIDAY_DESIGN.template)
        assertEquals("navidad-bosque-hd", themedWallpaper(HOLIDAY_DESIGN.wallpaper!!, dark = true))
        assertEquals("navidad-nieve-hd", themedWallpaper(HOLIDAY_DESIGN.wallpaper!!, dark = false))
        assertEquals(3, HOLIDAY_DESIGN.carColors().toSet().size)
    }

    /** Los retirados no se ofrecen, pero a quien trae uno puesto no se le quita ni se le cambia de nombre. */
    @Test
    fun retiredDesignsStayOnlyForWhoeverUsesThem() {
        val november = Calendar.getInstance().apply { clear(); set(2026, Calendar.NOVEMBER, 30, 12, 0) }
        assertEquals(listOf("graphite", "cloud", "neon", "track", "emerald"), RETIRED_DESIGNS.map { it.id })
        for (d in RETIRED_DESIGNS) {
            assertEquals(d, designOf(d.id))
            assertTrue(DESIGNS.none { it.id == d.id })
            assertEquals(DESIGNS + d, galleryDesigns(november, using = d.id))
            assertTrue(d.matches(d.over(mine, ownCar = false), ownCar = false))
        }
        assertEquals(DESIGNS, galleryDesigns(november, using = "zenith"))
    }

    @Test
    fun theGalleryOffersTheHolidayDesignOnlyInItsSeason() {
        fun on(year: Int, month: Int, day: Int) = Calendar.getInstance().apply { clear(); set(year, month, day, 12, 0) }
        assertEquals(DESIGNS, galleryDesigns(on(2026, Calendar.NOVEMBER, 30)))
        assertEquals(DESIGNS + HOLIDAY_DESIGN, galleryDesigns(on(2026, Calendar.DECEMBER, 1)))
        assertEquals(DESIGNS + HOLIDAY_DESIGN, galleryDesigns(on(2027, Calendar.JANUARY, 6)))
        assertEquals(DESIGNS, galleryDesigns(on(2027, Calendar.JANUARY, 7)))
        // Pantalla sin pila que arranca en un 1 de enero viejo: no es temporada.
        assertEquals(DESIGNS, galleryDesigns(on(1970, Calendar.JANUARY, 1)))
        assertEquals(DESIGNS, galleryDesigns(on(2015, Calendar.JANUARY, 1)))
    }

    @Test
    fun theUntouchedLookIsStillGraphite() {
        // Quien actualiza sin haber tocado nada sigue viendo Grafito: los valores de siempre no cambian.
        val graphite = designOf("graphite")!!
        assertEquals(factory, graphite.over(factory, ownCar = false))
    }

    /** Simple quita el auto del mapa, respeta a quien lo prende después y lo regresa al pasar a otro Diseño. */
    @Test
    fun simpleHidesTheMapCarUntilYouWantIt() {
        fun car(l: DesignLook) = MapLook.parse(l.mapLook.orEmpty()).car
        val simple = designOf("simple")!!
        val cloud = designOf("cloud")!!
        val start = factory.copy(mapLook = MapLook(car = true).encode())
        val (on, kept) = simple.overKeeping(start, ownCar = true, keepSun = true, current = null, kept = DesignKept())
        assertEquals(false, car(on))
        assertEquals(kept, DesignKept.decode(kept.encode()))
        assertEquals(true, car(cloud.overKeeping(on, ownCar = true, keepSun = true, current = simple, kept = kept).first))
        // Lo prendes con Simple puesto y cambias de tono: se queda.
        val mine = on.copy(mapLook = MapLook.parse(on.mapLook.orEmpty()).copy(car = true).encode())
        assertEquals(true, car(simple.variants[1].overKeeping(mine, ownCar = true, keepSun = true, current = simple, kept = kept).first))
    }

    @Test
    fun aNewInstallFollowsDayAndNightWithTheBarBelow() {
        val look = FACTORY_DESIGN.over(factory, ownCar = false, keepSun = false)
        assertEquals(ThemeMode.SUN, look.theme)
        assertEquals(BarStyle.FULL to BarPosition.BOTTOM, look.barStyle to look.barPosition)
        assertTrue(FACTORY_DESIGN.matches(look, ownCar = false))
    }

    @Test
    fun welcomeOffersThreeCarColorsStartingWithTheDesigns() {
        for (design in DESIGNS) {
            val colors = design.carColors()
            assertEquals(3, colors.toSet().size)
            assertEquals(design.carColor, colors.first())
            // Blanco y plata, uno junto al otro, parecían el mismo.
            assertTrue(!(CarColors[0] in colors && CarColors[1] in colors))
        }
    }

    @Test
    fun freshInstallOnlyTheFirstTime() {
        assertTrue(isFreshInstall(sawWelcome = false, hasDock = false))
        // Quien actualiza ya tiene alguno de los dos: no se le aplica nada.
        assertFalse(isFreshInstall(sawWelcome = true, hasDock = false))
        assertFalse(isFreshInstall(sawWelcome = false, hasDock = true))
        assertFalse(isFreshInstall(sawWelcome = true, hasDock = true))
    }

    @Test
    fun applyingKeepsTheMapUsageAndYourCatalogCar() {
        val track = designOf("track")!!
        val after = track.over(mine, ownCar = true)
        assertEquals(ThemeMode.DARK, after.theme)
        assertEquals(0xFFFF453A.toInt(), after.accent)
        assertNull(after.cards)
        // Del mapa solo la paleta y el estilo; la orientación, el zoom y la ruta quieta se quedan.
        val map = MapLook.parse(after.mapLook!!)
        // Pista: el mapa grafito de su galería.
        assertEquals(MapPalettes.CUSTOM, map.palette)
        assertEquals(0x1A1D22, map.custom)
        assertEquals(MapOrientation.HEADING, map.orientation)
        assertEquals(MapZoom.MID, map.zoom)
        assertFalse(map.flow)
        // Con modelo del catálogo el auto no se toca; sin él, su color.
        assertEquals(mine.carColor, after.carColor)
        assertEquals(track.carColor.toArgb(), track.over(mine, ownCar = false).carColor)
        assertTrue(track.matches(after, ownCar = true))
        assertFalse(track.matches(mine, ownCar = true))
    }

    @Test
    fun undoBringsBackExactlyWhatThereWas() {
        val page = PageSnapshot(2, Grid(40, 13), "music-0\tmusic\t0\t0\t8\t4\t\t\ncar-1\tcar\t8\t0\t8\t4\tid=evo\t1", PageBackground.MAP, Template.MAP_BACKGROUND)
        for (design in DESIGNS) for (wallpaper in listOf(false, true)) {
            val undo = DesignUndo("cloud", mine, page, "applied\tlayout", wallpaper, pending = "nube-perla")
            val back = DesignUndo.decode(undo.encode())!!
            assertEquals(undo.design, back.design)
            assertEquals(mine, back.look)
            assertEquals(page, back.page)
            assertEquals(undo.applied, back.applied)
            assertEquals(wallpaper, back.wallpaper)
            assertEquals("nube-perla", back.pending)
            // Aplicar y luego deshacer: lo de toda la app queda idéntico.
            val applied = design.over(mine, ownCar = false)
            assertEquals(mine, DesignUndo("x", mine, page, "").let { DesignUndo.decode(it.encode())!!.look })
            assertTrue(applied != mine)
        }
        // Lo de fábrica (sin colores ni mapa propios) también regresa igual.
        val clean = DesignUndo.decode(DesignUndo(null, factory, page.copy(template = null, background = PageBackground.WALLPAPER), "").encode())!!
        assertEquals(factory, clean.look)
        assertNull(clean.design)
        assertNull(clean.page.template)
        assertFalse(clean.wallpaper)
        assertNull(clean.pending)
    }

    @Test
    fun aRemovedDesignStillSavedIsNoneAndItsUndoStillReads() {
        // Quien tenía Columna, Arena o Bosque: su id se queda guardado, pero ya no hay Diseño (la galería no marca
        // ninguno) y su «Deshacer» se sigue leyendo igual.
        val page = PageSnapshot(0, Grid(40, 13), "", PageBackground.WALLPAPER, Template.DESIGN_FOREST)
        for (id in listOf("column", "sand", "forest")) {
            assertNull(designOf(id))
            val back = DesignUndo.decode(DesignUndo(id, mine, page, "").encode())!!
            assertEquals(id, back.design)
            assertEquals(Template.DESIGN_FOREST, back.page.template)
        }
        // Sus fondos siguen cambiando con el tema (de noche y de día).
        assertEquals("columna-dia-hd", themedWallpaper("columna-acero", dark = false))
        assertEquals("arena-noche-hd", themedWallpaper("arena-dunas", dark = true))
        assertEquals("bosque-dia-hd", themedWallpaper("bosque-luz-hd", dark = false))
    }

    @Test
    fun damagedUndoIsIgnored() {
        assertNull(DesignUndo.decode(null))
        assertNull(DesignUndo.decode(""))
        assertNull(DesignUndo.decode("{"))
        assertNull(DesignUndo.decode("{\"theme\":\"dark\"}"))
    }

    @Test
    fun dayAndNightStaysWhenApplyingADesign() {
        val sun = mine.copy(theme = ThemeMode.SUN)
        for (design in DESIGNS) {
            val after = design.over(sun, ownCar = false)
            // Se queda «Día y noche», salvo en los de un solo modo (Nube solo claro, Malecón solo oscuro), que ponen
            // el suyo; lo demás del Diseño sí se pone.
            assertEquals(if (design.fixedTheme) design.theme else ThemeMode.SUN, after.theme)
            assertEquals(design.accent?.toArgb(), after.accent)
            assertEquals(design.cardStyle, after.cardStyle)
            // Conservarlo no cuenta como «con tus cambios».
            assertTrue(design.matches(after, ownCar = false))
            // En la bienvenida, el tema del Diseño tal cual.
            assertEquals(design.theme, design.over(sun, ownCar = false, keepSun = false).theme)
        }
        // Un tema fijo sí lo cambia el Diseño.
        assertEquals(ThemeMode.DARK, designOf("graphite")!!.over(mine, ownCar = false).theme)
        // Deshacer regresa el tema de antes aunque no haya cambiado.
        val page = PageSnapshot(0, Grid(40, 13), "", PageBackground.WALLPAPER, null)
        assertEquals(sun, DesignUndo.decode(DesignUndo("cloud", sun, page, "").encode())!!.look)
    }

    @Test
    fun everyDesignWallpaperHasItsDayAndNightTwin() {
        for (design in DESIGNS) {
            val id = design.wallpaper ?: continue
            val night = themedWallpaper(id, dark = true)
            val day = themedWallpaper(id, dark = false)
            assertTrue(design.id, night != null && day != null && night != day)
            // El del Diseño es el de su tema (en su archivo de ahora); la pareja lleva de regreso al mismo par.
            assertEquals(currentWallpaper(id), if (design.theme == ThemeMode.LIGHT) day else night)
            // Quien tenía el archivo de la 1.5.23–1.5.25 pasa al de ahora.
            assertEquals(currentWallpaper(id), themedWallpaper(id, dark = design.theme != ThemeMode.LIGHT))
            assertEquals(night, themedWallpaper(day!!, dark = true))
            assertEquals(day, themedWallpaper(night!!, dark = false))
        }
        // Tu foto o un fondo suelto no tienen pareja: no se tocan.
        assertNull(themedWallpaper("aurora-iss", dark = true))
    }

    @Test
    fun whatADesignImposesGoesBackWithTheNextOne() {
        val boardwalk = designOf("boardwalk")!!
        val graphite = designOf("graphite")!!
        val start = mine.copy(theme = ThemeMode.SUN, barPosition = BarPosition.SIDE, carStage = false, carStageColor = StageColor.THEME.stored)
        // Malecón pone barra abajo, plataforma negra y su modo; guarda lo de antes.
        val (onBoardwalk, kept) = boardwalk.overKeeping(start, ownCar = true, keepSun = true, current = null, kept = DesignKept())
        assertEquals(BarPosition.BOTTOM, onBoardwalk.barPosition)
        assertEquals(true, onBoardwalk.carStage)
        assertEquals(ThemeMode.DARK, onBoardwalk.theme)
        assertEquals(DesignKept(BarPosition.SIDE, false, StageColor.THEME.stored, sun = true), kept)
        assertEquals(kept, DesignKept.decode(kept.encode()))
        assertTrue(boardwalk.matches(onBoardwalk, ownCar = true))
        // Grafito no define nada de eso: regresa lo tuyo y ya no queda nada guardado.
        val (onGraphite, after) = graphite.overKeeping(onBoardwalk, ownCar = true, keepSun = true, current = boardwalk, kept = kept)
        assertEquals(BarPosition.SIDE, onGraphite.barPosition)
        assertEquals(false, onGraphite.carStage)
        assertEquals(StageColor.THEME.stored, onGraphite.carStageColor)
        assertEquals(ThemeMode.SUN, onGraphite.theme)
        assertEquals(DesignKept(), after)
        assertNull(after.encode())
        assertTrue(graphite.matches(onGraphite, ownCar = true))
        // Lo que cambiaste a mano después de Malecón se queda.
        val moved = onBoardwalk.copy(barPosition = BarPosition.RIGHT, theme = ThemeMode.LIGHT)
        val (kepts, _) = graphite.overKeeping(moved, ownCar = true, keepSun = true, current = boardwalk, kept = kept)
        assertEquals(BarPosition.RIGHT, kepts.barPosition)
        assertEquals(ThemeMode.DARK, kepts.theme)
        // De un Diseño que impone a otro que impone, lo guardado sigue siendo lo tuyo.
        val (_, chained) = designOf("zenith")!!.overKeeping(onBoardwalk, ownCar = true, keepSun = true, current = boardwalk, kept = kept)
        assertEquals(BarPosition.SIDE, chained.bar)
    }

    @Test
    fun undoAlsoBringsBackWhatWasKeptForTheNextDesign() {
        val boardwalk = designOf("boardwalk")!!
        val graphite = designOf("graphite")!!
        val page = PageSnapshot(0, Grid(40, 13), "", PageBackground.WALLPAPER, null)
        val start = mine.copy(theme = ThemeMode.SUN, barPosition = BarPosition.SIDE, carStage = false, carStageColor = StageColor.THEME.stored)
        val (onBoardwalk, kept) = boardwalk.overKeeping(start, ownCar = true, keepSun = true, current = null, kept = DesignKept())
        // Grafito encima (suelta lo guardado) y «Deshacer»: vuelve Malecón con lo guardado.
        val undo = DesignUndo.decode(DesignUndo("boardwalk", onBoardwalk, page, "", kept = kept.encode().orEmpty()).encode())!!
        assertEquals(onBoardwalk, undo.look)
        assertEquals(kept, DesignKept.decode(undo.kept))
        // Grafito otra vez: la barra, la plataforma y «Día y noche» regresan a lo tuyo.
        val (again, _) = graphite.overKeeping(undo.look, ownCar = true, keepSun = true, current = boardwalk, kept = DesignKept.decode(undo.kept))
        assertEquals(BarPosition.SIDE, again.barPosition)
        assertEquals(false, again.carStage)
        assertEquals(ThemeMode.SUN, again.theme)
        // Nada guardado también se anota; un «Deshacer» de antes no lo trae y no se toca nada.
        assertEquals("", DesignUndo.decode(DesignUndo("cloud", start, page, "", kept = "").encode())!!.kept)
        assertNull(DesignUndo.decode(DesignUndo("cloud", start, page, "").encode())!!.kept)
    }

    @Test
    fun aToneOnlyChangesItsOwnColors() {
        val base = Design(
            "x", R.string.design_cloud, R.string.design_cloud_tagline, Template.DESIGN_CLOUD, ThemeMode.LIGHT, wallpaper = "w", carColor = Color.Red,
            cardStyle = CardStyle.FROSTED, cardOpacity = 0.6f, cardColor = Color.Green, accent = Color.Blue, mapPalette = MapPalettes.CUSTOM, mapColor = 1,
            mapStyle = MapStyle.THEME, barStyle = BarStyle.FULL, barPosition = BarPosition.RIGHT,
            tones = listOf(Tone(Color.Cyan), Tone(Color.Magenta, cardColor = Color.Yellow, mapColor = 2, wallpaper = "w2", carColor = Color.Gray)),
            fixedTheme = true, stage = StageColor.THEME,
        )
        val (first, plain, full) = base.variants
        assertTrue(first === base)
        // Con solo el realce, lo demás es lo del Diseño.
        assertEquals(base.over(mine, ownCar = false).copy(accent = Color.Cyan.toArgb()), plain.over(mine, ownCar = false))
        assertEquals("w", plain.wallpaper)
        for (tone in listOf(plain, full)) {
            assertEquals(listOf(base.id, base.name, base.tagline, base.template), listOf(tone.id, tone.name, tone.tagline, tone.template))
            assertEquals(listOf(base.tones, base.fixedTheme, base.stage), listOf(tone.tones, tone.fixedTheme, tone.stage))
        }
        val look = full.over(mine, ownCar = false)
        assertEquals(listOf(Color.Magenta.toArgb(), Color.Yellow.toArgb(), Color.Gray.toArgb()), listOf(look.accent, look.cards, look.carColor))
        assertEquals(2, MapLook.parse(look.mapLook!!).custom)
        assertEquals("w2", full.wallpaper)
        // En la galería se marca el tono puesto; con un cambio tuyo, ninguno.
        assertTrue(base.variantOn(look, ownCar = false) === full)
        assertNull(base.variantOn(look.copy(cardOpacity = 0.9f), ownCar = false))
    }

    @Test
    fun audit04A12_everyNewDesignHasItsOwnColorsWithoutInternet() {
        fun haze(d: Design) = DesignColors.of(d, dark = false).let { listOf(it.base, it.glowA, it.glowB) }
        val new = listOf("zenith", "mosaic", "ring", "round", "boardwalk", "cockpit", "horizon").map { designOf(it)!! }
        // Ninguno cae al fondo liso del tema ni se parece a otro (Ruta lleva el mapa).
        for (d in new) assertTrue(d.id, DesignColors.of(d, dark = false).let { it.base != it.ui.background })
        val all = (DESIGNS + RETIRED_DESIGNS).filter { it.wallpaper != null }
        assertEquals(all.size, all.map(::haze).toSet().size)
        // Un tono con su propio fondo lleva los colores de ese fondo; con el mismo fondo, los del Diseño.
        val mosaic = designOf("mosaic")!!
        assertEquals(mosaic.variants.size, mosaic.variants.map(::haze).toSet().size)
        assertEquals(haze(designOf("zenith")!!), haze(designOf("zenith")!!.variants.last()))
        // Cenit va en claro y en oscuro: en la galería se enseña como se vería ahora.
        for (dark in listOf(false, true)) assertEquals(dark, DesignColors.of(designOf("zenith")!!, dark).ui.dark)
    }

    /** Los principales van en claro y en oscuro: el tema que elijas después no cuenta como cambio tuyo ni se pierde. */
    @Test
    fun mainDesignsWorkInLightAndDark() {
        for (id in listOf("classic", "simple", "route", "zenith", "ring", "round", "cockpit")) {
            val design = designOf(id)!!
            val (look, kept) = design.overKeeping(factory, ownCar = false, keepSun = true, current = null, kept = DesignKept())
            assertEquals(ThemeMode.SUN, look.theme)
            for (theme in listOf(ThemeMode.LIGHT, ThemeMode.DARK)) {
                val chosen = look.copy(theme = theme)
                assertTrue(design.matches(chosen, ownCar = false))
                // Otro tono del mismo Diseño conserva tu claro u oscuro.
                assertEquals(theme, design.variants[1].overKeeping(chosen, ownCar = false, keepSun = true, current = design, kept = kept).first.theme)
            }
            // «Día y noche» lo puso el Diseño: el que sigue trae su propio tema.
            val stored = DesignKept.decode(kept.encode())
            assertEquals(ThemeMode.DARK, designOf("graphite")!!.overKeeping(look, ownCar = false, keepSun = true, current = design, kept = stored).first.theme)
            // Si ya lo usabas, se queda.
            val mySun = factory.copy(theme = ThemeMode.SUN)
            val (again, keptSun) = design.overKeeping(mySun, ownCar = false, keepSun = true, current = null, kept = DesignKept())
            assertEquals(ThemeMode.SUN, designOf("graphite")!!.overKeeping(again, ownCar = false, keepSun = true, current = design, kept = keptSun).first.theme)
        }
    }
}
