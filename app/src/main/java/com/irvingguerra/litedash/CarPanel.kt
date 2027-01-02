package com.irvingguerra.litedash

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.irvingguerra.litedash.core.ui.Label
import com.irvingguerra.litedash.core.ui.LocalColors
import com.irvingguerra.litedash.core.ui.Segmented
import com.irvingguerra.litedash.core.ui.SwitchRow
import com.irvingguerra.litedash.core.ui.Typography

/**
 * Personalizar «Tu auto» ([tileId]) en 3D o desde arriba (en carretera, [CustomizeGaugePanel]): su vista ([CarViewPicker]), desde arriba sus faros, si lleva la tarjeta de fondo de los
 * demás widgets ([WidgetFlags.CARD]) y, con el módulo Llantas y en la vista 3D, si lleva la presión de las llantas (se
 * guarda en la pieza, [TileTires]) y dónde van (en las ruedas o en las esquinas, como en Ajustes → Llantas). Sin vista
 * previa: un segundo auto 3D pesaría de más en las pantallas sencillas, y el de atrás ya se ve.
 */
@Composable
fun CustomizeCarPanel(d: Dependencies, tileId: String, close: () -> Unit) {
    val c = LocalColors.current
    val tile = d.dashboard.tile(tileId)
    if (tile == null) {
        // Cerrar escribe estado: fuera de la composición.
        LaunchedEffect(Unit) { close() }
        return
    }
    val shown = showsTires(d, tile)
    // Las llantas, solo con el módulo Llantas prendido y si la vista las lleva (desde arriba no se dibujan).
    val tires = d.hasTpmsSource && WidgetFlags.carriesTires(tile.type, tile.data)
    PanelScaffold(stringResource(R.string.car_customize), close) {
        Column(
            Modifier.widthIn(max = 640.dp).fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            CarViewPicker(d, tile)
            AutoRoadOption(d, tile)
            if (WidgetFlags.carFromAbove(tile.data)) SwitchRow(
                stringResource(R.string.car_lights),
                WidgetFlags.carLights(tile.data),
                { d.dashboard.setData(tileId, WidgetFlags.put(tile.data, WidgetFlags.LIGHTS, if (it) WidgetFlags.LIGHTS_ON else null)) },
            )
            if (WidgetFlags.carFromAbove(tile.data)) SwitchRow(
                stringResource(R.string.road_speed_show),
                WidgetFlags.carSpeed(tile.data),
                { d.dashboard.setData(tileId, WidgetFlags.put(tile.data, WidgetFlags.TOP_SPEED, if (it) WidgetFlags.TOP_SPEED_ON else null)) },
            )
            SwitchRow(
                stringResource(R.string.car_card),
                WidgetFlags.carCard(tile.data),
                { d.dashboard.setData(tileId, WidgetFlags.put(tile.data, WidgetFlags.CARD, if (it) WidgetFlags.CARD_ON else null)) },
            )
            Label(stringResource(R.string.car_card_help), Typography.small, c.textMuted)
            if (tires) {
                Label(stringResource(R.string.tile_tires), Typography.label, c.textMuted)
                SwitchRow(stringResource(R.string.tires_show_pressure), shown, { d.dashboard.setData(tileId, WidgetFlags.put(tile.data, TileTires.NAME, TileTires.value(it))) })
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
    }
}
