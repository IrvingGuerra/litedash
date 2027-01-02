package com.irvingguerra.litedash

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.irvingguerra.litedash.core.ui.Label
import com.irvingguerra.litedash.core.ui.LocalColors
import com.irvingguerra.litedash.core.ui.Segmented
import com.irvingguerra.litedash.core.ui.Typography
import com.irvingguerra.litedash.feature.dashboard.Tile
import com.irvingguerra.litedash.feature.dashboard.TileTypes

/**
 * Las vistas del widget «Tu auto». Por dentro la carretera sigue siendo su propio tipo ([TileTypes.ROAD]): los inicios
 * ya armados no cambian, y pasar de una vista a otra es cambiar el tipo sin perder opciones ([seenAs]).
 */
enum class CarView(val title: Int) {
    THREE_D(R.string.car_view_3d),
    ROAD(R.string.tile_road),
    TOP(R.string.car_view_top),
}

/** Si es el widget «Tu auto», en cualquiera de sus vistas. */
val Tile.isCar get() = type == TileTypes.CAR || type == TileTypes.ROAD

/** La vista de este widget «Tu auto». */
val Tile.carView
    get() = when {
        type == TileTypes.ROAD -> CarView.ROAD
        WidgetFlags.carFromAbove(data) -> CarView.TOP
        else -> CarView.THREE_D
    }

/** El mismo widget en la vista [view]; lo que ya tenía elegido en las otras se conserva. */
fun Tile.seenAs(view: CarView): Tile = copy(
    type = if (view == CarView.ROAD) TileTypes.ROAD else TileTypes.CAR,
    data = WidgetFlags.put(data, WidgetFlags.VIEW, if (view == CarView.TOP) WidgetFlags.VIEW_TOP else null),
)

/** El selector de vista de «Tu auto», al inicio de sus opciones. */
@Composable
fun CarViewPicker(d: Dependencies, tile: Tile) {
    Label(stringResource(R.string.car_view), Typography.label, LocalColors.current.textMuted)
    Segmented(CarView.entries.map { it to stringResource(it.title) }, tile.carView, { d.dashboard.replace(tile.seenAs(it)) })
}

/**
 * Las vistas en grande de «Tu auto», arriba: en 3D, en carretera (y desde arriba, si así está el widget) y, con el módulo
 * Llantas, sus llantas. [now] = la que se ve (null = las llantas).
 */
@Composable
fun BigCarViews(d: Dependencies, tile: Tile, now: CarView?, onView: (CarView) -> Unit, onTires: () -> Unit, modifier: Modifier = Modifier) {
    val views = CarView.entries.filter { it != CarView.TOP || tile.carView == CarView.TOP }.map { it to stringResource(it.title) }
    Segmented(
        if (d.hasTpmsSource || now == null) views + (null to stringResource(R.string.tires)) else views,
        now,
        { if (it == null) onTires() else onView(it) },
        modifier,
    )
}
