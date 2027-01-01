package com.irvingguerra.litedash.feature.navigation

import android.annotation.SuppressLint
import android.app.Notification
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.service.notification.StatusBarNotification
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Lo que dice el aviso de la app de navegación: la siguiente vuelta y la llegada. */
@Immutable
data class TurnInstruction(
    val key: String,
    /** Normalmente la distancia a la vuelta ("300 m"). */
    val title: String,
    /** Normalmente la maniobra ("Gira a la derecha hacia Reforma"). */
    val text: String,
    /** Llegada, tiempo o distancia restante, si la app la pone. */
    val detail: String,
    /** La flecha de la maniobra que dibuja la app. */
    val arrow: Bitmap?,
)

/**
 * Lee la siguiente vuelta del aviso que Waze o Google Maps muestran mientras
 * navegan, para tenerla en el tablero sin abrir el mapa. Solo mira avisos de las apps
 * que [listens] acepta (se pregunta en cada aviso: la app elegida puede cambiar) y solo
 * mientras algo la usa ([use]/[release]); no guarda nada.
 */
class NavigationRepository(private val context: Context, private val listens: (String) -> Boolean) {
    /** La vuelta del aviso de una app que navega en la pantalla. */
    private var local by mutableStateOf<TurnInstruction?>(null)

    /**
     * La vuelta que manda el celular por LiteDash Connect (Maps o Waze navegando en el celular, PROTOCOLO_LINK.md §5m);
     * null = no navega o no está conectado. Se ve aunque nada escuche los avisos de la pantalla.
     */
    var phone by mutableStateOf<TurnInstruction?>(null)

    /** La que se ve: la de una app que navega en la pantalla gana a la del celular. */
    val instruction: TurnInstruction? get() = local ?: phone

    private var users = 0

    /** [active] son los avisos que ya están en pantalla al empezar a escuchar. */
    fun use(active: () -> List<StatusBarNotification>) {
        users++
        if (users == 1) active().forEach(::posted)
    }

    fun release() {
        users = (users - 1).coerceAtLeast(0)
        if (users == 0) local = null
    }

    fun posted(notification: StatusBarNotification) {
        if (users == 0 || !listens(notification.packageName)) return
        val n = notification.notification
        if (!navigates(notification.packageName, n.flags, n.category)) return
        val e = n.extras
        val title = e.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = (e.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: e.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty()
        if (title.isBlank() && text.isBlank()) return
        val detail = e.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString().orEmpty()
        if (onlyRunning(n.category, title, text, detail) { appName(notification.packageName) }) {
            // Dejó de guiar y el mismo aviso pasó a decir solo que está abierta: la vuelta de antes ya no vale.
            removed(notification)
            return
        }
        // Waze y Maps repiten el aviso a cada rato con lo mismo: si no cambió, ni se carga
        // la flecha (es un bitmap) ni se avisa a la pantalla.
        if (local?.says(notification.key, title, text, detail) == true) return
        local = TurnInstruction(
            key = notification.key,
            title = title,
            text = text,
            detail = detail,
            arrow = arrow(n),
        )
    }

    fun removed(notification: StatusBarNotification) {
        if (local?.key == notification.key) local = null
    }

    private fun appName(pkg: String): String = runCatching {
        context.packageManager.run { getApplicationLabel(getApplicationInfo(pkg, 0)).toString() }
    }.getOrDefault("")

    private fun arrow(n: Notification): Bitmap? = runCatching {
        val d = n.getLargeIcon()?.loadDrawable(context) ?: return null
        if (d is BitmapDrawable) return d.bitmap
        val side = (48 * context.resources.displayMetrics.density).toInt()
        Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888).also {
            d.setBounds(0, 0, side, side)
            d.draw(Canvas(it))
        }
    }.getOrNull()

    companion object {
        /** Los avisos de `adb shell cmd notification post` (para probar sin manejar). */
        const val TEST_PACKAGE = "com.android.shell"
    }
}

/**
 * ¿Es el aviso con el que navega una app? Waze y Maps navegan con un aviso fijo (o de categoría navegación); los demás
 * avisos no cuentan. CATEGORY_NAVIGATION (API 28) es solo un texto: en Android viejo la categoría llega vacía. Los de
 * prueba ([NavigationRepository.TEST_PACKAGE]) cuentan aunque no sean fijos (`cmd notification post` no los fija).
 */
@SuppressLint("InlinedApi")
internal fun navigates(pkg: String, flags: Int, category: String?): Boolean =
    flags and Notification.FLAG_ONGOING_EVENT != 0 || category == Notification.CATEGORY_NAVIGATION ||
        pkg == NavigationRepository.TEST_PACKAGE

/**
 * ¿Solo dice que la app está abierta («Waze · En ejecución»)? Va titulado con el nombre de la app y sin un solo número; una
 * vuelta trae distancia u hora de llegada, o la maniobra en el título. Con la categoría de navegación siempre cuenta.
 */
@SuppressLint("InlinedApi")
internal fun onlyRunning(category: String?, title: String, text: String, detail: String, appName: () -> String): Boolean =
    category != Notification.CATEGORY_NAVIGATION && (title + text + detail).none(Char::isDigit) &&
        title.trim().let { it.isNotEmpty() && it.equals(appName().trim(), ignoreCase = true) }

/** ¿Dice lo mismo que el aviso [key] con estos textos? (Waze y Maps lo repiten a cada rato sin cambios.) */
internal fun TurnInstruction.says(key: String, title: String, text: String, detail: String) =
    this.key == key && this.title == title && this.text == text && this.detail == detail
