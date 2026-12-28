package com.irvingguerra.litedash.feature.dashboard

import org.junit.Assert.assertEquals
import org.junit.Test

/** Quitar una página: las de después se recorren con lo suyo y nada de las de antes se toca. */
class RemovePageTest {
    /** Lo guardado de [pages] páginas: la primera con las llaves de siempre, las demás con su número. */
    private fun saved(pages: Int): Map<String, Any?> = buildMap {
        put("fine_layout_8x6", "home")
        put("fine_saved_at_8x6", 10L)
        put("pages", pages)
        for (p in 1 until pages) {
            put("page_layout_${p}_8x6", "page$p")
            put("page_layout_${p}_6x8", "page$p-vertical")
            put("page_saved_at_${p}_8x6", p.toLong())
            put("page_background_$p", "bg$p")
            put("page_template_$p", "T$p")
        }
    }

    /** [all] con los cambios aplicados (null = se suelta). */
    private fun applied(all: Map<String, Any?>, changes: Map<String, Any?>) =
        (all + changes).filterValues { it != null }

    @Test
    fun theLaterPagesMoveBackWithTheirLayoutsAndBackground() {
        val all = saved(5)
        val after = applied(all, withoutPage(all, page = 2, count = 5))
        // La primera y la 1 quedan igual.
        assertEquals("home", after["fine_layout_8x6"])
        assertEquals(10L, after["fine_saved_at_8x6"])
        assertEquals("page1", after["page_layout_1_8x6"])
        assertEquals("bg1", after["page_background_1"])
        // La 3 pasa a ser la 2 y la 4 la 3, con sus dos cuadrículas, su hora y su fondo.
        assertEquals("page3", after["page_layout_2_8x6"])
        assertEquals("page3-vertical", after["page_layout_2_6x8"])
        assertEquals(3L, after["page_saved_at_2_8x6"])
        assertEquals("bg3", after["page_background_2"])
        // Y la plantilla que se le puso.
        assertEquals("T3", after["page_template_2"])
        assertEquals("page4", after["page_layout_3_8x6"])
        assertEquals("bg4", after["page_background_3"])
        // De la última (ya copiada) no queda nada.
        assertEquals(emptyList<String>(), after.keys.filter { it.contains("_4_") || it.endsWith("_4") })
    }

    @Test
    fun removingTheLastPageOnlyLetsItGo() {
        val all = saved(3)
        val after = applied(all, withoutPage(all, page = 2, count = 3))
        assertEquals("page1", after["page_layout_1_8x6"])
        assertEquals("bg1", after["page_background_1"])
        assertEquals(emptyList<String>(), after.keys.filter { it.contains("_2_") || it.endsWith("_2") })
    }

    @Test
    fun aPageWithoutBackgroundLeavesNoneBehind() {
        // La 3 nunca eligió fondo: la 2 (que recibe lo de la 3) se queda sin el suyo viejo.
        val all = saved(4) - "page_background_3"
        val after = applied(all, withoutPage(all, page = 2, count = 4))
        assertEquals(null, after["page_background_2"])
        assertEquals("page3", after["page_layout_2_8x6"])
    }

    /** La imagen propia de cada página va con ella: se recorre, y la de la página quitada se suelta. */
    @Test
    fun eachPageKeepsItsOwnImageWhenOneIsRemoved() {
        // La 0, la 2 y la 4 con imagen propia; la 1 y la 3 con la de todas.
        val all = saved(5) + mapOf("page_image_0" to "k0", "page_image_2" to "k2", "page_image_4" to "k4")
        val after = applied(all, withoutPage(all, page = 2, count = 5))
        assertEquals("k0", after["page_image_0"])
        // La que era la 4 es ahora la 3; la de la página quitada (k2) ya no es de nadie.
        assertEquals("k4", after["page_image_3"])
        assertEquals(setOf("page_image_0", "page_image_3"), after.keys.filter { it.startsWith("page_image_") }.toSet())
        // Quitar la que no tiene imagen propia entre dos que sí: la de después conserva la suya.
        val other = applied(all, withoutPage(all, page = 1, count = 5))
        assertEquals("k2", other["page_image_1"])
        assertEquals("k4", other["page_image_3"])
        assertEquals(setOf("page_image_0", "page_image_1", "page_image_3"), other.keys.filter { it.startsWith("page_image_") }.toSet())
    }

    // F255F2: la primera también se puede quitar; la 2 toma su lugar con las llaves de siempre.
    @Test
    fun reportF255F2_theFirstPageCanGoAndTheSecondTakesItsPlace() {
        val all = saved(3)
        val after = applied(all, withoutPage(all, page = 0, count = 3))
        assertEquals("page1", after["fine_layout_8x6"])
        assertEquals("page1-vertical", after["fine_layout_6x8"])
        assertEquals("page2", after["page_layout_1_8x6"])
        assertEquals(null, after["page_layout_2_8x6"])
        assertEquals("bg1", after["page_background_0"])
    }

    /** El fondo de un Diseño que termina de bajar va a su página, aunque su número haya cambiado. */
    @Test
    fun aPageIsFollowedWhileOthersAreRemoved() {
        assertEquals(1, pageAfter(1, emptyList()))
        // Se quita la primera: la 1 es ahora la 0; quitar una de después no la mueve.
        assertEquals(0, pageAfter(1, listOf(0)))
        assertEquals(1, pageAfter(1, listOf(2)))
        // La 3: se quita la 1 (queda en 2) y luego la 0 (queda en 1).
        assertEquals(1, pageAfter(3, listOf(1, 0)))
        // Se quita ella misma (ya con otro número).
        assertEquals(null, pageAfter(2, listOf(2)))
        assertEquals(null, pageAfter(2, listOf(0, 1)))
    }

    @Test
    fun theOldGridOfTheFirstPageDoesNotComeBack() {
        val all = saved(2) + mapOf("layout_5x3" to "a\tclock\t0\t0\t1\t1\t", "saved_at_5x3" to 7L, "fine_layout_10x6" to "x", "fine_saved_at_10x6" to 7L)
        val after = applied(all, withoutPage(all, page = 0, count = 2))
        assertEquals(null, after["fine_layout_10x6"])
        assertEquals(emptyMap<String, Any>(), fineCopies(after))
    }
}
