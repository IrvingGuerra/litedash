package com.irvingguerra.litedash

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.irvingguerra.litedash.core.ui.Label
import com.irvingguerra.litedash.core.ui.LocalColors
import com.irvingguerra.litedash.core.ui.Segmented
import com.irvingguerra.litedash.core.ui.SwitchRow
import com.irvingguerra.litedash.core.ui.Typography
import com.irvingguerra.litedash.feature.dashboard.Tile
import com.irvingguerra.litedash.feature.dashboard.TileTypes

/**
 * Las dos partes de personalizar «Tu auto», iguales desde el auto en grande y desde su engrane: cómo es (color, acabado…,
 * en toda la app) y cómo se ve su widget (vista, tarjeta, llantas).
 */
enum class CarTab { LOOK, HOME }

/** El selector de [CarTab]. */
@Composable
internal fun CarTabs(tab: CarTab, onTab: (CarTab) -> Unit) = Segmented(
    listOf(CarTab.LOOK to stringResource(R.string.your_car), CarTab.HOME to stringResource(R.string.tires_on_home)), tab, onTab,
)

/**
 * Personalizar «Tu auto» ([tileId]) en 3D o desde arriba (en carretera, [CustomizeGaugePanel]). Sin vista previa: un
 * segundo auto 3D pesaría de más en las pantallas sencillas, y el de atrás ya se ve.
 */
@Composable
fun CustomizeCarPanel(d: Dependencies, tileId: String, close: () -> Unit) {
    val tile = d.dashboard.tile(tileId)
    if (tile == null) {
        // Cerrar escribe estado: fuera de la composición.
        LaunchedEffect(Unit) { close() }
        return
    }
    var tab by remember { mutableStateOf(CarTab.HOME) }
    PanelScaffold(stringResource(R.string.car_customize), close) {
        Column(
            Modifier.widthIn(max = 640.dp).fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            CarTabs(tab) { tab = it }
            if (tab == CarTab.LOOK) CarLookOptions(d) else CarHomeOptions(d, tile)
        }
    }
}

/**
 * Cómo se ve el widget «Tu auto» ([tile]): su vista ([CarViewPicker]) y, en carretera, lo de [GaugeOptions]; en las otras,
 * desde arriba sus faros y velocidad, si lleva la tarjeta de fondo de los demás widgets ([WidgetFlags.CARD]) y, con el
 * módulo Llantas y en la vista 3D, si lleva la presión de las llantas ([TileTires]) y dónde van.
 */
@Composable
internal fun ColumnScope.CarHomeOptions(d: Dependencies, tile: Tile) {
    CarViewPicker(d, tile)
    if (tile.type == TileTypes.ROAD) return GaugeOptions(d, tile, onPickSignal = {})
    val c = LocalColors.current
    val shown = showsTires(d, tile)
    // Las llantas, solo con el módulo Llantas prendido y si la vista las lleva (desde arriba no se dibujan).
    val tires = d.hasTpmsSource && WidgetFlags.carriesTires(tile.type, tile.data)
    AutoRoadOption(d, tile)
    if (WidgetFlags.carFromAbove(tile.data)) SwitchRow(
        stringResource(R.string.car_lights),
        WidgetFlags.carLights(tile.data),
        { d.dashboard.setData(tile.id, WidgetFlags.put(tile.data, WidgetFlags.LIGHTS, if (it) WidgetFlags.LIGHTS_ON else null)) },
    )
    if (WidgetFlags.carFromAbove(tile.data)) SwitchRow(
        stringResource(R.string.road_speed_show),
        WidgetFlags.carSpeed(tile.data),
        { d.dashboard.setData(tile.id, WidgetFlags.put(tile.data, WidgetFlags.TOP_SPEED, if (it) WidgetFlags.TOP_SPEED_ON else null)) },
    )
    SwitchRow(
        stringResource(R.string.car_card),
        WidgetFlags.carCard(tile.data),
        { d.dashboard.setData(tile.id, WidgetFlags.put(tile.data, WidgetFlags.CARD, if (it) WidgetFlags.CARD_ON else null)) },
    )
    Label(stringResource(R.string.car_card_help), Typography.small, c.textMuted)
    if (tires) {
        Label(stringResource(R.string.tile_tires), Typography.label, c.textMuted)
        SwitchRow(stringResource(R.string.tires_show_pressure), shown, { d.dashboard.setData(tile.id, WidgetFlags.put(tile.data, TileTires.NAME, TileTires.value(it))) })
    }
    if (tires && shown) {
        Label(stringResource(R.string.tires_on_car), Typography.label, c.textMuted)
        Segmented(
            listOf(
                TiresOnCar.WHEELS to stringResource(R.string.tires_on_car_wheels),
                TiresOnCar.CORNERS to stringResource(R.string.tires_on_car_corners),
            ),
            if (d.prefs.tiresOnCar == TiresOnCar.CORNERS) TiresOnCar.CORNERS else TiresOnCar.WHEELS,
            { d.prefs.tiresOnCar = it },
        )
    }
}
