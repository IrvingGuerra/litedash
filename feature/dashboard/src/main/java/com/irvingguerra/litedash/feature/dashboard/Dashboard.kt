package com.irvingguerra.litedash.feature.dashboard

import androidx.compose.animation.core.animateIntOffsetAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.irvingguerra.litedash.core.ui.Icon
import com.irvingguerra.litedash.core.ui.IconButton
import com.irvingguerra.litedash.core.ui.Icons
import com.irvingguerra.litedash.core.ui.Label
import com.irvingguerra.litedash.core.ui.LocalColors
import com.irvingguerra.litedash.core.ui.LocalPlainCard
import com.irvingguerra.litedash.core.ui.Radius
import com.irvingguerra.litedash.core.ui.Typography
import kotlin.math.roundToInt
import kotlinx.coroutines.withTimeoutOrNull

private val GAP = 6.dp

/** Lo de los botones de acomodar con toques: cada uno, y desde qué ancho del tablero van todos en un renglón. */
private val NUDGE_BUTTON = 44.dp
private val NUDGE_ONE_ROW = 640.dp

/** Los botones redondos de arriba de la pieza elegida en el modo edición (✕, sin tarjeta, ajustes). */
private val EDIT_BUTTON = 40.dp

/** Lo que tardan las demás piezas en hacerse a un lado mientras arrastras. */
private const val MAKE_ROOM_MS = 180

/** Aire entre esos botones y la orilla de la pieza, y entre uno y otro. */
private val EDIT_MARGIN = 6.dp

/** Dónde empieza el botón [i] de esa fila (0 = la ✕, pegada a la orilla). */
private fun editButtonStart(i: Int) = EDIT_MARGIN + (EDIT_BUTTON + EDIT_MARGIN) * i

/**
 * Deslizar con un dedo a lo ancho para cambiar de página: en un hueco o sobre un widget que no usa el arrastre (los que
 * sí, como el auto que gira o el mapa, se lo quedan). [onDrag] con lo que avanzó el dedo y [onEnd] al soltar.
 */
class PageSwipe(val onDrag: (Float) -> Unit, val onEnd: () -> Unit)

/** Arrastre en curso: mover la pieza o cambiarle el tamaño (cuánto, va aparte en un estado propio). */
private data class Drag(val id: String, val resizing: Boolean)

/**
 * El tablero del inicio. Fuera del modo edición solo pinta las piezas (nada se
 * recalcula ni se anima). Dejar presionado en cualquier parte entra al modo
 * edición; ahí cada pieza se arrastra (las que estorban se hacen a un lado, [arrange]) y,
 * tocándola, muestra sus botones: quitar, sin tarjeta, ajustes, la esquina del tamaño y, para acomodarla sin arrastrar,
 * sus flechas ([NudgePad]).
 */
@Composable
fun Dashboard(
    grid: Grid,
    tiles: List<Tile>,
    editing: Boolean,
    limits: (String) -> SizeLimits,
    onChange: (List<Tile>) -> Unit,
    onEdit: () -> Unit,
    modifier: Modifier = Modifier,
    /** Editando, las piezas que se personalizan ([hasSettings]) llevan un botón que hace esto. */
    onSettings: ((Tile) -> Unit)? = null,
    hasSettings: (Tile) -> Boolean = { false },
    /**
     * Editando, el widget elegido lleva un botón para pasarlo a otra página: [onMove] con él (o null al soltarlo o elegir
     * otro); [movingId] = el id del que espera su página.
     */
    movingId: String? = null,
    onMove: ((Tile?) -> Unit)? = null,
    /** Con varias páginas: deslizar a lo ancho en un hueco o sobre un widget que no use el gesto (fuera del modo edición). */
    swipe: PageSwipe? = null,
    /** Un toque en un hueco (fuera del modo edición; los widgets tienen su propia acción). */
    onTapEmpty: (() -> Unit)? = null,
    content: @Composable (Tile) -> Unit,
) {
    val c = LocalColors.current
    val currentOnEdit by rememberUpdatedState(onEdit)
    // Los gestos viven más que una composición: al soltar usan lo último que llegó.
    val currentOnChange by rememberUpdatedState(onChange)
    val currentLimits by rememberUpdatedState(limits)
    val currentOnTapEmpty by rememberUpdatedState(onTapEmpty)
    // Deslizar a lo ancho cambia de página desde un hueco o desde cualquier widget que no use ese gesto (el mapa, tu
    // auto y, para cambiar de canción o estación, Música y Radio sí lo usan y se lo quedan: les llega primero; #13).
    val pageSwipe = if (swipe != null && !editing) Modifier.pointerInput(swipe) {
        detectHorizontalDragGestures(onDragEnd = swipe.onEnd, onDragCancel = swipe.onEnd) { change, dx ->
            change.consume()
            swipe.onDrag(dx)
        }
    } else Modifier
    BoxWithConstraints(modifier.fillMaxSize().then(pageSwipe)) {
        val cellWidth = maxWidth / grid.columns
        val cellHeight = maxHeight / grid.rows
        val density = LocalDensity.current
        val cwPx = with(density) { cellWidth.toPx() }
        val chPx = with(density) { cellHeight.toPx() }
        var drag by remember { mutableStateOf<Drag?>(null) }
        // Cuánto se ha movido el dedo: se lee al acomodar o dibujar la pieza, no al
        // componer, así arrastrar no vuelve a armar todo el tablero en cada evento.
        var dragOffset by remember { mutableStateOf(Offset.Zero) }
        // La pieza tocada al acomodar: solo ella lleva botones (las demás, su borde), así no tapan todo.
        var selected by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(editing) { if (!editing) selected = null }
        // Al acomodar con toques, el acomodo de antes del primer paso y el que dejó el último: cada paso se calcula desde
        // el de antes, así las que se hicieron a un lado regresan a su lugar cuando la pieza ya pasó (como al arrastrar).
        var nudges by remember { mutableStateOf<Pair<List<Tile>, List<Tile>>?>(null) }
        LaunchedEffect(selected) { nudges = null }
        // Elegir otro (o ninguno) suelta el que esperaba su página; también si ya no está (se quitó).
        LaunchedEffect(selected, movingId, tiles) {
            if (movingId != null && (movingId != selected || tiles.none { it.id == movingId })) onMove?.invoke(null)
        }

        // Fondo: dejar presionado entra al modo edición y un toque hace [onTapEmpty]; editando, se ven las celdas.
        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(editing) {
                    // Editando, tocar el fondo suelta la pieza elegida.
                    if (!editing) detectTapGestures(onLongPress = { currentOnEdit() }, onTap = { currentOnTapEmpty?.invoke() })
                    else detectTapGestures(onTap = { selected = null })
                }
                .then(
                    if (editing) Modifier.drawBehind {
                        val r = 1.5.dp.toPx()
                        for (i in 0..grid.columns) for (j in 0..grid.rows) {
                            drawCircle(c.line, r, Offset(i * cwPx, j * chPx))
                        }
                    } else Modifier,
                ),
        )

        // Vista previa de dónde caerá la pieza que se está arrastrando: cambia solo al pasar a otra celda.
        val preview by remember(tiles, cwPx, chPx, grid) {
            derivedStateOf { drag?.let { a -> tiles.firstOrNull { it.id == a.id }?.let { dragTarget(it, a.resizing, dragOffset, cwPx, chPx, currentLimits, grid) } } }
        }
        // El acomodo si la soltaras ahí: las que estorban, ya a un lado (null = no cabe). Se recalcula
        // solo cuando la vista previa cambia de celda, no en cada movimiento del dedo.
        val arranged by remember(tiles, grid, cwPx, chPx) { derivedStateOf { preview?.let { tiles.arrange(it, grid) } } }
        preview?.let { shown ->
            val ok = arranged != null
            Box(
                Modifier
                    .offset(cellWidth * shown.col, cellHeight * shown.row)
                    .size(cellWidth * shown.width, cellHeight * shown.height)
                    .padding(GAP)
                    .clip(RoundedCornerShape(Radius.card))
                    .background((if (ok) c.accent else c.danger).copy(alpha = 0.18f))
                    .border(2.dp, if (ok) c.accent else c.danger, RoundedCornerShape(Radius.card)),
            )
        }

        // El auto va primero: su sombra y reflejo pueden salirse de su pieza y deben
        // quedar debajo de las demás.
        val ordered = remember(tiles) { tiles.sortedBy { if (it.type == TileTypes.CAR) 0 else 1 } }
        // Con llave: el estado de cada pieza (su animación) se queda con ella aunque cambie el orden.
        for (p in ordered) key(p.id) {
            val a = drag?.takeIf { it.id == p.id }
            // Las demás se van a donde quedarían (con una animación corta); al soltar, ahí se guardan.
            val spot = if (a == null) arranged?.firstOrNull { it.id == p.id } ?: p else p
            // Solo se anima mientras arrastras: al soltar, al girar la pantalla o al cargar otro acomodo va
            // directo a su lugar (si no, se vería un cuadro en el de antes).
            val target = IntOffset((cwPx * spot.col).roundToInt(), (chPx * spot.row).roundToInt())
            val moving by animateIntOffsetAsState(target, tween(MAKE_ROOM_MS), label = "tile")
            val chosen = editing && selected == p.id
            Box(
                Modifier
                    .offset { if (drag != null) moving else target }
                    .then(
                        if (a?.resizing == true) {
                            // Mientras cambia de tamaño, la pieza sigue al dedo, acotada a su mínimo y a la orilla
                            // de la cuadrícula: lo que se ve al arrastrar es lo que queda al soltar.
                            Modifier.layout { measurable, _ ->
                                val m = limits(p.type)
                                val w = (p.width * cwPx + dragOffset.x).coerceIn(m.minWidth * cwPx, maxOf(m.minWidth, grid.columns - p.col) * cwPx).roundToInt()
                                val h = (p.height * chPx + dragOffset.y).coerceIn(m.minHeight * chPx, maxOf(m.minHeight, grid.rows - p.row) * chPx).roundToInt()
                                val placeable = measurable.measure(Constraints.fixed(w, h))
                                layout(w, h) { placeable.place(0, 0) }
                            }
                        } else {
                            Modifier.size(cellWidth * p.width, cellHeight * p.height)
                        },
                    )
                    .graphicsLayer {
                        if (a != null && !a.resizing) {
                            translationX = dragOffset.x
                            translationY = dragOffset.y
                        }
                    }
                    .padding(GAP),
            ) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .then(if (editing) Modifier else Modifier.longPress { currentOnEdit() }),
                ) { CompositionLocalProvider(LocalPlainCard provides p.plain) { content(p) } }

                if (editing) {
                    val resize = stringResource(R.string.dashboard_resize)
                    // Arrastrar la pieza (mover) o su esquina (cambiar de tamaño): el mismo gesto.
                    fun Modifier.tileDrag(resizing: Boolean) = pointerInput(p.id, tiles, grid, cwPx, chPx) {
                        try {
                            detectDragGestures(
                                onDragStart = { drag = Drag(p.id, resizing); dragOffset = Offset.Zero; selected = p.id },
                                onDrag = { change, d ->
                                    change.consume()
                                    dragOffset += d
                                },
                                onDragEnd = {
                                    arranged?.takeIf { it != tiles }?.let(currentOnChange)
                                    drag = null
                                },
                                onDragCancel = { drag = null },
                            )
                        } finally {
                            // Si el acomodo cambia a medio arrastre, el gesto se corta sin onDragEnd ni onDragCancel: que no
                            // se quede pintada la vista previa.
                            if (drag?.id == p.id && drag?.resizing == resizing) drag = null
                        }
                    }
                    // Capa que atrapa los gestos: editando, la pieza no se usa, se acomoda (tocarla la elige).
                    Box(
                        Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(Radius.card))
                            .border(if (chosen) 2.dp else 1.dp, if (chosen) c.accent else c.accent.copy(alpha = 0.35f), RoundedCornerShape(Radius.card))
                            .pointerInput(p.id) { detectTapGestures(onTap = { selected = if (selected == p.id) null else p.id }) }
                            .tileDrag(resizing = false),
                    )
                    if (chosen) IconButton(
                        Icons.close,
                        onClick = { onChange(tiles.filterNot { it.id == p.id }) },
                        modifier = Modifier.align(Alignment.TopStart).padding(EDIT_MARGIN),
                        size = EDIT_BUTTON,
                        background = c.surfaceHigh,
                        label = stringResource(R.string.dashboard_remove),
                    )
                    // Con o sin fondo de tarjeta (el auto, la carretera y la imagen no llevan). Junto
                    // a la ✕: en las piezas de una fila, la esquina de la derecha ya la ocupa la del tamaño.
                    if (chosen && !p.cardless) IconButton(
                        Icons.noCard,
                        onClick = { onChange(tiles.replace(p.copy(plain = !p.plain))) },
                        modifier = Modifier.align(Alignment.TopStart).padding(start = editButtonStart(1), top = EDIT_MARGIN),
                        size = EDIT_BUTTON,
                        background = if (p.plain) c.accent else c.surfaceHigh,
                        color = if (p.plain) c.onPrimary else c.text,
                        label = stringResource(R.string.dashboard_card),
                    )
                    val withSettings = onSettings != null && hasSettings(p)
                    if (chosen && onMove != null) IconButton(
                        Icons.toPage,
                        onClick = { onMove(if (movingId == p.id) null else p) },
                        // El último de la fila, sin hueco en medio.
                        modifier = Modifier.align(Alignment.TopStart).padding(start = editButtonStart(1 + (if (p.cardless) 0 else 1) + (if (withSettings) 1 else 0)), top = EDIT_MARGIN),
                        size = EDIT_BUTTON,
                        background = if (movingId == p.id) c.accent else c.surfaceHigh,
                        color = if (movingId == p.id) c.onPrimary else c.text,
                        label = stringResource(R.string.dashboard_move),
                    )
                    if (chosen && onSettings != null && withSettings) IconButton(
                        Icons.settings,
                        onClick = { onSettings(p) },
                        // Junto a la ✕ si no lleva el de "sin tarjeta" (auto, carretera, imagen): sin hueco en medio.
                        modifier = Modifier.align(Alignment.TopStart).padding(start = editButtonStart(if (p.cardless) 1 else 2), top = EDIT_MARGIN),
                        size = EDIT_BUTTON,
                        background = c.surfaceHigh,
                        label = stringResource(R.string.dashboard_settings),
                    )
                    if (chosen) Box(
                        Modifier
                            .align(Alignment.BottomEnd)
                            .padding(6.dp)
                            .tileDrag(resizing = true)
                            .semantics { contentDescription = resize },
                    ) {
                        // Sin clickable: el gesto de esta esquina es solo arrastrar.
                        Box(Modifier.size(44.dp).clip(RoundedCornerShape(50)).background(c.accent), contentAlignment = Alignment.Center) {
                            Icon(Icons.corner, c.onPrimary, 22.dp)
                        }
                    }
                }
            }
        }

        // Encima de todas, las flechas de la elegida; en la mitad donde ella no está (se ve a dónde va).
        val target = if (editing && drag == null) tiles.firstOrNull { it.id == selected } else null
        if (target != null) {
            val base = nudges?.takeIf { it.second == tiles }?.first ?: tiles
            val steps = remember(base, target, grid) { Nudge.entries.associateWith { base.nudged(target, it, limits(target.type), grid) } }
            val below = target.row * 2 + target.height <= grid.rows || target.height > grid.rows * 3 / 4
            NudgePad(
                wide = maxWidth >= NUDGE_ONE_ROW,
                can = { steps[it] != null },
                onNudge = { step ->
                    steps[step]?.let {
                        nudges = base to it
                        onChange(it)
                    }
                },
                modifier = Modifier.align(if (below) Alignment.BottomCenter else Alignment.TopCenter),
            )
        }
    }
}

/**
 * Acomodar sin arrastrar (en muchas pantallas de auto ese gesto falla): flechas para mover la pieza elegida y − / + para su
 * ancho y su alto. Lo que no se puede ([can]) se ve apagado. En un renglón si cabe ([wide]); si no, en dos.
 */
@Composable
private fun NudgePad(wide: Boolean, can: (Nudge) -> Boolean, onNudge: (Nudge) -> Unit, modifier: Modifier = Modifier) {
    val c = LocalColors.current
    @Composable
    fun button(step: Nudge, icon: ImageVector, turn: Float, label: Int) {
        val on = can(step)
        val text = stringResource(label)
        Box(
            Modifier.size(NUDGE_BUTTON).clip(RoundedCornerShape(50)).background(c.surfaceHigh)
                .clickable(enabled = on, role = Role.Button) { onNudge(step) }
                .semantics { contentDescription = text },
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.graphicsLayer { rotationZ = turn }) { Icon(icon, if (on) c.text else c.textMuted.copy(alpha = 0.35f), 22.dp) }
        }
    }
    @Composable
    fun group(title: Int, buttons: @Composable () -> Unit) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Label(stringResource(title), Typography.small, c.textMuted, maxLines = 1, modifier = Modifier.padding(end = 4.dp))
        buttons()
    }
    val move = @Composable {
        group(R.string.dashboard_nudge_move) {
            button(Nudge.LEFT, Icons.chevron, 180f, R.string.dashboard_nudge_left)
            button(Nudge.UP, Icons.chevron, -90f, R.string.dashboard_nudge_up)
            button(Nudge.DOWN, Icons.chevron, 90f, R.string.dashboard_nudge_down)
            button(Nudge.RIGHT, Icons.chevron, 0f, R.string.dashboard_nudge_right)
        }
    }
    val size = @Composable {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            group(R.string.dashboard_nudge_width) {
                button(Nudge.NARROWER, Icons.minus, 0f, R.string.dashboard_nudge_narrower)
                button(Nudge.WIDER, Icons.plus, 0f, R.string.dashboard_nudge_wider)
            }
            group(R.string.dashboard_nudge_height) {
                button(Nudge.SHORTER, Icons.minus, 0f, R.string.dashboard_nudge_shorter)
                button(Nudge.TALLER, Icons.plus, 0f, R.string.dashboard_nudge_taller)
            }
        }
    }
    val shape = RoundedCornerShape(Radius.card)
    val box = modifier.padding(8.dp).clip(shape).background(c.surface).border(1.dp, c.line, shape)
        // Un toque entre los botones no suelta ni elige lo de abajo.
        .pointerInput(Unit) { detectTapGestures {} }
        .padding(horizontal = 14.dp, vertical = 8.dp)
    if (wide) Row(box, horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) { move(); size() }
    else Column(box, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) { move(); size() }
}

/**
 * Dónde cae [p] si se suelta con el dedo movido [d] (en px; celdas de [cwPx] × [chPx]): movida a la celda más
 * cercana o, con [resizing], con la esquina en la más cercana, acotada a su mínimo y a la orilla de [c].
 */
internal fun dragTarget(p: Tile, resizing: Boolean, d: Offset, cwPx: Float, chPx: Float, limits: (String) -> SizeLimits, c: Grid): Tile =
    if (resizing) {
        val (width, height) = limits(p.type).clamp(
            ((p.width * cwPx + d.x) / cwPx).roundToInt(),
            ((p.height * chPx + d.y) / chPx).roundToInt(),
            c.columns - p.col,
            c.rows - p.row,
        )
        p.copy(width = width, height = height)
    } else {
        p.copy(col = p.col + (d.x / cwPx).roundToInt(), row = p.row + (d.y / chPx).roundToInt())
    }

/**
 * Detecta "dejar presionado" sin quitarle los toques normales a los botones de
 * la pieza: escucha antes que ellos (pase Initial) y solo consume si se cumplió
 * el tiempo, para que el botón no reciba también un toque.
 */
fun Modifier.longPress(onLongPress: () -> Unit) = pointerInput(Unit) {
    val timeout = viewConfiguration.longPressTimeoutMillis
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        // Termina antes del tiempo si se suelta, si se arrastra o si entra otro dedo:
        // así una pieza puede usar el arrastre (el auto gira con el dedo sin entrar a edición).
        val ended = withTimeoutOrNull(timeout) {
            while (true) {
                val ev = awaitPointerEvent(PointerEventPass.Initial)
                val change = ev.changes.firstOrNull { it.id == down.id }
                if (change == null || !change.pressed || ev.changes.size > 1) break
                if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop) break
            }
            true
        }
        if (ended == null) {
            onLongPress()
            // Se tragan los eventos hasta que se levante el dedo.
            while (true) {
                val ev = awaitPointerEvent(PointerEventPass.Initial)
                ev.changes.forEach { it.consume() }
                if (ev.changes.all { !it.pressed }) break
            }
        }
    }
}
