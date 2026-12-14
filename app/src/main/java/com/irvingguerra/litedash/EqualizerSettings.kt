package com.irvingguerra.litedash

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.irvingguerra.litedash.core.ui.IconButton
import com.irvingguerra.litedash.core.ui.Icons
import com.irvingguerra.litedash.core.ui.Label
import com.irvingguerra.litedash.core.ui.LocalColors
import com.irvingguerra.litedash.core.ui.Segmented
import com.irvingguerra.litedash.core.ui.SwitchRow
import com.irvingguerra.litedash.core.ui.Typography
import com.irvingguerra.litedash.feature.music.NwdEqualizer
import com.irvingguerra.litedash.feature.music.NwdEqualizer.Setting
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * El ecualizador del amplificador de las pantallas NWD ([NwdEqualizer]): ajuste de fábrica, graves, medios, agudos,
 * loudness, balance y fader, y las 10 bandas si las tiene, con + y − (sin arrastrar: en el auto falla). Solo si la
 * pantalla lo tiene y contesta.
 */
@Composable
internal fun EqualizerCard(d: Dependencies) {
    val eq by produceState<NwdEqualizer?>(null, d.music) { value = withContext(Dispatchers.IO) { d.music.equalizer } }
    val equalizer = eq ?: return
    // Lo que tiene el amplificador; [reread] lo vuelve a pedir (un ajuste de fábrica cambia los tonos).
    var reread by remember { mutableIntStateOf(0) }
    var values by remember { mutableStateOf<Map<Setting, Int>?>(null) }
    // Las 10 bandas del DSP; null = esta pantalla no las tiene (se queda solo con graves, medios y agudos).
    var bands by remember { mutableStateOf<List<Int>?>(null) }
    LaunchedEffect(equalizer, reread) {
        if (reread > 0) delay(EQ_REREAD_MS)
        values = equalizer.read()
        bands = equalizer.readBands()
    }
    val now = values ?: return
    if (now.isEmpty()) return
    fun put(setting: Setting, value: Int) {
        val v = value.coerceIn(setting.range)
        if (now[setting] == v) return
        equalizer.set(setting, v)
        values = now + (setting to v)
        if (setting == Setting.PRESET || Setting.PRESET in now) reread++
    }
    fun putBand(band: Int, value: Int) {
        val shown = bands ?: return
        val v = value.coerceIn(NwdEqualizer.BAND_RANGE)
        if (shown[band] == v) return
        // Una curva propia va en «Personalizado»: si había otro ajuste de fábrica, primero se pasa a ese.
        if (now[Setting.PRESET].let { it != null && it != NwdEqualizer.PRESET_CUSTOM }) {
            equalizer.set(Setting.PRESET, NwdEqualizer.PRESET_CUSTOM)
            values = now + (Setting.PRESET to NwdEqualizer.PRESET_CUSTOM)
        }
        equalizer.setBand(band, v)
        bands = shown.toMutableList().also { it[band] = v }
    }
    SettingsCard(stringResource(R.string.eq_title), stringResource(R.string.eq_help)) {
        now[Setting.PRESET]?.let { preset ->
            val names = listOf(
                R.string.eq_preset_custom, R.string.eq_preset_standard, R.string.eq_preset_pop, R.string.eq_preset_rock,
                R.string.eq_preset_classical, R.string.eq_preset_jazz, R.string.eq_preset_dance, R.string.eq_preset_movie,
                R.string.eq_preset_hall,
            ).map { stringResource(it) }
            Segmented(names.indices.map { it to names[it] }, preset, { put(Setting.PRESET, it) }, Modifier.fillMaxWidth(), check = true)
        }
        for ((setting, name) in listOf(Setting.BASS to R.string.eq_bass, Setting.MID to R.string.eq_mid, Setting.TREBLE to R.string.eq_treble)) {
            now[setting]?.let { EqStepper(stringResource(name), it) { v -> put(setting, v) } }
        }
        bands?.let { EqBands(it, ::putBand) }
        now[Setting.LOUDNESS]?.let { SwitchRow(stringResource(R.string.eq_loudness), it == 1, { on -> put(Setting.LOUDNESS, if (on) 1 else 0) }, stringResource(R.string.eq_loudness_help)) }
        now[Setting.BALANCE]?.let { EqStepper(stringResource(R.string.eq_balance), it) { v -> put(Setting.BALANCE, v) } }
        now[Setting.FADER]?.let { EqStepper(stringResource(R.string.eq_fader), it) { v -> put(Setting.FADER, v) } }
    }
}

/**
 * Las 10 bandas lado a lado, de grave a agudo: + arriba, el nivel en puntos (el centro marcado), el valor, − y la
 * frecuencia. Con botones y no deslizando (arrastrar falla en las pantallas de auto).
 */
@Composable
private fun EqBands(bands: List<Int>, onChange: (Int, Int) -> Unit) {
    val c = LocalColors.current
    Label(stringResource(R.string.eq_bands), Typography.body, maxLines = 1)
    Label(stringResource(R.string.eq_bands_help), Typography.small, c.textMuted)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        // En un celular de pie angosto los botones se achican para que quepan las 10 (40 dp a lo más, 32 a lo menos).
        val button = (maxWidth / bands.size).coerceIn(EQ_BAND_BUTTON_MIN, EQ_BAND_BUTTON)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            bands.forEachIndexed { band, value ->
                val hz = NwdEqualizer.BAND_HZ[band]
                val name = if (hz >= 1_000) "${hz / 1_000}k" else hz.toString()
                val spoken = if (hz >= 1_000) "${hz / 1_000} kHz" else "$hz Hz"
                val shown = value - NwdEqualizer.BAND_CENTER
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    IconButton(Icons.plus, { onChange(band, value + 1) }, size = button, label = "$spoken +")
                    // De arriba (lo más alto) a abajo: lleno del centro al valor, el centro siempre se ve.
                    for (step in NwdEqualizer.BAND_RANGE.reversed()) {
                        val lit = step == NwdEqualizer.BAND_CENTER || step in minOf(value, NwdEqualizer.BAND_CENTER)..maxOf(value, NwdEqualizer.BAND_CENTER)
                        Box(
                            Modifier.size(width = 14.dp, height = 6.dp).clip(RoundedCornerShape(3.dp))
                                .background(if (lit && step != NwdEqualizer.BAND_CENTER) c.accent else if (lit) c.textMuted else c.line),
                        )
                    }
                    Label(if (shown > 0) "+$shown" else shown.toString(), Typography.small.copy(textAlign = TextAlign.Center), maxLines = 1)
                    IconButton(Icons.minus, { onChange(band, value - 1) }, size = button, label = "$spoken −")
                    Label(name, Typography.small.copy(textAlign = TextAlign.Center), c.textMuted, maxLines = 1)
                }
            }
        }
    }
}

/** Botones de cada banda: de este tamaño si caben, sin bajar de [EQ_BAND_BUTTON_MIN]. */
private val EQ_BAND_BUTTON = 40.dp
private val EQ_BAND_BUTTON_MIN = 32.dp

/** Un renglón: nombre, −, el valor desde el centro (−7 a +7) y +. */
@Composable
private fun EqStepper(name: String, value: Int, onChange: (Int) -> Unit) {
    val shown = value - NwdEqualizer.CENTER
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Label(name, Typography.body, maxLines = 1, modifier = Modifier.weight(1f))
        IconButton(Icons.minus, { onChange(value - 1) }, size = 44.dp, label = "$name −")
        Label(
            if (shown > 0) "+$shown" else shown.toString(), Typography.subtitle.copy(textAlign = TextAlign.Center), maxLines = 1,
            modifier = Modifier.width(56.dp),
        )
        IconButton(Icons.plus, { onChange(value + 1) }, size = 44.dp, label = "$name +")
    }
}

/** Tras cambiar el ajuste de fábrica, cuándo volver a leer los tonos (el amplificador los cambia). */
private const val EQ_REREAD_MS = 400L
