package com.irvingguerra.litedash.feature.apps

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.util.LruCache
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.text.Collator
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.async
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class App(val name: String, val pkg: String, val activity: String) {
    val component get() = ComponentName(pkg, activity)
    /** Cómo se guarda una app en el tablero o el dock. */
    val key get() = "$pkg/$activity"
}

/**
 * La app guardada con [key] ([App.key]) sin preguntarle a Android, para conservar su lugar mientras la lista carga (#84):
 * sin nombre (su ícono se lee aparte). Null si la clave no es «paquete/actividad».
 */
fun appOfKey(key: String): App? {
    val pkg = key.substringBefore('/')
    val activity = key.substringAfter('/', "")
    return if (pkg.isEmpty() || activity.isEmpty()) null else App("", pkg, activity)
}

/**
 * El nombre de una pantalla suelta: su etiqueta [label] si es propia; si repite la de su app ([appName]) o no tiene, su
 * clase en palabras («EqualizerActivity» → «Equalizer»).
 */
fun screenName(label: String, appName: String, activity: String): String {
    val own = label.trim()
    if (own.isNotEmpty() && own != appName.trim() && own != activity) return own
    val simple = activity.substringAfterLast('.').substringAfterLast('$')
    return simple.removeSuffix("Activity").ifEmpty { simple }
        .replace(WORD_BREAK, " ").trim().ifEmpty { simple }
        .replaceFirstChar { it.titlecase(Locale.ROOT) }
}

/** Entre minúscula (o número) y mayúscula, al acabar unas siglas («EQSettings») y en los guiones bajos. */
private val WORD_BREAK = Regex("(?<=[a-z0-9])(?=[A-Z])|(?<=[A-Z])(?=[A-Z][a-z])|_+")

/** Un intento de abrir [app] que Android rechazó: qué falló ([error], la clase) y cuándo ([at], hora del reloj). */
data class OpenFailure(val app: App, val error: String, val at: Long)

/**
 * Lista de apps abribles e íconos, siempre fuera del hilo principal. La lista es un estado
 * compartido: el cajón, el dock y los widgets leen la misma y se actualiza sola al instalar,
 * quitar o actualizar una app mientras LiteDash está a la vista (ver [watch]).
 */
class AppRepository(context: Context) {
    private val appContext = context.applicationContext
    private val pm: PackageManager = context.packageManager
    private val ownPackage = context.packageName
    private val scope: CoroutineScope = MainScope()
    private var reload: Job? = null
    private var watchers = 0
    /** Android 8+: el número de cambios de apps de la última lista y el idioma de sus nombres (para no releer de balde). */
    @Volatile private var listSeq = -1
    @Volatile private var listLocale: Locale? = null
    /** Cuántas veces se olvidaron los íconos de cada paquete: una lectura que empezó antes no guarda el ícono viejo. */
    private val iconGenerations = HashMap<String, Int>()

    /**
     * Apps abribles en orden alfabético; null mientras carga la primera vez (o si Android no la dio: se vuelve a pedir
     * al volver a la vista).
     */
    var apps by mutableStateOf<List<App>?>(null)
        private set

    /**
     * Las pantallas guardadas que no están en [apps] (sin ícono en el cajón), por su clave; null = ya no existe o no se
     * deja abrir. Se llena sola con lo que pide [find].
     */
    var screens by mutableStateOf<Map<String, App?>>(emptyMap())
        private set
    /** Las que se están buscando, para no pedirlas en cada recomposición. Solo en el hilo principal. */
    private val asking = HashSet<String>()

    /** La pantalla suelta que Android no dejó abrir, para avisarlo en el inicio; null = nada que avisar. */
    var rejectedScreen by mutableStateOf<App?>(null)
        private set

    // Instalar, quitar o actualizar una app: se olvidan sus íconos y se recarga la lista. Al actualizar Android manda
    // quitada + agregada (con EXTRA_REPLACING) + reemplazada: basta con la última.
    private val packages = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val replacing = intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)
            if (replacing && intent.action != Intent.ACTION_PACKAGE_REPLACED) return
            intent.data?.schemeSpecificPart?.let(::forgetIcons)
            refresh()
        }
    }
    // Íconos ya convertidos a bitmap del tamaño que se pinta; caché por memoria (1/32 de la memoria de la app, 2–8 MB).
    private val icons = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 32).coerceIn(ICONS_MIN, ICONS_MAX).toInt()) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    /** Íconos que se están leyendo: dos pedidos del mismo (dock y cajón a la vez) esperan la misma lectura. */
    private val loading = HashMap<String, Deferred<Bitmap?>>()

    /**
     * Empieza a escuchar cambios de apps (una llamada por cada pantalla que las muestra, mientras
     * se ve). El primero registra el receptor y recarga si algo cambió con LiteDash en segundo
     * plano (en Android 8+ se pregunta antes; en los demás, siempre). Siempre en el hilo principal.
     */
    fun watch() {
        if (watchers++ > 0) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        }
        appContext.registerReceiver(packages, filter)
        refresh(onlyIfChanged = true)
    }

    /** Deja de escuchar; el último en salir quita el receptor. */
    fun unwatch() {
        if (watchers == 0 || --watchers > 0) return
        runCatching { appContext.unregisterReceiver(packages) }
    }

    /**
     * Recarga la lista fuera del hilo principal; solo la cambia si de verdad cambió. Con [onlyIfChanged] (al volver a la
     * vista) en Android 8+ no relee nada si ninguna app cambió ni el idioma (releerlas cuesta cientos de ms en pantallas
     * lentas).
     */
    private fun refresh(onlyIfChanged: Boolean = false) {
        reload?.cancel()
        reload = scope.launch {
            if (onlyIfChanged && apps != null && withContext(Dispatchers.IO) { unchanged() }) return@launch
            // Sin lista (Android no contestó): se queda la de antes y se vuelve a leer en el siguiente aviso o al volver.
            val list = load() ?: return@launch
            if (list != apps) apps = list
            // Las pantallas sueltas también: su app pudo cambiar, irse o volver. Con lo de antes puesto mientras (sin parpadeo).
            val keys = screens.keys + asking
            if (keys.isNotEmpty()) screens = screens + withContext(Dispatchers.IO) { keys.associateWith(::resolve) }
        }
    }

    /** ¿Nada cambió desde la última lista? Solo Android 8+ lo sabe sin releer; fuera del hilo principal (pregunta a Android). */
    private fun unchanged(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || listSeq < 0 || Locale.getDefault() != listLocale) return false
        return runCatching { pm.getChangedPackages(listSeq) == null }.getOrDefault(false)
    }

    private fun forgetIcons(pkg: String) {
        synchronized(iconGenerations) { iconGenerations[pkg] = (iconGenerations[pkg] ?: 0) + 1 }
        icons.snapshot().keys.filter { it.startsWith("$pkg/") }.forEach { icons.remove(it) }
    }

    /** LiteDash se fue a segundo plano: los íconos se vuelven a leer al regresar. */
    fun trimMemory() {
        icons.evictAll()
    }

    /** La lista de apps abribles; null si Android no la pudo dar (se reintenta la próxima vez). Fuera del hilo principal. */
    private suspend fun load(): List<App>? = withContext(Dispatchers.IO) {
        // El número de cambios ANTES de leer: si algo cambia mientras, la siguiente vez sí se relee.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            listSeq = runCatching { pm.getChangedPackages(maxOf(listSeq, 0))?.sequenceNumber ?: maxOf(listSeq, 0) }.getOrDefault(-1)
            listLocale = Locale.getDefault()
        }
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        // El sistema caído o una lista demasiado grande para pasarla de un proceso a otro lanzan: sin esto LiteDash se
        // cerraba (este scope no tiene manejador de errores).
        val found = try {
            pm.queryIntentActivities(intent, 0)
        } catch (_: Exception) {
            listSeq = -1
            return@withContext null
        }
        found
            .filter { it.activityInfo.packageName != ownPackage }
            // Una app rota que no deja leer su nombre sale con el de su paquete; la lista sigue.
            .map { App(runCatching { it.loadLabel(pm).toString() }.getOrDefault(it.activityInfo.packageName), it.activityInfo.packageName, it.activityInfo.name) }
            // Por idioma: "Ángel" junto a la A, no después de la Z.
            .sortedWith(compareBy(Collator.getInstance()) { it.name })
    }

    private fun iconKey(app: App, sidePx: Int) = "${app.key}@$sidePx"

    /** El ícono si ya está en memoria (sin esperar ni leer nada). */
    fun cachedIcon(app: App, sidePx: Int): Bitmap? = icons.get(iconKey(app, sidePx))

    /** El ícono de [app] a [sidePx]; lo lee fuera del hilo principal si no está en memoria. Null = la app no tiene. */
    suspend fun icon(app: App, sidePx: Int): Bitmap? {
        val key = iconKey(app, sidePx)
        icons.get(key)?.let { return it }
        val read = synchronized(loading) {
            loading.getOrPut(key) {
                scope.async(Dispatchers.IO, CoroutineStart.LAZY) {
                    val generation = synchronized(iconGenerations) { iconGenerations[app.pkg] }
                    try {
                        // Una app que se quitó, un ícono roto o sin memoria para leerlo: se queda sin ícono (cuadro gris),
                        // nunca truena (el fallo saldría en el await de quien lo pidió). No se guarda: se reintenta al volver.
                        // Sin memoria se suelta la caché para que el resto de la app respire.
                        try {
                            pm.getActivityIcon(app.component).toBitmap(sidePx).also { bmp ->
                                // Si la app se actualizó mientras se leía, este es el viejo: se usa esta vez pero no se guarda.
                                if (synchronized(iconGenerations) { iconGenerations[app.pkg] } == generation) icons.put(key, bmp)
                            }
                        } catch (_: Exception) {
                            null
                        } catch (_: OutOfMemoryError) {
                            icons.evictAll()
                            null
                        }
                    } finally {
                        synchronized(loading) { loading.remove(key) }
                    }
                }
            }
        }
        return read.await()
    }

    /**
     * Busca una app por su [App.key] en la lista ya cargada; si no tiene ícono en el cajón, entre las pantallas sueltas
     * ([screens]), que se leen una vez en segundo plano: null mientras llega o si no existe. En el hilo principal.
     */
    fun find(apps: List<App>, key: String): App? {
        apps.firstOrNull { it.key == key }?.let { return it }
        // Con la lista aún cargando no se sabe si es suelta.
        if (this.apps == null) return null
        val known = screens
        if (key !in known && asking.add(key)) scope.launch {
            val found = withContext(Dispatchers.IO) { resolve(key) }
            // Si la lista se recargó mientras tanto, la suya es más nueva.
            if (key !in screens) screens = screens + (key to found)
            asking.remove(key)
        }
        return known[key]
    }

    /** La pantalla de [key], si existe y LiteDash la puede abrir. Fuera del hilo principal. */
    private fun resolve(key: String): App? {
        val saved = appOfKey(key) ?: return null
        return runCatching { pm.getActivityInfo(saved.component, 0).takeIf(::canOpen)?.let(::screenOf) }.getOrNull()
    }

    /** ¿LiteDash puede abrir esta pantalla? Abierta a otras apps, habilitada y sin un permiso que no tengamos. */
    private fun canOpen(info: ActivityInfo): Boolean {
        if (!info.exported || info.packageName == ownPackage || !info.applicationInfo.enabled) return false
        if (!info.permission.isNullOrEmpty() && appContext.checkSelfPermission(info.permission) != PackageManager.PERMISSION_GRANTED) return false
        // Android 6 también entrega las que la app apagó después de instalarse.
        return when (pm.getComponentEnabledSetting(ComponentName(info.packageName, info.name))) {
            PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> info.enabled
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
            else -> false
        }
    }

    private fun screenOf(info: ActivityInfo) = App(
        screenName(info.loadLabel(pm).toString(), info.applicationInfo.loadLabel(pm).toString(), info.name),
        info.packageName, info.name,
    )

    private fun activitiesOf(pkg: String): List<ActivityInfo> =
        pm.getPackageInfo(pkg, PackageManager.GET_ACTIVITIES).activities.orEmpty().asList()

    /**
     * Las apps con alguna pantalla que se pueda abrir, tengan ícono en el cajón o no: cada una con su actividad del cajón
     * o, sin ella, la primera que se abre (de ahí sale su ícono). En Android 11+, solo las que LiteDash puede ver.
     */
    // Ver solo las declaradas en <queries> es a propósito (sin QUERY_ALL_PACKAGES).
    @SuppressLint("QueryPermissionsNeeded")
    suspend fun screenOwners(): List<App> {
        val withIcon = apps.orEmpty().associateBy { it.pkg }
        return withContext(Dispatchers.IO) {
            val installed = runCatching { pm.getInstalledApplications(0) }.getOrDefault(emptyList())
            // Paquete por paquete: pedir las actividades de todas juntas no cabe de un proceso a otro.
            installed.mapNotNull { info ->
                ensureActive()
                runCatching {
                    activitiesOf(info.packageName).firstOrNull(::canOpen)?.let { first ->
                        App(info.loadLabel(pm).toString(), info.packageName, withIcon[info.packageName]?.activity ?: first.name)
                    }
                }.getOrNull()
            }.sortedWith(compareBy(Collator.getInstance()) { it.name })
        }
    }

    /** Las pantallas de [pkg] que se pueden abrir, por nombre; las que están en el cajón, con el nombre de ahí. */
    suspend fun screensOf(pkg: String): List<App> {
        val withIcon = apps.orEmpty().filter { it.pkg == pkg }.associateBy { it.activity }
        return withContext(Dispatchers.IO) {
            runCatching { activitiesOf(pkg).filter(::canOpen).map { withIcon[it.name] ?: screenOf(it) } }.getOrDefault(emptyList())
                .sortedWith(compareBy(Collator.getInstance()) { it.name })
        }
    }

    /** Primera app instalada de [packages], en ese orden de preferencia. */
    fun firstOf(apps: List<App>, vararg packages: String) =
        packages.firstNotNullOfOrNull { p -> apps.firstOrNull { it.pkg == p } }

    /** Si devuelve true, ya abrió la app a su manera (p. ej. en pantalla dividida). */
    var opener: ((Context, Intent, String) -> Boolean)? = null

    /** El último intento de abrir una app que falló, para el reporte; solo en memoria (en pantalla solo se avisa de las sueltas, [rejectedScreen]). */
    @Volatile var lastOpenFailure: OpenFailure? = null
        private set

    fun open(context: Context, app: App) {
        rejectedScreen = if (tryOpen(context, app) || !isScreen(app)) null else app
    }

    /** Quita el aviso de [rejectedScreen]. */
    fun hideRejected() {
        rejectedScreen = null
    }

    /** ¿Es una pantalla suelta (no está en el cajón)? Con la lista cargando aún no se sabe: false. */
    private fun isScreen(app: App) = apps?.none { it.key == app.key } == true

    /** Abre [app]; false si Android no dejó (queda en [lastOpenFailure]). */
    fun tryOpen(context: Context, app: App): Boolean {
        // Una pantalla suelta va solo con su nombre: Android 13+ rechaza una acción que ella no declara.
        val bare = Intent().setComponent(app.component).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val intent = if (isScreen(app)) bare else Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .setComponent(app.component)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        if (opener?.invoke(context, intent, app.pkg) == true) return true
        return runCatching { context.startActivity(intent) }
            // Con la lista aún cargando pudo ser una suelta: se intenta también como tal.
            .recoverCatching { if (apps == null) context.startActivity(bare) else throw it }
            .onFailure { lastOpenFailure = OpenFailure(app, it.javaClass.simpleName, System.currentTimeMillis()) }
            .isSuccess
    }

    /** La línea del reporte con el último fallo al abrir una app; null si no ha fallado ninguna en esta sesión. */
    fun describeOpenFailure(): String? = lastOpenFailure?.let { f ->
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(Date(f.at))
        "Apps: no abrió ${f.app.pkg}/${f.app.activity} (${f.error}) el $time"
    }

    private companion object {
        const val ICONS_MIN = 2L * 1024 * 1024
        const val ICONS_MAX = 8L * 1024 * 1024
    }
}

private fun Drawable.toBitmap(side: Int): Bitmap {
    if (this is BitmapDrawable && bitmap.width == side && bitmap.height == side) return bitmap
    val bmp = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    setBounds(0, 0, side, side)
    draw(canvas)
    return bmp
}
