package com.irvingguerra.litedash.feature.music

import android.content.Context
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * El ecualizador de las pantallas NWD: su servicio de ajustes (`com.nwd.setting.service`, interfaz `SettingFeature`)
 * guarda graves, medios, agudos, el ajuste de fábrica, balance, fader y loudness en su amplificador. Código 6 pone
 * (tipo, valor) y 7 lee (tipo → valor, −1 si falla). Solo en la familia NWD con el servicio instalado
 * ([MusicRepository.equalizer]); sin probar en una NWD real.
 */
class NwdEqualizer internal constructor(context: Context, trace: (String) -> Unit) {
    private val binder = NwdBinder(context, ACTION, PACKAGE, DESCRIPTOR, "ecualizador nwd", trace)

    /** Lo que se ajusta: su tipo para el servicio y sus valores. */
    enum class Setting(val type: Int, val range: IntRange) {
        BASS(2, TONE), MID(1, TONE), TREBLE(0, TONE),
        PRESET(5, 0..8),
        BALANCE(13, TONE), FADER(12, TONE),
        LOUDNESS(17, 0..1),
    }

    /** Lo que tiene el amplificador ahora; los que no contestan no van. Vacío = el servicio no contestó. */
    suspend fun read(): Map<Setting, Int> {
        val values = LinkedHashMap<Setting, Int>()
        for (s in Setting.entries) {
            val v = suspendCancellableCoroutine { cont ->
                binder.call(CODE_GET, "leer ${s.name.lowercase()}", { it.writeInt(s.type) }, { it.readInt() }) { cont.resume(it) }
            }
            if (binder.refused) break
            if (v != null && v in s.range) values[s] = v
        }
        return values
    }

    /** Pone [value] (se acota a su rango). */
    fun set(setting: Setting, value: Int) {
        val v = value.coerceIn(setting.range)
        // Mientras espera la conexión, solo el último valor de cada ajuste (no el de otro ajuste).
        binder.send(CODE_SET, "${setting.name.lowercase()}=$v", key = setting) {
            it.writeInt(setting.type)
            it.writeInt(v)
        }
    }

    /**
     * Las 10 bandas del DSP ([BAND_HZ], de grave a agudo), 0–6 con el centro en [BAND_CENTER]; null si alguna no contesta
     * (el servicio de esa pantalla no las tiene). Códigos 31 pone / 32 lee con el tipo 11 + banda en un byte;
     * sin probar en una NWD real.
     */
    suspend fun readBands(): List<Int>? {
        val bands = ArrayList<Int>(BAND_HZ.size)
        for (band in BAND_HZ.indices) {
            val v = suspendCancellableCoroutine { cont ->
                binder.call(CODE_GET_BAND, "leer banda ${BAND_HZ[band]}", { it.writeByte(bandType(band)) }, { it.readInt() }) { cont.resume(it) }
            }
            if (v == null || v !in BAND_RANGE) return null
            bands += v
        }
        return bands
    }

    /** Pone la banda [band] en [value] (se acota a 0–6). Para que el DSP la respete, el ajuste de fábrica va en Personalizado. */
    fun setBand(band: Int, value: Int) {
        if (band !in BAND_HZ.indices) return
        val v = value.coerceIn(BAND_RANGE)
        binder.send(CODE_SET_BAND, "banda ${BAND_HZ[band]}=$v", key = "band$band") {
            it.writeByte(bandType(band))
            it.writeByte(v.toByte())
        }
    }

    private fun bandType(band: Int) = (BAND_TYPE_FIRST + band).toByte()

    companion object {
        const val PACKAGE = "com.nwd.setting.service"
        internal const val ACTION = "com.nwd.setting.service.ACTION_SETTING_SERVICE"
        internal const val DESCRIPTOR = "com.nwd.setting.service.SettingFeature"
        internal const val CODE_SET = 6
        private const val CODE_GET = 7
        /** Graves, medios, agudos, balance y fader: 0–14 con el centro en [CENTER]. */
        private val TONE = 0..14
        const val CENTER = 7
        private const val CODE_SET_BAND = 31
        private const val CODE_GET_BAND = 32
        /** Tipo de la primera banda (32 Hz); la décima (16 kHz) es 20. */
        private const val BAND_TYPE_FIRST = 11
        /** Las frecuencias de las 10 bandas, en Hz. */
        val BAND_HZ = intArrayOf(32, 64, 125, 250, 500, 1_000, 2_000, 4_000, 8_000, 16_000)
        val BAND_RANGE = 0..6
        const val BAND_CENTER = 3
        /** El ajuste de fábrica «Personalizado» (lo que la persona mueve a mano). */
        const val PRESET_CUSTOM = 0
    }
}
