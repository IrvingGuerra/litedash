package com.irvingguerra.litedash

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.irvingguerra.litedash.core.ui.Label
import com.irvingguerra.litedash.core.ui.LocalColors
import com.irvingguerra.litedash.core.ui.Segmented
import com.irvingguerra.litedash.core.ui.SwitchRow
import com.irvingguerra.litedash.core.ui.Typography
import com.irvingguerra.litedash.core.vehicle.Signal
import com.irvingguerra.litedash.core.vehicle.watch
import com.irvingguerra.litedash.feature.dashboard.Tile
import com.irvingguerra.litedash.feature.dashboard.TileTypes
import com.irvingguerra.litedash.feature.obd.ObdState
import kotlinx.coroutines.delay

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

/**
 * Desde qué velocidad «Tu auto» pasa solo a la carretera. Se guarda en km/h; quien usa millas ve (y se le cumple) su
 * pareja redonda en mph.
 */
enum class RoadAt(val kmh: Int, val mph: Int) {
    V10(10, 5), V20(20, 10), V40(40, 25), V60(60, 40);

    /** La velocidad del cambio, en km/h. */
    fun limitKmh(miles: Boolean) = if (miles) mph * KM_PER_MILE else kmh.toFloat()

    companion object {
        private const val KM_PER_MILE = 1.609344f

        fun parse(data: String): RoadAt? = WidgetFlags.value(data, WidgetFlags.ROAD_AT)?.let { v -> entries.firstOrNull { it.kmh.toString() == v } }
    }
}

/** Desde qué velocidad este widget pasa solo a la carretera; null = nunca (o ya se eligió la carretera fija). */
val Tile.autoRoad get() = if (type == TileTypes.CAR) RoadAt.parse(data) else null

/** Cuánto debe seguir despacio el auto para regresar a su vista: un alto corto o el tráfico no la cambian a cada rato. */
private const val BACK_TO_REST_MS = 5_000L

/** Por debajo de esta parte de la velocidad del cambio ya es ir despacio; entre las dos, se queda como está. */
private const val SLOW_SHARE = 0.6f

/** Si a [kmh] toca la carretera (true), la vista de siempre (false) o quedarse como está (null: en medio o sin dato). */
internal fun wantsRoad(kmh: Float?, limitKmh: Float): Boolean? = when {
    kmh == null -> null
    kmh >= limitKmh -> true
    kmh < limitKmh * SLOW_SHARE -> false
    else -> null
}

/** [tile] como toca verlo ahora: en carretera desde la velocidad [at] y en su vista al bajar. Nada se guarda. */
@Composable
internal fun rememberMovingCar(d: Dependencies, tile: Tile, at: RoadAt): Tile {
    // La velocidad, como en la carretera: del escáner guardado o del GPS con su permiso ya dado (aquí no se pide).
    rememberObd(d)
    if (d.trip.permitted) KeepTripRunning(d.trip)
    val limit = at.limitKmh(d.prefs.units.miles)
    val speed = d.bus.watch(Signal.SPEED)
    val wants = wantsRoad(speed, limit)
    var road by remember(tile.id) { mutableStateOf(wants == true) }
    LaunchedEffect(tile.id, wants) {
        if (wants == null) return@LaunchedEffect
        if (!wants && road) delay(BACK_TO_REST_MS)
        road = wants
    }
    return remember(tile, road) { if (road) tile.seenAs(CarView.ROAD) else tile }
}

/** «Pasar a Carretera al avanzar» y desde qué velocidad, en las opciones de «Tu auto». */
@Composable
fun AutoRoadOption(d: Dependencies, tile: Tile) {
    val miles = d.prefs.units.miles
    val now = tile.autoRoad
    val (gps, ask) = rememberGpsPermission(d)
    fun set(at: RoadAt?) {
        // Con la carretera fija no habría a qué cambiar: parado se ve en 3D.
        val from = if (at != null && tile.type == TileTypes.ROAD) tile.seenAs(CarView.THREE_D) else tile
        d.dashboard.replace(from.copy(data = WidgetFlags.put(from.data, WidgetFlags.ROAD_AT, at?.kmh?.toString())))
    }
    SwitchRow(
        stringResource(R.string.car_auto_road), now != null,
        {
            set(if (it) RoadAt.V20 else null)
            // Sin escáner, la velocidad la da el GPS.
            if (it && !gps && d.obdIfCreated()?.state != ObdState.ON) ask()
        },
        stringResource(R.string.car_auto_road_help),
    )
    if (now != null) Segmented(
        RoadAt.entries.map { it to stringResource(R.string.value_with_unit, (if (miles) it.mph else it.kmh).toString(), speedUnit(miles)) },
        now, { set(it) }, Modifier.horizontalScroll(rememberScrollState()),
    )
}
