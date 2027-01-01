package com.irvingguerra.litedash

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.edit
import androidx.lifecycle.compose.LifecycleStartEffect
import com.irvingguerra.litedash.core.ui.Button
import com.irvingguerra.litedash.core.ui.Icons
import com.irvingguerra.litedash.feature.map.MapPacks
import com.irvingguerra.litedash.feature.map.RoutePlan
import com.irvingguerra.litedash.feature.map.SearchHit
import com.irvingguerra.litedash.feature.map.distanceKm
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** La ruta que se quedó a medias al apagarse la pantalla: a dónde iba y cuándo se guiaba por última vez ([at], hora de pared). */
internal class SavedRoute(val to: SearchHit, val at: Long)

/**
 * El destino de la guía, guardado mientras se guía: si la pantalla pierde la corriente (gasolina, una parada), al volver
 * se pregunta si se sigue. Se borra al llegar y con «Terminar». Es de esta pantalla: no va en ningún respaldo.
 */
internal object UnfinishedRoute {
    /** La que se encontró al abrir; null = ninguna o ya se contestó. */
    var found by mutableStateOf<SavedRoute?>(null)
        private set
    private var looked = false

    /** Busca la que dejó el proceso anterior, una sola vez en este. */
    suspend fun look(context: Context) {
        if (looked) return
        looked = true
        val saved = withContext(Dispatchers.IO) {
            val store = store(context)
            placesFromJson(store.getString(KEY_TO, null)).firstOrNull()?.let { SavedRoute(it, store.getLong(KEY_AT, 0L)) }
        }
        if (Driving.session == null) found = saved
    }

    fun save(context: Context, to: SearchHit, now: Long) {
        looked = true
        found = null
        store(context).edit { putString(KEY_TO, placesToJson(listOf(to))).putLong(KEY_AT, now) }
    }

    fun forget(context: Context) {
        found = null
        store(context).edit { clear() }
    }

    private fun store(context: Context) = context.getSharedPreferences("route", Context.MODE_PRIVATE)
    private const val KEY_TO = "to"
    private const val KEY_AT = "at"
}

/** Cada cuánto se anota que la guía sigue. */
internal const val ROUTE_NOTE_MS = 5 * 60_000L

/** Pasado esto ya es otro viaje: no se pregunta. */
private const val ROUTE_RESUME_MS = 6 * 3_600_000L

/** Más cerca que esto del destino ya se llegó (estacionarse a una cuadra no es dejarla a medias). */
private const val ROUTE_THERE_KM = 0.5

/**
 * ¿Se pregunta por [saved] estando en [lat], [lon]? [now] = la hora más nueva que se conoce; una pantalla sin pila puede
 * arrancar con ella atrasada (antes de [SavedRoute.at]): ante la duda, se pregunta.
 */
internal fun worthResuming(saved: SavedRoute, lat: Double, lon: Double, now: Long): Boolean =
    now - saved.at <= ROUTE_RESUME_MS && distanceKm(lat, lon, saved.to.lat, saved.to.lon) > ROUTE_THERE_KM

/**
 * «¿Seguir con tu ruta?» al volver la corriente con una guía a medias. «Seguir» la calcula desde donde estás y guía
 * ([onGuide] la enseña); si no se puede, el mapa en grande dice por qué. «Terminar» la olvida.
 */
@Composable
internal fun UnfinishedRouteBanner(d: Dependencies, onGuide: () -> Unit) {
    val context = LocalContext.current
    LaunchedEffect(Unit) { UnfinishedRoute.look(context) }
    val saved = UnfinishedRoute.found ?: return
    if (Driving.session != null) return
    LifecycleStartEffect(d.trip) {
        d.trip.acquire()
        onStopOrDispose { d.trip.release() }
    }
    var ask by remember(saved) { mutableStateOf(false) }
    var finding by remember(saved) { mutableStateOf(false) }
    LaunchedEffect(saved) {
        snapshotFlow { d.trip.position }.collect { p ->
            if (p == null) return@collect
            // La hora del GPS corrige la de una pantalla que arrancó atrasada.
            if (worthResuming(saved, p.latitude, p.longitude, maxOf(System.currentTimeMillis(), p.time))) ask = true
            else UnfinishedRoute.forget(context)
        }
    }
    if (!ask) return
    val scope = rememberCoroutineScope()
    val to = saved.to
    val name = to.name.ifEmpty { stringResource(R.string.search_point) }
    Notice(if (finding) stringResource(R.string.route_finding) else name, Icons.navigate, title = stringResource(R.string.route_resume)) {
        Button(stringResource(R.string.guide_end), { UnfinishedRoute.forget(context) })
        Button(stringResource(R.string.route_resume_go), primary = true, enabled = !finding, onClick = {
            val p = d.trip.position
            if (p != null && !finding) {
                finding = true
                scope.launch {
                    val plan = withContext(Dispatchers.IO) { MapPacks.get(context).planRoute(p.latitude, p.longitude, to.lat, to.lon) }
                    if (plan is RoutePlan.Found) {
                        Driving.session = DriveSession(to, plan.route)
                        onGuide()
                    } else {
                        UnfinishedRoute.forget(context)
                        PlaceRequests.place = to
                        PlaceRequests.route = true
                    }
                }
            }
        })
    }
}
