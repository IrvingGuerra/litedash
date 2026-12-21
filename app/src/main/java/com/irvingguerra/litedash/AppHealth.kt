package com.irvingguerra.litedash

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.os.Build
import android.os.Debug
import android.os.SystemClock
import androidx.annotation.RequiresApi
import java.io.File
import kotlin.system.exitProcess

/**
 * Salud de la app para el reporte: memoria (de la pantalla y la nuestra), los avisos de memoria de Android y el
 * último cierre por error. Sirve para saber si Android cerró LiteDash por falta de memoria o si se cayó sola.
 */
internal object AppHealth {
    private const val CRASH_FILE = "last_crash.txt"
    private const val MB = 1024L * 1024L
    private const val MAX_AGE_MS = 30L * 24 * 60 * 60 * 1000

    @Volatile private var installed = false
    @Volatile private var lastLevel = -1
    @Volatile private var lastAt = 0L
    @Volatile private var frontTrims = 0
    @Volatile private var backgroundTrims = 0

    /** Guarda el último error que cierra la app en [CRASH_FILE] y luego deja que Android haga lo de siempre. */
    fun install(context: Context) {
        if (installed) return
        installed = true
        val file = File(context.filesDir, CRASH_FILE)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            // Es el camino del cierre: corto, síncrono y sin poder fallar.
            try {
                file.writeText(crashText(thread.name, error))
            } catch (_: Throwable) {
            }
            if (previous != null) previous.uncaughtException(thread, error)
            else {
                android.os.Process.killProcess(android.os.Process.myPid())
                exitProcess(10)
            }
        }
    }

    private fun crashText(thread: String, error: Throwable): String = buildString {
        append(System.currentTimeMillis()).append('|').append(BuildConfig.VERSION_NAME).append('|').append(thread).append('\n')
        var t: Throwable? = error
        var depth = 0
        while (t != null && depth < 3) {
            if (depth > 0) append("Causa: ")
            append(t.javaClass.name)
            t.message?.let { append(": ").append(it.take(200).replace('\n', ' ')) }
            append('\n')
            for (frame in t.stackTrace.take(12)) append("  at ").append(frame).append('\n')
            t = t.cause.takeIf { it !== t }
            depth++
        }
    }

    /** Aviso de memoria de Android ([ComponentCallbacks2.onTrimMemory]). */
    fun trimmed(level: Int) {
        lastLevel = level
        lastAt = SystemClock.elapsedRealtime()
        if (level < ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) frontTrims++
        } else if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) backgroundTrims++
    }

    /** Líneas del reporte: memoria y avisos, último cierre guardado y (Android 11+) las salidas que anotó Android. */
    fun describe(context: Context): String {
        val lines = mutableListOf(
            runCatching { memoryLine(context) }.getOrElse { "Memoria: no se pudo leer (${it.javaClass.simpleName})" },
            runCatching { crashLine(context) }.getOrElse { "Último cierre: no se pudo leer (${it.javaClass.simpleName})" },
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            lines += runCatching { exitsLine(context) }.getOrElse { "Salidas de LiteDash (Android): no se pudo leer (${it.javaClass.simpleName})" }
        }
        return lines.joinToString("\n")
    }

    private fun memoryLine(context: Context): String {
        val info = ActivityManager.MemoryInfo().also { context.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
        val pss = Debug.MemoryInfo().also { Debug.getMemoryInfo(it) }.totalPss / 1024
        val runtime = Runtime.getRuntime()
        val java = (runtime.totalMemory() - runtime.freeMemory()) / MB
        val native = Debug.getNativeHeapAllocatedSize() / MB
        val trims = if (lastLevel < 0) "nunca" else
            "último nivel $lastLevel hace ${(SystemClock.elapsedRealtime() - lastAt) / 1000} s, al frente $frontTrims, de fondo $backgroundTrims"
        return "Memoria: total ${info.totalMem / MB} MB, libre ${info.availMem / MB} MB, umbral ${info.threshold / MB} MB, " +
            "poca=${if (info.lowMemory) "sí" else "no"}; LiteDash usa $pss MB (java $java/${runtime.maxMemory() / MB} MB, nativa $native MB); " +
            "Android pidió memoria: $trims"
    }

    private fun crashLine(context: Context): String {
        val file = File(context.filesDir, CRASH_FILE)
        if (!file.exists()) return "Último cierre: ninguno guardado"
        val lines = file.readLines()
        val header = lines.firstOrNull()?.split('|', limit = 3).orEmpty()
        val at = header.getOrNull(0)?.toLongOrNull() ?: 0L
        val diff = System.currentTimeMillis() - at
        // Muchas pantallas arrancan con la fecha en 1970 o 2015: la edad solo si tiene sentido; uno viejo no parece reloj malo.
        val age = when {
            diff in 0 until MAX_AGE_MS -> "hace ${diff / 60_000} min"
            diff >= MAX_AGE_MS -> "hace más de 30 días (fecha guardada=$at)"
            else -> "fecha guardada=$at"
        }
        val error = lines.getOrNull(1).orEmpty()
        val frames = lines.drop(2).filter { it.startsWith("  at ") }.take(3).joinToString(" | ") { it.trim() }
        return "Último cierre: $age (versión ${header.getOrNull(1) ?: "?"}): $error | $frames"
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun exitsLine(context: Context): String {
        val manager = context.getSystemService(ActivityManager::class.java)
        val now = System.currentTimeMillis()
        val exits = manager.getHistoricalProcessExitReasons(context.packageName, 0, 5).joinToString("; ") {
            "${reasonName(it.reason)} hace ${(now - it.timestamp) / 60_000} min importancia=${it.importance}" + if (it.pss > 0) " pss=${it.pss / 1024} MB" else ""
        }
        return "Salidas de LiteDash (Android): ${exits.ifEmpty { "ninguna" }}"
    }

    // Números de ApplicationExitInfo.REASON_* (los nuevos son de Android 13 y 14; con el número no hace falta revisar la versión).
    private val REASONS = listOf(
        "UNKNOWN", "EXIT_SELF", "SIGNALED", "LOW_MEMORY", "CRASH", "CRASH_NATIVE", "ANR", "INITIALIZATION_FAILURE",
        "PERMISSION_CHANGE", "EXCESSIVE_RESOURCE_USAGE", "USER_REQUESTED", "USER_STOPPED", "DEPENDENCY_DIED", "OTHER",
        "FREEZER", "PACKAGE_STATE_CHANGE", "PACKAGE_UPDATED",
    )

    private fun reasonName(reason: Int): String = REASONS.getOrNull(reason) ?: reason.toString()
}
