package com.irvingguerra.litedash.feature.music

import android.annotation.SuppressLint
import android.content.SharedPreferences
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap

/**
 * El seguro de los enlaces del firmware que pueden tumbar la app (TWUtil): se marca antes de abrir ([begin], escrito ya en
 * disco) y se quita al terminar ([end]). Si la marca se quedó, la app se cerró a medio abrir… o se cortó la corriente: al
 * apagar el auto pasa seguido, y antes vetaba el enlace para siempre (reportes B0D2DE, 70F2D9, BEF2C4). Por eso:
 * - en el mismo encendido, fue la app: no se abre;
 * - en otro encendido se vuelve a intentar, una sola vez seguida ([MAX_TRIES]); si la marca se queda otra vez, ya no.
 * Mientras este proceso lo está abriendo ([opening]) la marca no dice nada: quien pregunte desde otro hilo no lo ve vetado.
 */
class OpenGuard(private val store: SharedPreferences, private val key: String) {
    val blocked: Boolean
        get() = key !in opening && store.getBoolean(key, false) && vetoed(store.getInt(key + BOOT, UNKNOWN), boot(), store.getInt(key + TRIES, 1))

    @SuppressLint("ApplySharedPref") // commit a propósito: debe quedar escrito antes de abrir
    fun begin() {
        opening.add(key)
        val tries = if (store.getBoolean(key, false)) store.getInt(key + TRIES, 1) + 1 else 1
        store.edit().putBoolean(key, true).putInt(key + BOOT, boot()).putInt(key + TRIES, tries).commit()
    }

    fun end() {
        store.edit().putBoolean(key, false).remove(key + BOOT).remove(key + TRIES).apply()
        opening.remove(key)
    }

    companion object {
        private const val BOOT = "_boot"
        private const val TRIES = "_tries"
        const val UNKNOWN = -1
        private const val MAX_TRIES = 2

        /** Las marcas de lo que este proceso está abriendo ahora; si la app se cierra, se pierden y queda la del disco. */
        internal val opening: MutableSet<String> = Collections.newSetFromMap(ConcurrentHashMap())

        /** El número de encendido de la pantalla ([UNKNOWN] si no lo dice: Android 6); lo pone [MusicRepository]. */
        @Volatile var boot: () -> Int = { UNKNOWN }

        /**
         * Con la marca puesta en el encendido [marked] tras [tries] intentos seguidos, ¿no se abre en el encendido [now]? Una
         * marca de antes de la 1.15.3 no trae encendido: se le da otra oportunidad.
         */
        internal fun vetoed(marked: Int, now: Int, tries: Int): Boolean = now == UNKNOWN || marked == now || tries >= MAX_TRIES
    }
}
