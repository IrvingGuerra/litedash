package com.irvingguerra.litedash

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.irvingguerra.litedash.core.ui.Button
import com.irvingguerra.litedash.core.ui.Card
import com.irvingguerra.litedash.core.ui.Icons
import com.irvingguerra.litedash.core.ui.Label
import com.irvingguerra.litedash.core.ui.LocalColors
import com.irvingguerra.litedash.core.ui.Typography
import com.irvingguerra.litedash.feature.apps.App
import com.irvingguerra.litedash.feature.apps.AppGrid
import com.irvingguerra.litedash.feature.dashboard.TileTypes
import kotlinx.coroutines.delay

/**
 * Poner en el inicio una pantalla suelta de otra app (el ecualizador o la cámara de fábrica, que muchas veces no tienen
 * ícono): primero la app ([owner] null) y luego sus pantallas. Es un widget App con otra actividad.
 */
@Composable
fun PickScreenPanel(d: Dependencies, owner: App?, onOwner: (App) -> Unit, back: () -> Unit, close: () -> Unit) {
    // Aquí y no en cada paso: al regresar de las pantallas, la lista y la búsqueda siguen como estaban.
    var query by remember { mutableStateOf("") }
    val installed = d.apps.apps
    val owners by produceState<List<App>?>(null, installed) { if (installed != null) value = d.apps.screenOwners() }
    if (owner != null) {
        AppScreens(d, owner, back, close)
        return
    }
    PanelScaffold(stringResource(R.string.app_screen), back, header = { PanelSearch(query) { query = it } }) {
        val list = owners
        if (list == null) LoadingApps()
        else AppGrid(d.apps, list, query, onClick = onOwner, modifier = Modifier.weight(1f).padding(top = 8.dp))
    }
}

/** Las pantallas de [owner]: nombre y clase (distingue las que se llaman igual), con probarla antes de ponerla. */
@Composable
private fun AppScreens(d: Dependencies, owner: App, back: () -> Unit, close: () -> Unit) {
    val c = LocalColors.current
    val context = LocalContext.current
    val installed = d.apps.apps
    val screens by produceState<List<App>?>(null, owner.pkg, installed) { value = d.apps.screensOf(owner.pkg) }
    var noRoom by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(emptySet<String>()) }
    PanelScaffold(owner.name, back) {
        if (noRoom) Label(stringResource(R.string.no_room), Typography.body, c.danger, modifier = Modifier.padding(start = 8.dp, bottom = 12.dp))
        val list = screens
        when {
            list == null -> LoadingApps()
            list.isEmpty() -> Label(stringResource(R.string.app_screen_none), Typography.body, c.textMuted, modifier = Modifier.padding(start = 8.dp, top = 16.dp))
            else -> LazyVerticalGrid(
                GridCells.Adaptive(420.dp),
                Modifier.fillMaxWidth().weight(1f),
                contentPadding = PaddingValues(bottom = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(list, key = { it.key }) { screen ->
                    Card {
                        Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Label(screen.name, Typography.subtitle, maxLines = 1)
                                Label(screen.activity.removePrefix("${screen.pkg}."), Typography.small, c.textMuted, maxLines = 1)
                                if (screen.key in failed) Label(stringResource(R.string.app_screen_failed), Typography.small, c.danger)
                            }
                            Button(stringResource(R.string.own_test), { failed = if (d.apps.tryOpen(context, screen)) failed - screen.key else failed + screen.key })
                            Button(stringResource(R.string.add), { if (d.dashboard.addTile(TileTypes.APP, screen.key)) close() else noRoom = true }, primary = true)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LoadingApps() =
    Label(stringResource(R.string.apps_loading), Typography.body, LocalColors.current.textMuted, modifier = Modifier.padding(start = 8.dp, top = 16.dp))

/** Cuánto dura a la vista el aviso de que una pantalla no se abrió. */
private const val REJECTED_MS = 10_000L

/** Se tocó el widget de una pantalla suelta y Android no la dejó abrir: se dice arriba del inicio, unos segundos. */
@Composable
internal fun ScreenRejectedNotice(d: Dependencies) {
    val screen = d.apps.rejectedScreen ?: return
    LaunchedEffect(screen) {
        delay(REJECTED_MS)
        d.apps.hideRejected()
    }
    Notice(stringResource(R.string.app_screen_rejected, screen.name), Icons.warning, LocalColors.current.warning, onClose = d.apps::hideRejected) {}
}
