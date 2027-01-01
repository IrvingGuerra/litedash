package com.irvingguerra.litedash

import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityOptions
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.util.SizeF
import android.view.Gravity
import android.view.View
import android.widget.TextView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.core.graphics.createBitmap
import com.irvingguerra.litedash.feature.dashboard.Grid
import com.irvingguerra.litedash.feature.dashboard.HostWidgetCells
import com.irvingguerra.litedash.feature.dashboard.HostWidgetData
import com.irvingguerra.litedash.feature.dashboard.TileTypes
import com.irvingguerra.litedash.feature.dashboard.hostWidgetCells
import com.irvingguerra.litedash.feature.dashboard.hostWidgetRetryMs
import com.irvingguerra.litedash.feature.dashboard.mapHostWidgets
import java.util.concurrent.Executors

/**
 * Los widgets de Android de otras apps en el inicio (docs internos: PLAN_1.12). Un solo anfitrión para todo el proceso
 * (puede haber dos ventanas de LiteDash), perezoso: no existe hasta que hay un widget puesto o se abre la lista.
 * Cada widget guarda en su `data` el número que le dio Android (`w=`) y su proveedor (`p=`).
 */
@SuppressLint("StaticFieldLeak")
object HostWidgets {
    /** El número de nuestro anfitrión ante Android: no cambia nunca (los widgets puestos cuelgan de él). */
    private const val HOST_ID = 0x11D
    /** El código con el que regresa la pantalla de configuración de un widget (a [MainActivity.onActivityResult]). */
    const val REQUEST_CONFIGURE = 0x11D1
    /** El de «Ajustes del widget» de uno ya puesto: al regresar no se pone ni se suelta nada. */
    const val REQUEST_RECONFIGURE = 0x11D2
    const val PREFS = "host_widgets"
    const val KEY_READY = "ready"
    private const val KEY_PENDING_ID = "pending_id"
    private const val KEY_PENDING_PROVIDER = "pending_provider"
    private const val KEY_PENDING_TILE = "pending_tile"
    private const val KEY_PENDING_CELL_W = "pending_cell_w"
    private const val KEY_PENDING_CELL_H = "pending_cell_h"
    private const val KEY_PENDING_W = "pending_w"
    private const val KEY_PENDING_H = "pending_h"
    private const val KEY_PENDING_AT = "pending_at"
    /** Lo «a medio poner» que nunca regresó (el usuario se fue a otra cosa): se suelta tras este rato. */
    private const val PENDING_STALE_MS = 30 * 60_000L
    /** Los números que nos dio Android y no hemos soltado (Android 6–7 no sabe decirlos; en 8+ se juntan con los suyos). */
    private const val KEY_OWNED = "owned"
    private const val TAG = "HostWidgets"
    /** Lo que contestó Android la última vez que se pidió poner un widget sin preguntar (para el reporte). */
    private const val KEY_ALLOWED = "allowed"

    /** El aire que deja cada widget del inicio por lado (Dashboard GAP). */
    private const val GAP_DP = 6
    val GAP = GAP_DP.dp
    const val MIN_CELLS = 2
    /** Cuántos widgets de otras apps caben en el inicio (memoria de las pantallas chicas, LD_A6). */
    const val MAX = 6
    /** Cuánto se espera tras un cambio del acomodo para soltar los números que ya nadie usa. */
    private const val SWEEP_DELAY_MS = 1500L

    // Solo el contexto de la app (vive lo mismo que el proceso), nunca una actividad.
    private lateinit var app: Context
    private var deps: Dependencies? = null
    private val main = Handler(Looper.getMainLooper())
    private val sweeper = Executors.newSingleThreadExecutor()
    /** Para pedir y soltar números: el barrido corre en otro hilo. */
    private val lock = Any()
    private var host: Host? = null
    private val views = HashMap<Int, HostWidgetView>()
    private var visible = false
    private var listening = false
    /** El tema con el que se crearon las vistas: al cambiar, se vuelven a crear. */
    private var viewsDark: Boolean? = null
    /** El idioma de LiteDash con que se hicieron las vistas (el widget y su aviso de error lo siguen). */
    private var viewsLocale: String? = null

    /** Sube cuando las vistas guardadas ya no sirven (tema, letra, una app que cambió): los widgets se vuelven a colgar. */
    val version = mutableIntStateOf(0)
    /** Un aviso para la lista de widgets (texto de R.string), o null. */
    var notice by mutableStateOf<Int?>(null)
    /** Sube cada vez que se pone un widget: la lista se cierra. */
    var placed by mutableIntStateOf(0)
        private set
    /** El permiso que hay que pedir con el diálogo de Android (lo lanza Home y regresa a [bound]). */
    var bindRequest by mutableStateOf<Intent?>(null)
    /**
     * Los widgets que enseña ahora la vista previa de Opciones: la vista es una sola, así que mientras ella la tenga el
     * inicio no la reclama, y al cerrarse la vuelve a tomar.
     */
    val previewing = mutableStateListOf<Int>()
    /** El último widget que se intentó poner (para «Reintentar» tras negar el permiso): proveedor y pieza. */
    var lastTry by mutableStateOf<Pair<ComponentName, String?>?>(null)
        private set

    /** El último error de un widget o del anfitrión en esta sesión (para el reporte). */
    @Volatile
    private var lastError: String? = null

    /** Sin pisar el detalle que ya dejó [warn] para el mismo widget. */
    fun noteError(where: String) {
        if (lastError?.startsWith(where) != true) lastError = where
    }

    fun warn(where: String, e: Throwable) {
        Log.w(TAG, where, e)
        lastError = "$where: ${e.javaClass.simpleName}"
    }

    fun init(context: Context) {
        app = context.applicationContext
    }

    /** Sube cuando se instala, actualiza o quita una app: los lugares sin app vuelven a mirar si ya está. */
    val packages = mutableIntStateOf(0)
    private var packageReceiver: android.content.BroadcastReceiver? = null

    /**
     * Desde el primer widget de otra app en el inicio (nunca antes) hasta que ya no queda ninguno ([unwatchPackages]):
     * avisos de apps instaladas, actualizadas, quitadas o que prenden o apagan una parte suya. Sin vistas el anfitrión no escucha y Android no avisaría que
     * volvió la app de un lugar pendiente.
     */
    fun watchPackages() {
        if (packageReceiver != null) return
        val filter = android.content.IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            // Una app que prende o apaga una parte suya (algunas activan su widget hasta abrirlas): la lista lo ve sin reiniciar.
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addDataScheme("package")
        }
        val receiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                packages.intValue++
                retryMissing()
                // Prender o apagar partes pasa seguido en algunas apps: no rehace las vistas (parpadearían).
                if (intent.action == Intent.ACTION_PACKAGE_CHANGED) return
                val pkg = intent.data?.schemeSpecificPart ?: return
                val removed = intent.action == Intent.ACTION_PACKAGE_REMOVED && !intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)
                if (removed) appRemoved(pkg)
                // Solo si es la app de un widget puesto: rehacer las vistas por cualquier app las haría parpadear.
                if (host != null && placedPackages().contains(pkg)) {
                    dropViews()
                    scheduleSweep()
                }
            }
        }
        runCatching { androidx.core.content.ContextCompat.registerReceiver(app, receiver, filter, androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED) }
            .onSuccess { packageReceiver = receiver }
            .onFailure { warn("packages", it) }
    }

    /** Ya no hay widgets de otras apps en el inicio: el receptor se quita (vuelve con el siguiente que se ponga). */
    private fun unwatchPackages() {
        val receiver = packageReceiver ?: return
        packageReceiver = null
        runCatching { app.unregisterReceiver(receiver) }.onFailure { warn("packages", it) }
    }

    /** Las apps de los widgets de otras apps que hay en el inicio. */
    private fun placedPackages(): Set<String> = deps?.dashboard?.allTiles.orEmpty()
        .filter { it.type == TileTypes.HOST_WIDGET }.mapNotNullTo(HashSet()) { providerOf(it.data)?.packageName }

    /** Ya está el inicio: se revisan los números al rato y cada vez que cambie un acomodo. */
    fun attach(d: Dependencies) {
        deps = d
        d.dashboard.onLayoutsChanged = ::scheduleSweep
        main.postDelayed(sweepRun, SWEEP_DELAY_MS * 3)
    }

    private val manager: AppWidgetManager? by lazy { runCatching { AppWidgetManager.getInstance(app) }.getOrNull() }

    /** Si esta pantalla puede alojar widgets: el servicio de Android y su diálogo de permiso. */
    val available: Boolean by lazy {
        val pm = app.packageManager
        pm.hasSystemFeature(PackageManager.FEATURE_APP_WIDGETS) && manager != null &&
            Intent(AppWidgetManager.ACTION_APPWIDGET_BIND).resolveActivity(pm) != null
    }

    private fun prefs() = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun host(): Host {
        host?.let { return it }
        val h = Host(app)
        // Datos limpios («Borrar datos» o reinstalar): Android aún guarda los números de antes; se sueltan todos una vez.
        if (!prefs().getBoolean(KEY_READY, false)) {
            runCatching { h.deleteHost() }
            prefs().edit { putBoolean(KEY_READY, true) }
        }
        host = h
        return h
    }

    // ---- Lo guardado en cada widget ----

    fun idOf(data: String): Int? = HostWidgetData.id(data)
    fun providerOf(data: String): ComponentName? = HostWidgetData.provider(data)?.let(ComponentName::unflattenFromString)
    fun dataOf(id: Int, provider: ComponentName) = HostWidgetData.of(id, provider.flattenToShortString())

    // ---- Quién usa cada número ----

    private fun owned(): Set<Int> = prefs().getStringSet(KEY_OWNED, null).orEmpty().mapNotNull { it.toIntOrNull() }.toSet()

    // commit: un número pedido que no quedara anotado se soltaría en el siguiente barrido (en Android 6–7, nunca).
    private fun saveOwned(ids: Set<Int>) = prefs().edit(commit = true) { putStringSet(KEY_OWNED, ids.map(Int::toString).toSet()) }

    private val sweepRun = Runnable { sweep() }

    private fun scheduleSweep() {
        main.removeCallbacks(sweepRun)
        main.postDelayed(sweepRun, SWEEP_DELAY_MS)
    }

    /**
     * Suelta ante Android los números que ya nadie usa (ningún acomodo, el «Deshacer» vigente ni lo que está a medio
     * poner) y pasa a pendiente lo que tenga un número que no es nuestro (PLAN_1.12 §4.2). Con datos recién restaurados
     * de un respaldo (sin [KEY_READY]) los números no valen aquí: todos pasan a pendientes. Desde el hilo principal; lo de
     * Android, en otro hilo.
     */
    private fun sweep() {
        val d = deps ?: return
        if (!d.dashboard.hasHostWidgets()) unwatchPackages()
        if (!prefs().getBoolean(KEY_READY, false)) {
            if (!d.dashboard.hasHostWidgets()) return
            d.dashboard.fixHostWidgets(owned = null, fromBackup = true)
            host()
            return
        }
        if (!available) return
        val h = host()
        readPending()?.takeIf { System.currentTimeMillis() - it.at > PENDING_STALE_MS }?.let { abandon(it, null) }
        val used = d.dashboard.hostWidgetIdsInUse(listOfNotNull(designUndo(d)?.page?.layout, TemplateUndo.last?.before?.layout)) + listOfNotNull(readPending()?.id)
        val known = owned()
        sweeper.execute {
            val freed = synchronized(lock) {
                val now = owned()
                val android = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) runCatching { h.appWidgetIds.toSet() }.getOrNull() else null
                // Solo lo que ya era nuestro cuando se vio quién usa qué, o lo que Android tiene y nunca anotamos: un
                // número pedido mientras tanto no se toca.
                val free = ((known intersect now) + (android.orEmpty() - now)) - used
                for (id in free) runCatching { h.deleteAppWidgetId(id) }.onFailure { warn("delete $id", it) }
                // Android 8+: lo que ya no tiene lo soltó él (se quitó la app del widget); deja de ser nuestro y su pieza
                // pasa a pendiente. Lo pedido mientras tanto se queda aunque aún no aparezca.
                val gone = if (android == null) emptySet() else ((known intersect now) - android - free).filterTo(HashSet()) { id ->
                    // Dos señales: ni lo lista ni sabe de qué widget es.
                    runCatching { manager?.getAppWidgetInfo(id) == null }.getOrDefault(false)
                }
                saveOwned(now + android.orEmpty() - free - gone)
                free + gone
            }
            main.post {
                for (id in freed) views.remove(id)
                sync()
                d.dashboard.fixHostWidgets(owned())
            }
        }
    }

    /**
     * Se quitó la app [pkg]: Android ya soltó los números de sus widgets. Dejan de ser nuestros y sus piezas pasan a
     * lugar pendiente (vuelven al reinstalarla). En Android 6–7 el barrido no puede saberlo de otra forma.
     */
    private fun appRemoved(pkg: String) {
        val d = deps ?: return
        val gone = d.dashboard.allTiles.filter { it.type == TileTypes.HOST_WIDGET && providerOf(it.data)?.packageName == pkg }
            .mapNotNull { idOf(it.data) }.toSet()
        if (gone.isEmpty()) return
        synchronized(lock) { saveOwned(owned() - gone) }
        for (id in gone) views.remove(id)
        d.dashboard.fixHostWidgets(owned())
    }

    /** [layout] para guardarse en un Diseño tuyo: sus widgets de otras apps como pendientes con su número de pista. */
    fun forDesign(layout: String): String = mapHostWidgets(layout, HostWidgetData::forDesign)

    /**
     * [layout] de un Diseño tuyo para ponerse en la página [page]: cada widget de otra app recupera su número si sigue
     * siendo nuestro, del mismo widget y nadie más lo usa (lo de [page] se va a cambiar: no cuenta); si no, pendiente.
     */
    fun fromDesign(d: Dependencies, layout: String, page: Int): String {
        if (!prefs().getBoolean(KEY_READY, false)) return mapHostWidgets(layout) { HostWidgetData.fromDesign(it, null) }
        val ours = owned()
        val used = d.dashboard.hostWidgetIdsInUse(exceptPage = page).toMutableSet()
        return mapHostWidgets(layout) { data ->
            val hint = HostWidgetData.hint(data)?.takeIf { it in ours && it !in used }
            val same = hint != null && manager?.getAppWidgetInfo(hint)?.provider?.flattenToShortString() == HostWidgetData.provider(data)
            HostWidgetData.fromDesign(data, hint?.takeIf { same && used.add(it) })
        }
    }

    // ---- Vistas ----

    /**
     * La vista del widget [id], creada una vez y guardada (cambiar de página o abrir un panel no la recrea). [dark] es
     * el tema de LiteDash: los recursos «-night» del widget lo siguen si Android lo deja.
     */
    fun view(id: Int, dark: Boolean): HostWidgetView? {
        val locale = runCatching { primaryLocale(app.resources.configuration).toLanguageTag() }.getOrNull()
        if (viewsDark != dark || viewsLocale != locale) dropViews()
        viewsDark = dark
        viewsLocale = locale
        views[id]?.let { return it }
        val info = manager?.getAppWidgetInfo(id) ?: return missed(id)
        val view = try {
            host().createView(widgetContext(dark), id, info) as? HostWidgetView
        } catch (e: Exception) {
            warn("createView $id", e)
            null
        } ?: return null
        // Android 12+: los widgets que lo usan cambian sus letras y fondos si van sobre claro (el tema de LiteDash).
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) runCatching { view.setOnLightBackground(!dark) }
        views[id] = view
        missing -= id
        if (missing.isEmpty()) retries = 0
        sync()
        return view
    }

    /**
     * Los widgets que no dieron su información a Android (al encender, su app aún no carga; PLAN_1.12 §10.15): su pieza
     * dice «ya no está» mientras tanto. Vuelven solos: unos cuantos reintentos al rato ([hostWidgetRetryMs], nunca
     * para siempre) y otro con cada aviso de Android (apps, proveedores) o al volver a la vista ([retryMissing]).
     */
    private val missing = HashSet<Int>()
    private var retries = 0
    private var retryPosted = false
    private val retryRun = Runnable {
        retryPosted = false
        retryMissing()
    }

    private fun missed(id: Int): HostWidgetView? {
        missing += id
        if (!retryPosted) hostWidgetRetryMs(retries)?.let {
            retries++
            retryPosted = true
            main.postDelayed(retryRun, it)
        }
        return null
    }

    /** Las piezas de los widgets que no habían dado su información lo vuelven a intentar (solo si hay alguno). */
    private fun retryMissing() {
        if (missing.isEmpty()) return
        missing.clear()
        version.intValue++
    }

    private fun widgetContext(dark: Boolean): Context {
        val config = Configuration(app.resources.configuration)
        config.uiMode = (config.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
            (if (dark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO)
        return ThemedWidgetContext(app.createConfigurationContext(config), config)
    }

    /**
     * Android arma el contexto de la app del widget a partir del nuestro (`createApplicationContext`, o
     * `createPackageContext` antes de Android 7) y en el camino pierde el tema: el widget salía con el del sistema.
     * Este lo vuelve a poner en el contexto de la app del widget, así sus colores de noche/día siguen a LiteDash.
     */
    private class ThemedWidgetContext(base: Context, private val config: Configuration) : android.content.ContextWrapper(base) {
        // Sobrescribe el método escondido de Context (mismo nombre y firma); @Keep para que R8 no lo quite.
        @androidx.annotation.Keep
        @Suppress("unused")
        fun createApplicationContext(application: android.content.pm.ApplicationInfo, flags: Int): Context =
            createPackageContext(application.packageName, flags)

        override fun createPackageContext(packageName: String, flags: Int): Context =
            super.createPackageContext(packageName, flags).createConfigurationContext(config)
    }

    private fun dropViews() {
        if (views.isEmpty() && missing.isEmpty()) return
        views.clear()
        missing.clear()
        version.intValue++
    }

    /**
     * Cambió la lista de widgets de Android ([Host.onProvidersChanged]): llega por CUALQUIER app con widgets, así que no
     * se rehace todo (parpadearía). Solo las vistas cuyo widget ya no da su información o es de otro proveedor (se lee
     * en otro hilo); la app de un widget puesto ya la rehace el receptor de paquetes. Los que faltaban lo reintentan.
     */
    private fun providersChanged() {
        retryMissing()
        scheduleSweep()
        if (views.isEmpty()) return
        val shown = HashMap(views)
        sweeper.execute {
            val changed = shown.filter { (id, view) ->
                runCatching { manager?.getAppWidgetInfo(id)?.provider }.getOrNull() != view.appWidgetInfo?.provider
            }
            if (changed.isNotEmpty()) main.post {
                // Solo si sigue siendo la misma vista (mientras tanto otra cosa pudo rehacerla).
                val gone = changed.filter { (id, view) -> views[id] === view }.keys
                if (gone.isNotEmpty()) {
                    views.keys -= gone
                    version.intValue++
                    sync()
                }
            }
        }
    }

    /** Cambió algo que los widgets dibujan (densidad, letra, idioma del sistema, tema): se vuelven a crear. */
    fun configurationChanged() {
        if (host != null) dropViews()
    }

    // ---- Escuchar ----

    /** Alguna ventana de LiteDash a la vista ([visible]) o ya ninguna. */
    fun visibility(visible: Boolean) {
        // Al volver a la vista: si mientras tanto se quitó la app de un widget, Android ya soltó su número.
        if (visible && !this.visible && deps != null && host != null) scheduleSweep()
        if (visible && !this.visible) retryMissing()
        this.visible = visible
        sync()
    }

    /**
     * Android 8+ guarda lo que cambió mientras no se escucha y lo manda al volver: basta escuchar a la vista. En 6–7 no
     * guarda nada (las listas se quedarían viejas): ahí se escucha desde el primer widget hasta que muere el proceso.
     */
    private fun sync() {
        val h = host ?: return
        val want = views.isNotEmpty() && (visible || Build.VERSION.SDK_INT < Build.VERSION_CODES.O)
        if (want == listening) return
        listening = want
        try {
            if (want) h.startListening() else h.stopListening()
        } catch (e: Exception) {
            warn("listening=$want", e)
        }
    }

    // ---- La lista ----

    class Choice(val info: AppWidgetProviderInfo, val label: String, val cells: HostWidgetCells)
    class AppChoices(val pkg: String, val name: String, val icon: Bitmap?, val widgets: List<Choice>)

    /**
     * Los widgets de las apps instaladas, por app (en otro hilo: lee etiquetas e íconos). Los que no caben ni a su mínimo
     * en la cuadrícula [grid] no se ofrecen.
     */
    fun choices(cell: DpSize, grid: Grid?): List<AppChoices> {
        val m = manager ?: return emptyList()
        val pm = app.packageManager
        val providers = runCatching { m.installedProviders }.getOrDefault(emptyList())
            .filter { it.provider.packageName != app.packageName }
            .filter { it.widgetCategory and AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN != 0 }
            .filter { Build.VERSION.SDK_INT < Build.VERSION_CODES.P || it.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_HIDE_FROM_PICKER == 0 }
        return providers.groupBy { it.provider.packageName }.mapNotNull { (pkg, infos) ->
            val widgets = infos.mapNotNull { info ->
                cellsOf(info, cell, grid)?.let { Choice(info, runCatching { info.loadLabel(pm) }.getOrNull() ?: pkg, it) }
            }.sortedBy { it.label.lowercase() }
            if (widgets.isEmpty()) return@mapNotNull null
            val ai = runCatching { pm.getApplicationInfo(pkg, 0) }.getOrNull()
            AppChoices(
                pkg,
                ai?.let { pm.getApplicationLabel(it).toString() } ?: pkg,
                ai?.let { runCatching { iconBitmap(pm.getApplicationIcon(it)) }.getOrNull() },
                widgets,
            )
        }.sortedBy { it.name.lowercase() }
    }

    /** La app de un widget pendiente: su nombre e ícono y si el widget sigue instalado (en otro hilo). */
    class ProviderApp(val name: String, val icon: Bitmap?, val installed: Boolean)

    fun appOf(provider: ComponentName): ProviderApp? {
        val pm = app.packageManager
        val ai = runCatching { pm.getApplicationInfo(provider.packageName, 0) }.getOrNull() ?: return ProviderApp("", null, false)
        val installed = runCatching { manager?.installedProviders?.any { it.provider == provider } == true }.getOrDefault(false)
        return ProviderApp(pm.getApplicationLabel(ai).toString(), runCatching { iconBitmap(pm.getApplicationIcon(ai)) }.getOrNull(), installed)
    }

    private fun iconBitmap(d: Drawable): Bitmap {
        val size = (40 * app.resources.displayMetrics.density).toInt()
        val b = createBitmap(size, size)
        d.setBounds(0, 0, size, size)
        d.draw(Canvas(b))
        return b
    }

    /**
     * Cuántas de nuestras celdas pide el widget en el inicio, con nuestra celda [cell] y la cuadrícula [grid]: la cuenta
     * está en [hostWidgetCells]; aquí solo se pasa lo que declara a dp (lo de Android 12+, solo ahí).
     */
    fun cellsOf(info: AppWidgetProviderInfo, cell: DpSize, grid: Grid?): HostWidgetCells? {
        val density = app.resources.displayMetrics.density
        // Destino y máximo solo existen en Android 12+.
        val target = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) intArrayOf(info.targetCellWidth, info.targetCellHeight) else intArrayOf(0, 0)
        val max = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) floatArrayOf(info.maxResizeWidth / density, info.maxResizeHeight / density) else floatArrayOf(0f, 0f)
        return hostWidgetCells(
            minWidth = info.minWidth / density,
            minHeight = info.minHeight / density,
            targetCellsW = target[0],
            targetCellsH = target[1],
            maxWidth = max[0],
            maxHeight = max[1],
            minResizeWidth = if (info.resizeMode and AppWidgetProviderInfo.RESIZE_HORIZONTAL != 0) info.minResizeWidth / density else 0f,
            minResizeHeight = if (info.resizeMode and AppWidgetProviderInfo.RESIZE_VERTICAL != 0) info.minResizeHeight / density else 0f,
            cellWidth = cell.width.value,
            cellHeight = cell.height.value,
            grid = grid,
            gap = GAP_DP,
            minCells = MIN_CELLS,
        )
    }

    /** El tamaño que tendrá el widget de [cellsW] × [cellsH] celdas, para avisarlo a su app antes de que se dibuje. */
    private fun sizeOptions(cellsW: Int, cellsH: Int, cell: DpSize): Bundle {
        val w = (cellsW * cell.width.value - 2 * GAP_DP).coerceAtLeast(1f)
        val h = (cellsH * cell.height.value - 2 * GAP_DP).coerceAtLeast(1f)
        return Bundle().apply {
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, w.toInt())
            putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, w.toInt())
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, h.toInt())
            putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, h.toInt())
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) putParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES, arrayListOf(SizeF(w, h)))
        }
    }

    // ---- Reporte ----

    /**
     * El renglón del reporte. Lo que se lee del inicio, aquí (hilo principal); lo que se le pregunta a Android, en la
     * función que regresa (otro hilo).
     */
    fun describeLater(d: Dependencies): () -> String {
        if (!available) return { "Widgets de otras apps: servicio=no" }
        val inUse = d.dashboard.hostWidgetIdsInUse()
        val pending = d.dashboard.allTiles.count { it.type == TileTypes.HOST_WIDGET && idOf(it.data) == null }
        val p = prefs()
        val allowed = if (p.contains(KEY_ALLOWED)) (if (p.getBoolean(KEY_ALLOWED, false)) "sí" else "no") else "-"
        val error = lastError
        return {
            val m = manager
            val loose = (owned() - inUse).size
            val providers = runCatching { m?.installedProviders?.size }.getOrNull()
            val widgets = inUse.sorted().joinToString { id ->
                val provider = runCatching { m?.getAppWidgetInfo(id)?.provider?.flattenToShortString() }.getOrNull()
                "$id=${provider ?: "sin info"}"
            }
            "Widgets de otras apps: servicio=sí, permiso=$allowed, en uso=${inUse.size}" +
                (if (widgets.isEmpty()) "" else " ($widgets)") +
                ", pendientes=$pending, sueltos=$loose, proveedores=${providers ?: "?"}, último error=${error ?: "ninguno"}"
        }
    }

    // ---- Poner uno: permiso → configuración → al inicio ----

    /** Lo que está a medio poner: el número, el widget, la pieza que llena (o nueva), la celda y su tamaño en celdas. */
    private class Pending(
        val id: Int,
        val provider: ComponentName,
        val tileId: String?,
        val cell: DpSize,
        val width: Int,
        val height: Int,
        val at: Long = System.currentTimeMillis(),
    )

    private fun readPending(): Pending? {
        val p = prefs()
        val id = p.getInt(KEY_PENDING_ID, -1).takeIf { it >= 0 } ?: return null
        val provider = p.getString(KEY_PENDING_PROVIDER, null)?.let(ComponentName::unflattenFromString) ?: return null
        val cell = DpSize(p.getFloat(KEY_PENDING_CELL_W, 48f).dp, p.getFloat(KEY_PENDING_CELL_H, 48f).dp)
        return Pending(
            id, provider, p.getString(KEY_PENDING_TILE, null), cell,
            p.getInt(KEY_PENDING_W, 4), p.getInt(KEY_PENDING_H, 2), p.getLong(KEY_PENDING_AT, 0L),
        )
    }

    // commit: si Android cierra LiteDash mientras el usuario está en el permiso o en la configuración, al volver se sabe.
    private fun savePending(p: Pending?) = prefs().edit(commit = true) {
        if (p == null) {
            remove(KEY_PENDING_ID); remove(KEY_PENDING_PROVIDER); remove(KEY_PENDING_TILE); remove(KEY_PENDING_AT)
        } else {
            putInt(KEY_PENDING_ID, p.id)
            putString(KEY_PENDING_PROVIDER, p.provider.flattenToShortString())
            if (p.tileId != null) putString(KEY_PENDING_TILE, p.tileId) else remove(KEY_PENDING_TILE)
            putFloat(KEY_PENDING_CELL_W, p.cell.width.value)
            putFloat(KEY_PENDING_CELL_H, p.cell.height.value)
            putInt(KEY_PENDING_W, p.width)
            putInt(KEY_PENDING_H, p.height)
            putLong(KEY_PENDING_AT, p.at)
        }
    }

    /**
     * Elegido [provider] en la lista (para un widget nuevo o para cambiar el de [tileId]). [cells]: las que ya calculó la
     * lista (así no se vuelve a leer la de proveedores de Android en el hilo principal).
     */
    fun start(activity: Activity, d: Dependencies, provider: ComponentName, tileId: String?, cell: DpSize, cells: HostWidgetCells? = null) {
        notice = null
        lastTry = provider to tileId
        val m = manager ?: return fail(R.string.host_widget_failed)
        val tile = tileId?.let(d.dashboard::tile)
        val all = d.dashboard.allTiles.filter { it.type == TileTypes.HOST_WIDGET }
        // Un widget nuevo no pasa del tope; llenar un lugar pendiente tampoco deja más de [MAX] puestos (Tus Diseños en
        // varias páginas pueden traer más lugares). Cambiar el de una pieza puesta no suma.
        val over = when {
            tile?.type != TileTypes.HOST_WIDGET -> all.size >= MAX
            idOf(tile.data) == null -> all.count { idOf(it.data) != null } >= MAX
            else -> false
        }
        if (over) return fail(R.string.host_widget_max)
        // El tamaño que tendrá: el de la pieza que llena, o el que pide el widget.
        val size = tile?.let { it.width to it.height } ?: cells?.let { it.width to it.height } ?: run {
            val info = runCatching { m.installedProviders.firstOrNull { it.provider == provider } }.getOrNull()
            val cells = info?.let { cellsOf(it, cell, d.dashboard.grid) } ?: return fail(R.string.host_widget_failed)
            cells.width to cells.height
        }
        val id = try {
            synchronized(lock) { host().allocateAppWidgetId().also { saveOwned(owned() + it) } }
        } catch (e: Exception) {
            warn("allocate", e); return fail(R.string.host_widget_failed)
        }
        savePending(Pending(id, provider, tileId, cell, size.first, size.second))
        val allowed = try { m.bindAppWidgetIdIfAllowed(id, provider, sizeOptions(size.first, size.second, cell)) } catch (e: Exception) { warn("bind", e); false }
        prefs().edit { putBoolean(KEY_ALLOWED, allowed) }
        if (allowed) configure(activity, d) else bindRequest = Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, provider)
    }

    /** Regresó el diálogo de permiso de Android. */
    fun bound(activity: Activity, d: Dependencies, ok: Boolean) {
        val p = readPending() ?: return
        // Algunas pantallas dicen que sí sin enlazarlo: se revisa.
        if (ok && manager?.getAppWidgetInfo(p.id) != null) configure(activity, d) else abandon(p, R.string.host_widget_denied)
    }

    private fun configure(activity: Activity, d: Dependencies) {
        val p = readPending() ?: return
        val m = manager ?: return abandon(p, R.string.host_widget_failed)
        val info = m.getAppWidgetInfo(p.id) ?: return abandon(p, R.string.host_widget_failed)
        // Por el diálogo de permiso el tamaño no se pudo avisar al enlazar: se avisa antes de configurarlo o dibujarlo.
        runCatching { m.updateAppWidgetOptions(p.id, sizeOptions(p.width, p.height, p.cell)) }.onFailure { warn("options", it) }
        if (info.configure == null || optionalSetup(info)) return place(d, p)
        try {
            host().startAppWidgetConfigureActivityForResult(activity, p.id, 0, REQUEST_CONFIGURE, launchOptions())
        } catch (e: ActivityNotFoundException) {
            warn("configure", e); abandon(p, R.string.host_widget_failed)
        } catch (e: SecurityException) {
            warn("configure", e); abandon(p, R.string.host_widget_failed)
        }
    }

    /** Regresó la pantalla de configuración del widget (a [MainActivity.onActivityResult]). */
    fun configured(d: Dependencies, ok: Boolean) {
        // Android cerró LiteDash mientras se configuraba: el inicio aún no se arma; se pone en cuanto esté ([gridReady]).
        if (d.dashboard.grid == null) {
            configuredLater = ok
            return
        }
        val p = readPending() ?: return
        val info = manager?.getAppWidgetInfo(p.id)
        if (info != null && (ok || optionalSetup(info))) place(d, p) else abandon(p, null)
    }

    /** El resultado de configurar que llegó antes de armarse el inicio. */
    private var configuredLater: Boolean? = null

    /** Ya hay inicio: lo que regresó de configurar mientras no lo había se pone ahora. */
    fun gridReady(d: Dependencies) {
        val ok = configuredLater ?: return
        configuredLater = null
        configured(d, ok)
    }

    /** Si el widget [id] deja cambiar sus ajustes ya puesto (Android 9+ lo declara; antes no se sabe y no se ofrece). */
    fun canReconfigure(id: Int): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
        val info = manager?.getAppWidgetInfo(id) ?: return false
        return info.configure != null && info.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_RECONFIGURABLE != 0
    }

    /** «Ajustes del widget»: abre su pantalla de configuración; cancelarla no cambia nada. */
    fun reconfigure(activity: Activity, id: Int) {
        try {
            host().startAppWidgetConfigureActivityForResult(activity, id, 0, REQUEST_RECONFIGURE, launchOptions())
        } catch (e: ActivityNotFoundException) {
            warn("reconfigure", e); fail(R.string.host_widget_failed)
        } catch (e: SecurityException) {
            warn("reconfigure", e); fail(R.string.host_widget_failed)
        }
    }

    private fun optionalSetup(info: AppWidgetProviderInfo) = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
        info.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_CONFIGURATION_OPTIONAL != 0 &&
        info.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_RECONFIGURABLE != 0

    /** Android 14+ no deja que el widget abra su pantalla desde nuestra ventana sin decirlo. */
    fun launchOptions(): Bundle? = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA -> ActivityOptions.makeBasic()
            .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_IF_VISIBLE).toBundle()
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> allowedOptions()
        else -> null
    }

    @Suppress("DEPRECATION")
    @androidx.annotation.RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun allowedOptions() = ActivityOptions.makeBasic()
        .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED).toBundle()

    private fun place(d: Dependencies, p: Pending) {
        savePending(null)
        val data = dataOf(p.id, p.provider)
        // En cualquier página: si Android cerró LiteDash mientras tanto, la que se ve puede ser otra.
        val old = p.tileId?.let { id -> d.dashboard.allTiles.firstOrNull { it.id == id } }
        // Al cambiar el widget de una pieza, el número viejo lo suelta el barrido (puede seguir en el «Deshacer»).
        if (old != null) d.dashboard.changeDataEverywhere { if (it.id == old.id) data else null }
        else {
            // Si no cabe con su tamaño, se intenta con su mínimo.
            val limits = manager?.getAppWidgetInfo(p.id)?.let { cellsOf(it, p.cell, d.dashboard.grid) }?.limits ?: limitsOf(TileTypes.HOST_WIDGET)
            if (!d.dashboard.add(TileTypes.HOST_WIDGET, p.width to p.height, limits, data, plain = true)) {
                release(p.id)
                notice = R.string.no_room
                return
            }
        }
        lastTry = null
        placed++
    }

    private fun abandon(p: Pending, message: Int?) {
        savePending(null)
        release(p.id)
        notice = message
    }

    private fun fail(message: Int) {
        notice = message
    }

    /** Suelta el número [id] ante Android (ya nadie lo usa). */
    private fun release(id: Int) {
        views.remove(id)
        missing -= id
        val h = host()
        // En el hilo del barrido: si está corriendo, el hilo principal no se queda esperando el candado.
        sweeper.execute {
            synchronized(lock) {
                runCatching { h.deleteAppWidgetId(id) }
                saveOwned(owned() - id)
            }
        }
        sync()
    }

    /** El nombre del widget [id] y de su app, para el reporte y los avisos. */
    fun label(id: Int): String? = manager?.getAppWidgetInfo(id)?.loadLabel(app.packageManager)

    private class Host(context: Context) : AppWidgetHost(context, HOST_ID) {
        override fun onCreateView(context: Context, appWidgetId: Int, appWidget: AppWidgetProviderInfo?): AppWidgetHostView =
            HostWidgetView(context)

        // Una app con widgets se instaló, se actualizó o se quitó (cualquiera: Android avisa a todos los anfitriones).
        override fun onProvidersChanged() {
            Handler(Looper.getMainLooper()).post { providersChanged() }
        }
    }
}

/**
 * La vista de un widget de otra app: sin el relleno de Android (LiteDash ya deja aire), avisa su tamaño al quedarse
 * quieto y, si el widget truena al medirse o dibujarse, enseña un aviso en vez de tumbar el inicio.
 */
class HostWidgetView(context: Context) : AppWidgetHostView(context) {
    private var broken = false
    private var reported = 0L
    private val handler = Handler(Looper.getMainLooper())
    private val report = Runnable { reportSize() }

    override fun setAppWidget(appWidgetId: Int, info: AppWidgetProviderInfo?) {
        super.setAppWidget(appWidgetId, info)
        setPadding(0, 0, 0, 0)
    }

    // Android la pide cuando el widget no se pudo inflar (lo atrapa él): se anota para el reporte.
    override fun getErrorView(): View = TextView(context).apply {
        HostWidgets.noteError("widget $appWidgetId")
        text = context.getString(R.string.host_widget_error)
        gravity = Gravity.CENTER
        setTextColor(Color.GRAY)
    }

    private fun broke(e: Throwable) {
        HostWidgets.warn("widget $appWidgetId", e)
        if (broken) return
        broken = true
        post {
            removeAllViews()
            addView(errorView)
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        try {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        } catch (e: RuntimeException) {
            setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.getSize(heightMeasureSpec))
            broke(e)
        }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        try {
            super.onLayout(changed, left, top, right, bottom)
        } catch (e: RuntimeException) {
            broke(e)
        }
    }

    override fun dispatchDraw(canvas: Canvas) {
        try {
            super.dispatchDraw(canvas)
        } catch (e: RuntimeException) {
            broke(e)
        }
    }

    // Mientras se cambia de tamaño llegan muchos: se avisa uno cuando para.
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        handler.removeCallbacks(report)
        handler.postDelayed(report, SIZE_QUIET_MS)
    }

    private fun reportSize() {
        if (width == 0 || height == 0) return
        val key = width.toLong() shl 32 or height.toLong()
        if (key == reported) return
        reported = key
        val density = resources.displayMetrics.density
        val w = width / density
        val h = height / density
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) updateAppWidgetSize(Bundle(), listOf(SizeF(w, h)))
            else @Suppress("DEPRECATION") updateAppWidgetSize(null, w.toInt(), h.toInt(), w.toInt(), h.toInt())
        } catch (e: Exception) {
            HostWidgets.warn("size $appWidgetId", e)
        }
    }

    private companion object {
        const val SIZE_QUIET_MS = 400L
    }
}
