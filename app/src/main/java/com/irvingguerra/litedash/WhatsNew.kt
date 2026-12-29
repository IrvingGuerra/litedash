package com.irvingguerra.litedash

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.irvingguerra.litedash.core.ui.Button
import com.irvingguerra.litedash.core.ui.Icons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * El número de la novedad vigente. Se sube a mano (y se cambia `whats_new_text`) solo cuando una versión trae algo
 * importante: quien actualiza la ve una vez en el inicio. 0 = no hay nada que anunciar.
 */
const val WHATS_NEW = 1

/** ¿Se muestra la novedad [current]? Solo a quien actualizó ([freshInstall] = recién instalada) y no la ha visto ([seen]). */
internal fun shouldShow(current: Int, seen: Int, freshInstall: Boolean) = current > 0 && seen < current && !freshInstall

/** ¿LiteDash está recién instalada, sin ninguna actualización encima? Pregunta al sistema: en otro hilo. */
private fun neverUpdated(context: Context): Boolean = runCatching {
    context.packageManager.getPackageInfo(context.packageName, 0).let { it.firstInstallTime == it.lastUpdateTime }
}.getOrDefault(false)

/**
 * Aviso en el inicio con lo importante de una versión, una sola vez tras actualizar; [onSee] abre Ajustes → Celular. En
 * una instalación nueva se da por visto. Si toca el servicio por kilometraje, espera a que se atienda.
 */
@Composable
fun WhatsNewBanner(d: Dependencies, onSee: () -> Unit) {
    val prefs = d.prefs
    // Ya vista (casi siempre): ni se pregunta al sistema.
    if (!shouldShow(WHATS_NEW, prefs.whatsNewSeen, freshInstall = false)) return
    val context = LocalContext.current
    val fresh by produceState<Boolean?>(null) { value = withContext(Dispatchers.IO) { neverUpdated(context) } }
    LaunchedEffect(fresh) { if (fresh == true) prefs.whatsNewSeen = WHATS_NEW }
    if (!shouldShow(WHATS_NEW, prefs.whatsNewSeen, freshInstall = fresh != false) || rememberServiceDistanceDue(d)) return
    val seen = { prefs.whatsNewSeen = WHATS_NEW }
    Notice(stringResource(R.string.whats_new_text), Icons.car, title = stringResource(R.string.whats_new)) {
        Button(stringResource(R.string.tires_see), { seen(); onSee() })
        Button(stringResource(R.string.alert_ok), seen, primary = true)
    }
}
