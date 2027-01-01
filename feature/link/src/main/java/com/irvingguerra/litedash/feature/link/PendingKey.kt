package com.irvingguerra.litedash.feature.link

/**
 * La llave del QR (o del código tecleado) que aún no saluda con ningún celular. El celular la guarda en cuanto el
 * usuario acepta, así que la pantalla también la conserva y busca con ella aunque se cierre Ajustes → Celular (unirse
 * al hotspot saca de ahí) o LiteDash se cierre: antes se olvidaba y el celular quedaba vinculado solo de su lado, sin
 * un solo intento de la pantalla (reportes 8E841B, 69BE11 y otros siete).
 *
 * Cuánto vive no usa la hora: en pantallas sin pila la hora brinca años justo al unirse a una red. Cuenta el reloj de
 * arranque ([LIFE_MS]) y, entre cierres, cuántas veces se ha leído del disco ([MAX_STARTS]).
 */
internal class PendingKey(
    val bytes: ByteArray,
    /** Reloj de arranque al hacerla o al leerla del disco. */
    private val since: Long,
    /** Veces que se ha leído del disco: 0 = es de esta vez. */
    val starts: Int = 0,
) {
    fun alive(now: Long): Boolean = now - since in 0 until LIFE_MS && starts <= MAX_STARTS

    /** Para el reporte: hace cuántos minutos (en esta vez) y cuántos arranques lleva. */
    fun describe(now: Long): String = "hace ${(now - since) / 60_000} min, arranques=$starts"

    companion object {
        const val LIFE_MS = 24 * 60 * 60_000L
        const val MAX_STARTS = 5

        /** La guardada, ya con este arranque contado; null si no sirve (dañada) o ya venció. */
        fun restored(bytes: ByteArray?, starts: Int, now: Long): PendingKey? =
            bytes?.takeIf { it.size == LinkProtocol.KEY_BYTES }?.let { PendingKey(it, now, starts + 1) }?.takeIf { it.alive(now) }
    }
}
