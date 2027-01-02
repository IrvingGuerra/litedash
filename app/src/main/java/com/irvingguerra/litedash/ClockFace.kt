package com.irvingguerra.litedash

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.irvingguerra.litedash.core.ui.Colors
import com.irvingguerra.litedash.core.ui.Disc
import com.irvingguerra.litedash.core.ui.Label
import com.irvingguerra.litedash.core.ui.LocalColors
import com.irvingguerra.litedash.core.ui.Typography
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** Grados desde las 12 de la manecilla de las horas (avanza también con los minutos) y de la de los minutos. */
internal fun handAngles(hour: Int, minute: Int): Pair<Float, Float> = (hour % 12 + minute / 60f) * 30f to minute * 6f

/**
 * El reloj de manecillas. Sin segundero, a propósito: se repinta una vez por minuto, igual que el de números. La fecha
 * va dentro de la esfera si cabe; el saludo y el clima, abajo (o todo a un lado, si el widget es ancho).
 */
@Composable
internal fun BoxScope.HandsClock(clock: Clock, hello: String?, date: String?, weather: Weather?) {
    BoxWithConstraints(Modifier.fillMaxSize().padding(8.dp), contentAlignment = Alignment.Center) {
        val showsWeather = weather?.temperature != null
        val beside = maxWidth > maxHeight * BESIDE
        val high = maxHeight
        val side = maxWidth - high - 16.dp
        if (beside) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                ClockDial(clock, null, high)
                if (hello != null || date != null || showsWeather) Column(Modifier.widthIn(max = side)) {
                    if (hello != null) Label(hello, Typography.subtitle, maxLines = 1)
                    if (date != null) Label(date, Typography.body, LocalColors.current.textMuted, maxLines = 2)
                    if (showsWeather) Box(Modifier.padding(top = 6.dp)) { WeatherChip(weather) }
                }
            }
            return@BoxWithConstraints
        }
        // Abajo solo si la esfera sigue siendo lo principal.
        val lines = listOf(hello != null, showsWeather).count { it } * BELOW_LINE.value
        val below = lines > 0 && min(maxWidth.value, maxHeight.value - lines) >= DIAL_WITH_TEXT.value
        val dial = min(maxWidth.value, maxHeight.value - if (below) lines else 0f).dp
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            ClockDial(clock, date.takeIf { dial >= DIAL_WITH_TEXT }, dial)
            if (below && hello != null) Label(hello, Typography.body, LocalColors.current.textMuted, 1, Modifier.padding(top = 8.dp))
            if (below && showsWeather) Box(
                Modifier.padding(top = 6.dp).clip(RoundedCornerShape(50)).background(LocalColors.current.surfaceHigh).padding(horizontal = 12.dp, vertical = 2.dp),
            ) { WeatherChip(weather) }
        }
    }
}

/** La esfera: rayas, 12, 3, 6 y 9, la fecha y las manecillas (la de los minutos, del color de la interfaz). */
@Composable
private fun ClockDial(clock: Clock, date: String?, size: Dp) {
    val said = clock.full
    Disc(Modifier.size(size).semantics { contentDescription = said }) {
        val c = LocalColors.current
        val text = rememberTextMeasurer()
        if (date != null) Label(date, Typography.small, c.textMuted, 1, Modifier.align(Alignment.Center).padding(top = size * 0.34f).widthIn(max = size * 0.62f))
        Box(
            Modifier.fillMaxSize().drawWithCache {
                val r = this.size.minDimension / 2
                val numbers = listOf("12", "3", "6", "9").map {
                    text.measure(it, TextStyle(color = c.text, fontSize = (r * 0.2f).toSp(), fontWeight = FontWeight.Medium))
                }
                onDrawBehind {
                    drawClockTicks(r, c)
                    numbers.forEachIndexed { i, n ->
                        drawText(n, topLeft = polar(i * 90f, r * 0.72f) - Offset(n.size.width / 2f, n.size.height / 2f))
                    }
                    drawClockHands(r, clock.hour, clock.minute, c)
                }
            },
        )
    }
}

/** El punto a [angle] grados desde las 12 y a [far] del centro. */
internal fun DrawScope.polar(angle: Float, far: Float, from: Offset = center): Offset {
    val a = Math.toRadians(angle - 90.0)
    return Offset(from.x + far * cos(a).toFloat(), from.y + far * sin(a).toFloat())
}

private fun DrawScope.drawClockTicks(r: Float, c: Colors) {
    for (i in 0 until 60) {
        val hour = i % 5 == 0
        drawLine(
            if (hour) c.text.copy(alpha = 0.85f) else c.text.copy(alpha = 0.28f), polar(i * 6f, r * 0.94f), polar(i * 6f, r * if (hour) 0.87f else 0.91f),
            r * if (hour) 0.016f else 0.008f, StrokeCap.Round,
        )
    }
}

/** Las dos manecillas y su eje, en una esfera de radio [r] con centro en [at]. */
internal fun DrawScope.drawClockHands(r: Float, hour: Int, minute: Int, c: Colors, at: Offset = center) {
    val (h, m) = handAngles(hour, minute)
    drawLine(c.text, polar(h + 180f, r * 0.1f, at), polar(h, r * 0.48f, at), r * 0.05f, StrokeCap.Round)
    drawLine(c.accent, polar(m + 180f, r * 0.12f, at), polar(m, r * 0.78f, at), r * 0.032f, StrokeCap.Round)
    drawCircle(c.accent, r * 0.055f, at)
    drawCircle(lerp(c.surface, Color.Black, 0.3f), r * 0.02f, at)
}

/** Más ancho que esto (contra su alto), lo escrito va a un lado de la esfera. */
private const val BESIDE = 1.6f
private val BELOW_LINE = 34.dp
/** La esfera más chica con algo escrito dentro o abajo. */
private val DIAL_WITH_TEXT = 200.dp
