package com.irvingguerra.litedash

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.irvingguerra.litedash.core.ui.Button
import com.irvingguerra.litedash.core.ui.Label
import com.irvingguerra.litedash.core.ui.LocalColors
import com.irvingguerra.litedash.core.ui.Typography
import com.irvingguerra.litedash.feature.music.NwdRadioSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.irvingguerra.litedash.feature.music.R as MusicR

/**
 * Una forma de que se oiga el pitido: por dónde y, con la radio de una NWD sonando, cuánto esperar después de que el MCU
 * la suelta para pitar otra vez ([marginMs]; 0 = como siempre, sin espera).
 */
internal data class BeepWay(val path: BeepPath, val marginMs: Long)

/** Cuánto tarda la bocina en pasar a Android después de que el MCU ya cambió de fuente: se prueba de menos a más (#134). */
private val BEEP_MARGINS_MS = listOf(0L, 600L, 1_200L)

/**
 * En qué orden se prueban las formas: primero la de ahora y al final el otro camino. Sin la radio de una NWD sonando
 * ([radio]) la espera no cambia nada: solo se prueban los dos caminos, con la espera que ya había.
 */
internal fun beepWays(now: BeepWay, radio: Boolean): List<BeepWay> {
    val paths = listOf(now.path) + (BeepPath.entries - now.path)
    val margins = if (radio) BEEP_MARGINS_MS else listOf(now.marginMs)
    return (listOf(now) + paths.flatMap { path -> margins.map { BeepWay(path, it) } }).distinct()
}

/** Lo que va de la prueba: qué formas, cuál toca y si ya se puede contestar. */
private data class BeepTrial(val ways: List<BeepWay>, val index: Int, val radio: Boolean, val asking: Boolean)

/**
 * «Probar el pitido»: pita, pregunta «¿Se escucha?» y con «No» prueba la forma siguiente ([beepWays]); con «Sí» se guarda
 * esa. Si ninguna sirve, todo se queda como estaba.
 */
@Composable
internal fun BeepTest(d: Dependencies) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    // Cambiar el camino a mano a media prueba la termina: «Sí» lo regresaba al de la prueba.
    var trial by remember(d.prefs.speedBeepPath) { mutableStateOf<BeepTrial?>(null) }
    // Ya se tocó y aún se pregunta si suena la radio: otro toque no empieza otra prueba.
    var starting by remember(d.prefs.speedBeepPath) { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    // Una prueba a la vez: la nueva espera a que la anterior (ya cancelada) acabe su pitido.
    val running = remember { arrayOfNulls<Job>(1) }
    DisposableEffect(d.prefs.speedBeepPath) { onDispose { running[0]?.cancel() } }

    fun run(block: suspend () -> Unit) {
        val before = running[0]
        running[0] = scope.launch {
            before?.cancelAndJoin()
            block()
        }
    }

    suspend fun play(t: BeepTrial) {
        trial = t.copy(asking = false)
        // Se prueba con la radio sonando otra vez: tras el pitido anterior tarda en regresar.
        if (t.radio && t.index > 0) awaitRadio(context)
        testBeep(context, t.ways[t.index])
        trial = t.copy(asking = true)
    }

    val t = trial
    when {
        t == null -> Button(stringResource(R.string.speed_beep_test), {
            failed = false
            starting = true
            val now = BeepWay(BeepPath.of(d.prefs.speedBeepPath), d.prefs.speedBeepMargin.toLong())
            run {
                val radio = withContext(Dispatchers.IO) { SystemVolume.nwd(context) && NwdRadioSource.heard(context) }
                starting = false
                play(BeepTrial(beepWays(now, radio), 0, radio, asking = false))
            }
        }, enabled = !starting)
        !t.asking -> Label(stringResource(R.string.speed_beep_testing), Typography.body, LocalColors.current.textMuted)
        else -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Label(stringResource(MusicR.string.sound_question), Typography.body)
            Button(stringResource(MusicR.string.sound_yes), {
                val way = t.ways[t.index]
                d.prefs.speedBeepPath = way.path.name
                d.prefs.speedBeepMargin = way.marginMs.toInt()
                trial = null
            }, primary = true)
            Button(stringResource(MusicR.string.sound_no), {
                if (t.index + 1 < t.ways.size) {
                    val next = t.copy(index = t.index + 1, asking = false)
                    trial = next
                    run { play(next) }
                } else {
                    trial = null
                    failed = true
                }
            })
        }
    }
    if (failed) Label(stringResource(R.string.speed_beep_failed), Typography.small, LocalColors.current.textMuted)
}

private suspend fun awaitRadio(context: Context) {
    withContext(Dispatchers.IO) { leftWithin(RADIO_BACK_MS, RADIO_BACK_POLL_MS) { !NwdRadioSource.heard(context) } }
}

/** Cuánto se espera a que la radio regrese antes de probar la forma siguiente, y cada cuánto se pregunta. */
private const val RADIO_BACK_MS = 4_000L
private const val RADIO_BACK_POLL_MS = 200L
