package com.irvingguerra.litedash.feature.music

import android.content.Context

/**
 * El volumen del MCU de las pantallas NWD por su servicio de ajustes (el mismo de [NwdEqualizer]): código 6 con el
 * tipo 14 pone el nivel. Si el servicio no existe, no es el esperado o no contesta, [refused] y ya no se le manda
 * nada. Quien lo usa comprueba el nivel con lo que el MCU anota en los ajustes del sistema; sin probar en una NWD real.
 */
class NwdVolumeLink(context: Context) {
    /** Lo último que pasó con el servicio, para el reporte. */
    @Volatile var note = "-"
        private set
    private val binder = NwdBinder(
        context, NwdEqualizer.ACTION, NwdEqualizer.PACKAGE, NwdEqualizer.DESCRIPTOR, "volumen nwd",
    ) { note = it.substringAfter(": ") }

    /** El servicio no es el que se espera o no se deja conectar: ya no se intenta. */
    val refused: Boolean get() = binder.refused

    /** Pide [level]; [done] dice si el servicio lo aceptó (que suene se comprueba aparte). En el hilo principal. */
    fun set(level: Int, done: (Boolean) -> Unit) = binder.call(
        NwdEqualizer.CODE_SET, "nivel=$level",
        write = {
            it.writeInt(TYPE_VOLUME)
            it.writeInt(level)
        },
        read = { true }, key = TYPE_VOLUME,
    ) { done(it == true) }

    private companion object {
        /** El tipo del volumen general entre los ajustes de audio del servicio. */
        const val TYPE_VOLUME = 14
    }
}
