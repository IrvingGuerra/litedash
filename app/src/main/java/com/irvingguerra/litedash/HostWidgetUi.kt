package com.irvingguerra.litedash

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.irvingguerra.litedash.core.ui.Card
import com.irvingguerra.litedash.core.ui.Icon
import com.irvingguerra.litedash.core.ui.Icons
import com.irvingguerra.litedash.core.ui.Label
import com.irvingguerra.litedash.core.ui.LocalColors
import com.irvingguerra.litedash.core.ui.Typography
import com.irvingguerra.litedash.feature.dashboard.Tile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Un widget de otra app en el inicio. La vista es del proceso ([HostWidgets.view]): aquí solo se cuelga en un marco
 * propio y se descuelga al salir (otra composición, como la vista previa de Opciones, la toma después).
 */
@Composable
fun HostWidgetTile(p: Tile) {
    val id = HostWidgets.idOf(p.data)
    val dark = LocalColors.current.dark
    val version = HostWidgets.version.intValue
    Card(Modifier.fillMaxSize()) {
        val view = remember(id, dark, version) { id?.let { HostWidgets.view(it, dark) } }
        if (view == null) {
            Column(Modifier.fillMaxSize().padding(12.dp), Arrangement.Center, Alignment.CenterHorizontally) {
                Icon(Icons.apps, LocalColors.current.textMuted, 32.dp)
                Label(stringResource(R.string.host_widget_gone), Typography.small.copy(textAlign = TextAlign.Center), LocalColors.current.textMuted, maxLines = 3)
            }
        } else AndroidView(
            factory = { FrameLayout(it) },
            update = { frame ->
                if (view.parent !== frame) {
                    (view.parent as? ViewGroup)?.removeView(view)
                    frame.removeAllViews()
                    frame.addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                }
            },
            onRelease = { frame -> frame.removeAllViews() },
            modifier = Modifier.fillMaxSize(),
        )
    }
}

/** La lista de widgets de tus apps, por app; al tocar uno se pide el permiso, su configuración y se pone. */
@Composable
fun PickWidgetPanel(d: Dependencies, tileId: String?, cell: DpSize, close: () -> Unit) {
    val context = LocalContext.current
    val c = LocalColors.current
    var apps by remember { mutableStateOf<List<HostWidgets.AppChoices>?>(null) }
    LaunchedEffect(cell) { apps = withContext(Dispatchers.IO) { HostWidgets.choices(cell) } }
    // Al ponerse el widget (también al volver de su configuración) se cierra.
    val placedAtStart = remember { HostWidgets.placed }
    LaunchedEffect(HostWidgets.placed) { if (HostWidgets.placed != placedAtStart) close() }
    LaunchedEffect(Unit) { HostWidgets.notice = null }
    PanelScaffold(stringResource(R.string.pick_widget), close) {
        HostWidgets.notice?.let { Label(stringResource(it), Typography.body, c.danger, modifier = Modifier.padding(bottom = 12.dp)) }
        val list = apps
        when {
            list == null -> Unit
            list.isEmpty() -> Label(stringResource(R.string.host_widget_none), Typography.body, c.textMuted)
            else -> Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                for (app in list) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        app.icon?.let { Image(remember(it) { it.asImageBitmap() }, null, Modifier.size(28.dp)) }
                        Label(app.name, Typography.subtitle, maxLines = 1)
                    }
                    for (w in app.widgets) Card(Modifier.fillMaxWidth().height(56.dp), onClick = {
                        context.findActivity()?.let { HostWidgets.start(it, d, w.info.provider, tileId, cell) }
                    }) {
                        Row(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Label(w.label, Typography.body, maxLines = 1, modifier = Modifier.weight(1f))
                            Label("${w.cells.first} × ${w.cells.second}", Typography.small, c.textMuted)
                        }
                    }
                }
                Box(Modifier.height(8.dp))
            }
        }
    }
}

internal tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
