package com.irvingguerra.litedash.feature.dashboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Los acomodos de los Diseños contra una foto de los acomodos aprobados (la tabla [EXPECTED], tomada del código tal como
 * Irving los aprobó en pantalla; ya no sale de acomodos.py): en las pantallas de referencia (ancha 13×7, muy ancha 19×6,
 * de pie 7×11) y otras (10×4, 12×4, 10×5, 16×9, 6×9) dan lo mismo, sin huecos (menos los que lo dejan a propósito) y
 * siempre con su pieza principal. Si un acomodo cambia a propósito, se vuelve a tomar la foto.
 */
class DesignLayoutsTest {
    private val grids = listOf(Grid(13, 7), Grid(19, 6), Grid(7, 11), Grid(10, 4), Grid(12, 4), Grid(10, 5), Grid(16, 9), Grid(6, 9))

    /** Sin OBD: el viaje se queda como viaje (el script no conoce los módulos). */
    private val noObd = { type: String -> type == TileTypes.GAUGE }

    private fun describe(tiles: List<Tile>) = tiles.joinToString(" ") { "${it.type}@${it.col},${it.row},${it.width}x${it.height}${if (it.plain) "p" else ""}" }

    @Test
    fun matchTheSpecification() {
        for (t in DESIGN_TEMPLATES) for (c in grids) {
            // Malecón en pantallas anchas se mide en la cuadrícula fina: [boardwalkOnWideScreensKeepsItsProportions].
            if (t == Template.DESIGN_BOARDWALK && !c.vertical) continue
            assertEquals("$t ${c.key}", EXPECTED.getValue("${t.name} ${c.key}"), describe(t.layout(c, skip = noObd)))
        }
    }

    /** Lo que se ve de verdad en pantallas anchas: tu auto al centro y los dos lados en espejo, en celdas finas. */
    @Test
    fun boardwalkOnWideScreensKeepsItsProportions() {
        val expected = mapOf(
            "26x14" to "clock@0,0,7x7p map@0,7,7x7 car@7,0,12x11 music@7,11,12x3 speedometer@19,0,7x7p weather@19,7,7x7",
            "38x12" to "clock@0,0,10x6p map@0,6,10x6 car@10,0,18x9 music@10,9,18x3 speedometer@28,0,10x6p weather@28,6,10x6",
            "20x8" to "clock@0,0,5x4p map@0,4,5x4 car@5,0,10x6 music@5,6,10x2 speedometer@15,0,5x4p weather@15,4,5x4",
            "24x8" to "clock@0,0,6x4p map@0,4,6x4 car@6,0,12x6 music@6,6,12x2 speedometer@18,0,6x4p weather@18,4,6x4",
            "20x10" to "clock@0,0,5x5p map@0,5,5x5 car@5,0,10x8 music@5,8,10x2 speedometer@15,0,5x5p weather@15,5,5x5",
            "32x18" to "clock@0,0,9x9p map@0,9,9x9 car@9,0,14x14 music@9,14,14x4 speedometer@23,0,9x9p weather@23,9,9x9",
            "27x15" to "clock@0,0,7x7p map@0,7,7x8 car@7,0,13x12 music@7,12,13x3 speedometer@20,0,7x7p weather@20,7,7x8",
        )
        for ((key, layout) in expected) {
            val c = parseGrid(key)!!
            val tiles = Template.DESIGN_BOARDWALK.tiles(c, skip = noObd)
            assertEquals(key, layout, describe(tiles))
            for (tile in tiles) assertTrue("$key: $tile", tiles.fits(tile, c))
            assertEquals("$key con hueco", c.columns * c.rows, tiles.sumOf { it.width * it.height })
            // Los dos lados, en espejo; también sin Clima (entra el viaje).
            for (off in listOf("", TileTypes.WEATHER)) {
                val sides = Template.DESIGN_BOARDWALK.tiles(c, skip = { it == off || noObd(it) }).filter { it.type != TileTypes.CAR && it.type != TileTypes.MUSIC }
                val (left, right) = sides.partition { it.col == 0 }
                assertEquals(key, left.map { listOf(it.row, it.width, it.height, it.plain) }, right.map { listOf(it.row, it.width, it.height, it.plain) })
            }
            assertEquals("align=center;greeting=off", tiles.single { it.type == TileTypes.CLOCK }.data)
            assertEquals("waves=wave", tiles.single { it.type == TileTypes.MUSIC }.data)
            assertEquals("rim=neon;numbers=1", tiles.single { it.type == TileTypes.SPEEDOMETER }.data)
        }
    }

    /** Simple: tres columnas iguales de todo el alto; la tercera, las llantas o (sin Llantas) la carretera. */
    @Test
    fun classicFillsTheScreenAndNeverLeavesAGap() {
        for (c in listOf(Grid(26, 14), Grid(38, 12), Grid(20, 11), Grid(16, 9), Grid(15, 25), Grid(21, 10))) for (tires in listOf(true, false)) {
            val tiles = Template.DESIGN_CLASSIC.tiles(c, skip = { it == TileTypes.TIRES && !tires })
            assertEquals(TileTypes.ROAD, tiles.first().type)
            assertEquals("${c.key} con hueco", c.columns * c.rows, tiles.sumOf { it.width * it.height })
            assertTrue(tiles.all { tiles.fits(it, c) })
            assertEquals(tiles.map { it.type }, tiles.map { it.type }.distinct())
        }
        val off = Template.DESIGN_CLASSIC.tiles(Grid(26, 14), skip = { it == TileTypes.TIRES })
        assertEquals(listOf(TileTypes.ROAD, TileTypes.MAP, TileTypes.MUSIC, TileTypes.TIRES, TileTypes.WEATHER), off.withTires(on = true, TileTypes.TRIP).map { it.type })
    }

    @Test
    fun simpleHasThreeEvenColumns() {
        for (c in listOf(Grid(26, 14), Grid(38, 12), Grid(20, 8), Grid(32, 18), Grid(27, 15))) for (tires in listOf(true, false)) {
            val tiles = Template.DESIGN_SIMPLE.tiles(c, skip = { it == TileTypes.TIRES && !tires })
            assertEquals(listOf(TileTypes.MAP, TileTypes.MUSIC, if (tires) TileTypes.TIRES else TileTypes.ROAD), tiles.map { it.type })
            assertEquals("${c.key} con hueco", c.columns * c.rows, tiles.sumOf { it.width * it.height })
            assertTrue(tiles.all { it.height == c.rows && tiles.fits(it, c) })
            assertTrue(tiles.maxOf { it.width } - tiles.minOf { it.width } <= 2)
        }
    }

    @Test
    fun simpleSwapsTheRoadAndTheTiresWithTheirModule() {
        val road = Template.DESIGN_SIMPLE.tiles(Grid(26, 14), skip = { it == TileTypes.TIRES })
        val tires = road.withTires(on = true)
        assertEquals(listOf(TileTypes.MAP, TileTypes.MUSIC, TileTypes.TIRES), tires.map { it.type })
        assertEquals(road, tires.withTires(on = false))
        // Con las dos puestas a mano no se toca nada.
        val both = road + tires.last().copy(id = "mine")
        assertEquals(both, both.withTires(on = true))
        assertEquals(both, both.withTires(on = false))
    }

    @Test
    fun leaveNoGapsAndKeepTheirMainPiece() {
        for (t in DESIGN_TEMPLATES) for (c in grids) {
            val tiles = t.layout(c, skip = noObd)
            for (tile in tiles) assertTrue("$t ${c.key}: $tile", tiles.fits(tile, c))
            // Horizonte acostado deja el paisaje libre a propósito.
            val gapOnPurpose = t == Template.DESIGN_HORIZON && !c.vertical
            if (!gapOnPurpose) assertEquals("$t ${c.key} con hueco", c.columns * c.rows, tiles.sumOf { it.width * it.height })
            // Horizonte tiene la hora de protagonista; Pista, la carretera.
            val main = setOf(TileTypes.MAP, TileTypes.SPEEDOMETER, TileTypes.CAR, TileTypes.CLOCK, TileTypes.ROAD, TileTypes.TIRES)
            assertTrue("$t ${c.key} sin pieza principal", tiles.any { it.type in main })
        }
    }

    @Test
    fun whereTheStackWasGoesItsFirstFaceThatIsOnAndNotRepeated() {
        // Grafito ancho: la música (la primera de música, auto y llantas).
        assertTrue(Template.DESIGN_GRAPHITE.layout(Grid(13, 7), skip = noObd).any { it.type == TileTypes.MUSIC && it.col == 9 && it.row == 0 })
        // Bosque sin música: la radio en su lugar.
        val forest = Template.DESIGN_FOREST.layout(Grid(13, 7), skip = { it == TileTypes.MUSIC })
        assertTrue(forest.any { it.type == TileTypes.RADIO && it.col == 7 && it.row == 5 })
        // Grafito de pie donde el mapa no cabe: el auto ya está, va la siguiente (las llantas o, apagadas, nada repetido).
        val tiny = Template.DESIGN_GRAPHITE.layout(Grid(4, 6), skip = { it == TileTypes.TIRES || it == TileTypes.GAUGE })
        assertEquals(tiny.map { it.type }.distinct(), tiny.map { it.type })
    }

    @Test
    fun zenithIsACarFromAboveBesideTheMap() {
        val tiles = Template.DESIGN_ZENITH.layout(Grid(13, 7), skip = noObd)
        assertEquals(listOf(TileTypes.CAR, TileTypes.MAP, TileTypes.MUSIC, TileTypes.WEATHER), tiles.map { it.type })
        assertEquals(CAR_FROM_ABOVE_SPEED, tiles.first().data)
        // Sin mapas, las llantas; sin ellas tampoco queda el hueco.
        assertEquals(TileTypes.TIRES, Template.DESIGN_ZENITH.layout(Grid(13, 7), skip = { it == TileTypes.MAP })[1].type)
        val bare = Template.DESIGN_ZENITH.layout(Grid(13, 7), skip = { it == TileTypes.MAP || it == TileTypes.TIRES })
        assertEquals(13 * 7, bare.sumOf { it.width * it.height })
    }

    @Test
    fun ringIsAHugeSpeedometerBetweenTwoNarrowColumns() {
        for (g in listOf(Grid(13, 7), Grid(19, 6), Grid(10, 5))) {
            val tiles = Template.DESIGN_RING.layout(g)
            val speed = tiles.single { it.type == TileTypes.SPEEDOMETER }
            assertEquals("style=thin", speed.data)
            assertEquals(g.rows, speed.height)
            assertEquals(g.columns - speed.col - speed.width, speed.col)
            assertEquals("rpm;style=thin", tiles.single { it.type == TileTypes.GAUGE }.data)
        }
        // Sin mapas tampoco queda el hueco.
        val bare = Template.DESIGN_RING.layout(Grid(13, 7), skip = { it == TileTypes.MAP })
        assertEquals(13 * 7, bare.sumOf { it.width * it.height })
    }

    @Test
    fun roundHasTwoEqualCirclesWithTheCarBetweenThem() {
        for (g in listOf(Grid(13, 7), Grid(19, 6), Grid(10, 5))) {
            val tiles = Template.DESIGN_ROUND.layout(g)
            val music = tiles.single { it.type == TileTypes.MUSIC }
            val clock = tiles.single { it.type == TileTypes.CLOCK }
            val car = tiles.single { it.type == TileTypes.CAR }
            assertEquals("shape=round", music.data)
            assertEquals("face=hands;greeting=off", clock.data)
            assertEquals(listOf(music.row, music.width, music.height), listOf(clock.row, clock.width, clock.height))
            assertEquals(music.width, car.col)
            assertEquals(clock.col, car.col + car.width)
        }
        // De pie, aunque las columnas de plantilla sean impares.
        val tall = Template.DESIGN_ROUND.tiles(Grid(14, 22))
        assertEquals(tall.single { it.type == TileTypes.MUSIC }.width, tall.single { it.type == TileTypes.CLOCK }.width)
    }

    /** Irving, 2027-01-01: «puros medidores de todo»: la velocidad al centro y cuatro medidores iguales a los lados. */
    @Test
    fun cockpitIsAllGauges() {
        for (g in listOf(Grid(26, 14), Grid(38, 12), Grid(20, 8), Grid(14, 22))) {
            val tiles = Template.DESIGN_COCKPIT.tiles(g)
            val gauges = tiles.filter { it.type == TileTypes.GAUGE }
            assertEquals(listOf("rpm", "fuel", "coolant_temp", "voltage"), gauges.map { it.data.substringBefore(';') })
            assertEquals(1, gauges.map { it.width }.toSet().size)
            assertTrue(tiles.all { it.type in setOf(TileTypes.GAUGE, TileTypes.SPEEDOMETER) })
            // La zona roja solo en rpm y temperatura: en la gasolina y la batería, arriba es bueno.
            assertEquals(listOf("rpm", "coolant_temp"), gauges.filter { "redline=1" in it.data }.map { it.data.substringBefore(';') })
        }
    }

    /** Irving, 2027-01-01: «variar los widgets»: la música no se ve igual en todos los Diseños. */
    @Test
    fun theMusicWidgetChangesFromDesignToDesign() {
        fun music(t: Template) = t.layout(Grid(13, 7)).single { it.type == TileTypes.MUSIC }.data
        assertEquals("", music(Template.DESIGN_CLASSIC))
        assertEquals("controls=minimal;backdrop=off", music(Template.DESIGN_SIMPLE))
        assertEquals("controls=minimal;backdrop=full", music(Template.DESIGN_ROUTE))
        assertEquals("backdrop=off", music(Template.DESIGN_ZENITH))
        assertEquals("backdrop=full", music(Template.DESIGN_RING))
    }

    @Test
    fun noDesignRepeatsAWidget() {
        val more = grids + listOf(Grid(5, 3), Grid(4, 6), Grid(8, 3), Grid(3, 5))
        val modules = listOf(noObd, { type: String -> type == TileTypes.TIRES || type == TileTypes.GAUGE }, { _: String -> false })
        for (t in DESIGN_TEMPLATES) for (g in more) for (skip in modules) {
            // Dos medidores de datos distintos no se repiten (Cabina es puros medidores).
            val types = t.layout(g, skip = skip).map { if (it.type == TileTypes.GAUGE) it.type + it.data.substringBefore(';') else it.type }
            // Neón de pie pone el clima donde el mapa no cabe y abajo el suyo (su especificación; no venía de la Pila).
            if (t == Template.DESIGN_NEON) continue
            assertEquals("${t.name} ${g.key}: $types", types.distinct(), types)
        }
    }

    @Test
    fun speedometersCarryTheirLookAndObdSwapsTheTrip() {
        val track = Template.DESIGN_TRACK.layout(Grid(13, 7))
        assertEquals("style=needle;numbers=1;redline=1", track.single { it.type == TileTypes.SPEEDOMETER }.data)
        // Con OBD el viaje es el medidor de revoluciones (como la deportiva).
        assertEquals("rpm", track.single { it.type == TileTypes.GAUGE }.data)
        assertEquals("rim=neon;color=cyan", Template.DESIGN_NEON.layout(Grid(19, 6)).single { it.type == TileTypes.SPEEDOMETER }.data)
        assertEquals("style=digital", Template.DESIGN_ROUTE.layout(Grid(7, 11)).single { it.type == TileTypes.SPEEDOMETER }.data)
    }

    @Test
    fun routeIsABigMapWithAColumnBeside() {
        assertTrue(DESIGN_TEMPLATES.none { it.mapBackground })
        for (c in listOf(Grid(26, 14), Grid(38, 12), Grid(20, 8), Grid(20, 11), Grid(15, 25))) for (tires in listOf(true, false)) {
            val tiles = Template.DESIGN_ROUTE.tiles(c, skip = { it == TileTypes.TIRES && !tires })
            val map = tiles.single { it.type == TileTypes.MAP }
            assertTrue("${c.key}: el mapa es más de la mitad", map.width * map.height * 2 > c.columns * c.rows)
            assertEquals("${c.key} con hueco", c.columns * c.rows, tiles.sumOf { it.width * it.height })
            assertTrue(tiles.all { tiles.fits(it, c) })
            assertEquals(tiles.size, tiles.map { it.type }.distinct().size)
        }
        // Al prender Llantas, toman el lugar del viaje.
        val off = Template.DESIGN_ROUTE.tiles(Grid(26, 14), skip = { it == TileTypes.TIRES })
        assertEquals(
            listOf(TileTypes.MAP, TileTypes.SPEEDOMETER, TileTypes.MUSIC, TileTypes.TIRES, TileTypes.WEATHER),
            off.withTires(on = true, TileTypes.TRIP).map { it.type },
        )
        // Sin mapas, tu auto en la carretera.
        assertEquals(TileTypes.ROAD, Template.DESIGN_ROUTE.tiles(Grid(26, 14), skip = { it == TileTypes.MAP }).first().type)
    }

    private companion object {
        val EXPECTED = mapOf(
        "DESIGN_CLASSIC 13x7" to "road@0,0,13x4 map@0,4,3x3 music@3,4,3x3 tires@6,4,3x3 weather@9,4,4x3",
        "DESIGN_CLASSIC 19x6" to "road@0,0,19x4 map@0,4,4x2 music@4,4,5x2 tires@9,4,5x2 weather@14,4,5x2",
        "DESIGN_CLASSIC 7x11" to "road@0,0,7x5 map@0,5,3x3 music@3,5,4x3 tires@0,8,3x3 weather@3,8,4x3",
        "DESIGN_CLASSIC 10x4" to "road@0,0,10x2 map@0,2,3x2 music@3,2,3x2 tires@6,2,4x2",
        "DESIGN_CLASSIC 12x4" to "road@0,0,12x2 map@0,2,3x2 music@3,2,3x2 tires@6,2,3x2 weather@9,2,3x2",
        "DESIGN_CLASSIC 10x5" to "road@0,0,10x3 map@0,3,3x2 music@3,3,3x2 tires@6,3,4x2",
        "DESIGN_CLASSIC 16x9" to "road@0,0,16x6 map@0,6,4x3 music@4,6,4x3 tires@8,6,4x3 weather@12,6,4x3",
        "DESIGN_CLASSIC 6x9" to "road@0,0,6x4 map@0,4,3x2 music@3,4,3x2 tires@0,6,3x3 weather@3,6,3x3",
        "DESIGN_SIMPLE 13x7" to "map@0,0,4x7 music@4,0,5x7 tires@9,0,4x7",
        "DESIGN_SIMPLE 19x6" to "map@0,0,6x6 music@6,0,7x6 tires@13,0,6x6",
        "DESIGN_SIMPLE 7x11" to "map@0,0,7x5 music@0,5,3x6 tires@3,5,4x6",
        "DESIGN_SIMPLE 10x4" to "map@0,0,3x4 music@3,0,4x4 tires@7,0,3x4",
        "DESIGN_SIMPLE 12x4" to "map@0,0,4x4 music@4,0,4x4 tires@8,0,4x4",
        "DESIGN_SIMPLE 10x5" to "map@0,0,3x5 music@3,0,4x5 tires@7,0,3x5",
        "DESIGN_SIMPLE 16x9" to "map@0,0,5x9 music@5,0,6x9 tires@11,0,5x9",
        "DESIGN_SIMPLE 6x9" to "map@0,0,6x4 music@0,4,3x5 tires@3,4,3x5",
        "DESIGN_GRAPHITE 13x7" to "map@0,0,9x7 music@9,0,4x4 speedometer@9,4,4x2 weather@9,6,4x1",
        "DESIGN_GRAPHITE 19x6" to "map@0,0,10x6 music@10,0,5x6 speedometer@15,0,4x3 weather@15,3,4x3",
        "DESIGN_GRAPHITE 7x11" to "map@0,0,7x6 music@0,6,7x1 car@0,7,4x4 speedometer@4,7,3x2 weather@4,9,3x2",
        "DESIGN_GRAPHITE 10x4" to "map@0,0,7x4 music@7,0,3x2 speedometer@7,2,3x1 weather@7,3,3x1",
        "DESIGN_GRAPHITE 12x4" to "map@0,0,7x4 music@7,0,3x4 speedometer@10,0,2x2 weather@10,2,2x2",
        "DESIGN_GRAPHITE 10x5" to "map@0,0,7x5 music@7,0,3x3 speedometer@7,3,3x1 weather@7,4,3x1",
        "DESIGN_GRAPHITE 16x9" to "map@0,0,11x9 music@11,0,5x5 speedometer@11,5,5x2 weather@11,7,5x2",
        "DESIGN_GRAPHITE 6x9" to "map@0,0,6x5 music@0,5,6x1 car@0,6,3x3 speedometer@3,6,3x2 weather@3,8,3x1",
        "DESIGN_CLOUD 13x7" to "car@0,0,6x5 map@6,0,7x5 music@0,5,5x2 speedometer@5,5,3x2 weather@8,5,5x2",
        "DESIGN_CLOUD 19x6" to "car@0,0,6x6 map@6,0,8x6 music@14,0,5x4 weather@14,4,5x2",
        "DESIGN_CLOUD 7x11" to "car@0,0,7x4 map@0,4,7x4 music@0,8,4x3 weather@4,8,3x3",
        "DESIGN_CLOUD 10x4" to "car@0,0,5x3 map@5,0,5x3 music@0,3,4x1 speedometer@4,3,3x1 weather@7,3,3x1",
        "DESIGN_CLOUD 12x4" to "car@0,0,4x4 map@4,0,5x4 music@9,0,3x3 weather@9,3,3x1",
        "DESIGN_CLOUD 10x5" to "car@0,0,5x3 map@5,0,5x3 music@0,3,4x2 speedometer@4,3,3x2 weather@7,3,3x2",
        "DESIGN_CLOUD 16x9" to "car@0,0,8x7 map@8,0,8x7 music@0,7,7x2 speedometer@7,7,4x2 weather@11,7,5x2",
        "DESIGN_CLOUD 6x9" to "car@0,0,6x3 map@0,3,6x3 music@0,6,3x3 weather@3,6,3x3",
        "DESIGN_TRACK 13x7" to "road@0,0,4x5 trip@0,5,4x2 speedometer@4,0,5x5p weather@4,5,5x2 map@9,0,4x5 music@9,5,4x2",
        "DESIGN_TRACK 19x6" to "road@0,0,6x4 trip@0,4,6x2 speedometer@6,0,7x4p weather@6,4,7x2 map@13,0,6x4 music@13,4,6x2",
        "DESIGN_TRACK 7x11" to "speedometer@0,0,7x5p road@0,5,7x3 map@0,8,4x3 music@4,8,3x2 trip@4,10,3x1",
        "DESIGN_TRACK 10x4" to "road@0,0,3x3 trip@0,3,3x1 speedometer@3,0,4x4p map@7,0,3x3 music@7,3,3x1",
        "DESIGN_TRACK 12x4" to "road@0,0,4x3 trip@0,3,4x1 speedometer@4,0,4x4p map@8,0,4x3 music@8,3,4x1",
        "DESIGN_TRACK 10x5" to "road@0,0,3x3 trip@0,3,3x2 speedometer@3,0,4x5p map@7,0,3x3 music@7,3,3x2",
        "DESIGN_TRACK 16x9" to "road@0,0,5x7 trip@0,7,5x2 speedometer@5,0,6x7p weather@5,7,6x2 map@11,0,5x7 music@11,7,5x2",
        "DESIGN_TRACK 6x9" to "speedometer@0,0,6x4p road@0,4,6x3 map@0,7,3x2 music@3,7,3x1 trip@3,8,3x1",
        "DESIGN_ROUTE 13x7" to "map@4,0,9x7 speedometer@0,0,4x1 music@0,1,4x2 tires@0,3,4x2 weather@0,5,4x2",
        "DESIGN_ROUTE 19x6" to "map@5,0,14x6 speedometer@0,0,5x1 music@0,1,5x2 tires@0,3,5x1 weather@0,4,5x2",
        "DESIGN_ROUTE 7x11" to "map@0,0,7x6 speedometer@0,6,3x2 music@3,6,4x2 tires@0,8,3x3 weather@3,8,4x3",
        "DESIGN_ROUTE 10x4" to "map@3,0,7x4 speedometer@0,0,3x2 music@0,2,3x2",
        "DESIGN_ROUTE 12x4" to "map@3,0,9x4 speedometer@0,0,3x2 music@0,2,3x2",
        "DESIGN_ROUTE 10x5" to "map@3,0,7x5 speedometer@0,0,3x1 music@0,1,3x2 tires@0,3,3x2",
        "DESIGN_ROUTE 16x9" to "map@4,0,12x9 speedometer@0,0,4x2 music@0,2,4x2 tires@0,4,4x2 weather@0,6,4x3",
        "DESIGN_ROUTE 6x9" to "map@0,0,6x5 speedometer@0,5,3x2 music@3,5,3x2 tires@0,7,3x2 weather@3,7,3x2",
        "DESIGN_COLUMN 13x7" to "music@0,0,5x2 map@0,2,5x3 weather@0,5,5x2 car@5,0,8x7",
        "DESIGN_COLUMN 19x6" to "music@0,0,6x2 map@0,2,6x4 car@6,0,9x6 speedometer@15,0,4x3 weather@15,3,4x3",
        "DESIGN_COLUMN 7x11" to "car@0,0,7x3 map@0,3,7x4 music@0,7,7x2 speedometer@0,9,3x2 weather@3,9,4x2",
        "DESIGN_COLUMN 10x4" to "music@0,0,4x2 clock@0,2,4x1p weather@0,3,4x1 car@4,0,6x4",
        "DESIGN_COLUMN 12x4" to "music@0,0,4x2 map@0,2,4x2 car@4,0,6x4 speedometer@10,0,2x2 weather@10,2,2x2",
        "DESIGN_COLUMN 10x5" to "music@0,0,4x2 map@0,2,4x2 weather@0,4,4x1 car@4,0,6x5",
        "DESIGN_COLUMN 16x9" to "music@0,0,6x2 map@0,2,6x5 weather@0,7,6x2 car@6,0,10x9",
        "DESIGN_COLUMN 6x9" to "car@0,0,6x3 map@0,3,6x4 music@0,7,6x2",
        "DESIGN_NEON 13x7" to "clock@0,0,4x2p music@0,2,4x5 speedometer@4,0,5x7p map@9,0,4x5 weather@9,5,4x2",
        "DESIGN_NEON 19x6" to "clock@0,0,6x2p music@0,2,6x4 speedometer@6,0,7x6p map@13,0,6x4 weather@13,4,6x2",
        "DESIGN_NEON 7x11" to "clock@0,0,7x2p speedometer@0,2,7x4p map@0,6,7x3 music@0,9,4x2 weather@4,9,3x2",
        "DESIGN_NEON 10x4" to "clock@0,0,3x1p music@0,1,3x3 speedometer@3,0,4x4p map@7,0,3x3 weather@7,3,3x1",
        "DESIGN_NEON 12x4" to "clock@0,0,4x1p music@0,1,4x3 speedometer@4,0,4x4p map@8,0,4x3 weather@8,3,4x1",
        "DESIGN_NEON 10x5" to "clock@0,0,3x2p music@0,2,3x3 speedometer@3,0,4x5p map@7,0,3x4 weather@7,4,3x1",
        "DESIGN_NEON 16x9" to "clock@0,0,5x2p music@0,2,5x7 speedometer@5,0,6x9p map@11,0,5x7 weather@11,7,5x2",
        "DESIGN_NEON 6x9" to "clock@0,0,6x2p speedometer@0,2,6x4p weather@0,6,6x1 music@0,7,3x2 weather@3,7,3x2",
        "DESIGN_SAND 13x7" to "clock@0,0,4x2p weather@0,2,4x2 speedometer@0,4,4x3 car@4,0,5x5 music@4,5,5x2 map@9,0,4x7",
        "DESIGN_SAND 19x6" to "clock@0,0,5x2p weather@0,2,5x2 speedometer@0,4,5x2 car@5,0,9x4 music@5,4,9x2 map@14,0,5x6",
        "DESIGN_SAND 7x11" to "clock@0,0,7x2p car@0,2,7x4 music@0,6,7x2 weather@0,8,3x3 map@3,8,4x3",
        "DESIGN_SAND 10x4" to "clock@0,0,3x1p weather@0,1,3x2 speedometer@0,3,3x1 car@3,0,4x3 music@3,3,4x1 map@7,0,3x4",
        "DESIGN_SAND 12x4" to "clock@0,0,3x1p weather@0,1,3x2 speedometer@0,3,3x1 car@3,0,6x3 music@3,3,6x1 map@9,0,3x4",
        "DESIGN_SAND 10x5" to "clock@0,0,3x2p weather@0,2,3x2 speedometer@0,4,3x1 car@3,0,4x3 music@3,3,4x2 map@7,0,3x5",
        "DESIGN_SAND 16x9" to "clock@0,0,4x2p weather@0,2,4x2 speedometer@0,4,4x5 car@4,0,8x7 music@4,7,8x2 map@12,0,4x9",
        "DESIGN_SAND 6x9" to "clock@0,0,6x2p car@0,2,6x4 music@0,6,6x2 weather@0,8,3x1 trip@3,8,3x1",
        "DESIGN_FOREST 13x7" to "map@0,0,7x7 clock@7,0,6x5p music@7,5,3x2 weather@10,5,3x2",
        "DESIGN_FOREST 19x6" to "map@0,0,9x6 clock@9,0,6x6p music@15,0,4x4 weather@15,4,4x2",
        "DESIGN_FOREST 7x11" to "map@0,0,7x5 clock@0,5,7x3p music@0,8,4x3 weather@4,8,3x3",
        "DESIGN_FOREST 10x4" to "map@0,0,5x4 clock@5,0,5x3p music@5,3,3x1 weather@8,3,2x1",
        "DESIGN_FOREST 12x4" to "map@0,0,6x4 clock@6,0,4x4p music@10,0,2x3 weather@10,3,2x1",
        "DESIGN_FOREST 10x5" to "map@0,0,5x5 clock@5,0,5x3p music@5,3,3x2 weather@8,3,2x2",
        "DESIGN_FOREST 16x9" to "map@0,0,8x9 clock@8,0,8x7p music@8,7,4x2 weather@12,7,4x2",
        "DESIGN_FOREST 6x9" to "map@0,0,6x5 clock@0,5,6x3p music@0,8,3x1 weather@3,8,3x1",
        "DESIGN_ZENITH 13x7" to "car@0,0,4x7 map@4,0,9x5 music@4,5,5x2 weather@9,5,4x2",
        "DESIGN_ZENITH 19x6" to "car@0,0,6x6 map@6,0,13x4 music@6,4,8x2 weather@14,4,5x2",
        "DESIGN_ZENITH 7x11" to "car@0,0,4x5 weather@4,0,3x2 music@4,2,3x3 map@0,5,7x6",
        "DESIGN_ZENITH 10x4" to "car@0,0,3x4 map@3,0,7x3 music@3,3,4x1 weather@7,3,3x1",
        "DESIGN_ZENITH 12x4" to "car@0,0,4x4 map@4,0,8x3 music@4,3,5x1 weather@9,3,3x1",
        "DESIGN_ZENITH 10x5" to "car@0,0,3x5 map@3,0,7x3 music@3,3,4x2 weather@7,3,3x2",
        "DESIGN_ZENITH 16x9" to "car@0,0,5x9 map@5,0,11x7 music@5,7,7x2 weather@12,7,4x2",
        "DESIGN_ZENITH 6x9" to "car@0,0,3x4 weather@3,0,3x2 music@3,2,3x2 map@0,4,6x5",
        "DESIGN_MOSAIC 13x7" to "map@0,0,4x7 clock@4,0,4x2 weather@8,0,5x2 speedometer@4,2,4x5 music@8,2,5x5",
        "DESIGN_MOSAIC 19x6" to "map@0,0,6x6 clock@6,0,6x2 weather@12,0,7x2 speedometer@6,2,6x4 music@12,2,7x4",
        "DESIGN_MOSAIC 7x11" to "clock@0,0,7x2 map@0,2,7x4 speedometer@0,6,3x3 weather@3,6,4x3 music@0,9,7x2",
        "DESIGN_MOSAIC 10x4" to "map@0,0,3x4 clock@3,0,3x1 weather@6,0,4x1 speedometer@3,1,3x3 music@6,1,4x3",
        "DESIGN_MOSAIC 12x4" to "map@0,0,4x4 clock@4,0,4x1 weather@8,0,4x1 speedometer@4,1,4x3 music@8,1,4x3",
        "DESIGN_MOSAIC 10x5" to "map@0,0,3x5 clock@3,0,3x2 weather@6,0,4x2 speedometer@3,2,3x3 music@6,2,4x3",
        "DESIGN_MOSAIC 16x9" to "map@0,0,5x9 clock@5,0,5x2 weather@10,0,6x2 speedometer@5,2,5x7 music@10,2,6x7",
        "DESIGN_MOSAIC 6x9" to "clock@0,0,6x2 map@0,2,6x4 speedometer@0,6,3x2 weather@3,6,3x2 music@0,8,6x1",
        "DESIGN_RING 13x7" to "map@0,0,3x4 weather@0,4,3x3 speedometer@3,0,7x7p music@10,0,3x4 trip@10,4,3x3",
        "DESIGN_RING 19x6" to "map@0,0,5x3 weather@0,3,5x3 speedometer@5,0,9x6p music@14,0,5x3 trip@14,3,5x3",
        "DESIGN_RING 7x11" to "speedometer@0,0,7x5p map@0,5,4x4 music@4,5,3x4 weather@0,9,4x2 trip@4,9,3x2",
        "DESIGN_RING 10x4" to "map@0,0,3x2 weather@0,2,3x2 speedometer@3,0,4x4p music@7,0,3x2 trip@7,2,3x2",
        "DESIGN_RING 12x4" to "map@0,0,3x2 weather@0,2,3x2 speedometer@3,0,6x4p music@9,0,3x2 trip@9,2,3x2",
        "DESIGN_RING 10x5" to "map@0,0,3x3 weather@0,3,3x2 speedometer@3,0,4x5p music@7,0,3x3 trip@7,3,3x2",
        "DESIGN_RING 16x9" to "map@0,0,4x5 weather@0,5,4x4 speedometer@4,0,8x9p music@12,0,4x5 trip@12,5,4x4",
        "DESIGN_RING 6x9" to "speedometer@0,0,6x4p map@0,4,3x3 music@3,4,3x3 weather@0,7,3x2 trip@3,7,3x2",
        "DESIGN_ROUND 13x7" to "music@0,0,4x5p weather@0,5,4x2 speedometer@4,0,5x2p car@4,2,5x5 clock@9,0,4x5p trip@9,5,4x2",
        "DESIGN_ROUND 19x6" to "music@0,0,6x4p weather@0,4,6x2 speedometer@6,0,7x2p car@6,2,7x4 clock@13,0,6x4p trip@13,4,6x2",
        "DESIGN_ROUND 7x11" to "speedometer@0,0,7x2p car@0,2,7x3 music@0,5,4x4p clock@4,5,3x4p weather@0,9,4x2 trip@4,9,3x2",
        "DESIGN_ROUND 10x4" to "music@0,0,3x3p weather@0,3,3x1 speedometer@3,0,4x1p car@3,1,4x3 clock@7,0,3x3p trip@7,3,3x1",
        "DESIGN_ROUND 12x4" to "music@0,0,3x3p weather@0,3,3x1 speedometer@3,0,6x1p car@3,1,6x3 clock@9,0,3x3p trip@9,3,3x1",
        "DESIGN_ROUND 10x5" to "music@0,0,3x4p weather@0,4,3x1 speedometer@3,0,4x1p car@3,1,4x4 clock@7,0,3x4p trip@7,4,3x1",
        "DESIGN_ROUND 16x9" to "music@0,0,5x7p weather@0,7,5x2 speedometer@5,0,6x2p car@5,2,6x7 clock@11,0,5x7p trip@11,7,5x2",
        "DESIGN_ROUND 6x9" to "speedometer@0,0,6x2p car@0,2,6x2 music@0,4,3x3p clock@3,4,3x3p weather@0,7,3x2 trip@3,7,3x2",
        "DESIGN_BOARDWALK 7x11" to "car@0,0,7x4 map@0,4,7x3 music@0,7,4x4 speedometer@4,7,3x4p",
        "DESIGN_BOARDWALK 6x9" to "car@0,0,6x3 map@0,3,6x3 music@0,6,3x3 speedometer@3,6,3x3p",
        "DESIGN_COCKPIT 13x7" to "speedometer@3,0,7x7p clock@0,0,3x3p weather@0,3,3x4 trip@10,0,3x3 music@10,3,3x4",
        "DESIGN_COCKPIT 19x6" to "speedometer@5,0,9x6p clock@0,0,5x3p weather@0,3,5x3 trip@14,0,5x3 music@14,3,5x3",
        "DESIGN_COCKPIT 7x11" to "speedometer@0,0,7x4p clock@0,4,3x3p weather@0,7,3x4 trip@3,4,4x3 music@3,7,4x4",
        "DESIGN_COCKPIT 10x4" to "speedometer@2,0,6x4p clock@0,0,2x2p weather@0,2,2x2 trip@8,0,2x2 music@8,2,2x2",
        "DESIGN_COCKPIT 12x4" to "speedometer@3,0,6x4p clock@0,0,3x2p weather@0,2,3x2 trip@9,0,3x2 music@9,2,3x2",
        "DESIGN_COCKPIT 10x5" to "speedometer@2,0,6x5p clock@0,0,2x2p weather@0,2,2x3 trip@8,0,2x2 music@8,2,2x3",
        "DESIGN_COCKPIT 16x9" to "speedometer@4,0,8x9p clock@0,0,4x4p weather@0,4,4x5 trip@12,0,4x4 music@12,4,4x5",
        "DESIGN_COCKPIT 6x9" to "speedometer@0,0,6x4p clock@0,4,3x2p weather@0,6,3x3 trip@3,4,3x2 music@3,6,3x3",
        "DESIGN_HORIZON 13x7" to "clock@0,0,13x5p weather@0,5,4x2 music@4,5,5x2 speedometer@9,5,4x2",
        "DESIGN_HORIZON 19x6" to "clock@0,0,19x4p weather@0,4,6x2 music@6,4,7x2 speedometer@13,4,6x2",
        "DESIGN_HORIZON 7x11" to "clock@0,0,7x7p weather@0,7,3x2 speedometer@3,7,4x2 music@0,9,7x2",
        "DESIGN_HORIZON 10x4" to "clock@0,0,10x3p weather@0,3,3x1 music@3,3,4x1 speedometer@7,3,3x1",
        "DESIGN_HORIZON 12x4" to "clock@0,0,12x3p weather@0,3,4x1 music@4,3,4x1 speedometer@8,3,4x1",
        "DESIGN_HORIZON 10x5" to "clock@0,0,10x3p weather@0,3,3x2 music@3,3,4x2 speedometer@7,3,3x2",
        "DESIGN_HORIZON 16x9" to "clock@0,0,16x7p weather@0,7,5x2 music@5,7,6x2 speedometer@11,7,5x2",
        "DESIGN_HORIZON 6x9" to "clock@0,0,6x5p weather@0,5,3x2 speedometer@3,5,3x2 music@0,7,6x2",
        )
    }

    @Test
    fun neverTwoCarsOnAPage() {
        // También en pantallas donde el mapa no cabe y su lugar lo toma el auto (Grafito).
        val more = grids + listOf(Grid(5, 3), Grid(4, 6), Grid(8, 3), Grid(3, 5))
        for (t in DESIGN_TEMPLATES) for (g in more) {
            val cars = t.layout(g, skip = noObd).count { it.type == TileTypes.CAR }
            assertTrue("${t.name} ${g.columns}x${g.rows}: $cars autos", cars <= 1)
        }
    }
}
