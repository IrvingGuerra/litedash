package com.irvingguerra.litedash

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.irvingguerra.litedash.core.ui.Card
import com.irvingguerra.litedash.core.ui.Label
import com.irvingguerra.litedash.core.ui.LocalColors
import com.irvingguerra.litedash.core.ui.TilePadding
import com.irvingguerra.litedash.core.ui.Typography
import com.irvingguerra.litedash.core.vehicle.watch
import com.irvingguerra.litedash.feature.obd.ObdRepository
import com.irvingguerra.litedash.feature.obd.ObdState
import com.irvingguerra.litedash.feature.obd.OwnPid
import java.util.Locale
import kotlin.math.abs

/** Los datos propios guardados, aunque el escáner aún no exista (no lo crea). */
@Composable
internal fun rememberOwnPids(d: Dependencies): List<OwnPid> {
    val context = LocalContext.current
    return d.obdIfCreated()?.ownPids ?: remember { ObdRepository.savedOwnPids(context) }
}

/**
 * El widget Medidor con un dato propio ([name]). No se sabe su rango, así que va solo el número, sin arco ni barra. Se
 * pide al auto nada más mientras se ve; si ya lo quitaron de Taller, queda su nombre con «—».
 */
@Composable
internal fun OwnGaugeTile(d: Dependencies, signal: String, name: String, look: GaugeLook, onPick: () -> Unit, onWorkshop: () -> Unit, onOpen: () -> Unit) {
    val state = rememberObd(d)?.state
    val own = rememberOwnPids(d).firstOrNull { it.name == name }
    val on = state == ObdState.ON
    val value = if (on && own != null) d.bus.watch(signal) else null
    val note = when {
        own == null -> stringResource(R.string.gauge_no_data)
        on -> ""
        state == ObdState.CONNECTING -> stringResource(R.string.obd_connecting_short)
        else -> stringResource(R.string.gauge_no_obd)
    }
    val number = if (own != null && value != null) ownGaugeText(own, value, currentLocale()) else NO_SPEED
    OwnGaugeCard(name, number, own?.unit.orEmpty(), look, d.prefs.carColor, note, onClick = if (own == null) onPick else if (on) onOpen else onWorkshop)
}

/** El nombre arriba, el número tan grande como quepa y su unidad. */
@Composable
internal fun OwnGaugeCard(name: String, number: String, unit: String, look: GaugeLook, carColor: Color, note: String = "", onClick: (() -> Unit)? = null) {
    val c = LocalColors.current
    Card(Modifier.fillMaxSize(), onClick = onClick) {
        BoxWithConstraints(Modifier.fillMaxSize().padding(TilePadding)) {
            val size = minOf(maxHeight.value * 0.45f, maxWidth.value / ((number.length + 2) * 0.62f)).coerceIn(16f, 160f)
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                Label(name, Typography.label, c.gauge(look.color, carColor, 0.5f, false), maxLines = 1)
                Row(verticalAlignment = Alignment.Bottom) {
                    Label(number, Typography.clock.copy(fontSize = size.sp), maxLines = 1)
                    if (unit.isNotEmpty()) Label(unit, Typography.small, c.textMuted, maxLines = 1, modifier = Modifier.padding(start = 6.dp, bottom = (size * 0.14f).dp))
                }
                if (note.isNotEmpty()) Label(note, Typography.small, c.textMuted, maxLines = 1)
            }
        }
    }
}

/**
 * El número con decimales fijos según su tamaño, para que no brinque de ancho en cada lectura. Una fórmula sin división
 * ni decimales («A-40») siempre da enteros: va sin ellos.
 */
internal fun ownGaugeText(p: OwnPid, value: Float, locale: Locale): String {
    val decimals = when {
        p.formula.none { it in "/.," } || abs(value) >= 100f -> 0
        abs(value) >= 10f -> 1
        else -> 2
    }
    // Un cero con signo («-0.00») no dice nada.
    return String.format(locale, "%.${decimals}f", if (abs(value) < 0.005f) 0f else value)
}
