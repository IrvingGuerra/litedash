package com.irvingguerra.litedash.feature.dashboard

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * El acomodo actual y sus cambios; cada cambio se guarda para esta cuadrícula y esta página. Con varias páginas, solo
 * la que se ve está en [tiles]; la primera es el inicio de siempre (sus acomodos son los de antes de las páginas).
 */
class DashboardState(private val store: DashboardStore) {
    var grid by mutableStateOf<Grid?>(null)
        private set
    var tiles by mutableStateOf(emptyList<Tile>())
        private set

    /** La página que se ve (0 = la primera) y cuántas hay. */
    var page by mutableIntStateOf(0)
        private set
    var pageCount by mutableIntStateOf(store.pages)
        private set

    /** El fondo de cada página. */
    var backgrounds by mutableStateOf(List(pageCount) { store.background(it) })
        private set

    /** El fondo de la página que se ve. */
    val background: PageBackground get() = backgrounds.getOrElse(page) { PageBackground.WALLPAPER }

    /** La imagen propia de cada página (su llave; null = la de todas las páginas). */
    var images by mutableStateOf(List(pageCount) { store.image(it) })
        private set

    /** La imagen propia de la página que se ve. */
    val image: String? get() = images.getOrNull(page)

    /** Le pone a la página [p] su imagen propia [key] (null = la de todas). */
    fun setImage(p: Int, key: String?) {
        if (p !in 0 until pageCount) return
        store.setImage(p, key)
        images = List(pageCount) { store.image(it) }
    }

    /** Lo de las otras páginas en esta cuadrícula, como quedó la última vez que se vio (volver a ellas no lee el disco). */
    private val pageTiles = HashMap<Int, List<Tile>>()

    /**
     * Los tipos que no se ven (de un módulo apagado; lo pone la app). Sus piezas se guardan pero
     * no apartan su lugar: se pueden acomodar otras encima, y entonces se van. Si nada las tapa,
     * vuelven al prender el módulo. Las plantillas no los ponen.
     */
    var hidden: (String) -> Boolean = { false }

    /**
     * Avisa cada vez que cambian los acomodos guardados (lo pone la app): con eso se sueltan los números de los widgets
     * de otras apps que ya nadie usa.
     */
    var onLayoutsChanged: () -> Unit = {}

    /** El tamaño mínimo de cada tipo (lo pone la app): para llevar un acomodo a otra cuadrícula. */
    var limits: (String) -> SizeLimits = { SizeLimits(1, 1) }

    /** Las piezas que se ven y se acomodan. */
    val shown: List<Tile> get() = tiles.filterNot { hidden(it.type) }

    /** La pieza con ese id (de esta página), o null. */
    fun tile(id: String): Tile? = tiles.firstOrNull { it.id == id }

    /** La pantalla (o la escala) cambió: carga el acomodo de ese tamaño o una plantilla. */
    fun use(c: Grid) {
        val refit = refit?.takeIf { it.waits(System.nanoTime()) }
        this.refit = refit
        if (c != grid) {
            grid = c
            pageTiles.clear()
            this.refit = null
            // Un Diseño que mueve la barra se acomodó en la cuadrícula de antes: en la nueva va su acomodo propio, no el
            // de antes estirado ni uno guardado hace meses.
            if (refit != null && refit.page == page) change(fromTemplate(c, refit.template)) else tiles = load(c, page)
        }
    }

    private var refit: Refit? = null

    /**
     * Las piezas de todas las páginas en esta cuadrícula (las otras, como quedaron o leídas una vez): para lo que vale para
     * todo el inicio, como no soltar la foto o la cámara de un widget que solo está en otra página.
     */
    val allTiles: List<Tile>
        get() {
            val c = grid ?: return tiles
            return (0 until pageCount).flatMap { p -> if (p == page) tiles else pageTiles.getOrPut(p) { load(c, p) } }
        }

    /** Cambia los datos de las piezas de todas las páginas: [update] da los nuevos de una (null = igual). */
    fun changeDataEverywhere(update: (Tile) -> String?) {
        val c = grid ?: return
        changeData(tiles.mapNotNull { t -> update(t)?.let { t.id to it } }.toMap())
        for (p in 0 until pageCount) {
            if (p == page) continue
            val before = pageTiles.getOrPut(p) { load(c, p) }
            val after = before.mapData(update)
            if (after != before) {
                pageTiles[p] = after
                store.save(c, after, p)
            }
        }
    }

    /**
     * La página que se ve si cumple [test] (con su fondo y lo que está a la vista) o, si no, la primera que sí; null =
     * ninguna.
     */
    fun pageWhere(test: (PageBackground, List<Tile>) -> Boolean): Int? {
        if (test(background, shown)) return page
        val c = grid ?: return null
        return (0 until pageCount).firstOrNull { p ->
            p != page && test(backgrounds.getOrElse(p) { PageBackground.WALLPAPER }, pageTiles.getOrPut(p) { load(c, p) }.filterNot { hidden(it.type) })
        }
    }

    /** Pasa a la página [p] (se queda donde está si no existe). */
    fun goTo(p: Int) {
        if (p == page || p !in 0 until pageCount) return
        pageTiles[page] = tiles
        page = p
        tiles = grid?.let { pageTiles[p] ?: load(it, p) }.orEmpty()
    }

    /** Agrega una página vacía al final y pasa a ella; false si ya hay [MAX_PAGES]. */
    fun addPage(): Boolean {
        if (pageCount >= MAX_PAGES) return false
        store.pages = pageCount + 1
        pageCount = store.pages
        backgrounds = List(pageCount) { store.background(it) }
        images = List(pageCount) { store.image(it) }
        goTo(pageCount - 1)
        return true
    }

    /**
     * Pasa el widget [id] de la página que se ve a [target], al primer hueco donde quepa (de su tamaño o del mínimo), y va
     * a esa página. false si no cabe (nada cambia). Los escondidos de allá que tape se van, como al acomodar.
     */
    fun moveToPage(id: String, target: Int): Boolean {
        val c = grid ?: return false
        if (target == page || target !in 0 until pageCount) return false
        val tile = tile(id) ?: return false
        val there = pageTiles[target] ?: load(c, target)
        val placed = placedIn(tile, there, c, limits(tile.type), hidden) ?: return false
        // Primero allá: un widget de otra app nunca queda sin página (su número se soltaría).
        store.save(c, placed, target)
        pageTiles[target] = placed
        change(tiles.filterNot { it.id == id })
        goTo(target)
        return true
    }

    /** Agrega una página y pasa ahí el widget [id]; false si ya hay [MAX_PAGES]. */
    fun moveToNewPage(id: String): Boolean {
        val from = page
        if (tile(id) == null || !addPage()) return false
        goTo(from)
        return moveToPage(id, pageCount - 1)
    }

    /** Las páginas quitadas desde que abrió la app, en orden, con el número que tenían. */
    private val removed = ArrayList<Int>()

    /** Cuántas páginas se han quitado: se anota antes de algo tardado para saber después dónde quedó la suya ([pageNow]). */
    val removals: Int get() = removed.size

    /** El número de ahora de la que era la página [p] cuando iban [since] quitadas ([removals]); null si se quitó. */
    fun pageNow(p: Int, since: Int): Int? = pageAfter(p, removed.drop(since))

    /** Quita la página [p] (nunca la única) y queda en la de antes; si era la primera, en la que toma su lugar. */
    fun removePage(p: Int) {
        if (pageCount < 2 || p !in 0 until pageCount) return
        // La primera sin acomodo guardado se llena con la plantilla: la 2, al pasar a ser la primera, se guarda como está
        // (una vacía sigue vacía).
        val c = grid
        if (p == 0 && c != null) store.save(c, pageTiles[1] ?: if (page == 1) tiles else load(c, 1), 1)
        store.removePage(p)
        removed += p
        pageCount = store.pages
        backgrounds = List(pageCount) { store.background(it) }
        images = List(pageCount) { store.image(it) }
        pageTiles.clear()
        page = if (page >= p) (page - 1).coerceAtLeast(0) else page
        tiles = grid?.let { load(it, page) }.orEmpty()
        onLayoutsChanged()
    }

    /** Llantas se prendió o se apagó ([on]): en las páginas de Clásico, Simple y Route su lugar cambia con ella ([withTires]). */
    fun tiresChanged(on: Boolean) {
        val c = grid ?: return
        for (p in 0 until pageCount) {
            val other = when (pageTemplate(p)) {
                Template.DESIGN_CLASSIC, Template.DESIGN_ROUTE -> TileTypes.TRIP
                Template.DESIGN_SIMPLE -> TileTypes.ROAD
                else -> continue
            }
            val before = if (p == page) tiles else pageTiles.getOrPut(p) { load(c, p) }
            val after = before.withTires(on, other)
            if (after == before) continue
            if (p == page) change(after) else {
                pageTiles[p] = after
                store.save(c, after, p)
            }
        }
    }

    fun setBackground(p: Int, b: PageBackground) {
        store.setBackground(p, b)
        backgrounds = List(pageCount) { store.background(it) }
    }

    /**
     * El acomodo de [c]. Si una cuadrícula casi igual ([near]: una barra del sistema que aparece o se va)
     * tiene uno guardado más nuevo, ese, ajustado a [c]; si [c] no tiene ninguno, la plantilla. Así el
     * acomodo no "se reinicia" cuando el alto de la pantalla cambia un poco. El de [c] también se revisa
     * (uno dañado o de una versión con otros mínimos). Lo ajustado no se guarda hasta que se mueva algo.
     */
    private fun load(c: Grid, p: Int): List<Tile> =
        savedLayoutFor(c, store.grids(p), { store.read(it, p) }, { store.savedAt(it, p) })?.fittedTo(c)
            // Sin acomodo guardado, la plantilla que se le puso; si no, una página nueva empieza vacía y solo la primera
            // trae la recomendada.
            ?: (pageTemplate(p)?.let { fromTemplate(c, it) } ?: if (p == 0) suggested(c) else emptyList()).withHostWidgetsOf(p, c)

    /**
     * Una cuadrícula sin acomodo (otra escala u orientación) se arma de la plantilla, que nunca trae widgets de otras
     * apps: los de esta página en su acomodo más nuevo se agregan donde quepan (de su tamaño o del mínimo). El que no
     * cabe queda fuera solo aquí: su número lo sigue usando la otra cuadrícula.
     */
    private fun List<Tile>.withHostWidgetsOf(p: Int, c: Grid): List<Tile> {
        val from = store.grids(p).filter { it != c }.maxByOrNull { store.savedAt(it, p) } ?: return this
        val hosts = store.read(from, p).orEmpty().filter { it.type == TileTypes.HOST_WIDGET }
        if (hosts.isEmpty()) return this
        val min = limits(TileTypes.HOST_WIDGET)
        var out = this
        for (h in hosts) {
            val scaled = h.scaledTo(from, c)
            val shownNow = out.filterNot { hidden(it.type) }
            for ((w, ht) in listOf(scaled.width to scaled.height, min.minWidth to min.minHeight)) {
                val spot = shownNow.freeSpot(w, ht, c) ?: continue
                out = out + h.copy(col = spot.first, row = spot.second, width = w, height = ht)
                break
            }
        }
        return out
    }

    /**
     * Los números de widgets de otras apps en uso en lo guardado (sin la página [exceptPage], si se da), más los de
     * [extra] (como el de «Deshacer»).
     */
    fun hostWidgetIdsInUse(extra: List<String> = emptyList(), exceptPage: Int? = null): Set<Int> = store.hostWidgetIdsInUse(extra, exceptPage)

    /** ¿Hay widgets de otras apps guardados en alguna página? */
    fun hasHostWidgets(): Boolean = store.hasHostWidgets()

    /**
     * Corrige los widgets de otras apps guardados ([hostWidgetFixes]; con [fromBackup] todos pasan a pendientes) y vuelve
     * a leer lo que se ve. true si algo cambió.
     */
    fun fixHostWidgets(owned: Set<Int>?, fromBackup: Boolean = false): Boolean {
        val changed = if (fromBackup) store.hostWidgetsToPending() else store.fixHostWidgets(owned)
        if (changed) {
            pageTiles.clear()
            tiles = grid?.let { load(it, page) }.orEmpty()
        }
        return changed
    }

    /** [adaptTo] con las que se ven primero: las de un módulo apagado no le quitan lugar a ninguna. */
    private fun List<Tile>.fittedTo(c: Grid): List<Tile> {
        val (off, on) = partition { hidden(it.type) }
        return (on + off).adaptTo(c, limits)
    }

    /** Para los reportes: la cuadrícula actual y las que tienen acomodo guardado. */
    fun describe(): String =
        "Cuadrícula: ${grid?.key ?: "-"} · guardadas: ${store.grids().sortedBy { it.key }.joinToString { "${it.key}${if (store.savedAt(it) == 0L) "" else "*"}" }.ifEmpty { "ninguna" }}" +
            if (pageCount > 1) " · páginas: $pageCount (en la ${page + 1}; fondos ${backgrounds.joinToString("/") { it.stored }})" else ""

    fun change(newTiles: List<Tile>) {
        val before = tiles
        tiles = newTiles
        val c = grid ?: return
        store.save(c, newTiles, page)
        if (before.none { it.type == TileTypes.HOST_WIDGET }) return
        val changes = hostChanges(before, newTiles)
        if (changes.isEmpty) return
        store.syncHostWidgets(page, c, changes)
        onLayoutsChanged()
    }

    /** Cambia las que se ven ([shown]); las escondidas se quedan si nada quedó encima de ellas. */
    fun changeShown(newShown: List<Tile>) {
        val kept = tiles.filter { h -> hidden(h.type) && newShown.none { it.overlaps(h) } }
        change(newShown + kept)
    }

    /**
     * Pone la plantilla [p] con el auto 3D o la carretera ([hero]) como pieza grande, y el fondo de la página que le
     * toca (mapa solo con la del mapa de fondo). Esa pieza también va en las plantillas de fábrica de otras cuadrículas
     * (otra escala u otra pantalla).
     */
    fun template(p: Template, hero: String = TileTypes.CAR, gridWillChange: Boolean = false) {
        // Si la cuadrícula está por cambiar (el Diseño mueve la barra), la plantilla se vuelve a poner en la nueva.
        refit = if (gridWillChange) Refit(page, p) else null
        // Las de mapa de fondo y las de los Diseños no eligen pieza grande: no cambian la de las otras plantillas.
        if (!p.mapBackground && !p.isDesign) store.saveHero(hero)
        grid?.let { change(p.tiles(it, hero, hidden)) }
        // Las otras cuadrículas de esta página sin acomodo guardado se arman con ella.
        store.setTemplate(page, p)
        // La plantilla decide el fondo de la página: las de mapa de fondo ponen el mapa y cualquier otra lo quita (si no,
        // el mapa de fondo quedaba debajo de widgets que lo tapan, o junto a un widget Mapa).
        val wanted = if (p.mapBackground) PageBackground.MAP else PageBackground.WALLPAPER
        if (background != wanted) setBackground(page, wanted)
    }

    /** La plantilla que se puso en la página que se ve (null = ninguna: la de fábrica). */
    val pageTemplate: Template? get() = store.template(page)

    /** La página que se ve tal como está ([restore] la regresa así): su acomodo en esta cuadrícula, su fondo y su plantilla. */
    fun snapshot(): PageSnapshot? = grid?.let { PageSnapshot(page, it, formatLayout(tiles), background, store.template(page), image) }

    /**
     * El acomodo guardado [s] (el de un Diseño tuyo) como queda en la cuadrícula de ahora: en la misma, tal cual; en una
     * de la misma orientación, estirado en proporción; en la otra orientación (se guardó acostada y ahora va de pie),
     * el de su plantilla si tenía (estirar ahí deja widgets aplastados). Siempre ajustado con [adaptTo].
     */
    fun fitted(s: PageSnapshot): List<Tile> {
        val c = grid ?: return emptyList()
        val template = s.template?.over(s.background)?.takeIf { c.vertical != s.grid.vertical }
        val placed = when {
            template != null -> fromTemplate(c, template)
            c == s.grid -> parseLayout(s.layout)
            else -> parseLayout(s.layout).map { it.scaledTo(s.grid, c) }
        }
        return placed.fittedTo(c)
    }

    /** Pone en la página que se ve el acomodo guardado [s] ([fitted]), con su fondo y su plantilla. */
    fun place(s: PageSnapshot) {
        if (grid == null) return
        refit = null
        change(fitted(s))
        store.setTemplate(page, s.template)
        if (background != s.background) setBackground(page, s.background)
    }

    /** Regresa la página de [s] como estaba (su acomodo en esa cuadrícula, su fondo y su plantilla). */
    fun restore(s: PageSnapshot) {
        if (s.page !in 0 until pageCount) return
        refit = null
        val restored = parseLayout(s.layout)
        store.save(s.grid, restored, s.page)
        store.setTemplate(s.page, s.template)
        setBackground(s.page, s.background)
        setImage(s.page, s.image)
        pageTiles.remove(s.page)
        val c = grid
        if (s.page == page && c != null) tiles = if (c == s.grid) restored else load(c, page)
        onLayoutsChanged()
    }

    /**
     * ¿La página [page] sigue con [layout] en [c] (nadie la movió desde entonces)? Solo cuenta dónde está cada widget (id,
     * tipo, lugar y tamaño): cambiar una opción de un widget no. Se calcula una vez por texto.
     */
    fun unchanged(page: Int, c: Grid, layout: String): Boolean {
        val now = store.layoutText(c, page) ?: return false
        if (now == layout) return true
        lastCompare?.let { (a, b, same) -> if (a == now && b == layout) return same }
        return samePlaces(parseLayout(now), parseLayout(layout)).also { lastCompare = Triple(now, layout, it) }
    }

    private var lastCompare: Triple<String, String, Boolean>? = null

    /** La plantilla [t] en [c], con la pieza grande que se eligió la última vez (los Diseños siempre con el auto). */
    private fun pageTemplate(p: Int): Template? = store.template(p)?.over(store.background(p))

    /**
     * Hasta la 1.15.30, Ruta era el mapa de fondo con widgets encima. Las páginas que se quedaron así en otra cuadrícula se
     * arman con la plantilla del mapa de fondo: con la de ahora habría un mapa encima de otro.
     */
    private fun Template.over(b: PageBackground) =
        if (this == Template.DESIGN_ROUTE && b == PageBackground.MAP) Template.MAP_BACKGROUND else this

    private fun fromTemplate(c: Grid, t: Template): List<Tile> {
        val (hero, data) = if (t.isDesign) TileTypes.CAR to "" else store.hero()
        return t.tiles(c, hero, hidden).map { if (it.type == hero && data.isNotEmpty()) it.copy(data = data) else it }
    }

    /** La plantilla recomendada para [c], con la pieza grande que se eligió la última vez. */
    private fun suggested(c: Grid): List<Tile> = fromTemplate(c, c.coarse.suggestedTemplate())

    /**
     * Agrega una pieza del [size] pedido en el primer hueco; si no cabe, prueba
     * con su tamaño mínimo. Devuelve false si ya no hay lugar.
     */
    fun add(type: String, size: Pair<Int, Int>, limits: SizeLimits, data: String = "", plain: Boolean = false): Boolean {
        val c = grid ?: return false
        for ((width, height) in listOf(size, limits.minWidth to limits.minHeight)) {
            val spot = shown.freeSpot(width, height, c) ?: continue
            val id = "$type-${System.currentTimeMillis().toString(36)}"
            changeShown(shown + Tile(id, type, spot.first, spot.second, width, height, data, plain))
            return true
        }
        return false
    }

    /** Cambia los datos de una pieza. */
    fun setData(id: String, data: String) = changeData(mapOf(id to data))

    /** Cambia una pieza por [tile] (mismo id), en su lugar. */
    fun replace(tile: Tile) {
        val after = tiles.map { if (it.id == tile.id) tile else it }
        if (after != tiles) change(after)
    }

    /** Cambia los datos de varias piezas ([updates]: id → datos) con una sola escritura (ninguna si nada cambia). */
    fun changeData(updates: Map<String, String>) {
        if (updates.isEmpty()) return
        val after = tiles.map { t -> updates[t.id]?.let { t.copy(data = it) } ?: t }
        if (after != tiles) change(after)
    }
}

/**
 * [there] (lo de otra página) con [tile] en su primer hueco libre: de su tamaño o, si no cabe, del mínimo ([limits]).
 * null si no cabe. Los escondidos ([hidden]) no apartan lugar y los que tape se van; si allá ya hay uno con su id
 * (los de las plantillas se repiten entre páginas), toma uno nuevo.
 */
internal fun placedIn(tile: Tile, there: List<Tile>, c: Grid, limits: SizeLimits, hidden: (String) -> Boolean): List<Tile>? {
    val (off, shown) = there.partition { hidden(it.type) }
    // Primero un hueco que no tape a nadie (tampoco a los escondidos, que el usuario no ve); solo si no hay, sobre ellos.
    val tries = listOf(there, shown).flatMap { busy -> listOf(tile.width to tile.height, limits.minWidth to limits.minHeight).map { busy to it } }
    for ((busy, size) in tries) {
        val (w, h) = size
        val (col, row) = busy.freeSpot(w, h, c) ?: continue
        val id = if (there.none { it.id == tile.id }) tile.id else generateSequence(1) { it + 1 }.map { "${tile.type}-m$it" }.first { id -> there.none { it.id == id } }
        val moved = tile.copy(id = id, col = col, row = row, width = w, height = h)
        return shown + moved + off.filterNot { it.overlaps(moved) }
    }
    return null
}

/** Dónde queda la página [p] tras quitar las de [removed], en orden; null si fue una de ellas. */
internal fun pageAfter(p: Int, removed: List<Int>): Int? =
    removed.fold(p as Int?) { at, r -> if (at == null || at == r) null else if (r < at) at - 1 else at }

/**
 * La plantilla de un Diseño que mueve la barra, en espera de la cuadrícula nueva de su [page]. El plazo corre desde la
 * primera vez que el inicio se mide: con un panel abierto (Diseño puesto desde el celular) el inicio no se ve.
 */
internal class Refit(val page: Int, val template: Template) {
    private var from: Long? = null

    /** ¿Sigue en espera en el instante [now] (ns)? */
    fun waits(now: Long): Boolean = now - (from ?: now.also { from = it }) < REFIT_NS
}

/** Cuánto se espera el cambio de cuadrícula tras poner una plantilla que mueve la barra. */
private const val REFIT_NS = 3_000_000_000L

/** ¿Los mismos widgets en los mismos lugares y tamaños (sin mirar sus datos ni si van sin tarjeta)? */
internal fun samePlaces(a: List<Tile>, b: List<Tile>): Boolean =
    a.size == b.size && a.zip(b).all { (x, y) -> x.id == y.id && x.type == y.type && x.col == y.col && x.row == y.row && x.width == y.width && x.height == y.height }

/**
 * Una página como estaba ([DashboardState.snapshot]): su número, la cuadrícula, su acomodo ahí (el texto que guarda
 * [DashboardStore]), su fondo, su plantilla y su imagen propia ([image]: la llave; null = la de todas las páginas).
 */
data class PageSnapshot(val page: Int, val grid: Grid, val layout: String, val background: PageBackground, val template: Template?, val image: String? = null) {
    companion object {
        /** La cuadrícula de su clave ("20x10"); null si no lo es. */
        fun grid(key: String): Grid? = parseGrid(key)
    }
}

/**
 * El acomodo guardado que toca a [c] (aún sin ajustar con [adaptTo]), de las cuadrículas [grids] con acomodo, que se
 * leen con [read] y cuya hora da [savedAt] (0 = de antes de la 1.4.100): el de una cercana ([near]) si es más nuevo
 * que el de [c] (o [c] no tiene), estirado hacia donde [c] tiene más lugar; si no, el de [c]; null = ninguno.
 */
internal fun savedLayoutFor(c: Grid, grids: List<Grid>, read: (Grid) -> List<Tile>?, savedAt: (Grid) -> Long): List<Tile>? {
    val exact = read(c)
    val newer = grids.filter { it != c && it.near(c) }.maxByOrNull(savedAt)
        ?.takeIf { exact == null || savedAt(it) > savedAt(c) }
    val adapted = newer?.let { from ->
        read(from)?.let { saved ->
            // Hacia donde hay más lugar se estira en proporción (sin hueco en la orilla); hacia donde hay
            // menos, no se encoge (bajaría piezas de su mínimo): ahí [adaptTo] recorta o recorre como siempre.
            val grown = Grid(maxOf(from.columns, c.columns), maxOf(from.rows, c.rows))
            saved.map { it.scaledTo(from, grown) }
        }
    }
    return adapted ?: exact
}
