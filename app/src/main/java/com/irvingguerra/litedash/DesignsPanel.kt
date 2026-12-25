// Los Diseños en pantalla: el panel para elegir uno, su miniatura, la tarjeta de Ajustes y el aviso «Deshacer».
package com.irvingguerra.litedash

import com.irvingguerra.litedash.core.ui.DesignShow
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.irvingguerra.litedash.core.ui.Button
import com.irvingguerra.litedash.core.ui.Card
import com.irvingguerra.litedash.core.ui.Icon
import com.irvingguerra.litedash.core.ui.IconButton
import com.irvingguerra.litedash.core.ui.Icons
import com.irvingguerra.litedash.core.ui.Label
import com.irvingguerra.litedash.core.ui.LocalColors
import com.irvingguerra.litedash.core.ui.SwitchRow
import com.irvingguerra.litedash.core.ui.Radius
import com.irvingguerra.litedash.core.ui.TextInput
import com.irvingguerra.litedash.core.ui.Typography
import com.irvingguerra.litedash.core.ui.rememberHolidaySeason
import com.irvingguerra.litedash.feature.dashboard.DashboardState
import com.irvingguerra.litedash.feature.dashboard.Grid
import com.irvingguerra.litedash.feature.dashboard.MAX_PAGES
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Diseños (Ajustes → Inicio y apariencia → Inicio → Diseño, o «Diseños» al acomodar): los de la galería en tarjetas con
 * su miniatura, nombre y frase; un toque pregunta si se aplica a la página que se ve y, al confirmar, lo aplica (se puede
 * deshacer). Abajo, «Deshacer» y «Personalizar» (los ajustes de siempre). Acostada van 3 por fila (hasta 5 irían en una
 * sola si caben); de pie o muy angosta, 2 por fila.
 */
@Composable
fun DesignsPanel(d: Dependencies, close: () -> Unit, onCustomize: () -> Unit) {
    val c = LocalColors.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val grid = d.dashboard.grid ?: return
    val prefs = d.prefs
    val current = designOf(prefs.design)
    val ownCar = !prefs.carModel.isNullOrEmpty()
    val undo = designUndo(d)
    val alerts = LocalAlerts.current
    val res = LocalResources.current
    val mine = prefs.mine
    // Lo que se está nombrando: uno nuevo ([NEW]) o uno tuyo (su id); null = nada. El campo empieza vacío y enseña el
    // nombre que quedaría ([proposed]: el propuesto, o el que ya tiene); guardar sin escribir deja ese.
    var naming by remember { mutableStateOf<String?>(null) }
    var typed by remember { mutableStateOf("") }
    var proposed by remember { mutableStateOf("") }
    fun name(id: String, hint: String) {
        typed = ""
        proposed = hint
        naming = id
    }
    fun named() {
        val id = naming ?: return
        val name = designName(typed) ?: proposed
        if (id == NEW) saveMyDesign(d, context, scope, name) else renameMyDesign(prefs, id, name)
        naming = null
    }
    PanelScaffold(stringResource(R.string.designs), close) {
        // El nombre se escribe ARRIBA de todo: ahí el teclado nunca lo tapa (en Android 6 no se sabe cuánto mide, y de
        // pie tapaba el campo dentro de la tarjeta).
        if (naming != null) Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            TextInput(typed, { typed = it.take(MY_DESIGN_NAME_MAX) }, proposed, Modifier.weight(1f).then(focusedAtOnce()), compact = true, onDone = ::named)
            Button(stringResource(R.string.cancel), { naming = null })
            Button(stringResource(R.string.design_save), ::named, primary = true)
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Label(stringResource(R.string.designs_help), Typography.body, c.textMuted)
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                // El Diseño Navidad aparece en cuanto empieza su temporada (p. ej. al ponerse la hora).
                val season = rememberHolidaySeason()
                val designs = remember(season) { galleryDesigns() }
                val columns = when {
                    grid.vertical || maxWidth < THREE_COLUMNS -> 2
                    // Hasta 5 caben bien en una fila; más, en filas parejas (6 = 3 y 3).
                    designs.size <= ONE_ROW_MOST && maxWidth >= ONE_ROW_EACH * designs.size -> designs.size
                    else -> 3
                }
                val gap = 16.dp
                // Un pelo menos: con el ancho justo, el redondeo a pixeles mandaba al último al renglón de abajo.
                val width = ((maxWidth - gap * (columns - 1)) / columns - 1.dp).coerceAtMost(CARD_MOST)
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(gap), maxItemsInEachRow = columns) {
                    for (design in designs) {
                        val applied = design == current
                        // El tono puesto (o él mismo); null = con tus cambios.
                        val on = if (applied) design.variantOn(prefs.look, ownCar) else null
                        DesignCard(design, grid, d.dashboard, applied, changed = applied && on == null, Modifier.width(width), on = on) { variant ->
                            alerts.ask(
                                Alert(
                                    res.getString(R.string.design_apply_title, res.getString(design.name)),
                                    res.getString(R.string.design_apply),
                                    res.getString(R.string.design_apply_message),
                                    destructive = false,
                                ) {
                                    applyDesign(d, context, scope, variant, dark = c.dark)
                                    DesignShow.start()
                                    // Al inicio, a verlo puesto.
                                    close()
                                },
                            )
                        }
                    }
                }
                // Los tuyos: tu inicio guardado con nombre. Al final, la tarjeta para guardar el de ahora.
                Label(stringResource(R.string.designs_yours), Typography.label, c.textMuted)
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(gap), maxItemsInEachRow = columns) {
                    for (own in mine) {
                        val applied = own.id == prefs.design
                        MyDesignCard(
                            own, grid, d.dashboard, applied, changed = applied && !own.matches(prefs.look, ownCar), Modifier.width(width),
                            onRename = { name(own.id, own.name) },
                            onDelete = {
                                alerts.ask(
                                    Alert(
                                        res.getString(R.string.design_delete_title, own.name),
                                        res.getString(R.string.confirm_delete),
                                        res.getString(R.string.design_delete_message),
                                    ) { deleteMyDesign(prefs, context, scope, own.id) },
                                )
                            },
                        ) {
                            alerts.ask(
                                Alert(
                                    res.getString(R.string.design_apply_title, own.name),
                                    res.getString(R.string.design_apply),
                                    res.getString(R.string.design_apply_message),
                                    destructive = false,
                                ) {
                                    applyMyDesign(d, context, scope, own)
                                    DesignShow.start()
                                    close()
                                },
                            )
                        }
                    }
                    SaveMineCard(grid, Modifier.width(width)) { name(NEW, res.getString(R.string.design_mine_name, mine.size + 1)) }
                }
                }
            }
            Spacer(Modifier.height(4.dp))
        }
        // Abajo, siempre a la vista: dónde se aplica (y, para conservar esta página, una nueva donde aplicarlo),
        // «Deshacer» y «Personalizar».
        Row(
            Modifier.fillMaxWidth().padding(vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Label(stringResource(R.string.design_this_page), Typography.small, c.textMuted, maxLines = 2)
                if (prefs.designWallpaper != null) Label(stringResource(R.string.design_wallpaper_waiting), Typography.small, c.accent, maxLines = 2)
            }
            if (d.dashboard.pageCount < MAX_PAGES) Button(stringResource(R.string.design_new_page), { d.dashboard.addPage() })
            Button(stringResource(R.string.design_undo), { undoDesign(d, context, scope) }, enabled = undo != null)
            Button(stringResource(R.string.design_customize), onCustomize, primary = true)
        }
    }
    // Al abrir: si un fondo esperaba internet, se intenta otra vez (una).
    LaunchedEffect(Unit) { retryDesignWallpaper(context, prefs) }
}

/** Lo ancho que pide cada Diseño para ir todos en una fila, y desde cuánto van 3 por fila (acostada). */
private val ONE_ROW_EACH = 172.dp
private const val ONE_ROW_MOST = 5
/** Lo más ancho que se hace la tarjeta de un Diseño (en pantallas muy anchas, 3 por fila quedaban enormes). */
private val CARD_MOST = 420.dp
private val THREE_COLUMNS = 520.dp

/**
 * Una tarjeta de la galería: miniatura, nombre (con la palomita si es el puesto), sus colores y su frase. [brief] (la
 * bienvenida): solo miniatura, nombre y la palomita.
 */
@Composable
internal fun DesignCard(
    design: Design,
    grid: Grid,
    dashboard: DashboardState,
    applied: Boolean,
    changed: Boolean,
    modifier: Modifier,
    brief: Boolean = false,
    /** El tono puesto (él mismo o uno de [Design.variants]); null = ninguno tal cual. */
    on: Design? = null,
    apply: (Design) -> Unit,
) {
    val c = LocalColors.current
    val shape = RoundedCornerShape(Radius.card)
    // La miniatura enseña el tono puesto; el toque a la tarjeta pone el Diseño con sus colores de origen.
    val shown = on ?: design
    Card(modifier.border(if (applied) 3.dp else 0.dp, if (applied) c.accent else Color.Transparent, shape), onClick = { apply(design) }) {
        Column(Modifier.padding(if (brief) BRIEF_PADDING else 12.dp), verticalArrangement = Arrangement.spacedBy(if (brief) 6.dp else 8.dp)) {
            DesignThumbnail(shown, grid, dashboard)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Label(stringResource(design.name), Typography.subtitle, maxLines = 1, modifier = Modifier.weight(1f, fill = !brief))
                // Sus colores de un vistazo: fondo, tarjetas, realce y auto.
                if (!brief) Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (color in remember(shown) { DesignColors.of(shown).swatches }) {
                        Box(Modifier.size(12.dp).clip(CircleShape).background(color).border(1.dp, c.text.copy(alpha = 0.2f), CircleShape))
                    }
                }
                if (applied) Icon(Icons.done, c.accent, if (brief) 18.dp else 22.dp)
            }
            if (!brief) Label(
                if (changed) stringResource(R.string.design_with_changes) else stringResource(design.tagline),
                Typography.small, c.textMuted, maxLines = 1,
            )
            // Sus tonos: el mismo acomodo con otros colores. Un toque al punto lo pone con ese.
            if (!brief && design.tones.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(TONE_GAP)) {
                for (variant in design.variants) {
                    val picked = variant === on
                    Box(
                        Modifier.size(TONE_DOT).clip(CircleShape).background(variant.accent ?: FACTORY_ACCENT)
                            .border(if (picked) 3.dp else 1.dp, if (picked) c.text else c.text.copy(alpha = 0.2f), CircleShape)
                            .clickable { apply(variant) },
                    )
                }
            }
        }
    }
}

/** Los puntos de los tonos de un Diseño: grandes, para atinarles con el dedo en el auto. */
private val TONE_DOT = 36.dp
private val TONE_GAP = 10.dp

/** En [DesignsPanel], lo que se escribe es el nombre de un Diseño nuevo (no el de uno ya guardado). */
private const val NEW = "new"

/**
 * La tarjeta de un Diseño tuyo: su miniatura, su nombre (con la palomita si es el puesto) y, a la derecha, cambiarle el
 * nombre y eliminarlo.
 */
@Composable
private fun MyDesignCard(
    mine: MyDesign,
    grid: Grid,
    dashboard: DashboardState,
    applied: Boolean,
    changed: Boolean,
    modifier: Modifier,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    apply: () -> Unit,
) {
    val c = LocalColors.current
    val shape = RoundedCornerShape(Radius.card)
    Card(modifier.border(if (applied) 3.dp else 0.dp, if (applied) c.accent else Color.Transparent, shape), onClick = apply) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            MyDesignThumbnail(mine, grid, dashboard)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Label(mine.name, Typography.subtitle, maxLines = 1, modifier = Modifier.weight(1f))
                if (applied) Icon(Icons.done, c.accent, 22.dp)
                IconButton(Icons.edit, onRename, size = NAME_BUTTON, color = c.textMuted)
                IconButton(Icons.trash, onDelete, size = NAME_BUTTON, color = c.textMuted)
            }
            if (changed) Label(stringResource(R.string.design_with_changes), Typography.small, c.textMuted, maxLines = 1)
        }
    }
}

/** Para el campo del nombre: toma el cursor al aparecer (se tocó «cambiar nombre» o «guardar» para escribir). */
@Composable
private fun focusedAtOnce(): Modifier {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    return Modifier.focusRequester(focus)
}

/** Los botones junto al nombre de un Diseño tuyo (lápiz y bote). */
private val NAME_BUTTON = 44.dp

/** La última tarjeta de «Tuyos»: guarda tu inicio de ahora como un Diseño (un toque pide su nombre, arriba). */
@Composable
private fun SaveMineCard(grid: Grid, modifier: Modifier, start: () -> Unit) {
    val c = LocalColors.current
    Card(modifier, onClick = start) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                Modifier.fillMaxWidth().aspectRatio(grid.columns.toFloat() / grid.rows).clip(RoundedCornerShape(Radius.inner)).border(1.dp, c.line, RoundedCornerShape(Radius.inner)),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.plus, c.textMuted, 40.dp) }
            Label(stringResource(R.string.design_save_mine), Typography.subtitle, maxLines = 1)
            Label(stringResource(R.string.design_save_mine_help), Typography.small, c.textMuted, maxLines = 3)
        }
    }
}

/** El margen de una tarjeta [DesignCard] breve (la bienvenida mide con él cuántas caben). */
internal val BRIEF_PADDING = 8.dp

/** Ajustes → Inicio y apariencia → Inicio, primera tarjeta: el Diseño puesto (miniatura y nombre) y «Cambiar». */
@Composable
internal fun DesignSettingsCard(d: Dependencies, onDesigns: () -> Unit) {
    val c = LocalColors.current
    val current = designOf(d.prefs.design)
    val own = if (current == null) d.prefs.mine.firstOrNull { it.id == d.prefs.design } else null
    val grid = d.dashboard.grid
    SettingsCard(stringResource(R.string.design_title), stringResource(R.string.designs_help)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            if (current != null && grid != null) {
                DesignThumbnail(current.variantOn(d.prefs.look, !d.prefs.carModel.isNullOrEmpty()) ?: current, grid, d.dashboard, Modifier.width(160.dp))
            }
            if (own != null && grid != null) MyDesignThumbnail(own, grid, d.dashboard, Modifier.width(160.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Label(current?.let { stringResource(it.name) } ?: own?.name ?: stringResource(R.string.design_none), Typography.subtitle, maxLines = 1)
                val ownCar = !d.prefs.carModel.isNullOrEmpty()
                if ((current != null && current.variantOn(d.prefs.look, ownCar) == null) || own?.matches(d.prefs.look, ownCar) == false) {
                    Label(stringResource(R.string.design_with_changes), Typography.small, c.textMuted, maxLines = 2)
                }
            }
            Button(stringResource(R.string.design_change), onDesigns, primary = true)
        }
        // En su temporada, las luces navideñas: van con cualquier Diseño.
        if (rememberHolidaySeason()) {
            SwitchRow(stringResource(R.string.holiday_lights), d.prefs.holidayLights, { d.prefs.holidayLights = it }, stringResource(R.string.holiday_lights_help))
            // Dónde cuelgan: cada lugar se prende o se apaga por separado.
            if (d.prefs.holidayLights) {
                SwitchRow(stringResource(R.string.holiday_lights_top), d.prefs.holidayLightsTop, { d.prefs.holidayLightsTop = it })
                SwitchRow(stringResource(R.string.holiday_lights_bar), d.prefs.holidayLightsBar, { d.prefs.holidayLightsBar = it })
                SwitchRow(stringResource(R.string.holiday_lights_widgets), d.prefs.holidayLightsWidgets, { d.prefs.holidayLightsWidgets = it })
            }
        }
    }
}

/** Cuánto dura a la vista el aviso «Diseño aplicado · Deshacer». */
private const val NOTICE_MS = 10_000L

/** Recién aplicado un Diseño: el aviso con «Deshacer» arriba del inicio, 10 s (con los demás avisos flotantes). */
@Composable
internal fun DesignAppliedNotice(d: Dependencies) {
    val name = DesignNotice.design?.let { stringResource(it.name) } ?: DesignNotice.own ?: return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(DesignNotice.shown) {
        delay(NOTICE_MS)
        DesignNotice.hide()
    }
    if (designUndo(d) == null) return
    Notice(stringResource(R.string.design_applied, name), Icons.done, onClose = DesignNotice::hide) {
        Button(stringResource(R.string.design_undo), { undoDesign(d, context, scope) }, primary = true)
    }
}

/**
 * Al abrir LiteDash, una vez: se borran las imágenes propias de páginas que ya nadie usa. Se quedan las de las páginas,
 * la de «Deshacer» (la que tenía la página antes del último Diseño) y la que espera internet.
 */
@Composable
internal fun UnusedPageImages(d: Dependencies) {
    val context = LocalContext.current
    LaunchedEffect(Unit) {
        val used = d.dashboard.images.filterNotNull() +
            listOfNotNull(DesignUndo.decode(d.prefs.designUndo)?.page?.image, PendingWallpaper.decode(d.prefs.designWallpaper)?.key)
        dropUnusedPageImages(context, used.toSet())
    }
}

/** Uno a la vez baja el fondo que esperaba internet (al abrir Diseños y al volver la red no se pisan). */
private val retryLock = Mutex()

/** Intentos por fondo pendiente en esta sesión (cada red que llega cuenta uno): después ya no se insiste. */
private const val RETRY_MAX = 5
private var retried: Pair<String, Int>? = null

/**
 * El fondo de un Diseño que esperaba internet: un intento (sin insistir). Si llega, o si ya no existe en litedash.dev
 * (un 4xx), ya no espera. Se revisa que siga pendiente ya con el candado del fondo: si mientras tanto elegiste otro
 * fondo u otro Diseño, no se baja.
 */
private suspend fun retryDesignWallpaper(context: Context, prefs: Preferences) = retryLock.withLock {
    val text = prefs.designWallpaper
    val pending = PendingWallpaper.decode(text) ?: return@withLock
    val tries = retried?.takeIf { it.first == text }?.second ?: 0
    if (tries >= RETRY_MAX) return@withLock
    retried = text.orEmpty() to tries + 1
    val got = putLiteDashWallpaper(context, pending.id, pending.key, byDesign = true) { prefs.designWallpaper == text }
    if ((got == WallpaperFetch.DONE || got == WallpaperFetch.GONE) && prefs.designWallpaper == text) {
        prefs.designWallpaper = null
        // Su pareja, igual que al aplicarlo con red ([applyDesign]); sin pendiente esto deja de escuchar: que termine.
        if (got == WallpaperFetch.DONE) withContext(NonCancellable) { keepWallpaperPair(context, pending.id) }
    }
}

/**
 * Mientras el fondo de un Diseño espera internet: cada vez que hay red (al abrir LiteDash con red, o cuando llega) se
 * intenta una vez, hasta [RETRY_MAX] por sesión. Sin fondo pendiente no escucha nada. Va fuera de lo que tapan Ajustes y
 * los paneles (si no, con un panel abierto no se enteraba de la red).
 */
@Composable
internal fun PendingDesignWallpaper(prefs: Preferences) {
    val pending = prefs.designWallpaper ?: return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    DisposableEffect(pending) {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                scope.launch { retryDesignWallpaper(context, prefs) }
            }
        }
        val request = NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build()
        val registered = connectivity != null && runCatching { connectivity.registerNetworkCallback(request, callback) }.isSuccess
        onDispose { if (registered) runCatching { connectivity?.unregisterNetworkCallback(callback) } }
    }
}
