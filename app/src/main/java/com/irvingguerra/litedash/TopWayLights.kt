package com.irvingguerra.litedash

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Message
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext

/**
 * Los faros de fábrica de las pantallas TopWay: su MCU los avisa por TWUtil (código 0x204), no por un ajuste, así que
 * «Aprender luces» nunca los veía (reporte 983D56, donde el código sí contestó). Un solo enlace mientras alguien lo use
 * ([acquire]/[release], en el hilo principal), sin preguntar cada rato: el MCU avisa cuando cambian.
 *
 * Con el cable de los faros sin conectar el MCU dice siempre «apagados» y sería de día toda la noche: no se le cree hasta
 * que haya dicho «prendidos» una vez ([SEEN], se guarda).
 */
internal object TopWayLights {
    /** Faros prendidos; null = la pantalla no lo ha dicho o aún no se le cree (entonces manda la hora del sol). */
    var on by mutableStateOf<Boolean?>(null)
        private set

    private const val STORE = "car_bus"
    private const val SEEN = "topway_lights_seen"

    @Volatile private var users = 0
    @Volatile private var last: Boolean? = null
    @Volatile private var failure: String? = null
    private var link: TopWayLink? = null
    private var thread: HandlerThread? = null
    private val main = Handler(Looper.getMainLooper())

    fun acquire(context: Context) {
        if (users++ > 0 || !TopWayLink.available) return
        val app = context.applicationContext
        val worker = HandlerThread("topway-lights").also { it.start() }
        val opened = TopWayLink("litedash-lights", worker.looper, { heard(app, it) })
        thread = worker
        link = opened
        Handler(worker.looper).post { failure = opened.open(app, intArrayOf(TopWayLink.LIGHTS), intArrayOf(TopWayLink.LIGHTS)) }
    }

    fun release() {
        if (--users > 0) return
        val worker = thread ?: return
        val old = link
        thread = null
        link = null
        on = null
        last = null
        Handler(worker.looper).post {
            old?.close()
            worker.quitSafely()
        }
    }

    private fun heard(context: Context, m: Message) {
        val state = topWayLightsFrom(m.what, m.arg1) ?: return
        val store = context.getSharedPreferences(STORE, Context.MODE_PRIVATE)
        if (state && !store.getBoolean(SEEN, false)) store.edit().putBoolean(SEEN, true).apply()
        val believed = trustedLights(state, store.getBoolean(SEEN, false))
        main.post {
            if (link == null) return@post
            last = state
            on = believed
        }
    }

    /** Para el reporte (vacío si la pantalla no es TopWay). */
    fun describe(): String = if (!TopWayLink.available) "" else "; TopWay: " + when {
        failure != null -> failure
        users == 0 -> "sin usar"
        last == null -> "sin contestar"
        last == true -> "prendidas"
        else -> if (on == null) "apagadas (nunca vistas prendidas)" else "apagadas"
    }
}

/** 1 = prendidos, 0 = apagados; cualquier otra cosa no dice nada. */
internal fun topWayLightsFrom(what: Int, arg1: Int): Boolean? = when {
    what != TopWayLink.LIGHTS -> null
    arg1 == 1 -> true
    arg1 == 0 -> false
    else -> null
}

/** Lo que se le cree al MCU: «apagados» solo si ya se le vio decir «prendidos» ([seen]). */
internal fun trustedLights(state: Boolean, seen: Boolean): Boolean? = state.takeIf { it || seen }

/** Los faros de una TopWay mientras esté compuesto (también con otra app al frente); null en cualquier otra pantalla o si aún no contesta. */
@Composable
internal fun rememberTopWayLights(): Boolean? {
    if (!TopWayLink.available) return null
    val context = LocalContext.current
    DisposableEffect(Unit) {
        TopWayLights.acquire(context)
        onDispose { TopWayLights.release() }
    }
    return TopWayLights.on
}
