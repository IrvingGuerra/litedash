package com.irvingguerra.litedash

import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import com.irvingguerra.litedash.core.ui.Button
import com.irvingguerra.litedash.core.ui.Icons
import com.irvingguerra.litedash.core.ui.Card
import com.irvingguerra.litedash.core.ui.Label
import com.irvingguerra.litedash.core.ui.LocalColors
import com.irvingguerra.litedash.core.ui.Typography
import com.irvingguerra.litedash.feature.car.CAR_ASPECT
import com.irvingguerra.litedash.feature.car.CAR_TOP_ASPECT
import com.irvingguerra.litedash.feature.car.CarPackage
import com.irvingguerra.litedash.feature.car.CarRepository
import com.irvingguerra.litedash.feature.car.CarTile
import com.irvingguerra.litedash.feature.car.CarTurntable
import com.irvingguerra.litedash.feature.car.CatalogEntry
import com.irvingguerra.litedash.feature.car.WheelSpots
import com.irvingguerra.litedash.feature.dashboard.Tile
import com.irvingguerra.litedash.feature.dashboard.TileTypes

/**
 * El auto 3D ([pkg] del catálogo, o el sedán dibujado si es null): gira con el dedo y
 * se queda donde lo dejas; un toque hace [onClick]. Su nombre, color y modelo se
 * cambian en Ajustes → Tu auto.
 */
@Composable
fun HomeCar(
    d: Dependencies,
    pkg: CarPackage?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onReady: (() -> Unit)? = null,
    onTires: (() -> Unit)? = null,
) {
    val color = d.prefs.carColor
    // El sedán dibujado no carga nada: listo de una vez.
    if (pkg == null) ReadyNow(onReady)
    val wheels: (@Composable (() -> WheelSpots) -> Unit)? = remember(onTires) { onTires?.let { open -> { spots -> WheelPills(d, spots, open) } } }
    // «Girar solo» (#54): solo a la vista. Tapado (el auto en grande, Llantas, estacionado…) o con
    // LiteDash detrás de otra app o la pantalla apagada, se queda quieto (animaciones al mínimo).
    val covered = LocalHomeCovered.current
    var visible by remember { mutableStateOf(false) }
    LifecycleStartEffect(Unit) {
        visible = true
        onStopOrDispose { visible = false }
    }
    val spin = pkg != null && d.prefs.carSpin && !covered && visible
    val doors = rememberOpenDoors(d, shown = !LocalHomeCovered.current)
    BoxWithConstraints(modifier) {
        // En un widget muy ancho y bajo el auto se mide por el alto y su base (con el aro de luz y la presión de las
        // llantas) se salía por abajo, encima de lo que hubiera ahí: se le deja aire.
        val room = if (maxWidth > maxHeight * WIDE_CAR) maxHeight * 0.09f else 0.dp
        CarTile(
            name = d.prefs.carName ?: pkg?.name ?: stringResource(R.string.my_car),
            color = color,
            onClick = onClick,
            modifier = Modifier.fillMaxSize().padding(bottom = room),
            drawing = pkg?.let { p ->
                { m -> CarTurntable(d.cars, p, d.prefs.carPaint, m, d.prefs.carAngle, { d.prefs.carAngle = it }, onReady, wheels, spin, d.prefs.carStageLook) }
            },
            hasFloor = pkg?.hasFloor == true,
        )
        DoorsNotice(doors, Modifier.align(Alignment.TopCenter).padding(top = 8.dp))
    }
}

/**
 * Las piezas que crecen a pantalla completa con un toque: auto 3D, carretera o imagen, según [tile].
 * [onTires]: la carretera y el auto 3D llevan la presión de cada llanta junto a su rueda (null = sin pastillas).
 */
@Composable
fun HeroTile(
    d: Dependencies,
    tile: Tile,
    pkg: CarPackage?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onReady: (() -> Unit)? = null,
    onTires: (() -> Unit)? = null,
) {
    when (tile.type) {
        TileTypes.ROAD -> RoadView(d, pkg, onClick, modifier, onReady, remember(tile.data) { RoadLook.parse(tile.data) }, onTires)
        TileTypes.IMAGE -> {
            // Sin auto que cargar: lista de una vez.
            ReadyNow(onReady)
            ImageTile(ImageData.name(tile.data), onClick, modifier)
        }
        else -> if (WidgetFlags.carFromAbove(tile.data)) CarFromAbove(d, WidgetFlags.carLights(tile.data), WidgetFlags.carSpeed(tile.data), onClick, modifier, onReady) else HomeCar(d, pkg, onClick, modifier, onReady, onTires)
    }
}

/**
 * [HeroTile] como va en el inicio: con las llantas junto a cada rueda en la carretera y en el auto 3D (si ya se sabe dónde
 * pisan y así se eligió); si no, en las esquinas. En un widget chico las cuatro pastillas taparían todo: ahí solo el widget
 * Llantas o el aviso. Cada carretera y auto dice si las lleva (su ajuste); si no lo tiene, lo de Ajustes → Llantas.
 * [pills] = false las esconde (al acomodar).
 */
@Composable
fun HomeHero(
    d: Dependencies, tile: Tile, pkg: CarPackage?, onClick: () -> Unit, onTires: () -> Unit, modifier: Modifier = Modifier,
    pills: Boolean = true, onReady: (() -> Unit)? = null,
) {
    // Sin llantas no hace falta medir el widget.
    if (!d.hasTpmsSource || !showsTires(d, tile) || !WidgetFlags.carriesTires(tile.type, tile.data)) {
        return Box(modifier) { HeroTile(d, tile, pkg, onClick, Modifier.fillMaxSize(), onReady) }
    }
    BoxWithConstraints(modifier) {
        val wheels = d.prefs.tiresOnCar != TiresOnCar.CORNERS
        // Dónde pisa cada rueda: un archivo chico aparte del paquete, se pide la primera vez.
        if (tile.type == TileTypes.CAR && wheels) LaunchedEffect(pkg) { d.cars.fetchWheels(pkg) }
        val fits = pills && maxWidth >= PILLS_MIN_WIDTH && maxHeight >= PILLS_MIN_HEIGHT
        val onWheels = tile.type == TileTypes.ROAD || tile.type == TileTypes.CAR && wheels && pkg?.wheels != null
        HeroTile(d, tile, pkg, onClick, Modifier.fillMaxSize(), onReady, onTires.takeIf { fits && onWheels })
        if (fits && !onWheels) TirePills(d, onTires)
    }
}

/** Tamaño mínimo de la pieza del auto o imagen para ponerle las pastillas de llantas en sus esquinas. */
private val PILLS_MIN_WIDTH = 220.dp
private val PILLS_MIN_HEIGHT = 160.dp
/** Cuánto del alto ocupa el auto con los faros prendidos: lo de arriba es para el haz. */
private const val LIT_CAR_SHARE = 0.72f
/** Lo mismo con la velocidad adelante y sin el haz: le basta con menos lugar. */
private const val SPEED_CAR_SHARE = 0.8f
/** El aire del auto desde arriba en su widget, arriba y abajo. */
private val TOP_CAR_AIR = 12.dp
private val HeadlightGlow = Color(0xFFFFF1CF)
private const val BEAM_LAYERS = 14
/** Desde cuántas veces más ancho que alto el auto 3D se mide por el alto de su widget. */
private const val WIDE_CAR = 2.2f

/**
 * Tu auto visto desde arriba, quieto, tan alto como quepa en su widget (el mismo dibujo del Taller y de Llantas). Con
 * [lights], más chico y pegado abajo: adelante se abren los dos haces de los faros, que se pierden hacia arriba. Con
 * [speed], tu velocidad en ese lugar.
 */
@Composable
private fun CarFromAbove(d: Dependencies, lights: Boolean, speed: Boolean, onClick: () -> Unit, modifier: Modifier, onReady: (() -> Unit)?) {
    val doors = rememberOpenDoors(d, shown = !LocalHomeCovered.current)
    val share = topCarShare(lights, speed)
    BoxWithConstraints(modifier.fillMaxSize().clickable(interactionSource = null, indication = null, onClick = onClick), contentAlignment = if (share < 1f) Alignment.BottomCenter else Alignment.Center) {
        if (lights) Spacer(Modifier.fillMaxSize().drawWithCache {
            val pad = TOP_CAR_AIR.toPx()
            val carH = size.height * LIT_CAR_SHARE - pad
            val carW = minOf(carH * CAR_TOP_ASPECT, size.width)
            val top = size.height - pad - carH
            // El haz nace DENTRO de la silueta (el auto se dibuja encima y tapa el arranque): así calza con cualquier
            // modelo sin saber dónde tiene cada faro.
            val from = top + carH * 0.14f
            // Muchas capas finas, de ancha a angosta: la suma se difumina hacia los lados sin orillas a la vista. Cada
            // una se apaga hacia arriba antes de llegar al borde, y ninguna se sale del widget (no se ve cortado).
            val reach = from * 0.92f
            val xs = listOf(size.width / 2 - carW * 0.22f, size.width / 2 + carW * 0.22f)
            val room = minOf(xs[0], size.width - xs[1])
            val beams = List(BEAM_LAYERS) { i ->
                val t = i / (BEAM_LAYERS - 1f)
                val near = carW * (0.2f - 0.12f * t)
                val far = minOf(carW * (0.78f - 0.56f * t), room)
                xs.map { x ->
                    Path().apply { moveTo(x - near, from); lineTo(x + near, from); lineTo(x + far, from - reach); lineTo(x - far, from - reach); close() }
                }
            }
            val light = Brush.verticalGradient(
                0f to Color.Transparent, 0.3f to HeadlightGlow.copy(alpha = 0.012f), 0.65f to HeadlightGlow.copy(alpha = 0.03f),
                1f to HeadlightGlow.copy(alpha = 0.055f), startY = from - reach, endY = from,
            )
            onDrawBehind { beams.forEach { pair -> pair.forEach { drawPath(it, light) } } }
        })
        MyCarTop(d, Modifier.fillMaxHeight(share).padding(vertical = TOP_CAR_AIR), onReady)
        if (speed) LiveSpeed(d, (maxHeight.value * 0.14f).coerceIn(26f, 96f), Modifier.align(Alignment.TopCenter))
        DoorsNotice(doors, Modifier.align(Alignment.TopCenter).padding(top = 8.dp))
    }
}

/**
 * Solo el auto (o la carretera o la imagen de [tile]): crece desde su pieza ([from], en coordenadas de la pantalla)
 * hasta casi toda la pantalla mientras el fondo tapa el inicio. [progress] va de
 * 0 (en su pieza) a 1 (completo) y se lee solo al dibujar: la animación no
 * vuelve a armar nada. El auto se pinta una vez al tamaño final y la GPU lo escala. [top] deja lugar arriba para
 * botones. Con [side] (las opciones del auto), el auto se queda con la mitad de la pantalla y ellas con la otra (al lado
 * acostada, abajo de pie): se ve el cambio mientras se edita. [asHome]: con sus llantas y su tarjeta, como va en el inicio.
 */
@Composable
fun CarOnly(
    d: Dependencies,
    pkg: CarPackage?,
    tile: Tile,
    from: Rect,
    progress: () -> Float,
    backdrop: Brush,
    onTap: () -> Unit,
    onReady: () -> Unit,
    top: Dp = 0.dp,
    asHome: Boolean = false,
    side: (@Composable (Modifier) -> Unit)? = null,
) {
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val insets = WindowInsets.safeDrawing
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val full = with(density) { bigBox(maxWidth.toPx(), maxHeight.toPx(), insets, direction, top.toPx()) }
        val wide = maxWidth > maxHeight
        val gap = with(density) { SIDE_GAP.toPx() }
        val to = when {
            side == null -> full
            wide -> full.copy(right = full.center.x - gap / 2)
            else -> full.copy(bottom = full.top + full.height * TALL_CAR_SHARE)
        }
        // La escala va del auto dibujado en su pieza al auto dibujado en grande (no de caja a
        // caja): así crece desde el tamaño que se ve y al regresar termina justo en su lugar.
        // La carretera y la imagen llenan su caja a lo alto (el auto de la carretera es una
        // fracción del alto): para ellas cuenta el alto.
        val start = when {
            from.isEmpty -> 0.6f
            tile.type == TileTypes.ROAD || tile.type == TileTypes.IMAGE -> from.height / to.height
            WidgetFlags.carFromAbove(tile.data) -> {
                val share = topCarShare(WidgetFlags.carLights(tile.data), WidgetFlags.carSpeed(tile.data))
                val air = with(density) { TOP_CAR_AIR.toPx() }
                topCarHeight(from.width, from.height, share, air) / topCarHeight(to.width, to.height, share, air)
            }
            else -> carWidth(from, density) / carWidth(to, density)
        }
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = progress() }
                .background(backdrop)
                .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onTap),
        )
        Box(
            Modifier
                .offset { IntOffset(to.left.toInt(), to.top.toInt()) }
                .size(with(density) { to.width.toDp() }, with(density) { to.height.toDp() })
                .graphicsLayer {
                    val t = progress()
                    val scale = start + (1f - start) * t
                    scaleX = scale
                    scaleY = scale
                    if (!from.isEmpty) {
                        translationX = (from.center.x - to.center.x) * (1f - t)
                        translationY = (from.center.y - to.center.y) * (1f - t)
                    }
                },
        ) {
            val piece = @Composable { HomeHero(d, tile, pkg, onTap, onTap, Modifier.fillMaxSize(), onReady = onReady) }
            when {
                !asHome -> HeroTile(d, tile, pkg, onClick = onTap, onReady = onReady)
                WidgetFlags.carCard(tile.data) -> Card(Modifier.fillMaxSize()) { piece() }
                else -> piece()
            }
        }
        if (side != null) {
            val box = if (wide) full.copy(left = full.center.x + gap / 2) else full.copy(top = to.bottom + gap)
            side(
                Modifier
                    .offset { IntOffset(box.left.toInt(), box.top.toInt()) }
                    .size(with(density) { box.width.toDp() }, with(density) { box.height.toDp() })
                    .graphicsLayer { alpha = progress() },
            )
        }
    }
}

/** Entre el auto en grande y sus opciones. */
private val SIDE_GAP = 12.dp
/** De pie, cuánto del alto se queda el auto en grande con sus opciones abiertas (lo demás es de ellas). */
private const val TALL_CAR_SHARE = 0.4f

/**
 * Ancho con que [CarTile] dibuja el auto en una caja: lo limita el alto (proporción
 * 1.9) y lleva 8 dp a cada lado. Para que la animación empiece y termine en el auto real.
 */
private fun carWidth(box: Rect, density: Density) =
    minOf(box.width, box.height * CAR_ASPECT) - with(density) { 16.dp.toPx() }

/** Qué parte del alto ocupa el auto desde arriba, según lo que lleva adelante: el haz de sus faros, la velocidad o nada. */
internal fun topCarShare(lights: Boolean, speed: Boolean) = if (lights) LIT_CAR_SHARE else if (speed) SPEED_CAR_SHARE else 1f

/** Alto con que [CarFromAbove] dibuja el auto en una caja de [width] × [height], con [air] arriba y abajo (px) y [share] del alto ([topCarShare]). */
internal fun topCarHeight(width: Float, height: Float, share: Float, air: Float): Float =
    minOf(height * share - air * 2, width / CAR_TOP_ASPECT).coerceAtLeast(1f)

/** Dónde queda la pieza en grande en una pantalla de [width] × [height] px: sin las barras, con 24 dp de aire y [top] px libres arriba. */
private fun Density.bigBox(width: Float, height: Float, insets: WindowInsets, direction: LayoutDirection, top: Float): Rect {
    val pad = 24.dp.toPx()
    return Rect(
        insets.getLeft(this, direction) + pad,
        insets.getTop(this) + pad + top,
        width - insets.getRight(this, direction) - pad,
        height - insets.getBottom(this) - pad,
    )
}

/**
 * El auto tiene un modelo 3D nuevo en el catálogo: un toque lo baja con la calidad
 * que tenía. El mismo aviso en el inicio y en Ajustes, con la descarga del repositorio. En el inicio lleva ✕ ([onClose]):
 * se va hasta que vuelvas a abrir LiteDash (en Ajustes sigue).
 */
@Composable
fun CarUpdateNotice(cars: CarRepository, car: CarPackage, entry: CatalogEntry, onClose: (() -> Unit)? = null) {
    if (!cars.isOutdated(car, entry)) return
    Notice(stringResource(R.string.car_update_notice, car.name), Icons.car, onClose = onClose) {
        val progress = cars.downloading?.takeIf { it.first == car.id || it.first == CarRepository.ALL }?.second
        if (progress != null) {
            Label(stringResource(R.string.downloading, (progress * 100).toInt()), Typography.body, LocalColors.current.accent)
        } else {
            val size = Formatter.formatShortFileSize(LocalContext.current, cars.updateSize(car, entry))
            Button(stringResource(R.string.car_update, size), { cars.update(car, entry) }, primary = true)
        }
    }
}
