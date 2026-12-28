package com.irvingguerra.litedash.feature.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * El recorte de la ruta a la vista ([clipToView]): es la defensa contra Android ≤ 8.1, que no dibuja trazos más grandes
 * que la textura de la GPU. Si alguien lo quita, estas pruebas truenan.
 */
class ClipToViewTest {
    /** Sin giro ni perspectiva: el plano es la pantalla. */
    private val flat = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
    private val out = FloatArray(4)

    @Test
    fun segmentThatCrossesTheViewIsCutAtTheMargin() {
        assertTrue(clipToView(flat, 1000f, 600f, 10f, -50_000f, 300f, 50_000f, 300f, out))
        assertEquals(-10f, out[0], 0.05f)
        assertEquals(300f, out[1], 0.01f)
        assertEquals(1010f, out[2], 0.05f)
        assertEquals(300f, out[3], 0.01f)
    }

    @Test
    fun segmentInsideStaysTheSame() {
        assertTrue(clipToView(flat, 1000f, 600f, 10f, 100f, 100f, 900f, 500f, out))
        assertEquals(100f, out[0], 0.001f)
        assertEquals(100f, out[1], 0.001f)
        assertEquals(900f, out[2], 0.001f)
        assertEquals(500f, out[3], 0.001f)
    }

    @Test
    fun segmentOutsideIsDropped() {
        assertFalse(clipToView(flat, 1000f, 600f, 10f, -500f, -500f, 2000f, -100f, out))
        assertFalse(clipToView(flat, 1000f, 600f, 10f, 2000f, 0f, 3000f, 600f, out))
    }

    @Test
    fun theRibbonFitsInAnOldGpuTexture() {
        // 1920×1080 a densidad 1.5: ~238 px de franja. Con el margen de los carriles medía hasta 9404 px.
        assertTrue(clipRibbon(flat, 1920f, 1080f, 238f, -50_000f, 800f, 50_000f, 800f, out))
        assertTrue("${out[2] - out[0]}", out[2] - out[0] + 238f < 4096f)
    }

    @Test
    fun behindTheCameraIsCut() {
        // w = 1 − y/1000: pasando y = 700 queda detrás de lo más cercano que se dibuja.
        val m = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, -0.001f, 1f)
        assertTrue(clipToView(m, 1000f, 100_000f, 0f, 0f, 0f, 0f, 5000f, out))
        assertEquals(0f, out[1], 0.01f)
        assertEquals(700f, out[3], 0.5f)
        assertFalse(clipToView(m, 1000f, 100_000f, 0f, 0f, 800f, 0f, 5000f, out))
    }

    @Test
    fun longRouteInTheTiltedMapLandsInsideTheView() {
        // Una ruta muy larga que pasa por tu posición, en el mapa inclinado: lo que queda cabe en la vista (más el margen).
        val w = 1920f
        val h = 720f
        val margin = 24f
        val p = MapProjection.of(w, h, w / 2, h * 0.78f, turn = 30f, tilt = 1f, density = 1.5f)
        val at = FloatArray(3)
        assertTrue(p.toPlane(w / 2, h * 0.78f, at))
        val screen = FloatArray(3)
        for ((dx, dy) in listOf(0f to 1f, 1f to 0f, 0.6f to 0.8f)) {
            val far = 100_000f
            val ok = clipToView(p.values, w, h, margin, at[0] - dx * far, at[1] - dy * far, at[0] + dx * far, at[1] + dy * far, out)
            assertTrue(ok)
            for (end in 0..1) {
                assertTrue(p.toScreen(out[2 * end], out[2 * end + 1], screen))
                val slack = 3f
                assertTrue("x=${screen[0]}", screen[0] in -margin - slack..w + margin + slack)
                assertTrue("y=${screen[1]}", screen[1] in -margin - slack..h + margin + slack)
            }
        }
    }
}
