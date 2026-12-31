package com.irvingguerra.litedash

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.irvingguerra.litedash.core.ui.Button
import com.irvingguerra.litedash.core.ui.Label
import com.irvingguerra.litedash.core.ui.LocalColors
import com.irvingguerra.litedash.core.ui.TextInput
import com.irvingguerra.litedash.core.ui.Typography
import com.irvingguerra.litedash.feature.obd.OWN_FORMULA_MAX
import com.irvingguerra.litedash.feature.obd.OWN_NAME_MAX
import com.irvingguerra.litedash.feature.obd.OWN_PIDS_MAX
import com.irvingguerra.litedash.feature.obd.OWN_UNIT_MAX
import com.irvingguerra.litedash.feature.obd.ObdRepository
import com.irvingguerra.litedash.feature.obd.OwnPid
import com.irvingguerra.litedash.feature.obd.OwnResult
import com.irvingguerra.litedash.feature.obd.ownBytesText
import com.irvingguerra.litedash.feature.obd.ownCommand
import com.irvingguerra.litedash.feature.obd.ownFormulaOk
import com.irvingguerra.litedash.feature.obd.ownProblem
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Datos propios del escáner (Taller → Sensores): el usuario escribe la pregunta y la fórmula de un dato que su auto da
 * y LiteDash no trae, y «Probar» le enseña lo que contesta. Aquí no se lee nada solo: cada prueba es una pregunta.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun OwnPidsCard(obd: ObdRepository) {
    val c = LocalColors.current
    val scope = rememberCoroutineScope()
    val locale = currentLocale()
    // Lo que salió de la última prueba de cada uno; null = preguntando. Se olvida al salir del Taller.
    val results = remember { mutableStateMapOf<OwnPid, OwnResult?>() }
    var adding by remember { mutableStateOf(false) }
    fun test(p: OwnPid) {
        if (p in results && results[p] == null) return
        results[p] = null
        scope.launch { results[p] = obd.testOwn(p) }
    }
    SettingsCard(stringResource(R.string.own_title), stringResource(R.string.own_help)) {
        for (p in obd.ownPids) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Label(p.name, Typography.body, maxLines = 1, modifier = Modifier.widthIn(min = 160.dp, max = 320.dp))
                Button(stringResource(R.string.own_test), { test(p) })
                Confirmed(stringResource(R.string.remove), stringResource(R.string.own_remove_question, p.name), stringResource(R.string.remove)) {
                    results.remove(p)
                    obd.saveOwnPids(obd.ownPids - p)
                }
            }
            if (p in results) OwnResultLine(results[p], p.unit, locale)
        }
        if (adding) {
            var name by remember { mutableStateOf("") }
            var command by remember { mutableStateOf("") }
            var formula by remember { mutableStateOf("") }
            var unit by remember { mutableStateOf("") }
            val draft = OwnPid(name.trim(), command.trim(), formula.trim(), unit.trim())
            val problem = ownProblem(draft)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val field = Modifier.widthIn(min = 200.dp, max = 260.dp)
                TextInput(name, { name = it.take(OWN_NAME_MAX) }, stringResource(R.string.own_name), field)
                TextInput(command, { command = it.take(8) }, stringResource(R.string.own_command), field)
                TextInput(formula, { formula = it.take(OWN_FORMULA_MAX) }, stringResource(R.string.own_formula), field)
                TextInput(unit, { unit = it.take(OWN_UNIT_MAX) }, stringResource(R.string.own_unit), field)
            }
            // Lo que falta se dice en cuanto hay algo escrito en ese campo, no antes; cada campo por su lado (con el nombre vacío también).
            if (command.isNotBlank() && ownCommand(draft.command) == null) Label(stringResource(R.string.own_bad_command), Typography.small, c.danger)
            if (formula.isNotBlank() && !ownFormulaOk(draft.formula)) Label(stringResource(R.string.own_bad_formula), Typography.small, c.danger)
            if (draft in results) OwnResultLine(results[draft], draft.unit, locale)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(stringResource(R.string.own_test), { test(draft) }, enabled = problem == null)
                Button(stringResource(R.string.design_save), {
                    obd.saveOwnPids(obd.ownPids.filterNot { it.name == draft.name } + draft)
                    adding = false
                }, primary = true, enabled = problem == null)
                Button(stringResource(R.string.cancel), { adding = false })
            }
        } else if (obd.ownPids.size < OWN_PIDS_MAX) {
            Button(stringResource(R.string.own_add), { adding = true })
        }
    }
}

@Composable
private fun OwnResultLine(result: OwnResult?, unit: String, locale: Locale) {
    val c = LocalColors.current
    when (result) {
        null -> Label(stringResource(R.string.own_testing), Typography.small, c.textMuted)
        is OwnResult.Value -> Label(
            stringResource(R.string.own_result, ownValueText(result.value, unit, locale), ownBytesText(result.bytes)), Typography.small, c.accent,
        )
        is OwnResult.NoValue -> Label(stringResource(R.string.own_no_value, ownBytesText(result.bytes)), Typography.small, c.warning)
        is OwnResult.Rejected -> Label(stringResource(R.string.own_rejected, result.raw), Typography.small, c.warning)
        is OwnResult.Silent -> Label(stringResource(R.string.own_silent, result.raw.ifEmpty { NO_SPEED }), Typography.small, c.warning)
        OwnResult.Unavailable -> Label(stringResource(R.string.own_unavailable), Typography.small, c.warning)
    }
}

/** El valor con hasta dos decimales (sin ceros de sobra) y su unidad. */
internal fun ownValueText(value: Float, unit: String, locale: Locale): String {
    val number = String.format(locale, "%.2f", value).trimEnd('0').trimEnd('.', ',', '٫')
    return if (unit.isEmpty()) number else "$number $unit"
}
