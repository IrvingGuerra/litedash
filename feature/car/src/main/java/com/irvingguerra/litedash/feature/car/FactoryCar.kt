// El auto de fábrica: tres imágenes de un mismo sedán (tres cuartos, desde arriba y de espaldas) que se pintan de tu
// color. Van en la APK (~110 KB entre todas): es lo que ve quien no ha bajado un modelo del catálogo.
package com.irvingguerra.litedash.feature.car

import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * Las vistas del auto de fábrica: su imagen, su máscara de pintura, el gris de la pintura a plena luz (lo mide
 * el empaque) y su tamaño.
 */
enum class FactoryView(@DrawableRes internal val image: Int, @DrawableRes internal val mask: Int, internal val gray: Float, internal val width: Int, height: Int) {
    /** Tres cuartos, con su sombra en el piso: el auto en su widget y en las tarjetas. */
    QUARTER(R.drawable.factory_car_quarter, R.drawable.factory_car_quarter_paint, 0.8f, 1200, 560),

    /** Desde arriba, con el frente hacia arriba, en la caja de [CAR_TOP_ASPECT] (sin sombra). */
    TOP(R.drawable.factory_car_top, R.drawable.factory_car_top_paint, 0.831f, 560, 1176),

    /** De espaldas, con su sombra: el de la carretera. */
    REAR(R.drawable.factory_car_rear, R.drawable.factory_car_rear_paint, 0.714f, 900, 760);

    /** Proporción (ancho / alto) de la imagen. */
    val aspect = width.toFloat() / height
}

private const val CACHE_BYTES = 8 * 1024 * 1024

/** Las últimas pintadas: el mismo auto sale en varios widgets y al volver de Ajustes no se vuelve a pintar. */
private val painted = object : LruCache<String, ImageBitmap>(CACHE_BYTES) {
    override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
}

/** Cuántas veces más chica se lee la imagen para dibujarla a [widthPx] sin perder nitidez (potencia de dos). */
internal fun FactoryView.sampleFor(widthPx: Int): Int {
    var sample = 1
    while (width / (sample * 2) >= widthPx) sample *= 2
    return sample
}

/** La vista pintada del [color], leída [sample] veces más chica; null si no hubo memoria. */
internal fun FactoryView.paint(resources: Resources, color: Color, sample: Int = 1): Bitmap? = try {
    val options = BitmapFactory.Options().apply {
        inSampleSize = sample
        inMutable = true
        inScaled = false
    }
    val base: Bitmap? = BitmapFactory.decodeResource(resources, image, options)
    val paint: Bitmap? = BitmapFactory.decodeResource(resources, mask, options)
    if (base != null && paint != null) {
        tint(base, paint, PaintShader(floatArrayOf(color.red, color.green, color.blue), gray, PaintFinish.SATIN, 0), null, null)
    }
    paint?.recycle()
    base
} catch (e: OutOfMemoryError) {
    painted.evictAll()
    null
}

/** La [view] del auto de fábrica en tu [color], para dibujarla a [widthPx] de ancho; null mientras se pinta. */
@Composable
fun rememberFactoryCar(view: FactoryView, color: Color, widthPx: Int): ImageBitmap? {
    val resources = LocalContext.current.resources
    val sample = if (widthPx > 0) view.sampleFor(widthPx) else 0
    val key = "${view.name}/$sample/${color.toArgb()}"
    // La anterior se queda hasta que esté la nueva: al probar colores no parpadea.
    var shown by remember(view) { mutableStateOf(painted.get(key)) }
    LaunchedEffect(key) {
        if (sample == 0) return@LaunchedEffect
        val image = painted.get(key) ?: withContext(Dispatchers.Default) { view.paint(resources, color, sample)?.asImageBitmap() }
        if (image != null) {
            painted.put(key, image)
            shown = image
        }
    }
    return shown
}

/** El auto de fábrica en su [view] y tu [color], a lo ancho del lugar. */
@Composable
fun FactoryCar(view: FactoryView, color: Color, modifier: Modifier = Modifier, onReady: (() -> Unit)? = null) {
    var widthPx by remember { mutableIntStateOf(0) }
    val image = rememberFactoryCar(view, color, widthPx)
    val ready by rememberUpdatedState(onReady)
    LaunchedEffect(image != null) { if (image != null) ready?.invoke() }
    Canvas(modifier.aspectRatio(view.aspect).onSizeChanged { widthPx = it.width }) { image?.let { drawFactoryCar(it) } }
}

/** [image] a todo el lienzo (que mide [FactoryView.aspect]). */
fun DrawScope.drawFactoryCar(image: ImageBitmap) =
    drawImage(image, dstOffset = IntOffset.Zero, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), filterQuality = FilterQuality.Medium)
