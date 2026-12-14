package com.irvingguerra.litedash.feature.dashboard

/**
 * Lo que guarda un widget de otra app ([TileTypes.HOST_WIDGET]) en su `data` y quién usa cada número (docs internos:
 * PLAN_1.12 §4.2–4.4). `w=` es el número que dio Android (vale solo en esta pantalla y mientras no se suelte), `p=` su
 * proveedor (`paquete/clase`) y `h=` el número que tenía al guardarse en un Diseño tuyo (solo una pista: no cuenta como
 * en uso). Sin `w=` es un **lugar pendiente**: se dibuja «Toca para poner…» y un toque le da número.
 */
object HostWidgetData {
    fun id(data: String): Int? = field(data, "w")?.toIntOrNull()
    fun provider(data: String): String? = field(data, "p")
    fun hint(data: String): Int? = field(data, "h")?.toIntOrNull()

    fun of(id: Int, provider: String) = "w=$id;p=$provider"

    /** Lugar pendiente del mismo proveedor (sin número ni pista). */
    fun pending(data: String): String = provider(data)?.let { "p=$it" } ?: ""

    /** Como se guarda en un Diseño tuyo: pendiente, con su número de ahora como pista. */
    fun forDesign(data: String): String {
        val p = provider(data) ?: return ""
        return id(data)?.let { "p=$p;h=$it" } ?: "p=$p"
    }

    /** De un Diseño tuyo a la página: con [id] si se puede volver a usar su número; si no, pendiente. */
    fun fromDesign(data: String, id: Int?): String {
        val p = provider(data) ?: return ""
        return if (id != null) of(id, p) else "p=$p"
    }

    private fun field(data: String, key: String) =
        data.split(';').firstOrNull { it.startsWith("$key=") }?.substringAfter('=')?.takeIf { it.isNotEmpty() }
}

/** Las celdas de un widget de otra app en el inicio: con las que se pone y las menos a las que se deja achicar. */
class HostWidgetCells(val width: Int, val height: Int, val minWidth: Int, val minHeight: Int) {
    val limits get() = SizeLimits(minWidth, minHeight)
}

/** Celda de un launcher normal en dp (para `targetCellWidth/Height`, que vienen en esas celdas). */
private const val LAUNCHER_CELL_DP = 74
private const val LAUNCHER_CELL_GAP_DP = 30

/**
 * Cuántas de nuestras celdas pide un widget (PLAN_1.12 §4.5 y §10.12), todo en dp: lo que ocupa en un launcher normal
 * (su mínimo, o sus celdas destino si son más) entre nuestra celda, con [gap] de aire por lado y al menos [minCells].
 * Respeta su máximo y no pasa de la cuadrícula [grid]; si ni su mínimo cabe, null. Un 0 en destino, máximo o
 * `minResize` = no lo declara ([minResizeWidth]/[minResizeHeight] en 0 también si no se deja achicar de ese lado).
 */
fun hostWidgetCells(
    minWidth: Float, minHeight: Float,
    targetCellsW: Int, targetCellsH: Int,
    maxWidth: Float, maxHeight: Float,
    minResizeWidth: Float, minResizeHeight: Float,
    cellWidth: Float, cellHeight: Float,
    grid: Grid?, gap: Int, minCells: Int,
): HostWidgetCells? {
    var w = minWidth
    var h = minHeight
    val tw = targetCellsW * LAUNCHER_CELL_DP - LAUNCHER_CELL_GAP_DP
    val th = targetCellsH * LAUNCHER_CELL_DP - LAUNCHER_CELL_GAP_DP
    if (targetCellsW > 0 && tw >= w) w = tw.toFloat()
    if (targetCellsH > 0 && th >= h) h = th.toFloat()
    if (maxWidth > 0) w = minOf(w, maxWidth)
    if (maxHeight > 0) h = minOf(h, maxHeight)
    // Lo menos: su «minResize» si se deja achicar de ese lado y es menor que lo normal.
    val minW = minResizeWidth.takeIf { it > 0 && it < w } ?: w
    val minH = minResizeHeight.takeIf { it > 0 && it < h } ?: h
    fun cells(dp: Float, cellDp: Float) = kotlin.math.ceil((dp + 2 * gap) / cellDp).toInt().coerceAtLeast(minCells)
    val leastW = cells(minW, cellWidth)
    val leastH = cells(minH, cellHeight)
    if (grid != null && (leastW > grid.columns || leastH > grid.rows)) return null
    val maxW = grid?.columns ?: Int.MAX_VALUE
    val maxH = grid?.rows ?: Int.MAX_VALUE
    return HostWidgetCells(
        cells(w, cellWidth).coerceIn(leastW, maxOf(leastW, maxW)),
        cells(h, cellHeight).coerceIn(leastH, maxOf(leastH, maxH)),
        leastW,
        leastH,
    )
}

/**
 * Cuánto esperar para volver a pedirle a Android un widget que no dio su información (al encender la pantalla, o con
 * su app aún sin cargar), tras [attempt] intentos; null = ya no: luego solo con un aviso de Android o al volver a la vista.
 */
fun hostWidgetRetryMs(attempt: Int): Long? = HOST_WIDGET_RETRY_MS.getOrNull(attempt)

private val HOST_WIDGET_RETRY_MS = longArrayOf(3_000, 10_000, 30_000, 60_000, 120_000, 300_000)

/** Los números de los widgets de otras apps de un acomodo (texto de [formatLayout]). */
fun hostWidgetIds(layout: String): List<Int> =
    parseLayout(layout).filter { it.type == TileTypes.HOST_WIDGET }.mapNotNull { HostWidgetData.id(it.data) }

/** [layout] con los datos de cada widget de otra app cambiados por [change]. */
fun mapHostWidgets(layout: String, change: (String) -> String): String {
    val before = parseLayout(layout)
    val after = before.map { if (it.type == TileTypes.HOST_WIDGET) it.copy(data = change(it.data)) else it }
    return if (after == before) layout else formatLayout(after)
}

/** Los números de las piezas. */
internal fun List<Tile>.hostIds(): List<Int> = filter { it.type == TileTypes.HOST_WIDGET }.mapNotNull { HostWidgetData.id(it.data) }

/** La página de una llave de acomodo (null si no lo es). */
internal fun pageOfKey(key: String): Int? = when {
    key.startsWith(LAYOUT_KEY_PREFIX) -> 0
    key.startsWith(PAGE_LAYOUT_PREFIX) -> key.removePrefix(PAGE_LAYOUT_PREFIX).substringBefore('_').toIntOrNull()
    else -> null
}

/**
 * Los números en uso: los de todos los acomodos guardados ([all]: toda cuadrícula y página) y los de [extra] (otros
 * acomodos que aún pueden volver, como el de «Deshacer»). Un número fuera de aquí ya no lo ve nadie y se puede soltar.
 */
fun hostWidgetIdsInUse(all: Map<String, *>, extra: List<String> = emptyList(), exceptPage: Int? = null): Set<Int> {
    val out = HashSet<Int>()
    for ((key, value) in all) {
        val page = pageOfKey(key) ?: continue
        if (page != exceptPage && value is String) out += hostWidgetIds(value)
    }
    for (text in extra) out += hostWidgetIds(text)
    return out
}

/**
 * Lo que hay que corregir en los acomodos guardados ([all]): llave → texto nuevo, solo los que cambian.
 * - Un número que no es nuestro ([owned]: los que nos dio Android y no hemos soltado) pasa a lugar pendiente: vino de un
 *   respaldo de otra pantalla, o se soltó y volvió con un acomodo viejo. Nunca se mira si Android dice «no sé de ese
 *   widget» (pasa un rato al encender o al actualizarse su app): eso es pasajero.
 * - Nunca el mismo número en dos lugares: se queda en la primera página donde está (en todas sus cuadrículas, que son
 *   el mismo lugar visto en otra pantalla) y en las demás páginas, o repetido en un mismo acomodo, pasa a pendiente.
 * Si [owned] es null no se revisa de quién es (solo lo repetido).
 */
fun hostWidgetFixes(all: Map<String, *>, owned: Set<Int>?): Map<String, String> {
    val layouts = all.entries.mapNotNull { (key, value) -> pageOfKey(key)?.let { p -> (value as? String)?.let { Triple(key, p, it) } } }
    // La página de cada número: la primera donde aparece.
    val home = HashMap<Int, Int>()
    for ((_, page, text) in layouts) for (id in hostWidgetIds(text)) home[id] = minOf(home[id] ?: page, page)
    val out = LinkedHashMap<String, String>()
    for ((key, page, text) in layouts) {
        val before = parseLayout(text)
        if (before.none { it.type == TileTypes.HOST_WIDGET }) continue
        val seen = HashSet<Int>()
        val after = before.map { t ->
            val id = HostWidgetData.id(t.data)
            val keep = t.type != TileTypes.HOST_WIDGET || id == null ||
                (owned == null || id in owned) && home[id] == page && seen.add(id)
            if (keep) t else t.copy(data = HostWidgetData.pending(t.data))
        }
        if (after != before) out[key] = formatLayout(after)
    }
    return out
}

/** Lo que cambió en los widgets de otras apps de una cuadrícula, para hacer lo mismo en las demás de la página. */
internal data class HostChanges(
    /** Números quitados. */
    val gone: Set<Int> = emptySet(),
    /** Número viejo → datos nuevos (se cambió el widget de la pieza). */
    val moved: Map<Int, String> = emptyMap(),
    /** Pieza pendiente → datos con su número (se puso el widget en un lugar pendiente). */
    val filled: Map<String, String> = emptyMap(),
) {
    val isEmpty get() = gone.isEmpty() && moved.isEmpty() && filled.isEmpty()
}

/**
 * Las piezas de otra cuadrícula de la misma página ([text]) tras un cambio en la que se ve: los números que se quitaron
 * se van también de ahí (si no, siguen vivos y su app los actualiza sin que nadie los vea), los que cambiaron de widget
 * cambian igual y el lugar pendiente que recibió su número (la misma pieza) lo recibe también. null = nada cambia.
 */
internal fun syncedHostWidgets(text: String, changes: HostChanges): String? {
    val (gone, moved, filled) = changes
    val before = parseLayout(text)
    val after = before.mapNotNull { t ->
        if (t.type != TileTypes.HOST_WIDGET) return@mapNotNull t
        val id = HostWidgetData.id(t.data) ?: return@mapNotNull filled[t.id]?.let { t.copy(data = it) } ?: t
        when {
            id in gone -> null
            id in moved -> t.copy(data = moved.getValue(id))
            else -> t
        }
    }
    return if (after != before) formatLayout(after) else null
}

/** Lo que cambió entre [before] y [after] (la misma página y cuadrícula). */
internal fun hostChanges(before: List<Tile>, after: List<Tile>): HostChanges {
    val moved = HashMap<Int, String>()
    val filled = HashMap<String, String>()
    for (b in before) {
        if (b.type != TileTypes.HOST_WIDGET) continue
        val a = after.firstOrNull { it.id == b.id && it.type == TileTypes.HOST_WIDGET } ?: continue
        val old = HostWidgetData.id(b.data)
        val new = HostWidgetData.id(a.data)
        when {
            old == null && new != null -> filled[b.id] = a.data
            old != null && new != old -> moved[old] = a.data
        }
    }
    val now = after.hostIds().toSet()
    val gone = before.hostIds().filter { it !in now && it !in moved }.toSet()
    return HostChanges(gone, moved, filled)
}
