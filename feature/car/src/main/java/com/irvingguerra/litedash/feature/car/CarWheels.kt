package com.irvingguerra.litedash.feature.car

import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import org.json.JSONObject

/**
 * Dónde pisa cada rueda en cada cuadro del giro (`wheels.json`, aparte del paquete: lo saca el
 * estudio con `ruedas.py`). Cuadros en el orden 00, m00, 01, m01…; por rueda x, y en fracción del
 * cuadro y si se ve o la tapa el auto. [aspect] = ancho / alto del cuadro.
 */
@Immutable
class CarWheels private constructor(val frames: Int, private val aspect: Float, private val data: List<FloatArray>) {

    /**
     * Las cuatro ruedas del cuadro [k] (de [frames]) con el auto dibujado en una caja de [size]
     * como lo dibuja el giro: centrado y sin deformar.
     */
    fun spots(k: Int, size: Size): WheelSpots {
        val w = minOf(size.width, size.height * aspect)
        val h = w / aspect
        val left = (size.width - w) / 2
        val top = (size.height - h) / 2
        val i = k.mod(frames) * 3
        return WheelSpots(
            data.map { Offset(left + it[i] * w, top + it[i + 1] * h) },
            data.map { it[i + 2] > 0.5f },
        )
    }

    /**
     * La elipse del piso por donde pasan las ruedas en la vuelta: centro y semiejes (x, y, rx, ry) en fracción del
     * cuadro. Es donde va la plataforma ([CarStage]).
     */
    val ground: FloatArray by lazy {
        var x0 = 1f; var x1 = 0f; var y0 = 1f; var y1 = 0f
        for (d in data) for (i in 0 until frames) {
            val x = d[i * 3]; val y = d[i * 3 + 1]
            x0 = minOf(x0, x); x1 = maxOf(x1, x); y0 = minOf(y0, y); y1 = maxOf(y1, y)
        }
        floatArrayOf((x0 + x1) / 2, (y0 + y1) / 2, (x1 - x0) / 2, (y1 - y0) / 2)
    }

    companion object {
        /** El orden de [WheelSpots]: delantera izquierda, delantera derecha, trasera izquierda, trasera derecha. */
        private val KEYS = listOf("fl", "fr", "rl", "rr")

        /**
         * La versión que se necesita: un archivo anterior no cuenta como bajado y se vuelve a bajar
         * (2 = las ruedas del lado que se ve en diagonal ya no salen como tapadas).
         */
        private const val VERSION = 2

        /**
         * null si el archivo no sirve: otro formato, cortado, de una versión anterior o de otro giro
         * (no trae los medios pasos de los [spin] cuadros del paquete).
         */
        fun parse(text: String, spin: Int): CarWheels? = runCatching {
            val o = JSONObject(text)
            check(o.optInt("version", 1) >= VERSION)
            val frames = o.getInt("frames")
            check(frames == spin * 2)
            val data = KEYS.map { key ->
                val a = o.getJSONArray(key)
                check(a.length() == frames * 3)
                FloatArray(a.length()) { a.getDouble(it).toFloat() }
            }
            CarWheels(frames, o.getDouble("aspect").toFloat(), data)
        }.getOrNull()
    }
}

/** Las cuatro ruedas en el cuadro que se ve: dónde pisan (en píxeles de la pieza) y si se ven. */
@Immutable
class WheelSpots(val points: List<Offset>, val visible: List<Boolean>)
