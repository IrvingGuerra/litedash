package com.irvingguerra.litedash.feature.map

import com.irvingguerra.litedash.feature.map.LdmWriter.Edge
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Las calles que vas a cruzar ([crossingsAhead], [keepCrossings], [abbreviate]). */
class CrossStreetsTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val opened = ArrayList<RoadGraph>()

    @After
    fun closeAll() = opened.forEach { it.close() }

    /**
     * Avenida al este con cruces cada ~105 m: en el 1 una calle que cruza (dos tramos con el mismo nombre, al norte y al
     * sur), en el 2 una «T» al norte y una calle sin nombre al sur, en el 3 la avenida sigue derecho con otro nombre.
     * Una calle paralela al norte sin conexión no se cruza nunca.
     */
    private fun grid(): RoadGraph {
        val pts = listOf(
            intArrayOf(LAT0, LON0), intArrayOf(LAT0, LON0 + STEP), intArrayOf(LAT0, LON0 + 2 * STEP), intArrayOf(LAT0, LON0 + 3 * STEP),
            intArrayOf(LAT0, LON0 + 4 * STEP),
            intArrayOf(LAT0 + STEP, LON0 + STEP), intArrayOf(LAT0 - STEP, LON0 + STEP), // 5, 6: Calle Morelos
            intArrayOf(LAT0 + STEP, LON0 + 2 * STEP), intArrayOf(LAT0 - STEP, LON0 + 2 * STEP), // 7: T; 8: sin nombre
            intArrayOf(LAT0 + 300, LON0), intArrayOf(LAT0 + 300, LON0 + 4 * STEP), // 9, 10: paralela suelta
        )
        val edges = listOf(
            Edge(0, 1, name = "Avenida Juárez"), Edge(1, 2, name = "Avenida Juárez"), Edge(2, 3, name = "Avenida Juárez"),
            Edge(3, 4, name = "Avenida Hidalgo"),
            Edge(1, 5, name = "Calle Morelos"), Edge(1, 6, name = "Calle Morelos"),
            Edge(2, 7, name = "Allende"), Edge(2, 8),
            Edge(9, 10, name = "Paralela"),
        )
        val file = tmp.newFile()
        LdmWriter.write(file, pts, edges, emptyList())
        return RoadGraph.open(file)!!.also { opened += it }
    }

    @Test
    fun walksTheStreetAndNamesEachCrossingOnce() {
        val g = grid()
        val c = crossingsAhead(g, LAT0 / 1e6, (LON0 + 200) / 1e6, 90f, 400.0)
        assertEquals(listOf("C. Morelos", "Allende"), c.map { it.name })
        // ~84 m y ~189 m adelante, con el globito sobre la calle que cruza.
        assertTrue(c[0].aheadM in 75.0..95.0)
        assertTrue(c[1].aheadM in 180.0..200.0)
        assertTrue(c[1].labelLat > c[1].lat)
    }

    /** Tu tramo dobla antes del cruce: «derecho» es hacia donde llegas, no hacia donde vas ahora. */
    @Test
    fun theFirstCrossingIsMeasuredFromTheWayYouArrive() {
        // Al este y luego al norte (un tramo en L sin nombre); en el cruce sigue al norte y una calle sale al este.
        val corner = intArrayOf(LAT0, LON0 + STEP)
        val pts = listOf(
            intArrayOf(LAT0, LON0), intArrayOf(LAT0 + STEP, LON0 + STEP), intArrayOf(LAT0 + 2 * STEP, LON0 + STEP),
            intArrayOf(LAT0 + STEP, LON0 + 2 * STEP),
        )
        val file = tmp.newFile()
        LdmWriter.write(file, pts, listOf(Edge(0, 1, listOf(corner)), Edge(1, 2, name = "Sigue"), Edge(1, 3, name = "Cruza")), emptyList())
        val g = RoadGraph.open(file)!!.also { opened += it }
        assertEquals(listOf("Cruza"), crossingsAhead(g, LAT0 / 1e6, (LON0 + 200) / 1e6, 90f, 400.0).map { it.name })
    }

    @Test
    fun goingTheOtherWayFindsThemInReverseAndRespectsTheReach() {
        val g = grid()
        val c = crossingsAhead(g, LAT0 / 1e6, (LON0 + 3 * STEP - 200) / 1e6, 270f, 150.0)
        assertEquals(listOf("Allende"), c.map { it.name })
    }

    @Test
    fun theRenamedContinuationAndThePassedCrossingDoNotCount() {
        val g = grid()
        // Recién pasado el cruce 1: queda Allende; Hidalgo (la misma avenida con otro nombre) nunca sale.
        val c = crossingsAhead(g, LAT0 / 1e6, (LON0 + STEP + 50) / 1e6, 90f, 400.0)
        assertEquals(listOf("Allende"), c.map { it.name })
    }

    @Test
    fun onAnUnnamedRoadItGoesStraightInsteadOfIntoAnUnnamedSideRoad() {
        // Camino sin nombre al este; en el cruce 1 sale otro sin nombre al norte y sigue derecho uno sin nombre que
        // después cruza «Real». Antes el recorrido se iba al norte (mismo texto vacío = «misma calle»).
        val pts = listOf(
            intArrayOf(LAT0, LON0), intArrayOf(LAT0, LON0 + STEP), intArrayOf(LAT0 + STEP, LON0 + STEP),
            intArrayOf(LAT0, LON0 + 2 * STEP), intArrayOf(LAT0 + STEP, LON0 + 2 * STEP), intArrayOf(LAT0 - STEP, LON0 + 2 * STEP),
        )
        val edges = listOf(
            Edge(0, 1), Edge(1, 2), Edge(1, 3, name = "Camino Viejo"), Edge(3, 4, name = "Real"), Edge(3, 5, name = "Real"),
        )
        val file = tmp.newFile()
        LdmWriter.write(file, pts, edges, emptyList())
        val g = RoadGraph.open(file)!!.also { opened += it }
        val c = crossingsAhead(g, LAT0 / 1e6, (LON0 + 200) / 1e6, 90f, 400.0)
        assertEquals(listOf("Real"), c.map { it.name })
    }

    @Test
    fun followsACurve() {
        // La calle dobla 40° en su cruce 1 (sin cambiar de nombre) y después la cruza otra.
        val pts = listOf(
            intArrayOf(LAT0, LON0), intArrayOf(LAT0, LON0 + STEP), intArrayOf(LAT0 + 640, LON0 + STEP + 760),
            intArrayOf(LAT0 + 640 - 760, LON0 + STEP + 760 + 640), intArrayOf(LAT0 + 640 + 760, LON0 + STEP + 760 - 640),
        )
        val edges = listOf(
            Edge(0, 1, name = "Curva"), Edge(1, 2, name = "Curva"), Edge(2, 3, name = "Rua Nova"), Edge(2, 4, name = "Rua Nova"),
        )
        val file = tmp.newFile()
        LdmWriter.write(file, pts, edges, emptyList())
        val g = RoadGraph.open(file)!!.also { opened += it }
        val c = crossingsAhead(g, LAT0 / 1e6, (LON0 + 200) / 1e6, 90f, 260.0)
        assertEquals(listOf("R. Nova"), c.map { it.name })
    }

    @Test
    fun aJitteryHeadingKeepsTheOnesStillAheadAndDropsThePassedOnes() {
        val seen = HashMap<String, Long>()
        val lat = LAT0 / 1e6
        val lon = LON0 / 1e6
        val ahead = CrossStreet("Allende", lat, lon + 0.001, lat, lon + 0.001, 100.0)
        val behind = CrossStreet("Morelos", lat, lon - 0.0002, lat, lon - 0.0002, 20.0)
        val first = keepCrossings(listOf(ahead, behind), emptyList(), lat, lon - 0.0005, 90f, 0L, seen)
        assertEquals(2, first.size)
        // La siguiente búsqueda no ve ninguna: la de adelante se queda; la que ya quedó atrás se va.
        val second = keepCrossings(emptyList(), first, lat, lon, 90f, 1_000L, seen)
        assertEquals(listOf("Allende"), second.map { it.name })
        // Pasados 12 s sin verla, se va aunque siga adelante.
        assertTrue(keepCrossings(emptyList(), second, lat, lon, 90f, 14_000L, seen).isEmpty())
    }

    @Test
    fun abbreviatesOnlyCommonPrefixesAndSuffixes() {
        assertEquals("Av. Juárez", abbreviate("Avenida Juárez"))
        assertEquals("Main St", abbreviate("Main Street"))
        assertEquals("Calle", abbreviate("Calle"))
        assertEquals("Callejón del Beso", abbreviate("Callejón del Beso"))
        assertEquals("Hauptstr.", abbreviate("Hauptstraße"))
    }

    @Test
    fun reachFollowsTheSpeed() {
        assertEquals(150.0, crossReach(null), 0.01)
        assertEquals(150.0, crossReach(30f), 0.01)
        assertEquals(200.0, crossReach(60f), 0.01)
        assertEquals(260.0, crossReach(120f), 0.01)
    }

    private companion object {
        const val LAT0 = 19_400_000
        const val LON0 = -99_100_000

        /** ~105 m de longitud a esta latitud. */
        const val STEP = 1_000
    }
}
