package com.irvingguerra.litedash

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.irvingguerra.litedash.core.ui.Button
import com.irvingguerra.litedash.core.ui.Card
import com.irvingguerra.litedash.core.ui.IconButton
import com.irvingguerra.litedash.core.ui.Icons
import com.irvingguerra.litedash.core.ui.LocalColors
import com.irvingguerra.litedash.core.ui.LocalPlainCard
import com.irvingguerra.litedash.feature.dashboard.TileTypes

/**
 * Un velocímetro, medidor u hora ([tileId]) en grande, en vivo, como el auto: arriba «Personalizar» y cerrar; con las
 * [options] abiertas, el widget se queda con la mitad y ellas con la otra (al lado acostada, abajo de pie). Un toque al
 * widget cierra las opciones o, sin ellas, regresa al inicio. [guide]: ver [MediaScreen].
 */
@Composable
internal fun BigWidget(
    d: Dependencies,
    tileId: String?,
    options: Boolean,
    onOptions: (Boolean) -> Unit,
    close: () -> Unit,
    actions: TileActions,
    modifier: Modifier = Modifier,
    guide: (@Composable () -> Unit)? = null,
) {
    val tile = tileId?.let { d.dashboard.tile(it) }
    if (tile == null) {
        // Cerrar escribe estado: fuera de la composición.
        LaunchedEffect(Unit) { close() }
        return
    }
    val widget = @Composable { m: Modifier ->
        Box(m) {
            CompositionLocalProvider(LocalPlainCard provides tile.plain) { SimpleTile(d, tile, actions) }
            Box(Modifier.matchParentSize().clickable(interactionSource = null, indication = null) { if (options) onOptions(false) else close() })
        }
    }
    val rows = @Composable { m: Modifier ->
        Card(m) {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                if (tile.type == TileTypes.CLOCK) WidgetOptionRows(d, tile)
                else GaugeOptions(d, tile, onPickSignal = { actions.onPanel(Panel.PickGauge(tile.id)) })
            }
        }
    }
    Column(modifier) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { guide?.invoke() }
            Button(stringResource(R.string.design_customize), { onOptions(!options) }, primary = options)
            IconButton(Icons.close, close, size = 48.dp, background = LocalColors.current.surfaceHigh)
        }
        Spacer(Modifier.height(10.dp))
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
            if (maxWidth > maxHeight) Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                widget(Modifier.weight(1f).fillMaxHeight())
                if (options) rows(Modifier.weight(1f).fillMaxHeight())
            } else Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                widget(Modifier.fillMaxWidth().weight(if (options) 0.4f else 1f))
                if (options) rows(Modifier.fillMaxWidth().weight(0.6f))
            }
        }
    }
}
