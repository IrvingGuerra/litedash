package com.irvingguerra.litedash

import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.os.Build
import android.provider.Settings
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.lifecycle.compose.LifecycleStartEffect
import com.irvingguerra.litedash.core.ui.Button
import com.irvingguerra.litedash.core.ui.Card
import com.irvingguerra.litedash.core.ui.Icon
import com.irvingguerra.litedash.core.ui.Icons
import com.irvingguerra.litedash.core.ui.Label
import com.irvingguerra.litedash.core.ui.LocalColors
import com.irvingguerra.litedash.core.ui.TilePadding
import com.irvingguerra.litedash.core.ui.Typography
import com.irvingguerra.litedash.feature.apps.App
import com.irvingguerra.litedash.feature.apps.AppIcon
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/** La ventana llena el widget entero: con margen se veía un marco raro alrededor de la app. */
private val WINDOW_INSET = 0.dp
/** Más chico que esto no cabe una app. */
private val WINDOW_MIN = 140.dp
/** El widget ya quieto (tras deslizar de página o acomodar) antes de mover la ventana. */
private const val PLACE_MS = 350L

/** Dibujando la vista previa del panel de opciones: ahí la ventana no se abre. */
val LocalWidgetPreview = compositionLocalOf { false }

private const val KEY_FORCE = "force"

/** Sube al cambiar «Probar de todos modos»: el widget y su engrane lo vuelven a leer. */
private var forceVersion by mutableIntStateOf(0)

/** «Probar de todos modos»: uno para todos los widgets. */
@Composable
private fun rememberForced(): Boolean {
    val context = LocalContext.current
    return remember(forceVersion) { context.getSharedPreferences(AppWindow.STORE, Context.MODE_PRIVATE).getBoolean(KEY_FORCE, false) }
}

private fun setForced(context: Context, on: Boolean) {
    context.getSharedPreferences(AppWindow.STORE, Context.MODE_PRIVATE).edit { putBoolean(KEY_FORCE, on) }
    forceVersion++
}

/**
 * Widget «App en ventana»: [app] viva sobre el widget, en una ventana libre de Android ([AppWindow]). Solo está encima
 * mientras el widget se ve tal cual: al abrir un panel, acomodar el inicio, cambiar de página o salir, se esconde.
 */
@Composable
fun AppWindowTile(d: Dependencies, id: String, app: App?, editing: Boolean, onPick: () -> Unit) {
    val context = LocalContext.current
    val forced = rememberForced()
    // Al volver de las opciones de desarrollador se vuelve a mirar.
    var looks by remember { mutableStateOf(0) }
    LifecycleStartEffect(Unit) {
        looks++
        onStopOrDispose { }
    }
    val supported = remember(looks, forced) { AppWindow.supported(context, forced) }
    Card(Modifier.fillMaxSize(), onClick = if (app == null) onPick else ({ AppWindow.retry(context) })) {
        when {
            // Antes de Android 10 no hay nada que prender (un inicio importado puede traer el widget).
            Build.VERSION.SDK_INT < AppWindow.MIN_SDK -> Message(null, null, stringResource(R.string.app_window_needs_android10))
            !supported -> Unsupported(onForce = { setForced(context, true) })
            app == null -> Message(null, null, stringResource(R.string.pick_app))
            editing || LocalWidgetPreview.current -> Message(d, app, app.name)
            else -> OneWindow(d, id, app) { Window(d, app) }
        }
    }
}

/**
 * Android mueve una sola ventana a la vez: con dos widgets a la vista, el segundo espera. El turno va por widget ([id]),
 * no por composición: si el mismo widget se vuelve a componer antes de soltarse el anterior, lo conserva.
 */
@Composable
private fun OneWindow(d: Dependencies, id: String, app: App, content: @Composable () -> Unit) {
    LaunchedEffect(windowOwner) { if (windowOwner == null) windowOwner = id }
    DisposableEffect(id) { onDispose { if (windowOwner == id) windowOwner = null } }
    if (windowOwner == id) content() else Message(d, app, stringResource(R.string.app_window_busy))
}

private var windowOwner by mutableStateOf<String?>(null)

@RequiresApi(AppWindow.MIN_SDK)
@Composable
private fun Window(d: Dependencies, app: App) {
    val activity = LocalContext.current.findActivity() ?: return
    val view = LocalView.current
    val density = LocalDensity.current
    var started by remember { mutableStateOf(false) }
    LifecycleStartEffect(Unit) {
        started = true
        onStopOrDispose { started = false }
    }
    var hole by remember { mutableStateOf<Rect?>(null) }
    var measured by remember { mutableStateOf(false) }
    val covered = LocalHomeCovered.current || LocalAlerts.current.showing
    val split = Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && activity.isInMultiWindowMode
    val place = hole.takeIf { started && !covered && !split }
    val state = AppWindow.state
    LaunchedEffect(place, app.pkg, AppWindow.nudge) {
        if (place == null) AppWindow.hide(activity) else {
            delay(PLACE_MS)
            AppWindow.show(activity, app.pkg, place)
        }
    }
    DisposableEffect(Unit) { onDispose { AppWindow.release(activity) } }
    val text = when {
        measured && hole == null -> stringResource(R.string.app_window_small)
        state == AppWindow.State.CLOSED -> stringResource(R.string.app_window_open, app.name)
        state == AppWindow.State.FAILED -> stringResource(R.string.app_window_failed, app.name)
        state == AppWindow.State.OUTSIDE -> stringResource(R.string.app_window_outside, app.name)
        else -> app.name
    }
    Column(
        Modifier.fillMaxSize().onGloballyPositioned {
            val b = it.boundsInWindow()
            val origin = IntArray(2).also(view.rootView::getLocationOnScreen)
            val tile = Rect(b.left.roundToInt(), b.top.roundToInt(), b.right.roundToInt(), b.bottom.roundToInt())
            val next = with(density) {
                AppWindow.hole(tile, origin[0], origin[1], WINDOW_INSET.roundToPx(), AppWindow.screen(activity), WINDOW_MIN.roundToPx())
            }
            measured = true
            if (next != hole) hole = next
        },
    ) { Message(d, app, text) }
}

/**
 * En el engrane del widget: regresar «Probar de todos modos» (15-A6). Solo si está puesto y la pantalla sigue sin
 * ventanas libres; al tocarlo el widget vuelve a decir cómo prenderlas.
 */
@Composable
internal fun AppWindowForceOption() {
    val context = LocalContext.current
    val forced = rememberForced()
    val native = remember { AppWindow.supported(context, forced = false) }
    if (!forced || native) return
    Button(stringResource(R.string.app_window_stop_trying), { setForced(context, false) })
}

/** El ícono de la app (o el de apps) y un renglón: lo que se ve detrás de la ventana o en su lugar. */
@Composable
private fun Message(d: Dependencies?, app: App?, text: String) {
    val c = LocalColors.current
    Column(
        Modifier.fillMaxSize().padding(TilePadding),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        if (d != null && app != null) AppIcon(d.apps, app, 48.dp) else Icon(Icons.apps, c.textMuted, 40.dp)
        Spacer(Modifier.height(10.dp))
        Label(text, Typography.small.copy(textAlign = TextAlign.Center), c.textMuted, maxLines = 3)
    }
}

/** La pantalla no tiene prendidas las ventanas libres: cómo prenderlas, o intentarlo de todos modos. */
@Composable
private fun Unsupported(onForce: () -> Unit) {
    val context = LocalContext.current
    val c = LocalColors.current
    Column(
        Modifier.fillMaxSize().padding(TilePadding),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
    ) {
        Label(stringResource(R.string.app_window_off_title), Typography.body.copy(textAlign = TextAlign.Center), maxLines = 2)
        Label(stringResource(R.string.app_window_off_steps), Typography.small.copy(textAlign = TextAlign.Center), c.textMuted, maxLines = 5)
        Button(stringResource(R.string.app_window_developer), {
            runCatching {
                context.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        })
        Button(stringResource(R.string.app_window_try), onForce)
    }
}
