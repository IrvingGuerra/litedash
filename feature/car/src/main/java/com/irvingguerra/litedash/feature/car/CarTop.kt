package com.irvingguerra.litedash.feature.car

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.withTransform

// La caja del auto desde arriba (el frente hacia arriba): las zonas del Taller se señalan con fracciones de ella.
private const val TOP_WIDTH = 200f
private const val TOP_HEIGHT = 420f

/** Proporción (ancho / alto) de la caja del auto visto desde arriba. */
const val CAR_TOP_ASPECT = TOP_WIDTH / TOP_HEIGHT

/**
 * El auto desde arriba para el Taller: el render del paquete de [p] si lo trae (lo baja
 * aparte [CarRepository.fetchTopView]) con tu color y acabado ([paint], como el auto 3D) o, si no, el auto de
 * fábrica en tu color. Los dos en la misma caja ([CAR_TOP_ASPECT]), así las zonas del Taller caen en el mismo lugar.
 */
@Composable
fun CarTop(repo: CarRepository, p: CarPackage?, paint: CarPaint, modifier: Modifier = Modifier, onReady: (() -> Unit)? = null) {
    // Con la llave del paquete: si se actualiza (llega sin vista desde arriba), se vuelve a pedir.
    LaunchedEffect(p) { repo.fetchTopView(p) }
    if (p?.topView != true) {
        return FactoryCar(FactoryView.TOP, paint.color, modifier.drawBehind { boxShadow() }, onReady)
    }
    // La sombra sale junto con el auto (sola, un instante, se veía rara).
    var ready by remember(p) { mutableStateOf(false) }
    Box(modifier.aspectRatio(CAR_TOP_ASPECT)) {
        if (ready) Canvas(Modifier.fillMaxSize()) { boxShadow() }
        CarTopImage(repo, p, paint, Modifier.fillMaxSize()) {
            ready = true
            onReady?.invoke()
        }
    }
}

/** Sombra suave en el piso, apenas más grande que el auto, a la medida de la caja. */
private fun DrawScope.boxShadow() {
    val s = size.width / TOP_WIDTH
    withTransform({ scale(s, s, pivot = Offset.Zero) }) {
        val center = Offset(TOP_WIDTH / 2, TOP_HEIGHT / 2 + 6f)
        val radius = 118f
        withTransform({ scale(1f, TOP_HEIGHT / TOP_WIDTH, pivot = center) }) {
            drawCircle(Brush.radialGradient(listOf(Color.Black.copy(alpha = 0.45f), Color.Transparent), center, radius), radius, center)
        }
    }
}
