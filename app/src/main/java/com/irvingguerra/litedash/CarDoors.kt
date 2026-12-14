package com.irvingguerra.litedash

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import com.irvingguerra.litedash.core.ui.Label
import com.irvingguerra.litedash.core.ui.LocalColors
import com.irvingguerra.litedash.core.ui.Typography
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Puertas abiertas que da la caja CAN de la pantalla (D#117). Hoy solo HCN: su app CarInfo (`com.hcn.autocan`) deja cada
 * puerta en `persist.vendor.cem.cardoor1..5` con 1 = cerrada y 2 = abierta (reportes 386CEA, 6E80D8 y 28CA22 de un Essgoo
 * con caja Raise). No hay aviso de cambio: se leen cada [DOOR_POLL_MS] solo con la opción prendida y el auto a la vista.
 */
enum class Door(val property: String, @StringRes val label: Int, val x: Float, val y: Float) {
    FRONT_LEFT("cardoor1", R.string.door_front_left, 0.07f, 0.43f),
    FRONT_RIGHT("cardoor2", R.string.door_front_right, 0.93f, 0.43f),
    REAR_LEFT("cardoor3", R.string.door_rear_left, 0.07f, 0.6f),
    REAR_RIGHT("cardoor4", R.string.door_rear_right, 0.93f, 0.6f),
    TRUNK("cardoor5", R.string.door_trunk, 0.5f, 0.93f),
}

private const val DOOR_OPEN = "2"
private const val DOOR_POLL_MS = 1_000L

internal object CarDoors {
    /** Lee las cinco propiedades; null en las que no existen o no se dejan leer (vacías). */
    fun read(): Map<Door, String?> = Door.entries.associateWith { door -> HcnProperties.get(door.property)?.takeIf { it.isNotEmpty() } }

    /** La pantalla da las puertas: al menos una se lee con un valor de los conocidos (1 o 2). */
    fun available(): Boolean = read().values.any { it == "1" || it == DOOR_OPEN }

    /** Las abiertas según [values]; con [swapFront] las delanteras se leen al revés (autos con volante a la derecha). */
    fun open(values: Map<Door, String?>, swapFront: Boolean): Set<Door> = values.filterValues { it == DOOR_OPEN }.keys.map { door ->
        when {
            !swapFront -> door
            door == Door.FRONT_LEFT -> Door.FRONT_RIGHT
            door == Door.FRONT_RIGHT -> Door.FRONT_LEFT
            else -> door
        }
    }.toSet()
}

/**
 * Las puertas abiertas ahora (vacío si la opción está apagada o LiteDash no está a la vista). Se lee fuera del hilo
 * principal y solo mientras lo que la muestra está en pantalla ([shown] = false: tapado, p. ej. el auto en grande).
 */
@Composable
internal fun rememberOpenDoors(d: Dependencies, shown: Boolean = true): Set<Door> {
    val enabled = d.prefs.carDoors && shown
    val swap = d.prefs.carDoorsSwap
    var open by remember { mutableStateOf(emptySet<Door>()) }
    var visible by remember { mutableStateOf(false) }
    LifecycleStartEffect(Unit) {
        visible = true
        onStopOrDispose { visible = false }
    }
    LaunchedEffect(enabled, swap, visible) {
        if (!enabled || !visible) {
            open = emptySet()
            return@LaunchedEffect
        }
        while (true) {
            open = withContext(Dispatchers.IO) { CarDoors.open(CarDoors.read(), swap) }
            delay(DOOR_POLL_MS)
        }
    }
    return open
}

/** La pastilla «Abierta: delantera izq., cajuela» sobre el auto, del color de los avisos; nada si todo está cerrado. */
@Composable
internal fun DoorsNotice(open: Set<Door>, modifier: Modifier = Modifier) {
    if (open.isEmpty()) return
    val c = LocalColors.current
    val names = Door.entries.filter { it in open }.map { stringResource(it.label) }
    Box(modifier.background(c.warning.copy(alpha = 0.18f), RoundedCornerShape(50)).padding(horizontal = 12.dp, vertical = 5.dp)) {
        Label(stringResource(R.string.doors_open, names.joinToString(", ")), Typography.small, c.warning, maxLines = 1)
    }
}

/** Los puntos de las puertas abiertas sobre el auto desde arriba (caja de `CarTop`), quietos. */
@Composable
internal fun doorMarks(open: Set<Door>): List<ProblemMark> {
    val c = LocalColors.current
    return open.map { ProblemMark(it.x, it.y, c.warning, pulsing = false) }
}
