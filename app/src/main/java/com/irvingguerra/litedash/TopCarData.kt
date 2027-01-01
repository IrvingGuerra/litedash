package com.irvingguerra.litedash

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.graphics.vector.ImageVector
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

/** En [Preferences.topCarData], las horas del horómetro (no es un medidor: las cuenta LiteDash, no el auto). */
const val TOP_ENGINE_HOURS = "engine_hours"

/** El orden de la barra: el de los medidores y al final el horómetro. Los datos propios no van aquí: sin ícono ni nombre no se sabría qué número es. */
internal val TOP_CAR_DATA_ORDER = GaugeSpecs.map { it.signal } + TOP_ENGINE_HOURS

/** ¿Hay algo que mostrar arriba? Las horas solo cuentan con el horómetro prendido. */
fun Preferences.hasTopCarData() = topCarData.any { it != TOP_ENGINE_HOURS || engineHours }

/**
 * Los datos del auto que eligió el usuario ([Preferences.topCarData]), en la barra de arriba: ícono, número y unidad.
 * Con el módulo OBD apagado no hay nada (ni se conecta); sin conexión van con «—»; conectado, el dato que el auto no
 * da no sale. Fuera de rango (motor caliente, batería baja) el número va en rojo. Un toque abre el Taller. Las horas del
 * horómetro salen siempre (las guarda LiteDash), en rojo si toca el servicio, y tienen su propio toque ([onHours]).
 */
@Composable
fun TopCarData(d: Dependencies, onHours: () -> Unit, onClick: () -> Unit) {
    val signals = d.prefs.topCarData
    val obd = rememberObd(d, signals.isNotEmpty()) ?: return
    val on = obd.state == ObdState.ON
    val units = d.prefs.units
    val locale = currentLocale()
    val hours = d.prefs.engineHours
    // Los que el auto no da no salen; sin conexión, todos con «—».
    val shown = signals.filter { if (it == TOP_ENGINE_HOURS) hours else gaugeOf(it)?.let { spec -> !on || obd.canShow(spec.signal) } == true }
    if (shown.isEmpty()) return
    // Los que no caben (pantallas angostas) se quedan fuera, del último al primero, y NO se piden al auto: así el lector
    // no gasta preguntas en lo que no se ve. [fit] = cuántos se componen; [need] = el ancho que pidió el primero que no
    // cupo (vuelven todos cuando ya hay ese lugar).
    var fit by remember(shown) { mutableIntStateOf(shown.size) }
    var need by remember(shown) { mutableIntStateOf(0) }
    Layout(
        content = {
            for (key in shown.take(fit)) {
                val spec = gaugeOf(key)
                if (spec == null) {
                    Box(Modifier.clip(RoundedCornerShape(Radius.inner)).clickable(onClick = onHours)) { EngineHoursDatum(d) }
                    continue
                }
                // Solo conectado se pide al bus: sin conexión no hay qué leer.
                val value = if (on) d.bus.watch(spec.signal) else null
                CarDatum(spec, value, units, locale, spec.warns(obd))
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
private fun CarDatum(spec: GaugeSpec, value: Float?, units: UnitChoice, locale: java.util.Locale, warns: Boolean) {
    val unit = stringResource(spec.unit(units))
    // Los dos consumos se ven iguales: la etiqueta dice cuál es cuál.
    val tag = spec.tag?.takeIf { spec.signal in TAGGED_BESIDE }?.let { stringResource(it) }
    TopDatum(spec.icon, value?.let { gaugeText(spec, it, units, locale) } ?: "—", if (tag != null) "$unit · $tag" else unit, warns && value != null && spec.warning(value))
}

/** Lo que se ve de un dato en la barra; [hot] = en rojo. */
@Composable
internal fun TopDatum(icon: ImageVector, number: String, unit: String, hot: Boolean) {
    val c = LocalColors.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, if (hot) c.danger else c.accent, 22.dp)
        Label(number, Typography.subtitle, if (hot) c.danger else c.text, maxLines = 1, modifier = Modifier.padding(start = 6.dp))
        Label(unit, Typography.small, c.textMuted, maxLines = 1, modifier = Modifier.padding(start = 4.dp))
    }
}

/** Entre un dato y otro. */
private val DATUM_GAP = 16.dp

/**
 * Lo que queda en la barra al tocar [key], en el orden de los medidores. Con el horómetro apagado sus horas siguen
 * guardadas sin ocupar lugar; si al elegir un dato ya no caben, se quitan (02-A2: antes se perdían al leer, sin aviso).
 */
internal fun toggleTopCarData(chosen: List<String>, key: String, hoursOn: Boolean): List<String> {
    var next = if (key in chosen) chosen - key else chosen + key
    if (!hoursOn && TOP_ENGINE_HOURS in next && next.size > TOP_CAR_DATA_MAX) next = next - TOP_ENGINE_HOURS
    return TOP_CAR_DATA_ORDER.filter { it in next }
}

/** ¿Avisar que elegir otro dato quita las horas escondidas? Solo con el horómetro apagado y sus horas aún guardadas. */
internal fun topHoursHidden(chosen: List<String>, hoursOn: Boolean) = !hoursOn && TOP_ENGINE_HOURS in chosen

/** Taller → Viajes y horas: qué datos del auto van en la barra de arriba (hasta [TOP_CAR_DATA_MAX]). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TopCarDataCard(prefs: Preferences) {
    val chosen = prefs.topCarData
    // Las horas guardadas con el horómetro apagado no se ven: no ocupan lugar.
    val used = chosen.count { it != TOP_ENGINE_HOURS || prefs.engineHours }
    SettingsCard(stringResource(R.string.top_car_data)) {
        Label(stringResource(R.string.top_car_data_help, TOP_CAR_DATA_MAX), Typography.small, LocalColors.current.textMuted)
        if (topHoursHidden(chosen, prefs.engineHours)) {
            Label(stringResource(R.string.top_car_data_hours_hidden), Typography.small, LocalColors.current.textMuted)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            for (key in TOP_CAR_DATA_ORDER) {
                val on = key in chosen
                // El horómetro solo se ofrece prendido (o si ya estaba elegido, para poder quitarlo).
                if (key == TOP_ENGINE_HOURS && !on && !prefs.engineHours) continue
                Button(
                    stringResource(gaugeOf(key)?.name ?: R.string.engine_hours),
                    { prefs.topCarData = toggleTopCarData(chosen, key, prefs.engineHours) },
                    primary = on,
                    enabled = on || used < TOP_CAR_DATA_MAX,
                )
            }
        }
    }
}
