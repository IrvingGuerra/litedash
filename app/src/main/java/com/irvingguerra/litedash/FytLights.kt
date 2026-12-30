package com.irvingguerra.litedash

import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.edit
import androidx.lifecycle.compose.LifecycleStartEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Los faros de fábrica de las pantallas FYT/SYU: con el cable de los faros (ILL) la pantalla escribe `car_mode` = 1 al
 * prenderlos y 0 al apagarlos. Solo en esa familia y solo sin nada aprendido ([rememberLightsNight]).
 *
 * Sin el cable se queda siempre en 0 y sería de día toda la noche: como en las TopWay ([trustedLights]), no se le cree
 * «apagados» hasta haberlo visto en «prendidos» una vez ([SEEN], se guarda).
 */
internal object FytLights {
    private val KEY = LightsKey("system", "car_mode")
    private const val STORE = "car_bus"
    private const val SEEN = "fyt_lights_seen"

    val uri get() = KEY.uri()

    /** Faros prendidos; null = la pantalla no lo dice o aún no se le cree (entonces manda la hora del sol). */
    fun read(context: Context): Boolean? {
        val state = fytLightsFrom(KEY.read(context)) ?: return null
        val store = context.getSharedPreferences(STORE, Context.MODE_PRIVATE)
        if (state && !store.getBoolean(SEEN, false)) store.edit { putBoolean(SEEN, true) }
        return trustedLights(state, store.getBoolean(SEEN, false))
    }

    /** Para el reporte (bloquea); null si no es FYT ni trae el ajuste. El valor va tal cual, para confirmar qué significa. */
    fun describe(context: Context): String? {
        val value = KEY.read(context)
        val fyt = SystemVolume.fyt(context)
        if (value == null && !fyt) return null
        val seen = context.getSharedPreferences(STORE, Context.MODE_PRIVATE).getBoolean(SEEN, false)
        return "FYT car_mode: ${value?.take(24) ?: "no"}; pantalla FYT=${if (fyt) "sí" else "no"}, visto prendido=${if (seen) "sí" else "no"}"
    }
}

/** `car_mode`: 1 = prendidos, 0 = apagados; cualquier otra cosa no dice nada. */
internal fun fytLightsFrom(value: String?): Boolean? = when (value) {
    "1" -> true
    "0" -> false
    else -> null
}

/** Los faros de una FYT mientras esté compuesto; null en cualquier otra pantalla (ahí no se escucha nada). */
@Composable
internal fun rememberFytLights(): Boolean? {
    val context = LocalContext.current
    // La familia se busca una vez por proceso y con varias consultas al sistema: en otro hilo.
    var fyt by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { fyt = withContext(Dispatchers.IO) { SystemVolume.fyt(context) } }
    if (!fyt) return null
    var on by remember { mutableStateOf(FytLights.read(context)) }
    DisposableEffect(Unit) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                on = FytLights.read(context)
            }
        }
        context.contentResolver.registerContentObserver(FytLights.uri, false, observer)
        on = FytLights.read(context)
        onDispose { context.contentResolver.unregisterContentObserver(observer) }
    }
    // Por si la pantalla escribe el ajuste sin avisar al observador: se vuelve a leer al regresar al frente.
    LifecycleStartEffect(Unit) {
        on = FytLights.read(context)
        onStopOrDispose { }
    }
    return on
}
