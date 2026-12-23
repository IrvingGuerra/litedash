package com.irvingguerra.litedash

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.hardware.Sensor
import android.hardware.SensorManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.media.MediaRecorder
import android.net.wifi.WifiManager
import android.os.Build
import com.irvingguerra.litedash.feature.music.FactoryAudio

/**
 * Qué cámaras tiene esta pantalla, para saber qué le serviría a la mayoría antes de hacer la DVR o abrir la vista 360:
 * las que Android enseña (integradas, AHD o USB si el fabricante las expone), las USB de video conectadas y las apps de
 * fábrica de DVR y de vista 360. Solo se mide (reporte y estadísticas): no pide el permiso de cámara, no abre ninguna
 * cámara ni pide permiso de USB. Bloquea (consultas al sistema): se llama fuera del hilo principal.
 */
object CameraProbe {
    const val NONE = "none"
    private const val APP_MAX = 64

    /** Lo que Android enseña: cuántas cámaras y cuántas de ellas son externas (USB o entrada de video). */
    private class Seen(val cameras: Int, val external: Int, val lines: List<String>)

    /** Para las estadísticas: «c2=2,ext=1,usb=1» (cámaras de Android, cuántas son externas, USB de video conectadas). */
    fun summary(context: Context): String {
        val seen = android(context)
        return code(seen?.cameras, seen?.external, usbVideo(context)?.size)
    }

    /** Un número que Android no dejó leer va como «?». */
    internal fun code(cameras: Int?, external: Int?, usb: Int?): String =
        "c2=${cameras ?: "?"},ext=${external ?: "?"},usb=${usb ?: "?"}"

    /** La app de DVR de fábrica ("com.xx.dvr"…) o [NONE]. */
    fun dvrApp(context: Context): String = pick(FactoryAudio.systemLaunchable(context), DVR_WORDS).take(APP_MAX)

    /** La app de vista 360 de fábrica ("com.xx.avm"…) o [NONE]. */
    fun aroundApp(context: Context): String = pick(FactoryAudio.systemLaunchable(context), AROUND_WORDS).take(APP_MAX)

    /** De las apps del sistema, la primera (por orden alfabético) que lleva alguna de [words] en su nombre técnico. */
    internal fun pick(system: Set<String>, words: List<String>): String =
        system.filter { matches(it, words) }.minOrNull() ?: NONE

    /** Todas las apps del sistema que parecen de cámara (DVR, 360, reversa, entrada de video), para el reporte. */
    internal fun candidates(system: Set<String>): List<String> =
        system.filter { matches(it, DVR_WORDS + AROUND_WORDS + OTHER_WORDS) }.sorted()

    // Sin el prefijo ("com."): si no, «com» daría por buena cualquier palabra corta. «qihoo360» no es una vista 360.
    private fun matches(pkg: String, words: List<String>): Boolean {
        val name = pkg.lowercase().substringAfter('.')
        return "qihoo" !in name && words.any { it in name }
    }

    /** Renglones del reporte. */
    fun describe(context: Context): String = buildString {
        val seen = android(context)
        val usb = usbVideo(context)
        append("Cámaras: ").append(code(seen?.cameras, seen?.external, usb?.size))
        append(", acelerómetro=").append(yes(accelerometer(context)))
        append(", dos Wi‑Fi a la vez=").append(twoWifi(context))
        val apps = candidates(FactoryAudio.systemLaunchable(context))
        append("\nApps de cámara de fábrica: ").append(apps.joinToString().ifEmpty { "ninguna" })
        seen?.lines?.forEach { append("\n  cámara ").append(it) }
        usb?.forEach { append("\n  USB de video ").append(it) }
    }

    private fun android(context: Context): Seen? = runCatching {
        val manager = context.getSystemService(CameraManager::class.java) ?: return null
        val ids = manager.cameraIdList
        var external = 0
        val lines = ids.map { id ->
            runCatching {
                val c = manager.getCameraCharacteristics(id)
                val facing = c.get(CameraCharacteristics.LENS_FACING)
                if (facing == CameraCharacteristics.LENS_FACING_EXTERNAL) external++
                val sizes = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                val video = sizes?.getOutputSizes(MediaRecorder::class.java)?.maxByOrNull { it.width * it.height }
                val photo = sizes?.getOutputSizes(ImageFormat.JPEG)?.maxByOrNull { it.width * it.height }
                val fps = c.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)?.maxOfOrNull { it.upper }
                "$id: ${facing(facing)}, nivel=${level(c.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL))}, " +
                    "video=${video ?: "?"}, foto=${photo ?: "?"}, fps=${fps ?: "?"}, giro=${c.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: "?"}"
            }.getOrElse { "$id: sin leer (${it.javaClass.simpleName})" }
        }
        Seen(ids.size, external, lines)
    }.getOrNull()

    private fun facing(value: Int?) = when (value) {
        CameraCharacteristics.LENS_FACING_FRONT -> "frente"
        CameraCharacteristics.LENS_FACING_BACK -> "atrás"
        CameraCharacteristics.LENS_FACING_EXTERNAL -> "externa"
        else -> "?"
    }

    private fun level(value: Int?) = when (value) {
        CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY -> "legacy"
        CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> "limited"
        CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> "full"
        CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> "3"
        CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_EXTERNAL -> "external"
        else -> "?"
    }

    /** Los aparatos USB con alguna interfaz de video (UVC): «1234:abcd, isócrona» (cómo manda el video decide si se puede leer). */
    private fun usbVideo(context: Context): List<String>? = runCatching {
        val manager = context.getSystemService(UsbManager::class.java) ?: return null
        manager.deviceList.values.mapNotNull(::videoLine)
    }.getOrNull()

    private fun videoLine(device: UsbDevice): String? {
        val video = (0 until device.interfaceCount).map(device::getInterface).filter { it.interfaceClass == UsbConstants.USB_CLASS_VIDEO }
        if (video.isEmpty()) return null
        val types = video.flatMap { i -> (0 until i.endpointCount).map { i.getEndpoint(it).type } }.toSet()
        val how = listOfNotNull(
            "isócrona".takeIf { UsbConstants.USB_ENDPOINT_XFER_ISOC in types },
            "bulk".takeIf { UsbConstants.USB_ENDPOINT_XFER_BULK in types },
        ).joinToString("+").ifEmpty { "sin flujo" }
        return "%04x:%04x, %s".format(device.vendorId, device.productId, how)
    }

    private fun accelerometer(context: Context): Boolean? = runCatching {
        context.getSystemService(SensorManager::class.java)?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) != null
    }.getOrNull()

    /** Si puede estar en dos redes Wi‑Fi a la vez (la de una dashcam Wi‑Fi sin perder el internet); Android 12+. */
    private fun twoWifi(context: Context): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return "no (Android viejo)"
        if (!context.packageManager.hasSystemFeature(PackageManager.FEATURE_WIFI)) return "no (sin Wi‑Fi)"
        return yes(runCatching { context.applicationContext.getSystemService(WifiManager::class.java)?.isStaConcurrencyForLocalOnlyConnectionsSupported }.getOrNull())
    }

    private fun yes(value: Boolean?) = when (value) {
        null -> "?"
        true -> "sí"
        false -> "no"
    }

    private val DVR_WORDS = listOf("dvr", "dashcam", "carcorder", "carrecord", "drivingrecord")
    private val AROUND_WORDS = listOf("avm", "360", "panoram", "aroundview", "surround", "birdview")
    private val OTHER_WORDS = listOf("camera", "avin", "backcar", "reverse", "cvbs")
}
