package com.irvingguerra.litedash

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.irvingguerra.litedash.feature.music.NwdVolumeLink

/**
 * El volumen que se oye en una NWD lo lleva su MCU y la tecla no siempre lo mueve (reporte 87765A): se le pide el nivel
 * a su servicio de ajustes ([NwdVolumeLink]) y se comprueba con lo que el MCU anota en los ajustes del sistema
 * ([McuVolume]). Si no lo confirma, ese toque va por la tecla, como antes; dos fallos seguidos sin ningún acierto y ya
 * no se le pide ([WRITE_NO]). Todo en el hilo principal.
 */
internal object NwdVolume {
    /** El MCU ya obedeció alguna vez: la barra se puede arrastrar. */
    var obeys by mutableStateOf(false)
        private set
    /** Hay un nivel pedido sin comprobar: mientras, lo que anote el MCU no regresa la barra. */
    val pending: Boolean get() = asked != null

    private var link: NwdVolumeLink? = null
    private var app: Context? = null
    private var writes: String? = null
    private var written = 0
    private var last = "-"
    private var asked: Int? = null
    private var from = 0
    private var misses = 0
    private var settled: ((Boolean) -> Unit)? = null
    private val main = Handler(Looper.getMainLooper())
    private val verify = Runnable { verified() }

    /** Lo que ya se sabe de esta pantalla (se guarda entre arranques). */
    fun load(context: Context) {
        if (writes != null) return
        app = context.applicationContext
        writes = store(context).getString(KEY_WRITES, null) ?: WRITE_UNTRIED
        obeys = writes == WRITE_OK
    }

    /**
     * Pide [target] con el MCU en [now]. Regresa false si no se le puede pedir (entonces va por la tecla, como siempre).
     * [done] avisa al comprobarlo: false = el MCU no lo confirmó.
     */
    fun set(context: Context, now: McuVolume, target: Int, done: (Boolean) -> Unit): Boolean {
        load(context)
        if (writes == WRITE_NO) return false
        val opened = link ?: NwdVolumeLink(context.applicationContext).also { link = it }
        if (opened.refused) return false
        val wanted = target.coerceIn(0, now.max)
        if (wanted == (asked ?: now.level)) return true
        if (asked == null) from = now.level
        asked = wanted
        settled = done
        written++
        main.removeCallbacks(verify)
        opened.set(wanted) { accepted ->
            if (asked != wanted) return@set
            if (accepted) main.postDelayed(verify, VERIFY_MS) else verified()
        }
        return true
    }

    private fun verified() {
        val wanted = asked ?: return
        val read = app?.let(McuVolume::read)?.level
        val confirmed = read == wanted
        val before = writes ?: WRITE_UNTRIED
        val now = writeVerdict(before, confirmed, if (confirmed) 0 else ++misses)
        if (confirmed) misses = 0
        if (now != before) app?.let { store(it).edit().putString(KEY_WRITES, now).apply() }
        writes = now
        obeys = now == WRITE_OK
        last = "$from→$wanted leído ${read ?: "?"}"
        asked = null
        val done = settled
        settled = null
        done?.invoke(confirmed)
    }

    /** Para el reporte; solo en pantallas NWD. */
    fun describe(): String = nwdVolumeLine(writes ?: WRITE_UNTRIED, written, last, link?.note)

    private fun store(context: Context) = context.getSharedPreferences(STORE, Context.MODE_PRIVATE)

    private const val STORE = "car_bus"
    private const val KEY_WRITES = "nwd_volume_writes"
    /** Lo que se espera a que el MCU anote el nivel pedido (el kernel lo anota con retraso). */
    private const val VERIFY_MS = 700L
}

/** El renglón del reporte: si el MCU obedece, cuántos niveles se le pidieron, el último y lo que dijo su servicio. */
internal fun nwdVolumeLine(writes: String, written: Int, last: String, service: String?): String =
    "Volumen del chip (NWD): escritura=$writes, enviados=$written, último=$last, servicio=${service ?: "sin abrir"}"
