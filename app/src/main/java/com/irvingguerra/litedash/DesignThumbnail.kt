// La miniatura de un Diseño: tu pantalla con ese Diseño, dibujada a mano en un solo lienzo (sin widgets vivos ni imágenes).
package com.irvingguerra.litedash

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import com.irvingguerra.litedash.core.ui.CardStyle
import com.irvingguerra.litedash.core.ui.Colors
import com.irvingguerra.litedash.core.ui.LocalColors
import com.irvingguerra.litedash.core.ui.MIN_OPACITY
import com.irvingguerra.litedash.core.ui.Radius
import com.irvingguerra.litedash.core.ui.themeColors
import com.irvingguerra.litedash.feature.dashboard.DashboardState
import com.irvingguerra.litedash.feature.dashboard.Grid
import com.irvingguerra.litedash.feature.dashboard.PageBackground
import com.irvingguerra.litedash.feature.dashboard.Tile
import com.irvingguerra.litedash.feature.dashboard.TileTypes
import com.irvingguerra.litedash.feature.car.FactoryView
import com.irvingguerra.litedash.feature.car.drawFactoryCar
import com.irvingguerra.litedash.feature.car.rememberFactoryCar
import com.irvingguerra.litedash.feature.dashboard.cardless
import com.irvingguerra.litedash.feature.dashboard.tiles
import com.irvingguerra.litedash.feature.map.MapLook
import com.irvingguerra.litedash.feature.map.MapPalette
import com.irvingguerra.litedash.feature.map.ROUTE_BLUE
import com.irvingguerra.litedash.feature.obd.ownSignalName
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.roundToInt

/**
 * Los colores con que se dibuja la miniatura de un Diseño: su tema y tarjetas ([ui]), el haz de su fondo (base y dos
 * luces, como el de litedash.dev), su mapa y su auto.
 */
@Immutable
internal class DesignColors(val ui: Colors, val base: Color, val glowA: Color, val glowB: Color, val map: MapPalette, val car: Color, val glass: Boolean, val fill: Float) {
    /** Los puntitos de color junto al nombre: fondo, tarjetas, realce y auto. */
    val swatches get() = listOf(base, ui.surface, ui.accent, car)

    companion object {
        /** [dark] = la app va en oscuro: los de «Día y noche» se enseñan como se verían ahora. */
        fun of(d: Design, dark: Boolean): DesignColors {
            val map = MapLook(style = d.mapStyle, palette = d.mapPalette, custom = d.mapColor)
            val theme = if (!d.bothThemes) d.theme else if (dark) ThemeMode.DARK else ThemeMode.LIGHT
            return of(theme, d.accent, d.cardColor, d.cardStyle, d.cardOpacity, map, d.carColor, (HAZE_DAY[hazeOf(d)].takeIf { d.bothThemes && !dark } ?: HAZE[hazeOf(d)]).takeUnless { d.bare && dark })
        }

        /** Los de un Diseño tuyo: lo que guardó de toda la app (sin haz propio: sin foto, el fondo del tema). */
        fun of(l: DesignLook): DesignColors = of(
            l.theme, l.accent?.let { Color(it) }, l.cards?.let { Color(it) }, l.cardStyle, l.cardOpacity,
            MapLook.parse(l.mapLook.orEmpty()), Color(l.carColor), haze = null,
        )

        private fun of(
            theme: ThemeMode, accent: Color?, cards: Color?, cardStyle: CardStyle, cardOpacity: Float, mapLook: MapLook, car: Color,
            haze: Triple<Color, Color, Color>?,
        ): DesignColors {
            val dark = theme != ThemeMode.LIGHT
            val ui = themeColors(dark, accent, cards)
            val (base, a, b) = haze ?: Triple(ui.background, ui.surface, ui.background)
            val map = mapLook.colors(dark, (cards ?: accent)?.toArgb()?.and(0xFFFFFF))
            val glass = cardStyle.see
            // Lisa entera; de vidrio, según «Cuánto se ven» (casi cristal = poco relleno).
            val fill = if (glass) 0.38f + 0.5f * (cardOpacity - MIN_OPACITY) / (1f - MIN_OPACITY) else 1f
            return DesignColors(ui, base, a, b, map, car, glass, fill)
        }

        /** De quién es el haz de [d]: el de su Diseño o, con un tono que trae su propio fondo (Mosaico), el de ese fondo. */
        private fun hazeOf(d: Design): String = d.wallpaper?.takeIf { it in HAZE } ?: d.id

        /** El haz de los que van en claro y en oscuro con foto, cuando se enseñan en claro. */
        private val HAZE_DAY = mapOf(
            "zenith" to Triple(Color(0xFFE2E8EF), Color(0xFFF3EFE8), Color(0xFFD5DEE9)),
            "round" to Triple(Color(0xFFE6E8EB), Color(0xFFF6F7F8), Color(0xFFC9CDD2)),
            "horizon" to Triple(Color(0xFFE9E1DA), Color(0xFFF7EEE2), Color(0xFFD9CFC8)),
        )

        /** El haz de cada fondo de litedash.dev (base, luz de arriba a la izquierda, luz de abajo a la derecha). */
        private val HAZE = mapOf(
            // Lisos, sin foto: el fondo claro del tema (en oscuro, el del tema).
            "classic" to Triple(Color(0xFFEFF1F4), Color(0xFFFAFBFC), Color(0xFFE6EAEF)),
            "simple" to Triple(Color(0xFFEFF1F4), Color(0xFFF7F8FA), Color(0xFFE9ECF0)),
            "route" to Triple(Color(0xFFEFF1F4), Color(0xFFF7F8FA), Color(0xFFE9ECF0)),
            "graphite" to Triple(Color(0xFF111418), Color(0xFF3B352A), Color(0xFF1E2733)),
            "cloud" to Triple(Color(0xFFEDF0F3), Color(0xFFFFFDF8), Color(0xFFD9E1E9)),
            "track" to Triple(Color(0xFF100C0E), Color(0xFF2B1418), Color(0xFF5A0F1A)),
            "neon" to Triple(Color(0xFF110E28), Color(0xFF55186E), Color(0xFF0D3657)),
            "emerald" to Triple(Color(0xFF061014), Color(0xFF0E4A44), Color(0xFF12303A)),
            "zenith" to Triple(Color(0xFF101720), Color(0xFF1E2E42), Color(0xFF2A4361)),
            "mosaic" to Triple(Color(0xFF2A1224), Color(0xFF7A2236), Color(0xFF5A1620)),
            "nube-noche" to Triple(Color(0xFF232B3A), Color(0xFF3F4A4C), Color(0xFF34548C)),
            "bosque-luz" to Triple(Color(0xFF0B2A1C), Color(0xFF14603F), Color(0xFF17524A)),
            "neon-orbes" to Triple(Color(0xFF2A1A55), Color(0xFF8A2A9E), Color(0xFF1B6E92)),
            "ring" to Triple(Color(0xFFEFF1F4), Color(0xFFF7F8FA), Color(0xFFE9ECF0)),
            "round" to Triple(Color(0xFF14171B), Color(0xFF2A2F36), Color(0xFF3A3F46)),
            "boardwalk" to Triple(Color(0xFF311A57), Color(0xFFB55190), Color(0xFF4A2A7E)),
            "cockpit" to Triple(Color(0xFFEFF1F4), Color(0xFFF7F8FA), Color(0xFFE9ECF0)),
            "horizon" to Triple(Color(0xFF212449), Color(0xFF525DA8), Color(0xFF394280)),
            "christmas" to Triple(Color(0xFF07123A), Color(0xFF16307A), Color(0xFF2A4FA8)),
        )
    }
}

/**
 * La miniatura de un Diseño en esta pantalla ([grid]): su fondo (su foto; sin internet, el haz de sus colores), sus
 * tarjetas con su piel y, en cada una, un dibujo sencillo de su widget (mapa con calles y ruta, el auto, el velocímetro,
 * la música, la hora, el clima). Lo de un módulo apagado no sale ([DashboardState.hidden]; se lee aquí para que cambie
 * al prenderlo o apagarlo).
 */
@Composable
internal fun DesignThumbnail(design: Design, grid: Grid, dashboard: DashboardState, modifier: Modifier = Modifier) {
    val off = TileSpecs.map { it.type }.filter(dashboard.hidden)
    val tiles = remember(design, grid, off) { design.template.tiles(grid, skip = { it in off }) }
    val dark = LocalColors.current.dark
    val colors = remember(design, dark) { DesignColors.of(design, dark) }
    // Su foto de verdad (la miniatura del sitio, 1–7 KB, se baja una vez); sin internet, el haz de sus colores.
    val context = LocalContext.current
    val photo by produceState<ImageBitmap?>(null, design.wallpaper, dark) {
        value = design.wallpaper?.let { if (design.bothThemes) themedWallpaper(it, dark) ?: it else it }?.let { wallpaperThumb(context, currentWallpaper(it)) }
    }
    Thumbnail(grid, tiles, colors, photo, onMap = false, modifier)
}

/**
 * La miniatura de un Diseño tuyo en esta pantalla: su acomodo como quedaría aquí ([DashboardState.fitted]), sus colores
 * y su foto (la copia que guardó).
 */
@Composable
internal fun MyDesignThumbnail(mine: MyDesign, grid: Grid, dashboard: DashboardState, modifier: Modifier = Modifier) {
    val off = TileSpecs.map { it.type }.filter(dashboard.hidden)
    val tiles = remember(mine.page, grid, off) { dashboard.fitted(mine.page).filterNot { it.type in off } }
    val colors = remember(mine.look) { DesignColors.of(mine.look) }
    val context = LocalContext.current
    val photo by produceState<ImageBitmap?>(null, mine.id, mine.image) { value = if (mine.image) designThumb(context, mine.id) else null }
    Thumbnail(grid, tiles, colors, photo, mine.page.background == PageBackground.MAP, modifier)
}

/** El auto de las miniaturas: se lee así de ancho (px), no al tamaño del inicio. */
private const val CAR_PX = 300

/** Las vistas del auto de fábrica ya pintadas; null mientras cargan o si la página no las lleva. */
private class Cars(val front: ImageBitmap?, val rear: ImageBitmap?, val top: ImageBitmap?)

/** El lienzo de una miniatura: el fondo ([photo]; sin ella, el haz de [k]; [onMap] = el mapa) y cada widget de [tiles]. */
@Composable
private fun Thumbnail(grid: Grid, tiles: List<Tile>, k: DesignColors, photo: ImageBitmap?, onMap: Boolean, modifier: Modifier) {
    val text = rememberTextMeasurer()
    // El auto de fábrica en el color del Diseño, solo las vistas que salen en esta página.
    val types = remember(tiles) { tiles.mapTo(HashSet()) { it.type } }
    val cars = Cars(
        front = if (tiles.any { it.type == TileTypes.CAR && !WidgetFlags.carFromAbove(it.data) }) rememberFactoryCar(FactoryView.QUARTER, k.car, CAR_PX) else null,
        rear = if (TileTypes.ROAD in types) rememberFactoryCar(FactoryView.REAR, k.car, CAR_PX) else null,
        top = if (TileTypes.TIRES in types || tiles.any { WidgetFlags.carFromAbove(it.data) }) rememberFactoryCar(FactoryView.TOP, k.car, CAR_PX / 2) else null,
    )
    Canvas(modifier.fillMaxWidth().aspectRatio(grid.columns.toFloat() / grid.rows).clip(RoundedCornerShape(Radius.inner))) {
        val image = photo
        if (onMap) drawMap(Rect(Offset.Zero, size), k, route = true)
        else if (image != null) {
            // Cubre la miniatura sin deformarse, con el velo leve que lleva el fondo en el inicio.
            val s = maxOf(size.width / image.width, size.height / image.height)
            val w = image.width * s
            val h = image.height * s
            drawImage(
                image, dstOffset = IntOffset(((size.width - w) / 2).roundToInt(), ((size.height - h) / 2).roundToInt()),
                dstSize = IntSize(w.roundToInt(), h.roundToInt()), filterQuality = FilterQuality.Medium,
            )
            drawRect(k.ui.background.copy(alpha = 0.18f))
        } else {
            drawRect(k.base)
            drawRect(Brush.radialGradient(listOf(k.glowA, Color.Transparent), Offset(size.width * 0.15f, 0f), size.width * 0.7f))
            drawRect(Brush.radialGradient(listOf(k.glowB, Color.Transparent), Offset(size.width * 0.9f, size.height), size.width * 0.75f))
        }
        val cw = size.width / grid.columns
        val ch = size.height / grid.rows
        val gap = size.width * 0.006f
        for (t in tiles) {
            val r = Rect(t.col * cw + gap, t.row * ch + gap, (t.col + t.width) * cw - gap, (t.row + t.height) * ch - gap)
            val card = !t.plain && (!t.cardless || t.type != TileTypes.IMAGE && WidgetFlags.carCard(t.data))
            if (card) drawCard(r, k, onMap)
            drawWidget(t, r, k, text, cars)
        }
    }
}

/** La tarjeta con su piel: de vidrio (relleno translúcido y un brillo arriba) o lisa con su orilla. */
private fun DrawScope.drawCard(r: Rect, k: DesignColors, onMap: Boolean) {
    val corner = CornerRadius(min(size.width * 0.016f, min(r.width, r.height) * 0.3f))
    // Sobre el mapa de fondo, ahumada con el color del fondo (como en el inicio).
    val fill = if (onMap) lerp(k.ui.background, k.ui.surface, 0.3f).copy(alpha = 0.82f) else k.ui.surface.copy(alpha = k.fill)
    drawRoundRect(fill, r.topLeft, r.size, corner)
    if (k.glass) drawRoundRect(
        Brush.verticalGradient(0f to Color.White.copy(alpha = if (k.ui.dark) 0.1f else 0.3f), 0.55f to Color.Transparent, startY = r.top, endY = r.bottom),
        r.topLeft, r.size, corner,
    )
    else drawRoundRect(k.ui.text.copy(alpha = 0.08f), r.topLeft, r.size, corner, style = Stroke(size.width * 0.0015f))
}

/** El dibujo de un widget dentro de su lugar [r]. */
private fun DrawScope.drawWidget(t: Tile, r: Rect, k: DesignColors, text: TextMeasurer, cars: Cars) {
    val c = k.ui
    val p = min(r.width, r.height) * 0.1f
    val inner = Rect(r.left + p, r.top + p, r.right - p, r.bottom - p)
    when (t.type) {
        TileTypes.MAP -> drawMap(r.deflate(size.width * 0.002f), k, route = r.width > size.width * 0.2f, round = true)
        TileTypes.CAR -> if (WidgetFlags.carFromAbove(t.data)) drawCarFromAbove(r, t.data, k, text, cars.top)
        else cars.front?.let { drawCar(inner, it, FactoryView.QUARTER) }
        TileTypes.ROAD -> drawRoad(inner, t.data, k, text, cars.rear)
        TileTypes.SPEEDOMETER, TileTypes.GAUGE -> drawGauge(inner, t.data, k, text)
        TileTypes.MUSIC -> if (WidgetFlags.round(t.data)) drawRoundMusic(r, k) else drawMusic(inner, r, k, WidgetFlags.minimalControls(t.data), full = k.glass && WidgetFlags.on(t.data, WidgetFlags.BACKDROP) || WidgetFlags.fullCover(t.data))
        TileTypes.RADIO -> {
            bar(inner.left, inner.top + inner.height * 0.25f, inner.width * 0.25f, inner.height * 0.12f, c.textMuted)
            label(text, "99.3", Offset(inner.left, inner.top + inner.height * 0.42f), inner.height * 0.32f, c.text)
        }
        TileTypes.CLOCK -> if (WidgetFlags.clockHands(t.data)) {
            val rad = min(r.width, r.height) * 0.46f
            drawCircle(c.surface.copy(alpha = if (k.glass) 0.75f else 1f), rad, r.center)
            for (i in 0 until 12) drawLine(c.text.copy(alpha = 0.7f), polar(i * 30f, rad * 0.92f, r.center), polar(i * 30f, rad * 0.82f, r.center), rad * 0.03f)
            drawClockHands(rad, 10, 9, c, r.center)
        } else {
            val centered = WidgetFlags.clockCentered(t.data)
            val fs = min(inner.height * (if (centered) 0.62f else 0.5f), inner.width * (if (centered) 0.32f else 0.24f))
            // «12:30» mide unas 2.4 letras de ancho.
            label(text, "12:30", Offset(if (centered) inner.center.x - fs * 1.2f else inner.left, inner.center.y - fs * 0.75f), fs, c.text)
            val line = if (centered) fs * 1.4f else inner.width * 0.5f
            bar(if (centered) inner.center.x - line / 2 else inner.left, inner.center.y + fs * 0.55f, line, fs * (if (centered) 0.08f else 0.16f), c.textMuted)
        }
        TileTypes.WEATHER -> drawWeather(inner, k, text)
        TileTypes.TRIP -> {
            bar(inner.left, inner.top + inner.height * 0.12f, inner.width * 0.3f, inner.height * 0.12f, c.textMuted)
            label(text, "23.4", Offset(inner.left, inner.top + inner.height * 0.3f), min(inner.height * 0.34f, inner.width * 0.2f), c.text)
            bar(inner.left, inner.bottom - inner.height * 0.1f, inner.width, inner.height * 0.06f, c.text.copy(alpha = 0.12f))
            bar(inner.left, inner.bottom - inner.height * 0.1f, inner.width * 0.6f, inner.height * 0.06f, c.accent)
        }
        TileTypes.TIRES -> drawTires(inner, k, cars.top)
        TileTypes.VOLUME -> {
            val f = 0.6f
            if (t.width >= t.height) {
                val h = inner.height * 0.16f
                val y = inner.center.y - h / 2
                bar(inner.left, y, inner.width, h, c.line)
                bar(inner.left, y, inner.width * f, h, c.accent)
            } else {
                val w = inner.width * 0.16f
                val x = inner.center.x - w / 2
                drawRoundRect(c.line, Offset(x, inner.top), Size(w, inner.height), CornerRadius(w / 2))
                val fill = inner.height * f
                drawRoundRect(c.accent, Offset(x, inner.bottom - fill), Size(w, fill), CornerRadius(w / 2))
            }
        }
        TileTypes.PHONE_SCREEN -> {
            // Un celular de pie sobre negro: el video.
            drawRect(Color.Black, inner.topLeft, inner.size)
            val h = inner.height * 0.8f
            val w = min(h * 0.5f, inner.width * 0.8f)
            drawRoundRect(c.textMuted, Offset(inner.center.x - w / 2, inner.center.y - h / 2), Size(w, h), CornerRadius(w * 0.15f))
        }
        TileTypes.APP_WINDOW -> {
            // Una ventana: su franja de título y el cuerpo.
            val bar = inner.height * 0.16f
            drawRect(c.textMuted, inner.topLeft, Size(inner.width, bar))
            drawRect(c.line, Offset(inner.left, inner.top + bar), Size(inner.width, inner.height - bar))
        }
        else -> {
            // Lo demás (apps, teléfono…): su botón redondo y su nombre.
            val s = min(inner.width, inner.height) * 0.45f
            drawRoundRect(c.accent.copy(alpha = 0.85f), Offset(inner.center.x - s / 2, inner.center.y - s * 0.7f), Size(s, s), CornerRadius(s * 0.28f))
            bar(inner.center.x - s * 0.6f, inner.center.y + s * 0.5f, s * 1.2f, s * 0.16f, c.textMuted)
        }
    }
}

/** Una raya redondeada (el texto de mentiras). */
private fun DrawScope.bar(x: Float, y: Float, w: Float, h: Float, color: Color) =
    drawRoundRect(color, Offset(x, y), Size(w, h), CornerRadius(h / 2))

/** Texto de verdad, de [px] de alto, con su esquina de arriba en [at]. */
private fun DrawScope.label(text: TextMeasurer, s: String, at: Offset, px: Float, color: Color) {
    if (px < 3f) return
    drawText(text, s, at, TextStyle(color = color, fontSize = px.toSp(), fontWeight = FontWeight.SemiBold))
}

/** El mapa: tierra, agua, un parque, calles y avenida en su paleta y, si [route], la ruta azul y tú. */
private fun DrawScope.drawMap(r: Rect, k: DesignColors, route: Boolean, round: Boolean = false) {
    val m = k.map
    val path = Path().apply {
        if (round) addRoundRect(androidx.compose.ui.geometry.RoundRect(r, CornerRadius(min(size.width * 0.016f, min(r.width, r.height) * 0.3f))))
        else addRect(r)
    }
    clipPath(path) {
        drawRect(Color(m.land), r.topLeft, r.size)
        fun at(x: Float, y: Float) = Offset(r.left + r.width * x, r.top + r.height * y)
        drawPath(Path().apply {
            moveTo(r.left, r.top + r.height * 0.82f)
            quadraticTo(at(0.5f, 0.7f).x, at(0.5f, 0.7f).y, r.right, r.top + r.height * 0.86f)
            lineTo(r.right, r.bottom); lineTo(r.left, r.bottom); close()
        }, Color(m.water))
        drawRect(Color(m.park), at(0.6f, 0.12f), Size(r.width * 0.16f, r.height * 0.18f))
        val street = size.width * 0.004f
        val streets = listOf(at(-0.1f, 0.2f) to at(1.1f, 0.26f), at(0.18f, -0.1f) to at(0.24f, 1.1f), at(0.78f, -0.1f) to at(0.84f, 1.1f), at(-0.1f, 0.62f) to at(1.1f, 0.58f))
        for ((a, b) in streets) drawLine(Color(m.casings[3]), a, b, street * 1.6f)
        for ((a, b) in streets) drawLine(Color(m.roads[3]), a, b, street)
        val avenue = at(-0.1f, 0.47f) to at(1.1f, 0.4f)
        drawLine(Color(m.casings[0]), avenue.first, avenue.second, street * 2.6f)
        drawLine(Color(m.roads[0]), avenue.first, avenue.second, street * 1.8f)
        drawLine(Color(m.casings[1]), at(0.5f, -0.1f), at(0.47f, 1.1f), street * 2f)
        drawLine(Color(m.roads[1]), at(0.5f, -0.1f), at(0.47f, 1.1f), street * 1.3f)
        if (!route) return@clipPath
        val line = Path().apply {
            val a = at(0.485f, 0.7f); moveTo(a.x, a.y)
            val b = at(0.49f, 0.44f); lineTo(b.x, b.y)
            val c = at(0.81f, 0.41f); lineTo(c.x, c.y)
            val d = at(0.8f, 0.18f); lineTo(d.x, d.y)
        }
        drawPath(line, ROUTE_BLUE.copy(alpha = 0.35f), style = Stroke(street * 4f, cap = StrokeCap.Round))
        drawPath(line, ROUTE_BLUE, style = Stroke(street * 2.2f, cap = StrokeCap.Round))
        val me = at(0.485f, 0.7f)
        drawCircle(Color.White, street * 3f, me)
        drawCircle(Color(0xFF4C9BE6), street * 2.2f, me)
    }
}

/** La carretera: tu velocidad arriba y tu auto de espaldas entre las rayas del carril. */
private fun DrawScope.drawRoad(r: Rect, data: String, k: DesignColors, text: TextMeasurer, car: ImageBitmap?) {
    val px = min(r.height * 0.16f, r.width * 0.3f)
    label(text, "48", if (RoadLook.parse(data).speed == RoadSpeed.CENTER) Offset(r.center.x - px * 0.6f, r.top) else r.topLeft, px, k.ui.text)
    val top = r.top + r.height * 0.3f
    // En un widget muy ancho, la carretera que le queda al auto (como la de verdad).
    val road = min(r.width, r.height * 2f)
    for (side in listOf(-1f, 1f)) drawLine(
        k.ui.textMuted.copy(alpha = 0.5f), Offset(r.center.x + side * road * 0.06f, top), Offset(r.center.x + side * road * 0.46f, r.bottom),
        size.width * 0.003f, cap = StrokeCap.Round,
    )
    if (car != null) drawCar(Rect(r.left, r.top + r.height * 0.5f, r.right, r.bottom), car, FactoryView.REAR)
}

/** El auto desde arriba, a todo lo alto; con su velocidad ([WidgetFlags.TOP_SPEED]), el número adelante. */
private fun DrawScope.drawCarFromAbove(r: Rect, data: String, k: DesignColors, text: TextMeasurer, car: ImageBitmap?) {
    val ahead = r.height * (1f - topCarShare(WidgetFlags.carLights(data), WidgetFlags.carSpeed(data)))
    if (WidgetFlags.carSpeed(data)) {
        val fs = ahead * 0.75f
        label(text, "48", Offset(r.center.x - fs * 0.58f, r.top + ahead * 0.1f), fs, k.ui.text)
    }
    if (car != null) drawCar(Rect(r.left, r.top + ahead, r.right, r.bottom - r.height * 0.03f), car, FactoryView.TOP)
}

/** Tu auto en su color: el mismo de fábrica que sale en el inicio a quien no ha bajado un modelo. */
private fun DrawScope.drawCar(r: Rect, car: ImageBitmap, view: FactoryView) {
    val w = min(r.width, r.height * view.aspect) * 0.92f
    val h = w / view.aspect
    val x = r.center.x - w / 2
    val y = r.center.y - h / 2
    inset(x, y, size.width - x - w, size.height - y - h) { drawFactoryCar(car) }
}

/** El velocímetro (o un medidor): esfera con su arco del color del Diseño, aguja con números o digital. */
private fun DrawScope.drawGauge(r: Rect, data: String, k: DesignColors, text: TextMeasurer) {
    val c = k.ui
    val color = when {
        "color=red" in data -> Color(0xFFFF3B30)
        "color=cyan" in data -> Color(0xFF35F0FF)
        else -> c.accent
    }
    // Un dato propio es solo su número.
    if (ownSignalName(signalOf(data)) != null) {
        label(text, "48", Offset(r.left, r.center.y - r.height * 0.3f), r.height * 0.5f, c.text)
        return
    }
    if ("digital" in data || r.width > r.height * 2.4f) {
        label(text, "48", Offset(r.left, r.center.y - r.height * 0.4f), r.height * 0.6f, c.text)
        val rad = r.height * 0.32f
        drawCircle(Color.White, rad, Offset(r.right - rad, r.center.y))
        drawCircle(Color(0xFFE5484D), rad * 0.82f, Offset(r.right - rad, r.center.y), style = Stroke(rad * 0.18f))
        return
    }
    val rad = min(r.width * 0.45f, r.height * 0.5f)
    val center = Offset(r.center.x, r.top + r.height * 0.55f)
    val box = Rect(center, rad)
    val thin = GaugeStyle.THIN.stored in data
    val stroke = rad * (if (thin) 0.05f else 0.08f)
    drawArc(c.text.copy(alpha = 0.12f), 150f, 240f, false, box.topLeft, box.size, style = Stroke(stroke, cap = StrokeCap.Round))
    if ("needle" in data) {
        for (i in 0..8) {
            val a = Math.toRadians(150.0 + 30 * i)
            val o = Offset(center.x + rad * cos(a).toFloat(), center.y + rad * sin(a).toFloat())
            val n = Offset(center.x + rad * 0.82f * cos(a).toFloat(), center.y + rad * 0.82f * sin(a).toFloat())
            drawLine(c.text.copy(alpha = 0.6f), o, n, stroke * 0.5f)
        }
        drawArc(color, 342f, 48f, false, box.topLeft, box.size, style = Stroke(stroke))
        val a = Math.toRadians(150.0 + 240 * 0.3)
        drawLine(color, center, Offset(center.x + rad * 0.85f * cos(a).toFloat(), center.y + rad * 0.85f * sin(a).toFloat()), stroke * 0.6f, StrokeCap.Round)
        drawCircle(c.text, stroke * 0.9f, center)
        return
    }
    if ("neon" in data) drawArc(color.copy(alpha = 0.3f), 150f, 72f, false, box.topLeft, box.size, style = Stroke(stroke * 3f, cap = StrokeCap.Round))
    drawArc(color, 150f, 72f, false, box.topLeft, box.size, style = Stroke(stroke, cap = StrokeCap.Round))
    if (thin) {
        val a = Math.toRadians(222.0)
        drawCircle(color, stroke * 1.3f, Offset(center.x + rad * cos(a).toFloat(), center.y + rad * sin(a).toFloat()))
    }
    val fs = rad * (if (thin) 0.75f else 0.55f)
    val measured = text.measure("48", TextStyle(fontSize = fs.toSp(), fontWeight = FontWeight.SemiBold))
    drawText(measured, c.text, Offset(center.x - measured.size.width / 2f, center.y - measured.size.height / 2f))
}

/** La música: carátula, título y los controles (en fila si es baja). */
private fun DrawScope.drawMusic(r: Rect, card: Rect, k: DesignColors, minimal: Boolean, full: Boolean) {
    // Con la carátula de fondo todo va en blanco encima.
    val text = if (full) Color.White else k.ui.text
    val muted = if (full) Color.White.copy(alpha = 0.7f) else k.ui.textMuted
    val row = r.width > r.height * 1.9f
    val art = if (row) r.height else min(r.width * 0.6f, r.height * 0.5f)
    val artAt = if (row) r.topLeft else Offset(r.center.x - art / 2, r.top)
    val at = if (full) card.topLeft else artAt
    val box = if (full) card.size else Size(art, art)
    drawRoundRect(Brush.linearGradient(listOf(Color(0xFF2B2350), Color(0xFF8E3B6B), Color(0xFFF08A4B)), at, at + Offset(box.width, box.height)), at, box, CornerRadius(if (full) size.width * 0.012f else art * 0.16f))
    if (!full || !row) drawCircle(Color(0xFFFFD7A8).copy(alpha = 0.85f), art * 0.16f, artAt + Offset(art * 0.64f, art * 0.38f))
    val play = min(r.height * (if (row) 0.32f else 0.11f), r.width * 0.1f)
    val playAt = if (row) Offset(r.right - play * (if (full) 2.9f else 1.2f), r.center.y) else Offset(r.center.x, r.bottom - play)
    if (row) {
        val tx = if (full) r.left else r.left + art + r.height * 0.18f
        val tw = (playAt.x - play * 4f - tx).coerceAtLeast(0f)
        bar(tx, r.center.y - r.height * 0.2f, tw, r.height * 0.14f, text.copy(alpha = 0.85f))
        bar(tx, r.center.y + r.height * 0.06f, tw * 0.6f, r.height * 0.12f, muted)
    } else {
        val ty = artAt.y + art + r.height * 0.06f
        bar(r.center.x - r.width * 0.3f, ty, r.width * 0.6f, r.height * 0.06f, text.copy(alpha = 0.85f))
        bar(r.center.x - r.width * 0.2f, ty + r.height * 0.09f, r.width * 0.4f, r.height * 0.05f, muted)
    }
    if (!minimal) drawCircle(text, play, playAt)
    drawPath(triangle(playAt + Offset(play * 0.1f, 0f), play * (if (minimal) 0.9f else 0.5f), right = true), if (minimal) text else if (full) Color(0xFF15171A) else k.ui.surface)
    drawPath(triangle(playAt + Offset(play * 2.4f, 0f), play * 0.45f, right = true), text)
    drawPath(triangle(playAt - Offset(play * 2.4f, 0f), play * 0.45f, right = false), text)
}

/** La música redonda: la carátula en su círculo con el avance en la orilla. */
private fun DrawScope.drawRoundMusic(r: Rect, k: DesignColors) {
    val rad = min(r.width, r.height) * 0.46f
    val box = Rect(r.center, rad)
    drawCircle(Brush.linearGradient(listOf(Color(0xFF2B2350), Color(0xFF8E3B6B), Color(0xFFF08A4B)), box.topLeft, box.bottomRight), rad * 0.93f, r.center)
    drawCircle(Brush.verticalGradient(0.3f to Color.Transparent, 0.8f to Color.Black.copy(alpha = 0.6f), startY = box.top, endY = box.bottom), rad * 0.93f, r.center)
    drawArc(k.ui.accent, -90f, 130f, false, box.topLeft, box.size, style = Stroke(rad * 0.05f, cap = StrokeCap.Round))
    bar(r.center.x - rad * 0.45f, r.center.y + rad * 0.05f, rad * 0.9f, rad * 0.11f, Color.White.copy(alpha = 0.85f))
    val at = r.center + Offset(0f, rad * 0.48f)
    drawCircle(Color.White, rad * 0.19f, at)
    drawPath(triangle(at, rad * 0.18f, right = true), Color(0xFF15171A))
    drawPath(triangle(at + Offset(rad * 0.44f, 0f), rad * 0.16f, right = true), Color.White)
    drawPath(triangle(at - Offset(rad * 0.44f, 0f), rad * 0.16f, right = false), Color.White)
}

/** Un triángulo de [s] de alto que apunta a la derecha (o a la izquierda), centrado en [at]. */
private fun triangle(at: Offset, s: Float, right: Boolean) = Path().apply {
    val d = if (right) 1f else -1f
    moveTo(at.x - d * s * 0.45f, at.y - s * 0.55f)
    lineTo(at.x + d * s * 0.55f, at.y)
    lineTo(at.x - d * s * 0.45f, at.y + s * 0.55f)
    close()
}

/** El clima: sol en el realce, una nube y la temperatura. */
private fun DrawScope.drawWeather(r: Rect, k: DesignColors, text: TextMeasurer) {
    val c = k.ui
    val s = min(r.height * 0.7f, r.width * 0.3f)
    val at = Offset(r.left + s * 0.5f, r.center.y)
    drawCircle(c.accent, s * 0.28f, at + Offset(s * 0.12f, -s * 0.14f))
    val cloud = c.text.copy(alpha = 0.9f)
    drawCircle(cloud, s * 0.2f, at + Offset(-s * 0.12f, s * 0.1f))
    drawCircle(cloud, s * 0.26f, at + Offset(s * 0.08f, s * 0.04f))
    drawRoundRect(cloud, at + Offset(-s * 0.32f, s * 0.08f), Size(s * 0.68f, s * 0.24f), CornerRadius(s * 0.12f))
    label(text, "24°", Offset(r.left + s * 1.05f, r.center.y - s * 0.45f), s * 0.62f, c.text)
}

/** Las llantas: el auto visto desde arriba y una bolita por llanta. */
private fun DrawScope.drawTires(r: Rect, k: DesignColors, car: ImageBitmap?) {
    val h = min(r.height * 0.9f, r.width * 0.5f / FactoryView.TOP.aspect)
    val w = h * FactoryView.TOP.aspect
    val at = Offset(r.center.x - w / 2, r.center.y - h / 2)
    if (car != null) inset(at.x, at.y, size.width - at.x - w, size.height - at.y - h) { drawFactoryCar(car) }
    for ((fx, fy) in listOf(-0.25f to 0.19f, 1.25f to 0.19f, -0.25f to 0.78f, 1.25f to 0.78f)) {
        drawCircle(k.ui.good, w * 0.12f, at + Offset(w * fx, h * fy))
    }
}
