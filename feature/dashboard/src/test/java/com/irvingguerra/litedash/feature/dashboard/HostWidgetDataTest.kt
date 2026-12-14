package com.irvingguerra.litedash.feature.dashboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Los números de los widgets de otras apps (PLAN_1.12 §4.2–4.4, W1): quién los usa y cuándo pasan a pendientes. */
class HostWidgetDataTest {
    private fun widget(id: String, w: Int?, col: Int = 0, provider: String = "com.app/.Clock") =
        Tile(id, TileTypes.HOST_WIDGET, col, 0, 4, 4, if (w != null) HostWidgetData.of(w, provider) else "p=$provider", plain = true)

    private fun clock(id: String) = Tile(id, TileTypes.CLOCK, 8, 0, 4, 2)
    private fun layout(vararg t: Tile) = formatLayout(t.toList())

    @Test
    fun theDataKeepsNumberProviderAndHint() {
        val d = HostWidgetData.of(7, "com.app/.Clock")
        assertEquals(7, HostWidgetData.id(d))
        assertEquals("com.app/.Clock", HostWidgetData.provider(d))
        assertEquals("p=com.app/.Clock", HostWidgetData.pending(d))
        val saved = HostWidgetData.forDesign(d)
        assertNull("un Diseño tuyo nunca guarda el número, solo la pista", HostWidgetData.id(saved))
        assertEquals(7, HostWidgetData.hint(saved))
        assertEquals(HostWidgetData.of(7, "com.app/.Clock"), HostWidgetData.fromDesign(saved, 7))
        assertEquals("p=com.app/.Clock", HostWidgetData.fromDesign(saved, null))
    }

    @Test
    fun inUseCountsEveryGridEveryPageAndTheUndo() {
        val all = mapOf(
            "fine_layout_20x10" to layout(widget("a", 1), clock("c")),
            "fine_layout_10x20" to layout(widget("a", 1)),
            "page_layout_2_20x10" to layout(widget("b", 2)),
            "fine_saved_at_20x10" to 5L,
            "my_other_pref" to "w=99",
        )
        val undo = layout(widget("u", 3))
        assertEquals(setOf(1, 2, 3), hostWidgetIdsInUse(all, listOf(undo)))
        // Un lugar pendiente o una pista no cuentan.
        assertEquals(emptySet<Int>(), hostWidgetIdsInUse(mapOf("fine_layout_8x6" to layout(widget("p", null)))))
    }

    @Test
    fun neverTheSameNumberInTwoPlaces() {
        val all = mapOf(
            "fine_layout_20x10" to layout(widget("a", 1)),
            // La misma página en otra cuadrícula: es el mismo lugar, se queda.
            "fine_layout_10x20" to layout(widget("a", 1)),
            // Otra página con el mismo número: pasa a pendiente.
            "page_layout_1_20x10" to layout(widget("x", 1), widget("y", 1, col = 5)),
        )
        val fixes = hostWidgetFixes(all, owned = setOf(1))
        assertEquals(setOf("page_layout_1_20x10"), fixes.keys)
        assertEquals(emptyList<Int>(), hostWidgetIds(fixes.getValue("page_layout_1_20x10")))
        // Repetido en un mismo acomodo: el primero se queda.
        val twice = hostWidgetFixes(mapOf("fine_layout_8x6" to layout(widget("a", 4), widget("b", 4, col = 5))), owned = setOf(4))
        assertEquals(listOf(4), hostWidgetIds(twice.getValue("fine_layout_8x6")))
    }

    @Test
    fun aNumberThatIsNotOursBecomesPendingWithItsProvider() {
        val all = mapOf("fine_layout_20x10" to layout(widget("a", 1), widget("b", 2, col = 5), clock("c")))
        val text = hostWidgetFixes(all, owned = setOf(2)).getValue("fine_layout_20x10")
        val tiles = parseLayout(text)
        assertEquals("p=com.app/.Clock", tiles.first { it.id == "a" }.data)
        assertEquals(2, HostWidgetData.id(tiles.first { it.id == "b" }.data))
        // Nada más cambia: el lugar, el tamaño, sin tarjeta y los demás widgets.
        assertEquals(widget("a", null).copy(data = "p=com.app/.Clock"), tiles.first { it.id == "a" })
        assertEquals(clock("c"), tiles.first { it.id == "c" })
    }

    @Test
    fun withoutKnowingWhatIsOursOnlyTheRepeatedChange() {
        // Un «no sé de ese widget» pasajero de Android nunca debe soltar ni reescribir nada: sin lista, solo lo repetido.
        val all = mapOf("fine_layout_20x10" to layout(widget("a", 1)))
        assertTrue(hostWidgetFixes(all, owned = null).isEmpty())
    }

    @Test
    fun removingOrChangingAWidgetDoesTheSameInTheOtherGridsOfThePage() {
        val before = listOf(widget("a", 1), widget("b", 2, col = 5))
        val after = listOf(widget("b", 3, col = 5, provider = "com.app/.Agenda"))
        val changes = hostChanges(before, after)
        assertEquals(setOf(1), changes.gone)
        assertEquals(mapOf(2 to HostWidgetData.of(3, "com.app/.Agenda")), changes.moved)
        val other = layout(widget("a", 1), widget("b", 2), clock("c"))
        val synced = parseLayout(syncedHostWidgets(other, changes)!!)
        assertEquals(listOf("b", "c"), synced.map { it.id })
        assertEquals(3, HostWidgetData.id(synced.first().data))
        assertNull("sin widgets de otras apps no cambia", syncedHostWidgets(layout(clock("c")), changes))
    }

    @Test
    fun aPendingPlaceThatGetsItsWidgetGetsItInTheOtherGridsToo() {
        val changes = hostChanges(listOf(widget("a", null)), listOf(widget("a", 8)))
        assertEquals(mapOf("a" to HostWidgetData.of(8, "com.app/.Clock")), changes.filled)
        val other = parseLayout(syncedHostWidgets(layout(widget("a", null, col = 2)), changes)!!)
        assertEquals(8, HostWidgetData.id(other.single().data))
        assertEquals("se queda en su lugar de esa cuadrícula", 2, other.single().col)
    }

    @Test
    fun removingAPageFreesItsNumbers() {
        val all = mapOf(
            "fine_layout_20x10" to layout(widget("a", 1)),
            "page_layout_1_20x10" to layout(widget("b", 2)),
            "page_layout_2_20x10" to layout(widget("c", 3)),
            "pages" to 3,
        )
        val after = (all + withoutPage(all, page = 1, count = 3)).filterValues { it != null }
        assertEquals(setOf(1, 3), hostWidgetIdsInUse(after))
    }

    @Test
    fun aRestoredBackupGivesPendingPlaces() {
        // Los números de otra pantalla no valen aquí: todos pasan a pendientes con su proveedor, en todas las páginas.
        val all = mapOf(
            "fine_layout_20x10" to layout(widget("a", 4), clock("c")),
            "page_layout_2_10x20" to layout(widget("b", 9, provider = "com.app/.Agenda")),
        )
        val fixed = (all + hostWidgetFixes(all, owned = emptySet())).filterValues { it is String }
        assertEquals(emptySet<Int>(), hostWidgetIdsInUse(fixed))
        assertEquals("p=com.app/.Agenda", parseLayout(fixed.getValue("page_layout_2_10x20") as String).single().data)
    }

    @Test
    fun theKeyTellsItsPage() {
        assertEquals(0, pageOfKey("fine_layout_20x10"))
        assertEquals(3, pageOfKey("page_layout_3_20x10"))
        assertNull(pageOfKey("page_saved_at_3_20x10"))
        assertNull(pageOfKey("layout_10x5"))
    }

    // Auditoría 1.12.1 (bloque 03, A11): las reglas del tamaño de un widget de otra app (PLAN_1.12 §4.5 y §10.12).
    private fun cells(
        minW: Float, minH: Float, targetW: Int = 0, targetH: Int = 0, maxW: Float = 0f, maxH: Float = 0f,
        minResizeW: Float = 0f, minResizeH: Float = 0f, grid: Grid? = Grid(20, 10),
    ) = hostWidgetCells(minW, minH, targetW, targetH, maxW, maxH, minResizeW, minResizeH, 50f, 50f, grid, gap = 6, minCells = 2)

    private fun assertCells(expected: List<Int>, c: HostWidgetCells?) =
        assertEquals(expected, c?.let { listOf(it.width, it.height, it.minWidth, it.minHeight) })

    @Test
    fun cellsComeFromTheMinimumWithTheGapAndAtLeastTwo() {
        // (110 + 2·6) / 50 → 3; (40 + 12) / 50 → 2.
        assertCells(listOf(3, 2, 3, 2), cells(110f, 40f))
        // Uno diminuto pide al menos 2 × 2.
        assertCells(listOf(2, 2, 2, 2), cells(10f, 10f))
    }

    @Test
    fun targetCellsGrowItButNeverBelowTheMinimum() {
        // 4 × 2 celdas de launcher = 266 × 118 dp → 6 × 3 nuestras.
        assertCells(listOf(6, 3, 6, 3), cells(110f, 40f, targetW = 4, targetH = 2))
        // Destino menor que el mínimo: manda el mínimo (300 dp → 7).
        assertCells(listOf(7, 2, 7, 2), cells(300f, 40f, targetW = 2))
        // El máximo corta al destino: 150 dp → 4.
        assertCells(listOf(4, 2, 4, 2), cells(110f, 40f, targetW = 4, maxW = 150f))
    }

    @Test
    fun minResizeOnlyLowersTheLeastSize() {
        // Se deja achicar a 90 dp: lo menos baja a 3, lo normal sigue en 5.
        assertCells(listOf(5, 2, 3, 2), cells(200f, 40f, minResizeW = 90f))
        // Sin «se deja achicar» (0) o con un minResize mayor que lo normal, lo menos es lo normal.
        assertCells(listOf(5, 2, 5, 2), cells(200f, 40f))
        assertCells(listOf(5, 2, 5, 2), cells(200f, 40f, minResizeW = 250f))
        assertCells(listOf(2, 5, 2, 3), cells(40f, 200f, minResizeH = 90f))
    }

    @Test
    fun aWidgetThatDoesNotFitIsNotOfferedAndOneThatShrinksIsCapped() {
        // Ni su mínimo cabe en 4 × 4: no se ofrece.
        assertNull(cells(300f, 40f, grid = Grid(4, 4)))
        assertNull(cells(40f, 300f, grid = Grid(4, 4)))
        // Si se deja achicar a 3, cabe: se pone con lo que da la cuadrícula.
        assertCells(listOf(4, 2, 3, 2), cells(300f, 40f, minResizeW = 90f, grid = Grid(4, 4)))
        // Sin cuadrícula (aún no se arma) no hay tope.
        assertCells(listOf(7, 2, 7, 2), cells(300f, 40f, grid = null))
    }

    // Auditoría 1.12.1 (bloque 03, A1): el widget que no dio su información al encender vuelve solo, sin sondeo eterno.
    @Test
    fun aMissingWidgetIsRetriedAFewTimesAndThenStops() {
        val delays = generateSequence(0) { it + 1 }.map(::hostWidgetRetryMs).takeWhile { it != null }.toList()
        assertTrue("hay reintentos", delays.isNotEmpty())
        assertTrue("el primero es pronto", delays.first()!! <= 5_000)
        assertEquals("cada uno espera más que el anterior", delays, delays.sortedBy { it })
        assertTrue("terminan en menos de 10 min", delays.sumOf { it!! } < 10 * 60_000)
        assertNull("después ya no (solo avisos de Android o volver a la vista)", hostWidgetRetryMs(delays.size))
        assertNull(hostWidgetRetryMs(100))
    }
}
