package com.irvingguerra.litedash

import android.app.Activity
import android.app.ActivityManager
import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import androidx.annotation.RequiresApi
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Otra app (Waze, Maps, música…) viva dentro de un widget del inicio, en una ventana libre (freeform) de Android
 * acomodada sobre su hueco. Android no deja incrustar apps ajenas: la ventana es del sistema (trae su franja de
 * título) y solo existe donde las ventanas libres están prendidas ([FreeformSupport]).
 *
 * Para moverla o esconderla hace falta el número de su tarea, que Android no dice: se deduce creando una tarea propia
 * vacía antes y otra después de abrirla ([mark]); la de la app queda entre las dos ([taskRange]). Esconderla = traer
 * LiteDash al frente (y, si no basta, pasarla antes a pantalla completa): queda detrás, entera, sin lista de marcas.
 * Una sola a la vez. Todo corre en el hilo principal y nada sondea: cada paso lo dispara el widget o la actividad.
 */
object AppWindow {
    /** Android 10: desde ahí LiteDash sabe si quedó arriba ([MainActivity.topResumed]) y puede comprobar cada paso. */
    const val MIN_SDK = Build.VERSION_CODES.Q

    enum class State {
        /** Sin abrir todavía (o lista para intentarlo otra vez). */
        IDLE,
        OPENING,
        SHOWN,
        /** Abierta pero detrás de LiteDash (algo tapa el widget). */
        HIDDEN,
        /** La cerraron con su X (o se cerró sola): no se reabre hasta que la toquen. */
        CLOSED,
        /** No quedó en ventana (se abrió a pantalla completa) o no se pudo numerar su tarea. */
        FAILED,
        /** Ya estaba abierta por fuera: su número no se puede saber. */
        OUTSIDE,
    }

    var state by mutableStateOf(State.IDLE)
        private set

    /** Cambia cuando el widget debe volver a pedir su lugar (botón de inicio, un toque para reintentar). */
    var nudge by mutableIntStateOf(0)
        private set

    private const val WINDOWING_FULLSCREEN = 1
    private const val WINDOWING_FREEFORM = 5
    private const val KEY_WINDOWING = "android.activity.windowingMode"

    /** Lo que tarda la app en abrir su tarea antes de poner la segunda marca. */
    private const val OPEN_MS = 1_500L
    /** Tras una orden, cuánto esperar para ver quién quedó arriba. */
    private const val SETTLE_MS = 450L
    /** En Android 10–14, al volver de pantalla completa la primera orden solo cambia el modo; la segunda pone el tamaño. */
    private const val AGAIN_MS = 250L
    private const val HIDE_TRIES = 3
    private const val MOVE_TRIES = 4
    private const val RETRY_MS = 1_500L
    /** Lo que Android detiene los cambios de app tras el botón de inicio (5 s), con margen. */
    private const val HOME_BLOCK_MS = 5_500L
    /** Entre el aviso «LiteDash quedó arriba» y decidir que la cerraron, por si fue el botón de inicio. */
    private const val CLOSED_MS = 600L
    /** Sus prefs: los números de tarea de cada app y el «Probar de todos modos» del widget. */
    internal const val STORE = "app_window"
    private const val KEY_LOW = "low:"
    private const val KEY_HIGH = "high:"
    private const val KEY_FAILED = "failed:"

    private val scope = MainScope()
    private var job: Job? = null
    private var pkg: String? = null
    private var tasks: IntRange? = null
    /** Por app: lo que no se reintenta solo (cerrada, falló, abierta por fuera) hasta que toquen el widget. */
    private val stuck = HashMap<String, State>()
    /** Apps cuya ventana ya se vio en este arranque: si su número deja de servir, la cerraron (no se reabre sola). */
    private val seen = HashSet<String>()
    private var homeAt = 0L
    /** El widget la quiere a la vista (si no, al terminar de abrirse se esconde). */
    private var wanted = false
    /** Una orden de mover espera su veredicto (¿quedó en ventana o tapó a LiteDash?): no se corta ([cutsPlacing]). */
    private var placing = false
    /** Otro widget pidió su app mientras esta esperaba su veredicto: se le avisa al terminar ([nudge]). */
    private var waiting = false
    /** Veces seguidas que una app debe abrirse completa para recordarlo tras reiniciar (una sola puede ser casualidad). */
    private const val FAILS_TO_KEEP = 2
    /** Para el reporte: lo último que se pidió. */
    private var last = "nada"

    fun supported(context: Context, forced: Boolean): Boolean =
        Build.VERSION.SDK_INT >= MIN_SDK && (forced || FreeformSupport.state(context).let { it == FreeformSupport.FEATURE_ON || it == FreeformSupport.SETTING_ON })

    /**
     * La tarea que nació entre las dos marcas: null si ninguna (la app ya estaba abierta) o si nació más de una (no se
     * sabe cuál es, y la orden de mover trae al frente a cualquiera). [before] o [after] en −1 = Android no dejó marcar.
     */
    fun taskRange(before: Int, after: Int): IntRange? {
        if (before < 0 || after < 0) return null
        return (before + 1..after - 1).takeIf { it.first == it.last }
    }

    /**
     * El hueco de la ventana en la pantalla: el widget [tile] (en su ventana) movido a donde está la ventana de
     * LiteDash ([originX], [originY]), metido [inset] por lado y recortado a [screen]. Null si queda más chico que [min].
     */
    fun hole(tile: Rect, originX: Int, originY: Int, inset: Int, screen: Rect, min: Int): Rect? {
        val r = Rect(tile.left + originX + inset, tile.top + originY + inset, tile.right + originX - inset, tile.bottom + originY - inset)
        if (!r.intersect(screen)) return null
        return r.takeIf { it.width() >= min && it.height() >= min }
    }

    /**
     * ¿Esconder corta la orden en curso? No mientras se abre ni mientras una orden de mover espera su veredicto: en las
     * pantallas que abren la app completa aunque digan tener ventanas libres, LiteDash deja de verse, el widget pide
     * esconder y, si eso cortara la orden, nunca se sabría que falló y la app se abriría completa en cada regreso al
     * inicio (reporte AF3C06).
     */
    fun cutsPlacing(state: State, placing: Boolean): Boolean = state != State.OPENING && !placing

    /**
     * Cómo quedó una orden de mover: FAILED si la app tapó a LiteDash entero (esta pantalla la abre completa), SHOWN si
     * quedó encima sin taparlo, null si nada quedó encima (ese número de tarea ya no existe) e IDLE si no se puede saber:
     * con la pantalla apagada ([interactive] = false) LiteDash tampoco se ve y no es un fallo.
     */
    fun verdict(anyVisible: Boolean, topResumed: Boolean, interactive: Boolean): State? = when {
        !anyVisible -> if (interactive) State.FAILED else State.IDLE
        !topResumed -> State.SHOWN
        else -> null
    }

    /** Pone la ventana de [app] sobre [rect] (la abre si hace falta). Solo con LiteDash a la vista. */
    @RequiresApi(MIN_SDK)
    fun show(activity: Activity, app: String, rect: Rect) {
        if (app != pkg) {
            // La otra termina de abrirse (o de acomodarse) primero; al acabar avisa ([nudge]) y este widget vuelve a pedir.
            if (state == State.OPENING) return
            if (placing) {
                waiting = true
                return
            }
            hide(activity)
            pkg = app
            tasks = null
            state = stuck[app] ?: if (keepsFailing(activity, app)) State.FAILED.also { stuck[app] = it } else State.IDLE
        }
        wanted = true
        // Abriéndose: no se corta (al terminar queda en su hueco; el widget la reacomoda si se movió).
        if (state == State.CLOSED || state == State.FAILED || state == State.OUTSIDE || state == State.OPENING) return
        val wasShown = state == State.SHOWN
        job?.cancel()
        job = scope.launch {
            val known = tasks ?: restore(activity, app)
            if (known != null) {
                tasks = known
                last = "mover $rect"
                // Tras el botón de inicio Android detiene unos segundos los cambios de app: se insiste antes de darla por cerrada.
                val tries = if (homeRecent()) MOVE_TRIES else 1
                val settled = try { settle(activity, known, rect, wasShown, tries) } finally {
                    placing = false
                    if (waiting) {
                        waiting = false
                        nudge++
                    }
                }
                // No se pudo saber (pantalla apagada): se queda como estaba y se vuelve a pedir al regresar.
                if (settled == State.IDLE) return@launch
                if (settled == State.FAILED) {
                    // Tapó a LiteDash entero: esta pantalla la abre completa. De vuelta al inicio y ya no se insiste.
                    fail(activity, app)
                    cover(activity)
                    return@launch
                }
                if (settled == State.SHOWN) {
                    worked(activity, app)
                    seen += app
                    state = State.SHOWN
                    // El widget dejó de quererla mientras se acomodaba (un panel, otra página): se esconde ya.
                    if (!wanted) hide(activity)
                    return@launch
                }
                // Nada quedó encima de LiteDash: ese número ya no existe.
                forget(activity, app)
                if (seen.remove(app)) {
                    // La cerraron (con su X o desde Recientes): no se reabre hasta que toquen el widget.
                    stick(app, State.CLOSED)
                    return@launch
                }
                // Ya nadie la quiere a la vista (un panel, otra página): no se abre para esconderla enseguida.
                if (!wanted) return@launch
            }
            open(activity, app, rect)
        }
    }

    /** Mueve la tarea a [rect] y dice cómo quedó: SHOWN, FAILED (tapó a LiteDash entero) o null (nada quedó encima). */
    @RequiresApi(MIN_SDK)
    private suspend fun settle(activity: Activity, known: IntRange, rect: Rect, wasShown: Boolean, tries: Int): State? {
        repeat(tries) { attempt ->
            // Solo entre la orden y su veredicto: en la espera entre intentos, esconder sí corta.
            placing = true
            move(activity, known, rect, WINDOWING_FREEFORM)
            if (!wasShown) {
                delay(AGAIN_MS)
                move(activity, known, rect, WINDOWING_FREEFORM)
            }
            delay(SETTLE_MS)
            placing = false
            verdict(MainActivity.anyVisible, MainActivity.topResumed, interactive(activity))?.let { return it }
            if (attempt < tries - 1) delay(RETRY_MS)
        }
        return null
    }

    @RequiresApi(MIN_SDK)
    private suspend fun open(activity: Activity, app: String, rect: Rect) {
        val launch = activity.packageManager.getLaunchIntentForPackage(app)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        if (launch == null) {
            stick(app, State.FAILED)
            return
        }
        state = State.OPENING
        last = "abrir $rect"
        // Recién oprimido el botón de inicio, Android abriría la app hasta después y la segunda marca saldría antes.
        if (homeRecent()) delay(HOME_BLOCK_MS - (SystemClock.elapsedRealtime() - homeAt))
        val before = mark(activity)
        // Sin poder numerar no se abre: quedaría encima sin forma de esconderla.
        val started = before >= 0 && runCatching { activity.startActivity(launch, options(rect, WINDOWING_FREEFORM)) }.isSuccess
        if (!started) {
            stick(app, State.FAILED)
            nudge++
            return
        }
        delay(OPEN_MS)
        val range = taskRange(before, mark(activity))
        if (range == null) {
            // Ya estaba abierta (o nació más de una tarea): no hay cómo moverla ni esconderla.
            stick(app, State.OUTSIDE)
            nudge++
            return
        }
        tasks = range
        save(activity, app, range)
        // Si tapó a LiteDash entero, se abrió a pantalla completa: una orden más con su número y, si no, de vuelta al inicio.
        if (!MainActivity.anyVisible) {
            move(activity, range, rect, WINDOWING_FREEFORM)
            delay(SETTLE_MS)
            if (!MainActivity.anyVisible) {
                // Con la pantalla apagada no se sabe: queda sin intentar y se pide otra vez al regresar.
                if (interactive(activity)) {
                    fail(activity, app)
                    cover(activity)
                } else {
                    state = State.IDLE
                }
                nudge++
                return
            }
        }
        worked(activity, app)
        seen += app
        // Si quedaba una tarea vieja de la app con los mismos límites, Android abre la nueva corrida: se acomoda por su número.
        // Solo obedece el tamaño una tarea que viene de atrás: LiteDash al frente un instante y de vuelta.
        if (wanted) {
            cover(activity)
            delay(AGAIN_MS)
            move(activity, range, rect, WINDOWING_FREEFORM)
            delay(AGAIN_MS)
            move(activity, range, rect, WINDOWING_FREEFORM)
        }
        state = State.SHOWN
        if (!wanted) hide(activity)
        // El widget vuelve a pedir su lugar (o el de otra app que esperaba a que esta terminara de abrirse).
        nudge++
    }

    /** La manda detrás de LiteDash. Con LiteDash fuera de la vista no mueve nada (le quitaría el frente a otra app). */
    @RequiresApi(MIN_SDK)
    fun hide(activity: Activity) {
        wanted = false
        // A media apertura no se corta (quedaría sin número) ni antes del veredicto de una orden: se esconde al terminar.
        if (!cutsPlacing(state, placing)) return
        job?.cancel()
        job = null
        val known = tasks
        if (known == null || state != State.SHOWN) return
        state = State.HIDDEN
        if (!MainActivity.anyVisible) return
        last = "esconder"
        job = scope.launch {
            // Primero solo LiteDash al frente: la ventana queda detrás tal cual (en Android 10, pasarla antes a pantalla
            // completa la dejaba encima). Si no basta (ventanas que flotan siempre arriba), a pantalla completa y otra vez.
            cover(activity)
            delay(SETTLE_MS)
            if (MainActivity.topResumed) return@launch
            repeat(HIDE_TRIES) {
                move(activity, known, screen(activity), WINDOWING_FULLSCREEN)
                cover(activity)
                delay(SETTLE_MS)
                if (MainActivity.topResumed) return@launch
            }
        }
    }

    /** El widget dejó de verse (panel, otra página, se quitó): la ventana se esconde. Lo cerrado o fallido se recuerda. */
    @RequiresApi(MIN_SDK)
    fun release(activity: Activity) {
        hide(activity)
        // La actividad se va (cambio de idioma): una apertura a medias no sigue con ella.
        if (state == State.OPENING && (activity.isFinishing || activity.isDestroyed)) {
            job?.cancel()
            job = null
            state = State.IDLE
        }
    }

    /** Un toque al widget: otra oportunidad tras cerrarla o fallar. */
    fun retry(context: Context) {
        if (state == State.OPENING) return
        pkg?.let {
            stuck -= it
            context.getSharedPreferences(STORE, Context.MODE_PRIVATE).edit { remove(KEY_FAILED + it) }
        }
        state = State.IDLE
        nudge++
    }

    /**
     * LiteDash quedó arriba (o dejó de estarlo), Android 10+. Arriba sin haberlo pedido = el botón de inicio, un toque
     * que la mandó atrás o la cerraron: el widget vuelve a pedir su lugar y, si su tarea ya no existe, queda cerrada.
     */
    fun onTop(isTop: Boolean) {
        if (!isTop || state != State.SHOWN) return
        scope.launch {
            delay(CLOSED_MS)
            if (state != State.SHOWN || job?.isActive == true || !MainActivity.topResumed) return@launch
            state = State.HIDDEN
            nudge++
        }
    }

    fun homePressed() {
        homeAt = SystemClock.elapsedRealtime()
        if (state == State.SHOWN && MainActivity.topResumed && job?.isActive != true) {
            state = State.HIDDEN
            nudge++
        }
    }

    private fun homeRecent(): Boolean = homeAt > 0 && SystemClock.elapsedRealtime() - homeAt < HOME_BLOCK_MS

    private fun stick(app: String, to: State) {
        stuck[app] = to
        if (app == pkg) state = to
    }

    /**
     * Se abrió completa: no se insiste en este arranque y, si pasa [FAILS_TO_KEEP] veces seguidas, tampoco tras reiniciar
     * (si no, en cada encendido taparía el inicio una vez). Una sola puede ser casualidad (el usuario abrió otra app justo
     * entonces): esa no se guarda como definitiva.
     */
    private fun fail(context: Context, app: String) {
        stick(app, State.FAILED)
        val store = context.getSharedPreferences(STORE, Context.MODE_PRIVATE)
        store.edit { putInt(KEY_FAILED + app, store.getInt(KEY_FAILED + app, 0) + 1) }
    }

    /** Quedó en ventana: lo que hubiera fallado antes fue casualidad. */
    private fun worked(context: Context, app: String) {
        val store = context.getSharedPreferences(STORE, Context.MODE_PRIVATE)
        if (store.contains(KEY_FAILED + app)) store.edit { remove(KEY_FAILED + app) }
    }

    private fun keepsFailing(context: Context, app: String): Boolean =
        context.getSharedPreferences(STORE, Context.MODE_PRIVATE).getInt(KEY_FAILED + app, 0) >= FAILS_TO_KEEP

    private fun interactive(context: Context): Boolean =
        runCatching { context.getSystemService(PowerManager::class.java).isInteractive }.getOrDefault(true)

    /** Renglón del reporte; null si nunca se usó en este arranque. */
    fun describe(): String? {
        val app = pkg ?: return null
        return "App en ventana: $state · $app · tareas=${tasks ?: "?"} · último=$last"
    }

    /** Crea una tarea propia vacía, anota su número y la quita; −1 si Android no dejó. */
    private fun mark(activity: Activity): Int = runCatching {
        val am = activity.getSystemService(ActivityManager::class.java)
        val size = am.appTaskThumbnailSize
        // Como documento nuevo y sin «excluir de recientes»: si no, en Android 10 la tarea no se crea (regresa −1).
        val intent = Intent(activity, AppWindowMarkActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_DOCUMENT or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
        val id = am.addAppTask(activity, intent, null, Bitmap.createBitmap(size.width, size.height, Bitmap.Config.ALPHA_8))
        for (task in am.appTasks) {
            val info = task.taskInfo ?: continue
            @Suppress("DEPRECATION")
            val taskId = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) info.taskId else info.id
            if (taskId == id) task.finishAndRemoveTask()
        }
        id
    }.getOrDefault(-1)

    @RequiresApi(MIN_SDK)
    private fun move(activity: Activity, range: IntRange, rect: Rect, mode: Int) {
        val am = activity.getSystemService(ActivityManager::class.java)
        // Un número que ya no existe no hace nada ni avisa. Ojo: uno vivo de otra app sí la traería (por eso el rango es de uno).
        for (id in range) runCatching { am.moveTaskToFront(id, 0, options(rect, mode)) }
    }

    /** LiteDash al frente: por su tarea y, además, abriéndose a sí misma (en Android 10 la orden sola no sube el inicio sobre una ventana libre). */
    private fun cover(activity: Activity) {
        runCatching { activity.getSystemService(ActivityManager::class.java).moveTaskToFront(activity.taskId, 0) }
        runCatching {
            activity.startActivity(
                Intent(activity, activity.javaClass).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NO_ANIMATION),
            )
        }
    }

    @RequiresApi(MIN_SDK)
    private fun options(rect: Rect, mode: Int): Bundle =
        ActivityOptions.makeBasic().setLaunchBounds(rect).toBundle().apply { putInt(KEY_WINDOWING, mode) }

    @Suppress("DEPRECATION")
    fun screen(activity: Activity): Rect =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Rect(activity.windowManager.maximumWindowMetrics.bounds)
        else android.graphics.Point().also { activity.windowManager.defaultDisplay.getRealSize(it) }.let { Rect(0, 0, it.x, it.y) }

    // El número se guarda por app: Android conserva las tareas recientes (y sus números) aunque LiteDash se cierre o la
    // pantalla se reinicie. Si ya no sirve, la orden no hace nada y se nota porque LiteDash sigue arriba.
    private fun restore(context: Context, app: String): IntRange? {
        val store = context.getSharedPreferences(STORE, Context.MODE_PRIVATE)
        val range = store.getInt(KEY_LOW + app, 0)..store.getInt(KEY_HIGH + app, -1)
        return range.takeIf { !it.isEmpty() }
    }

    private fun save(context: Context, app: String, range: IntRange) {
        context.getSharedPreferences(STORE, Context.MODE_PRIVATE).edit {
            putInt(KEY_LOW + app, range.first).putInt(KEY_HIGH + app, range.last)
        }
    }

    private fun forget(context: Context, app: String) {
        tasks = null
        context.getSharedPreferences(STORE, Context.MODE_PRIVATE).edit { remove(KEY_LOW + app).remove(KEY_HIGH + app) }
    }
}

/** La tarea vacía con la que [AppWindow] numera: nunca se ve (se quita antes de abrirse) y, si se abriera, se cierra. */
class AppWindowMarkActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        finish()
    }
}
