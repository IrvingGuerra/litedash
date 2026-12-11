package com.irvingguerra.litedash.feature.car

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import com.irvingguerra.litedash.core.ui.LocalColors

/**
 * La plataforma de exhibición bajo el auto: un disco con canto y una luz en la orilla. Es redonda, así que
 * se ve igual en todos los cuadros del giro y no necesita imágenes; su lugar sale de [CarWheels.ground].
 */
@Immutable
class CarStage(
    /** Centro y semiejes del piso (x, y, rx, ry) en fracción del cuadro. */
    private val ground: FloatArray,
    private val topCenter: Color,
    private val topEdge: Color,
    private val side: Color,
    private val sideLight: Color,
    private val rim: Color,
    private val glow: Color,
) {
    /** La cara de arriba del disco con el auto en [car]: a la altura de donde pisan las ruedas. */
    fun top(car: Rect): Rect {
        val cx = car.left + ground[0] * car.width
        val cy = car.top + ground[1] * car.height
        val rx = ground[2] * car.width * REACH
        val ry = ground[3] * car.height * REACH
        return Rect(Offset(cx - rx, cy - ry), Size(rx * 2, ry * 2))
    }

    /** La dibuja con el auto en [car]. */
    fun DrawScope.draw(car: Rect) {
        val top = top(car)
        val rx = top.width / 2
        val cx = top.center.x
        val cy = top.center.y
        val t = top.height / 2 * THICKNESS
        // Las líneas (luz y filo) van con el tamaño del disco, no con su grosor.
        val line = top.height / 2 * LINE
        val bottom = top.translate(0f, t)
        // La luz de abajo, de ancha y tenue a delgada: solo asoma por delante (el disco tapa la de atrás).
        for ((width, alpha) in GLOW) drawOval(glow.copy(alpha = alpha), bottom.topLeft, bottom.size, style = Stroke(line * width))
        // El canto como un cilindro: más claro al frente, oscuro hacia los lados.
        val wall = Brush.horizontalGradient(listOf(side, sideLight, side), cx - rx, cx + rx)
        drawRect(wall, Offset(cx - rx, cy), Size(rx * 2, t))
        drawOval(wall, bottom.topLeft, bottom.size)
        drawOval(glow, bottom.topLeft, bottom.size, style = Stroke(line * 0.15f))
        drawOval(Brush.radialGradient(listOf(topCenter, topEdge), top.center, rx), top.topLeft, top.size)
        // Un filo claro en la orilla de arriba, como el canto pulido de las de agencia.
        drawOval(rim, top.topLeft, top.size, style = Stroke(line * 0.12f))
    }

    private companion object {
        /** Cuánto más grande que el círculo de las ruedas (el auto sale de él con la defensa). */
        const val REACH = 1.55f

        /** Grosor del canto en fracción del semieje vertical. */
        const val THICKNESS = 0.1f

        /** Medida de las líneas (luz y filo) en fracción del semieje vertical. */
        const val LINE = 0.16f

        /** Pasadas de la luz de la orilla: grosor (en [LINE]) y transparencia. */
        val GLOW = listOf(1.6f to 0.06f, 0.9f to 0.12f, 0.45f to 0.25f)
    }
}

/** La plataforma con los colores del tema (oscura o clara) y la luz del color de la interfaz; null sin [wheels]. */
@Composable
fun rememberCarStage(wheels: CarWheels?): CarStage? {
    val c = LocalColors.current
    return remember(wheels, c.dark, c.accent) {
        wheels?.ground?.let { g ->
            if (c.dark) {
                CarStage(g, Color(0xFF2C3038), Color(0xFF16181D), Color(0xFF0B0C0F), Color(0xFF2A2E35), Color.White.copy(alpha = 0.16f), c.accent)
            } else {
                CarStage(g, Color(0xFFF4F5F7), Color(0xFFD6D9DE), Color(0xFF9CA1A9), Color(0xFFC9CDD3), Color.White.copy(alpha = 0.7f), c.accent)
            }
        }
    }
}
