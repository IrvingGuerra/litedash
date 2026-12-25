package com.irvingguerra.litedash.feature.music

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.unit.dp
import com.irvingguerra.litedash.core.ui.DesignShow
import com.irvingguerra.litedash.core.ui.LocalColors
import com.irvingguerra.litedash.core.ui.LocalWidgetPreview
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sin

/** Cómo se dibujan las ondas del widget Música; [stored] es lo que se guarda en sus opciones ("waves=…"). */
enum class WaveStyle(val stored: String) {
    WAVE("wave"), BARS("bars"), BLOCKS("blocks"), SAND("sand");

    companion object {
        fun of(stored: String?) = entries.firstOrNull { it.stored == stored }
    }
}

/**
 * Qué tan alta va la banda [i] de [n] en el segundo [t], de 0 a 1. No lee el sonido (eso pide el permiso del
 * micrófono y en muchas pantallas la música ni pasa por Android): es un vaivén con golpes, más fuerte en los graves.
 */
internal fun waveLevel(i: Int, n: Int, t: Float): Float {
    val x = i.toFloat() / n
    val beat = abs(sin(t * 6.2832f)).pow(6)
    val bass = (1f - x) * (1f - x)
    val v = 0.30f + 0.22f * sin(t * 2.3f + i * 0.9f) * sin(t * 1.1f + i * 2.3f) + 0.18f * sin(t * 3.7f + i * 1.7f) + 0.35f * beat * bass
    return v.coerceIn(0.06f, 1f)
}

/** Cada cuánto se dibuja un cuadro nuevo: ~24 por segundo, de sobra para esto y ligero para las pantallas lentas. */
private const val FRAME_MS = 40L

/**
 * Las ondas en la parte baja de la tarjeta, del color de realce. Solo se mueven mientras [playing] (o en la
 * demostración al aplicar un Diseño); en pausa quedan quietas y no se dibuja ningún cuadro nuevo.
 */
@Composable
internal fun BoxScope.MusicWaves(style: WaveStyle, playing: Boolean) {
    val color = LocalColors.current.accent
    val show = DesignShow.level
    // En la vista previa de las opciones se mueven siempre: así se elige viendo cada estilo.
    val preview = LocalWidgetPreview.current
    val moving = playing || preview || show != null
    var time by remember { mutableFloatStateOf(0f) }
    if (moving) LaunchedEffect(Unit) {
        var last = 0L
        while (true) {
            // Duerme entre cuadros: no despierta en cada refresco de la pantalla.
            delay(FRAME_MS)
            withFrameNanos { now ->
                if (last != 0L) time += ((now - last) / 1e9f).coerceAtMost(0.1f)
                last = now
            }
        }
    }
    val path = remember { Path() }
    Canvas(Modifier.matchParentSize()) {
        val t = time
        // En pausa, una línea baja y quieta; en la demostración crecen con ella.
        val gain = if (!moving) 0f else if (playing || preview) 1f else (show ?: 0f)
        val high = size.height * 0.55f
        val base = size.height
        val n = (size.width / 14.dp.toPx()).toInt().coerceIn(10, 56)
        val step = size.width / n
        fun level(i: Int) = 0.06f + (waveLevel(i, n, t) - 0.06f) * gain
        when (style) {
            WaveStyle.BARS -> for (i in 0 until n) {
                val h = high * level(i)
                drawRoundRect(color.copy(alpha = 0.34f), Offset(i * step + step * 0.2f, base - h), Size(step * 0.6f, h), CornerRadius(step * 0.3f))
            }
            WaveStyle.BLOCKS -> {
                // Cuadrícula más fina que las barras: en una tarjeta baja siguen cabiendo varios pisos.
                val columns = n * 3 / 2
                val side = size.width / columns
                val cell = side * 0.72f
                val rows = (high / side).toInt().coerceAtLeast(1)
                for (i in 0 until columns) {
                    val lit = (level(i * n / columns) * rows + 0.5f).toInt().coerceAtLeast(1)
                    for (r in 0 until lit) {
                        val top = r == lit - 1
                        drawRect(color.copy(alpha = if (top) 0.5f else 0.24f), Offset(i * side + (side - cell) / 2, base - (r + 1) * side + (side - cell) / 2), Size(cell, cell))
                    }
                }
            }
            WaveStyle.SAND -> {
                val r = 1.6.dp.toPx()
                for (i in 0 until n) {
                    val h = high * level(i)
                    for (k in 0 until 5) {
                        // Granos que cuelgan de la cresta, cada uno con su corrimiento fijo.
                        val fall = k / 5f
                        val jitter = sin(i * 12.9898f + k * 78.233f) * step * 0.3f
                        drawCircle(color.copy(alpha = 0.55f * (1f - fall)), r, Offset(i * step + step / 2 + jitter, base - h * (1f - fall * 0.8f)))
                    }
                }
            }
            WaveStyle.WAVE -> for (layer in 0 until 3) {
                path.rewind()
                path.moveTo(0f, base)
                val shift = layer * 5
                var px = 0f
                var py = base - high * level(shift) * (1f - layer * 0.22f)
                path.lineTo(px, py)
                for (i in 1..n) {
                    val x = i * step
                    val y = base - high * level(i + shift) * (1f - layer * 0.22f)
                    path.quadraticTo(px, py, (px + x) / 2, (py + y) / 2)
                    px = x
                    py = y
                }
                path.lineTo(size.width, py)
                path.lineTo(size.width, base)
                path.close()
                drawPath(path, color.copy(alpha = 0.16f))
            }
        }
    }
}
