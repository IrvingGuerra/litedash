package com.irvingguerra.litedash

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.irvingguerra.litedash.core.ui.Button
import com.irvingguerra.litedash.core.ui.Icon
import com.irvingguerra.litedash.core.ui.Label
import com.irvingguerra.litedash.core.ui.LocalColors
import com.irvingguerra.litedash.core.ui.Radius
import com.irvingguerra.litedash.core.ui.Typography
import com.irvingguerra.litedash.core.vehicle.watch
import com.irvingguerra.litedash.feature.obd.ObdState

/** Lo más que va en la barra de arriba: más no caben junto a la hora en una pantalla de pie. */
const val TOP_CAR_DATA_MAX = 3

/**
 * Los datos del auto que eligió el usuario ([Preferences.topCarData]), en la barra de arriba: ícono, número y unidad.
 * Con el módulo OBD apagado no hay nada (ni se conecta); sin conexión van con «—»; conectado, el dato que el auto no
 * da no sale. Fuera de rango (motor caliente, batería baja) el número va en rojo. Un toque abre el Taller.
 */
@Composable
fun TopCarData(d: Dependencies, onClick: () -> Unit) {
    val signals = d.prefs.topCarData
    val obd = rememberObd(d, signals.isNotEmpty()) ?: return
    val on = obd.state == ObdState.ON
    val units = d.prefs.units
    val locale = currentLocale()
    // Los que el auto no da no salen; sin conexión, todos con «—».
    val shown = signals.mapNotNull { gaugeOf(it) }.filter { !on || obd.canShow(it.signal) }
    if (shown.isEmpty()) return
    // Los que no caben (pantallas angostas) se quedan fuera, del último al primero, y NO se piden al auto: así el lector
    // no gasta preguntas en lo que no se ve. [fit] = cuántos se componen; [need] = el ancho que pidió el primero que no
    // cupo (vuelven todos cuando ya hay ese lugar).
    var fit by remember(shown) { mutableIntStateOf(shown.size) }
    var need by remember(shown) { mutableIntStateOf(0) }
    Layout(
        content = {
            for (spec in shown.take(fit)) {
                // Solo conectado se pide al bus: sin conexión no hay qué leer.
                val value = if (on) d.bus.watch(spec.signal) else null
                CarDatum(spec, value, units, locale)
            }
        },
        modifier = Modifier.clip(RoundedCornerShape(Radius.inner)).clickable(onClick = onClick).padding(horizontal = 6.dp, vertical = 4.dp),
    ) { measurables, constraints ->
        val gap = DATUM_GAP.roundToPx()
        val placed = mutableListOf<Placeable>()
        var width = 0
        for (m in measurables) {
            val p = m.measure(Constraints())
            val next = if (placed.isEmpty()) p.width else width + gap + p.width
            if (next > constraints.maxWidth) {
                need = next
                break
            }
            placed += p
            width = next
        }
        // Menos de los compuestos: se dejan de pedir. Todos cupieron y ya hay el lugar que faltaba: se prueba con todos.
        if (placed.size < measurables.size) fit = placed.size
        else if (fit < shown.size && constraints.maxWidth >= need) fit = shown.size
        val height = placed.maxOfOrNull { it.height } ?: 0
        layout(width, height) {
            var x = 0
            for (p in placed) {
                p.placeRelative(x, (height - p.height) / 2)
                x += p.width + gap
            }
        }
    }
}

/** Un dato: ícono, número y unidad; fuera de rango, en rojo. */
@Composable
private fun CarDatum(spec: GaugeSpec, value: Float?, units: UnitChoice, locale: java.util.Locale) {
    val c = LocalColors.current
    val hot = value != null && spec.warning(value)
    val unit = stringResource(spec.unit(units))
    // Los dos consumos se ven iguales: la etiqueta dice cuál es cuál.
    val tag = spec.tag?.takeIf { spec.signal in TAGGED_BESIDE }?.let { stringResource(it) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(spec.icon, if (hot) c.danger else c.accent, 22.dp)
        Label(
            value?.let { gaugeText(spec, it, units, locale) } ?: "—", Typography.subtitle, if (hot) c.danger else c.text,
            maxLines = 1, modifier = Modifier.padding(start = 6.dp),
        )
        Label(if (tag != null) "$unit · $tag" else unit, Typography.small, c.textMuted, maxLines = 1, modifier = Modifier.padding(start = 4.dp))
    }
}

/** Entre un dato y otro. */
private val DATUM_GAP = 16.dp

/** Taller → Adaptador y viajes: qué datos del auto van en la barra de arriba (hasta [TOP_CAR_DATA_MAX]). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TopCarDataCard(prefs: Preferences) {
    val chosen = prefs.topCarData
    SettingsCard(stringResource(R.string.top_car_data)) {
        Label(stringResource(R.string.top_car_data_help, TOP_CAR_DATA_MAX), Typography.small, LocalColors.current.textMuted)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            for (spec in GaugeSpecs) {
                val on = spec.signal in chosen
                Button(
                    stringResource(spec.name),
                    {
                        val next = if (on) chosen - spec.signal else chosen + spec.signal
                        // En el orden de los medidores, no en el de los toques.
                        prefs.topCarData = GaugeSpecs.map { it.signal }.filter { it in next }
                    },
                    primary = on,
                    enabled = on || chosen.size < TOP_CAR_DATA_MAX,
                )
            }
        }
    }
}
