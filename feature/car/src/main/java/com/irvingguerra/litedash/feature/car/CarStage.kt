package com.irvingguerra.litedash.feature.car

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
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
    /** La luz de la orilla; null = sin luz. */
    private val glow: Color?,
    /** Grosor del canto en fracción del semieje vertical. */
    private val thickness: Float,
) {
    /** La cara de arriba del disco con el auto en [car]: a la altura de donde pisan las ruedas. */
    private fun top(car: Rect): Rect {
        val cx = car.left + ground[0] * car.width
        val cy = car.top + ground[1] * car.height
        val rx = ground[2] * car.width * REACH
        val ry = ground[3] * car.height * REACH
        return Rect(Offset(cx - rx, cy - ry), Size(rx * 2, ry * 2))
    }

    /** El contorno de la cara de arriba con el auto en [car] (para recortar lo que cae al piso). */
    fun topPath(car: Rect): Path = partsFor(car).topPath

    /** La dibuja con el auto en [car]. */
    fun DrawScope.draw(car: Rect) {
        val k = partsFor(car)
        val top = k.top
        val bottom = k.bottom
        // La luz de abajo, de ancha y tenue a delgada. Solo la mitad de enfrente de la orilla de abajo: la de atrás
        // asomaba por el canto en los lados y la base parecía dos círculos encimados. El recorte lleva sus límites
        // propios: la base se sale por abajo del lienzo del auto.
        val clip = k.glowClip
        if (glow != null) clipRect(clip.left, clip.top, clip.right, clip.bottom) {
            for (i in GLOW.indices) drawOval(glow.copy(alpha = GLOW[i].second), bottom.topLeft, bottom.size, style = k.glowStrokes[i])
        }
        // El canto como un cilindro: más claro al frente, oscuro hacia los lados.
        drawRect(k.wall, k.wallRect.topLeft, k.wallRect.size)
        drawOval(k.wall, bottom.topLeft, bottom.size)
        if (glow != null) clipRect(clip.left, clip.top, clip.right, clip.bottom) { drawOval(glow, bottom.topLeft, bottom.size, style = k.glowEdge) }
        drawOval(k.face, top.topLeft, top.size)
        // Un filo claro en la orilla de arriba, como el canto pulido de las de agencia.
        drawOval(rim, top.topLeft, top.size, style = k.rimStroke)
    }

    /**
     * Lo que sale de [car] y no cambia mientras el auto no se mueva: en el giro es el mismo en todos los cuadros y se
     * reusa en vez de crearlo en cada uno.
     */
    private class Parts(
        val car: Rect,
        val top: Rect,
        val bottom: Rect,
        val wallRect: Rect,
        val glowClip: Rect,
        val wall: Brush,
        val face: Brush,
        val glowStrokes: List<Stroke>,
        val glowEdge: Stroke,
        val rimStroke: Stroke,
        val topPath: Path,
    )

    @Volatile private var parts: Parts? = null

    private fun partsFor(car: Rect): Parts = parts?.takeIf { it.car == car } ?: run {
        val top = top(car)
        val rx = top.width / 2
        val cx = top.center.x
        val cy = top.center.y
        val t = top.height / 2 * thickness
        // Las líneas (luz y filo) van con el tamaño del disco, no con su grosor.
        val line = top.height / 2 * LINE
        Parts(
            car = car,
            top = top,
            bottom = top.translate(0f, t),
            wallRect = Rect(Offset(cx - rx, cy), Size(rx * 2, t)),
            glowClip = Rect(cx - rx * 2, cy + t, cx + rx * 2, cy + t + top.height),
            wall = Brush.horizontalGradient(listOf(side, sideLight, side), cx - rx, cx + rx),
            face = Brush.radialGradient(listOf(topCenter, topEdge), top.center, rx),
            glowStrokes = GLOW.map { Stroke(line * it.first) },
            glowEdge = Stroke(line * 0.15f),
            rimStroke = Stroke(line * 0.12f),
            topPath = Path().apply { addOval(top) },
        ).also { parts = it }
    }

    private companion object {
        /** Cuánto más grande que el círculo de las ruedas (el auto sale de él con la defensa). */
        const val REACH = 1.55f

        /** Medida de las líneas (luz y filo) en fracción del semieje vertical. */
        const val LINE = 0.16f

        /** Pasadas de la luz de la orilla: grosor (en [LINE]) y transparencia. */
        val GLOW = listOf(1.6f to 0.06f, 0.9f to 0.12f, 0.45f to 0.25f)
    }
}

/** El color de la base: el del tema (grafito en oscuro, blanca en claro) o uno fijo. */
enum class StageColor(val stored: String) {
    THEME("theme"), GRAPHITE("graphite"), SILVER("silver"), WHITE("white"), BLACK("black");

    companion object {
        /** Sin elegir (o algo desconocido), la del tema. */
        fun fromStored(value: String?) = entries.firstOrNull { it.stored == value } ?: THEME
    }
}

/** Qué tan gruesa es la base: fina (lo de fábrica), media o gruesa. */
enum class StageThickness(val stored: String, val value: Float) {
    THIN("thin", 0.1f), MEDIUM("medium", 0.22f), THICK("thick", 0.4f);

    companion object {
        fun fromStored(value: String?) = entries.firstOrNull { it.stored == value } ?: THIN
    }
}

/** Cómo se ve la plataforma: color, grosor y la luz de la orilla ([glow] null = del color de la interfaz). */
@Immutable
data class StageLook(
    val color: StageColor = StageColor.THEME,
    val thickness: StageThickness = StageThickness.THIN,
    val glowOn: Boolean = true,
    val glow: Color? = null,
)

/** La plataforma como se eligió en [look], con la luz del color de la interfaz si no hay otro; null sin [wheels]. */
@Composable
fun rememberCarStage(wheels: CarWheels?, look: StageLook): CarStage? {
    val c = LocalColors.current
    return remember(wheels, look, c.dark, c.accent) {
        wheels?.ground?.let { g ->
            val glow = if (look.glowOn) look.glow ?: c.accent else null
            val color = if (look.color == StageColor.THEME) (if (c.dark) StageColor.GRAPHITE else StageColor.WHITE) else look.color
            val t = look.thickness.value
            when (color) {
                StageColor.WHITE -> CarStage(g, Color(0xFFF4F5F7), Color(0xFFD6D9DE), Color(0xFF9CA1A9), Color(0xFFC9CDD3), Color.White.copy(alpha = 0.7f), glow, t)
                StageColor.SILVER -> CarStage(g, Color(0xFFD3D7DC), Color(0xFF8F959D), Color(0xFF4E535A), Color(0xFFA9AEB6), Color.White.copy(alpha = 0.55f), glow, t)
                // Negra con brillo: el centro más claro hace de reflejo y el filo se nota más.
                StageColor.BLACK -> CarStage(g, Color(0xFF2A2C31), Color(0xFF050506), Color(0xFF000000), Color(0xFF26282D), Color.White.copy(alpha = 0.32f), glow, t)
                else -> CarStage(g, Color(0xFF2C3038), Color(0xFF16181D), Color(0xFF0B0C0F), Color(0xFF2A2E35), Color.White.copy(alpha = 0.16f), glow, t)
            }
        }
    }
}
