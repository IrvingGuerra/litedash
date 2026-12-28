package com.irvingguerra.litedash

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.ViewGroup
import android.widget.FrameLayout
import android.content.ComponentName
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import com.irvingguerra.litedash.core.ui.Button
import com.irvingguerra.litedash.core.ui.Radius
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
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
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.irvingguerra.litedash.core.ui.Card
import com.irvingguerra.litedash.core.ui.Icon
import com.irvingguerra.litedash.core.ui.Icons
import com.irvingguerra.litedash.core.ui.Label
import com.irvingguerra.litedash.core.ui.LocalColors
import com.irvingguerra.litedash.core.ui.Typography
import com.irvingguerra.litedash.feature.dashboard.Tile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Dentro de la vista previa de Opciones ([WidgetPreview]): ahí se enseña el widget y el inicio lo suelta. */
internal val LocalHostWidgetPreview = staticCompositionLocalOf { false }

/**
 * Un widget de otra app en el inicio. La vista es del proceso ([HostWidgets.view]): aquí solo se cuelga en un marco
 * propio y se descuelga al salir (otra composición, como la vista previa de Opciones, la toma después).
 */
@Composable
fun HostWidgetTile(d: Dependencies, p: Tile, onPick: () -> Unit) {
    LaunchedEffect(Unit) { HostWidgets.watchPackages() }
    val id = HostWidgets.idOf(p.data)
    if (id == null) return PendingHostWidget(d, p, onPick)
    val inPreview = LocalHostWidgetPreview.current
    if (inPreview) DisposableEffect(id) {
        HostWidgets.previewing += id
        onDispose { HostWidgets.previewing -= id }
    }
    // En el inicio, mientras Opciones lo enseña, se queda vacío (la vista no puede estar en dos lugares).
    val yielded = !inPreview && id in HostWidgets.previewing
    val dark = LocalColors.current.dark
    val version = HostWidgets.version.intValue
    // Con dos ventanas de LiteDash la vista está en una sola: la que vuelve al frente la toma.
    var claim by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        claim++
        onPauseOrDispose { }
    }
    Card(Modifier.fillMaxSize()) {
        val view = remember(id, dark, version) { HostWidgets.view(id, dark) }
        if (view == null) {
            Column(Modifier.fillMaxSize().padding(12.dp), Arrangement.Center, Alignment.CenterHorizontally) {
                Icon(Icons.apps, LocalColors.current.textMuted, 32.dp)
                Label(stringResource(R.string.host_widget_gone), Typography.small.copy(textAlign = TextAlign.Center), LocalColors.current.textMuted, maxLines = 3)
                Button(stringResource(R.string.host_widget_change), onPick)
            }
        } else AndroidView(
            factory = { FrameLayout(it) },
            update = { frame ->
                if (claim > 0 && !yielded && view.parent !== frame) {
                    (view.parent as? ViewGroup)?.removeView(view)
                    frame.removeAllViews()
                    frame.addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                }
            },
            onRelease = { frame -> frame.removeAllViews() },
            onReset = { frame -> frame.removeAllViews() },
            modifier = Modifier.fillMaxSize(),
        )
    }
}

/**
 * Opciones de un widget de otra app: cuál es (el widget y su app), «Ajustes del widget» si se deja reconfigurar y
 * «Cambiar widget». Con tarjeta o sin ella se elige al acomodar, como en los demás widgets.
 */
@Composable
internal fun HostWidgetOptions(tile: Tile, onPickWidget: () -> Unit) {
    val c = LocalColors.current
    val context = LocalContext.current
    val id = HostWidgets.idOf(tile.data)
    val provider = HostWidgets.providerOf(tile.data)
    val app by produceState<HostWidgets.ProviderApp?>(null, provider) { value = withContext(Dispatchers.IO) { provider?.let(HostWidgets::appOf) } }
    val name by produceState<String?>(null, id) { value = withContext(Dispatchers.IO) { id?.let(HostWidgets::label) } }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        app?.icon?.let { Image(remember(it) { it.asImageBitmap() }, null, Modifier.size(36.dp)) }
        Column {
            name?.let { Label(it, Typography.subtitle, maxLines = 2) }
            app?.name?.let { Label(it, Typography.small, c.textMuted, maxLines = 1) }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (id != null && HostWidgets.canReconfigure(id)) {
            Button(stringResource(R.string.host_widget_settings), { context.findActivity()?.let { HostWidgets.reconfigure(it, id) } })
        }
        Button(stringResource(R.string.host_widget_change), onPickWidget)
    }
    HostWidgets.notice?.let { Label(noticeText(it), Typography.small, c.danger, maxLines = 2) }
}

/**
 * Un lugar pendiente (de un Diseño tuyo o de un respaldo de otra pantalla): el ícono de su app y «Toca para poner…»; el
 * toque pide el permiso y la configuración como un widget nuevo, en este mismo lugar. Si su app no está, lo dice.
 */
@Composable
private fun PendingHostWidget(d: Dependencies, p: Tile, onPick: () -> Unit) {
    val context = LocalContext.current
    val c = LocalColors.current
    val provider = HostWidgets.providerOf(p.data)
    val app by produceState<HostWidgets.ProviderApp?>(null, provider, HostWidgets.packages.intValue) { value = withContext(Dispatchers.IO) { provider?.let(HostWidgets::appOf) } }
    val shown = app
    val installed = shown?.installed == true
    // La celda del inicio, de lo que mide este widget (cada uno deja su aire por lado): para avisar su tamaño al widget.
    BoxWithConstraints(Modifier.fillMaxSize()) {
    val cell = DpSize((maxWidth + HostWidgets.GAP * 2) / p.width, (maxHeight + HostWidgets.GAP * 2) / p.height)
    val tall = maxHeight >= PENDING_ICON_MIN_HEIGHT
    Card(Modifier.fillMaxSize(), onClick = if (installed && provider != null) {
        { context.findActivity()?.let { HostWidgets.start(it, d, provider, p.id, cell) } }
    } else null) {
        Column(Modifier.fillMaxSize().padding(12.dp), Arrangement.spacedBy(8.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
            // Con el botón de «Cambiar widget» el ícono solo va si sobra alto.
            val roomy = installed || tall
            if (roomy) shown?.icon?.let { Image(remember(it) { it.asImageBitmap() }, null, Modifier.size(36.dp)) } ?: Icon(Icons.apps, c.textMuted, 32.dp)
            val text = when {
                shown == null -> null
                installed -> stringResource(R.string.host_widget_place, shown.name)
                else -> stringResource(R.string.host_widget_missing)
            }
            text?.let { Label(it, Typography.small.copy(textAlign = TextAlign.Center), c.textMuted, maxLines = if (roomy) 3 else 2) }
            // Sin su app: otro widget en su lugar (o quitarlo con la ✕ al acomodar).
            if (shown != null && !installed) Button(stringResource(R.string.host_widget_change), onPick)
            HostWidgets.notice?.takeIf { installed }?.let { Label(noticeText(it), Typography.small.copy(textAlign = TextAlign.Center), c.danger, maxLines = 2) }
        }
    }
    }
}

/** Alto desde el que el lugar sin app lleva ícono además del texto y el botón. */
private val PENDING_ICON_MIN_HEIGHT = 170.dp

/**
 * La lista de widgets de tus apps (PLAN_1.12 §3 y §4.6): buscador, por app con su ícono y cada widget con su vista
 * previa y tamaño; una app con un solo widget lo enseña directo. Al tocar uno se pide el permiso, su configuración y se
 * pone. Las vistas previas se hacen al asomarse y se olvidan al cerrar.
 */
@Composable
fun PickWidgetPanel(d: Dependencies, tileId: String?, cell: DpSize, close: () -> Unit) {
    val context = LocalContext.current
    val c = LocalColors.current
    val grid = d.dashboard.grid
    var apps by remember { mutableStateOf<List<HostWidgets.AppChoices>?>(null) }
    // Los avisos de apps, también sin ningún widget puesto; al cerrar, la revisión de siempre quita el receptor si nadie lo usa.
    DisposableEffect(Unit) {
        HostWidgets.watchPackages()
        onDispose { d.dashboard.onLayoutsChanged() }
    }
    // Se rehace si llega un aviso de apps mientras está abierta (instalada, quitada o con una parte prendida).
    LaunchedEffect(cell, grid, HostWidgets.packages.intValue) { apps = withContext(Dispatchers.IO) { HostWidgets.choices(cell, grid) } }
    var query by remember { mutableStateOf("") }
    val previews = remember { mutableStateMapOf<ComponentName, Bitmap?>() }
    // Al ponerse el widget (también al volver de su configuración) se cierra.
    val placedAtStart = remember { HostWidgets.placed }
    LaunchedEffect(HostWidgets.placed) { if (HostWidgets.placed != placedAtStart) close() }
    LaunchedEffect(Unit) { HostWidgets.notice = null }
    fun pick(w: HostWidgets.Choice) {
        context.findActivity()?.let { HostWidgets.start(it, d, w.info.provider, tileId, cell, w.cells) }
    }
    PanelScaffold(stringResource(R.string.pick_widget), close, header = { PanelSearch(query) { query = it } }) {
        HostWidgets.notice?.let { notice ->
            Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Label(noticeText(notice), Typography.body, c.danger, modifier = Modifier.weight(1f))
                val again = HostWidgets.lastTry
                if (notice == R.string.host_widget_denied && again != null) Button(stringResource(R.string.retry), {
                    context.findActivity()?.let { HostWidgets.start(it, d, again.first, again.second, cell) }
                })
            }
        }
        val list = apps?.let { filtered(it, query) }
        when {
            list == null -> Unit
            list.isEmpty() -> Label(stringResource(if (query.isBlank()) R.string.host_widget_none else R.string.host_widget_no_match), Typography.body, c.textMuted)
            else -> LazyColumn(Modifier.fillMaxWidth().weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                for (app in list) {
                    val single = app.widgets.size == 1
                    if (!single) item(key = app.pkg) {
                        Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            app.icon?.let { Image(remember(it) { it.asImageBitmap() }, null, Modifier.size(28.dp)) }
                            Label(app.name, Typography.subtitle, maxLines = 1)
                        }
                    }
                    items(app.widgets, key = { it.info.provider.flattenToShortString() }) { w ->
                        WidgetChoice(w, app, single, previews, cell) { pick(w) }
                    }
                }
                item { Box(Modifier.height(8.dp)) }
            }
        }
    }
}

/** Lo que coincide con [query]: toda la app si su nombre coincide; si no, solo sus widgets que coinciden. */
private fun filtered(apps: List<HostWidgets.AppChoices>, query: String): List<HostWidgets.AppChoices> {
    val q = query.trim()
    if (q.isEmpty()) return apps
    return apps.mapNotNull { app ->
        if (app.name.contains(q, ignoreCase = true)) app
        else app.widgets.filter { it.label.contains(q, ignoreCase = true) }.takeIf { it.isNotEmpty() }
            ?.let { HostWidgets.AppChoices(app.pkg, app.name, app.icon, it) }
    }
}

/** Un widget de la lista: su vista previa (o el ícono de su app), su nombre (el de su app si es el único, [single]) y su tamaño. */
@Composable
private fun WidgetChoice(
    w: HostWidgets.Choice,
    app: HostWidgets.AppChoices,
    single: Boolean,
    previews: SnapshotStateMap<ComponentName, Bitmap?>,
    cell: DpSize,
    onClick: () -> Unit,
) {
    val context = LocalContext.current
    val c = LocalColors.current
    val provider = w.info.provider
    val background = c.surface.copy(alpha = 1f).toArgb()
    LaunchedEffect(provider) {
        if (provider !in previews) previews[provider] = HostWidgetPreview.load(context, w.info, w.cells, cell, background)
    }
    val preview = previews[provider]
    Card(Modifier.fillMaxWidth().height(PREVIEW_HEIGHT + 24.dp), onClick = onClick) {
        Row(Modifier.fillMaxSize().padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Box(
                Modifier.width(PREVIEW_WIDTH).fillMaxHeight().clip(RoundedCornerShape(Radius.inner)).background(c.surface.copy(alpha = 1f)),
                contentAlignment = Alignment.Center,
            ) {
                if (preview != null) Image(remember(preview) { preview.asImageBitmap() }, null, Modifier.fillMaxSize().padding(4.dp), contentScale = ContentScale.Fit)
                else app.icon?.let { Image(remember(it) { it.asImageBitmap() }, null, Modifier.size(40.dp)) }
                    ?: Icon(Icons.apps, c.textMuted, 32.dp)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Label(if (single) app.name else w.label, Typography.body, maxLines = 2)
                if (single && w.label != app.name) Label(w.label, Typography.small, c.textMuted, maxLines = 1)
            }
            Label("${w.cells.width} × ${w.cells.height}", Typography.small, c.textMuted)
        }
    }
}

private val PREVIEW_WIDTH = 140.dp
private val PREVIEW_HEIGHT = 84.dp

internal tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/** El aviso de [HostWidgets.notice]; el del tope lleva el número desde el código (si cambia, ningún idioma miente). */
@Composable
private fun noticeText(res: Int): String =
    if (res == R.string.host_widget_max) stringResource(res, HostWidgets.MAX) else stringResource(res)
