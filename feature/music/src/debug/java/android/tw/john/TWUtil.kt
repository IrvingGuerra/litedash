package android.tw.john

import android.os.Handler

/**
 * SOLO EN DEBUG: imitación del enlace de las pantallas TopWay para probar el perfil de la radio en
 * el emulador (frecuencia, nombre RDS, siguiente/anterior y audio). En la APK publicada no existe.
 */
@Suppress("unused", "UNUSED_PARAMETER") // se llama por reflexión, con la firma del firmware
class TWUtil(type: Int) {
    private var handler: Handler? = null
    private var frequency = 9110
    private var on = false

    private var lights = 0

    /** Los faros de mentiras: `adb shell setprop debug.litedash.lights 1`; se revisan cada segundo y avisan al cambiar. */
    private val watchLights = object : Runnable {
        override fun run() {
            val now = readLights()
            if (now != lights) {
                lights = now
                send(0x204, now, 0)
            }
            val heard = readVolume()
            if (heard != volume) {
                volume = heard
                heard.split('/').mapNotNull { it.toIntOrNull() }.takeIf { it.size == 2 }?.let {
                    chipLevel = it[0]
                    send(0x203, it[0], it[1])
                }
            }
            handler?.postDelayed(this, 1000)
        }
    }

    private var volume = ""
    private var chipLevel = 10
    private var chipMute = 0

    private fun deaf(): Boolean = runCatching {
        Class.forName("android.os.SystemProperties").getMethod("get", String::class.java).invoke(null, "debug.litedash.volume.deaf") as String
    }.getOrNull() == "1"

    /** La perilla de mentiras: `adb shell setprop debug.litedash.volume 12/30` (nivel/máximo); avisa al cambiar. */
    private fun readVolume(): String = runCatching {
        Class.forName("android.os.SystemProperties").getMethod("get", String::class.java).invoke(null, "debug.litedash.volume") as String
    }.getOrDefault("")

    private fun readLights(): Int = runCatching {
        Class.forName("android.os.SystemProperties").getMethod("get", String::class.java).invoke(null, "debug.litedash.lights") as String
    }.getOrNull()?.toIntOrNull() ?: 0

    fun open(codes: ShortArray): Int {
        listensToLights = 0x204.toShort() in codes || 0x203.toShort() in codes
        return 0
    }

    private var listensToLights = false
    fun start() = Unit
    fun stop() = Unit
    fun close() = Unit

    fun removeHandler(tag: String) {
        handler?.removeCallbacks(watchLights)
        handler = null
    }

    fun addHandler(tag: String, h: Handler) {
        handler = h
        if (listensToLights) h.postDelayed(watchLights, 1000)
    }

    fun write(what: Int, a1: Int): Int = write(what, a1, 0)

    fun write(what: Int, a1: Int, a2: Int): Int {
        when {
            what == 1025 && a1 == 255 -> {
                send(1025, 1, 0)
                send(1025, 2, frequency)
            }
            what == 1028 && a1 == 255 -> send(1028, 0, 0, "LiteDash FM $frequency")
            what == 1025 && a1 == 1 -> {
                frequency += if (a2 == 0) 20 else -20
                send(1025, 2, frequency)
                send(1028, 0, 0, "LiteDash FM $frequency")
            }
            // Lo del auto (diagnóstico CAN del reporte): faros y 22 °C afuera.
            what == 0x204 && a1 == 255 -> {
                lights = readLights()
                send(0x204, lights, 0)
            }
            // El volumen del chip: preguntar, poner el nivel y silenciar, como la barra de fábrica. Con
            // `setprop debug.litedash.volume.deaf 1` no obedece (para probar que LiteDash regresa a Android).
            what == 0x203 && a1 == 255 -> send(0x203, chipLevel or chipMute, 30)
            what == 0x203 && a1 == 1 && !deaf() -> {
                chipLevel = a2.coerceIn(0, 30)
                send(0x203, chipLevel or chipMute, 30)
            }
            what == 0x203 && a1 == 0 && !deaf() -> {
                chipMute = if (a2 != 0) Int.MIN_VALUE else 0
                send(0x203, chipLevel or chipMute, 30)
            }
            what == 0x508 && a1 == 255 -> send(0x508, 0, 0, byteArrayOf(0, 22))
            what == 0x9E00 -> {
                on = a1 == 0x0A
                send(769, if (on) 1 else 0, 0)
            }
        }
        return 0
    }

    private fun send(what: Int, a1: Int, a2: Int, obj: Any? = null) {
        handler?.let { it.sendMessage(it.obtainMessage(what, a1, a2, obj)) }
    }
}
