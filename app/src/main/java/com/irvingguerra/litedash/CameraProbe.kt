package com.irvingguerra.litedash

import android.content.Context
import android.content.Intent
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
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/**
 * Qué cámaras tiene esta pantalla, para saber qué le serviría a la mayoría antes de hacer la DVR o abrir la vista 360:
 * las que Android enseña (integradas, AHD o USB si el fabricante las expone), las USB de video conectadas y las apps de
 * fábrica de DVR y de vista 360. Solo se mide (reporte y estadísticas): no pide el permiso de cámara, no abre ninguna
 * cámara ni pide permiso de USB. Bloquea hasta [WAIT_MS]: se llama fuera del hilo principal.
 */
object CameraProbe {
    const val NONE = "none"
    private const val APP_MAX = 64

    /** Lo más que se espera al sistema: un servicio de cámaras trabado no debe detener el reporte ni las estadísticas. */
    private const val WAIT_MS = 2_000L

    /**
     * Desde Android 9 leer los datos de una cámara no la toca; antes, con cámaras viejas, el sistema podía abrirla por
     * dentro (y quitársela a la DVR de fábrica que graba): ahí solo se cuentan.
     */
    private const val DETAILS_MIN_SDK = Build.VERSION_CODES.P

    /** Una consulta que no contestó sigue viva en su hilo: mientras tanto no se lanza otra. */
    private val busy = AtomicBoolean(false)

    /** Para las estadísticas: «c2=2,usb=1» (cámaras que enseña Android y USB de video conectadas); solo se cuentan. */
    fun summary(context: Context): String =
        within { code(cameraIds(context)?.size, usbVideo(context)?.size) }.value ?: code(null, null)

    /** Un número que Android no dejó leer va como «?». */
    internal fun code(cameras: Int?, usb: Int?): String = "c2=${cameras ?: "?"},usb=${usb ?: "?"}"

    /** La app de DVR de fábrica ("com.xx.dvr"…) entre las apps del sistema [system], o [NONE]. */
    fun dvrApp(system: Set<String>): String = pick(system, DVR_WORDS).take(APP_MAX)

    /** La app de vista 360 de fábrica ("com.xx.avm"…) entre las apps del sistema [system], o [NONE]. */
    fun aroundApp(system: Set<String>): String = pick(system, AROUND_WORDS).take(APP_MAX)

    /** De las apps del sistema, la primera (por orden alfabético) que lleva alguna de [words] en su nombre técnico. */
    internal fun pick(system: Set<String>, words: List<String>): String =
        system.filter { matches(it, words) }.minOrNull() ?: NONE

    /** Todas las apps del sistema que parecen de cámara (DVR, 360, reversa, entrada de video), para el reporte. */
    internal fun candidates(system: Set<String>): List<String> =
        system.filter { matches(it, DVR_WORDS + AROUND_WORDS + OTHER_WORDS) }.sorted()

    // Por partes del nombre ("com.car.avm_view" → car, avm, view) y solo al principio o al final de una parte: «avm»
    // suelto dentro de "navmanager" o «avin» dentro de "navinfo" no cuentan. El prefijo ("com") tampoco, ni el antivirus
    // «qihoo360», que no es una vista 360.
    private fun matches(pkg: String, words: List<String>): Boolean {
        val name = pkg.lowercase()
        if ("qihoo" in name) return false
        return name.split('.', '_').drop(1).any { part -> words.any { part.startsWith(it) || part.endsWith(it) } }
    }

    /** Renglones del reporte. Nunca falla: lo que no se pudo leer se dice. */
    fun describe(context: Context): String = runCatching {
        // Las apps se leen aparte: una cámara trabada no debe borrarlas del reporte.
        val apps = candidates(FactoryAudio.systemLaunchable(context)).joinToString().ifEmpty { "ninguna" }
        val answer = within { read(context) }
        val (devices, details) = answer.value ?: ("Cámaras: ${answer.problem}" to "")
        "$devices\nApps de cámara de fábrica: $apps\nApps de DVR instaladas: ${installedDvr(context)}$details"
    }.getOrElse { "Cámaras: no se pudo leer (${it.javaClass.simpleName})" }

    /** El primer renglón y, aparte, el detalle de cada cámara y USB (en el reporte van después de las apps). */
    private fun read(context: Context): Pair<String, String> {
        val ids = cameraIds(context)
        val usb = usbVideo(context)
        val devices = "Cámaras: ${code(ids?.size, usb?.size)}, acelerómetro=${yes(accelerometer(context))}, dos Wi‑Fi a la vez=${twoWifi(context)}"
        return devices to buildString {
            if (Build.VERSION.SDK_INT >= DETAILS_MIN_SDK) ids?.forEach { append("\n  cámara ").append(details(context, it)) }
            else if (!ids.isNullOrEmpty()) append("\n  cámaras ").append(ids.joinToString()).append(" (sin detalle en este Android)")
            usb?.forEach { append("\n  USB de video ").append(it) }
            usbAll(context)?.forEach { append("\n  USB ").append(it) }
        }
    }

    /** Lo que contestó [within], o por qué no hay respuesta ([problem], para el reporte). */
    internal class Answer<T : Any>(val value: T?, val problem: String = "")

    /** Corre [block] en un hilo desechable y espera a lo más [waitMs]; sin valor si no contestó, falló o hay otro en curso. */
    internal fun <T : Any> within(waitMs: Long = WAIT_MS, block: () -> T): Answer<T> {
        if (!busy.compareAndSet(false, true)) return Answer(null, "sin leer, hay otra lectura en curso")
        val result = AtomicReference<Answer<T>?>()
        val worker = thread(isDaemon = true, name = "camera-probe") {
            try {
                result.set(runCatching { Answer<T>(block()) }.getOrElse { Answer<T>(null, "no se pudo leer (${it.javaClass.simpleName})") })
            } finally {
                busy.set(false)
            }
        }
        runCatching { worker.join(waitMs) }
        return result.get() ?: Answer(null, "el sistema no contestó en ${waitMs / 1000} s")
    }

    /** Los ids de las cámaras que Android enseña (pedir la lista no toca ninguna cámara); null si no se pudo leer. */
    private fun cameraIds(context: Context): List<String>? = runCatching {
        context.getSystemService(CameraManager::class.java)?.cameraIdList?.toList()
    }.getOrNull()

    private fun details(context: Context, id: String): String = runCatching {
        val c = context.getSystemService(CameraManager::class.java).getCameraCharacteristics(id)
        val sizes = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        val video = sizes?.getOutputSizes(MediaRecorder::class.java)?.maxByOrNull { it.width * it.height }
        val photo = sizes?.getOutputSizes(ImageFormat.JPEG)?.maxByOrNull { it.width * it.height }
        val fps = c.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)?.maxOfOrNull { it.upper }
        "$id: ${facing(c.get(CameraCharacteristics.LENS_FACING))}, nivel=${level(c.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL))}, " +
            "video=${video ?: "?"}, foto=${photo ?: "?"}, fps=${fps ?: "?"}, giro=${c.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: "?"}"
    }.getOrElse { "$id: sin leer (${it.javaClass.simpleName})" }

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
        context.getSystemService(UsbManager::class.java)?.deviceList?.values?.mapNotNull(::videoLine)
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

    /**
     * Todos los aparatos USB conectados, con sus interfaces: una DVR USB puede no ser de video estándar (clase 255, del
     * fabricante) y aparecer además como memoria; solo así se sabe cómo habla. No pide permiso de USB.
     */
    private fun usbAll(context: Context): List<String>? = runCatching {
        context.getSystemService(UsbManager::class.java)?.deviceList?.values?.map { device ->
            val interfaces = (0 until device.interfaceCount).map(device::getInterface).map { i ->
                UsbFace(i.interfaceClass, i.interfaceSubclass, i.interfaceProtocol, (0 until i.endpointCount).map { e ->
                    val end = i.getEndpoint(e)
                    UsbEnd(end.type, end.direction == UsbConstants.USB_DIR_IN, end.maxPacketSize)
                })
            }
            val name = listOfNotNull(runCatching { device.manufacturerName }.getOrNull(), runCatching { device.productName }.getOrNull())
            usbLine(device.vendorId, device.productId, name.joinToString(" "), device.deviceClass, interfaces)
        }
    }.getOrNull()

    internal class UsbEnd(val type: Int, val incoming: Boolean, val packet: Int)

    internal class UsbFace(val kind: Int, val sub: Int, val protocol: Int, val ends: List<UsbEnd>)

    /** «1b3f:2002 «Generalplus USB DVR» clase 239: 14/1/0; 14/2/0 [iso‑e 3072]; 8/6/80 [bulk‑e 512, bulk‑s 512]». */
    internal fun usbLine(vendor: Int, product: Int, name: String, kind: Int, faces: List<UsbFace>): String {
        val each = faces.joinToString("; ") { f ->
            val ends = f.ends.joinToString { "${endType(it.type)}‑${if (it.incoming) "e" else "s"} ${it.packet}" }
            "${f.kind}/${f.sub}/${f.protocol}" + if (ends.isEmpty()) "" else " [$ends]"
        }
        return "%04x:%04x «%s» clase %d: %s".format(vendor, product, name.take(USB_NAME_MAX), kind, each.ifEmpty { "sin interfaces" })
    }

    private fun endType(type: Int) = when (type) {
        UsbConstants.USB_ENDPOINT_XFER_ISOC -> "iso"
        UsbConstants.USB_ENDPOINT_XFER_BULK -> "bulk"
        UsbConstants.USB_ENDPOINT_XFER_INT -> "int"
        else -> "ctrl"
    }

    private const val USB_NAME_MAX = 48

    /**
     * Las apps de DVR que no son de fábrica (las que el dueño instaló para su cámara USB), con su nombre a la vista:
     * dicen qué aparato es y qué app se quiere sustituir. Solo las que parecen de DVR.
     */
    private fun installedDvr(context: Context): String = runCatching {
        val pm = context.packageManager
        pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { it.activityInfo.applicationInfo }
            .filter { it.packageName != context.packageName }
            .map { it.packageName to pm.getApplicationLabel(it).toString() }
            .filter { (pkg, label) -> looksLikeDvr(pkg, label) }
            .distinct().sortedBy { it.first }.take(DVR_APPS_MAX)
            .joinToString { (pkg, label) -> "$pkg «${label.take(USB_NAME_MAX)}»" }.ifEmpty { "ninguna" }
    }.getOrElse { "sin leer (${it.javaClass.simpleName})" }

    /** Por el nombre técnico o por el nombre a la vista («HD DVR», «Dash Cam»). */
    internal fun looksLikeDvr(pkg: String, label: String): Boolean {
        val shown = label.lowercase()
        return matches(pkg, DVR_WORDS) || DVR_WORDS.any { it in shown } || "dash cam" in shown
    }

    private const val DVR_APPS_MAX = 8

    private fun accelerometer(context: Context): Boolean? = runCatching {
        context.getSystemService(SensorManager::class.java)?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) != null
    }.getOrNull()

    /** Si puede estar en dos redes Wi‑Fi a la vez (la de una dashcam Wi‑Fi sin perder el internet); Android 12+. */
    private fun twoWifi(context: Context): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return "no (Android viejo)"
        return yes(runCatching {
            if (!context.packageManager.hasSystemFeature(PackageManager.FEATURE_WIFI)) false
            else context.applicationContext.getSystemService(WifiManager::class.java)?.isStaConcurrencyForLocalOnlyConnectionsSupported
        }.getOrNull())
    }

    private fun yes(value: Boolean?) = when (value) {
        null -> "?"
        true -> "sí"
        false -> "no"
    }

    private val DVR_WORDS = listOf("dvr", "dashcam", "carcorder", "carrecord", "drivingrecord")
    private val AROUND_WORDS = listOf("avm", "360", "panoram", "aroundview", "surroundview", "birdview")
    private val OTHER_WORDS = listOf("camera", "avin", "backcar", "reverse", "cvbs")
}
