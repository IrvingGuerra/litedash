package com.irvingguerra.litedash

import android.content.Context
import android.os.Build
import android.provider.Settings

/**
 * Si esta pantalla deja abrir apps en ventana libre (freeform) de Android: de fábrica (el feature) o porque alguien
 * prendió «Habilitar ventanas de forma libre» en Opciones de desarrollador. Se mide (reporte y estadísticas) y lo usa
 * [AppWindow.supported] para el widget «App en ventana», que además pide Android 10 ([AppWindow.MIN_SDK]).
 */
object FreeformSupport {
    /** Android 9: antes de eso una ventana libre esconde el inicio. */
    private const val MIN_SDK = Build.VERSION_CODES.P
    private const val FEATURE = "android.software.freeform_window_management"
    private const val SETTING = "enable_freeform_support"

    const val OLD = "old"
    const val FEATURE_ON = "feature"
    const val SETTING_ON = "on"
    const val OFF = "off"
    const val UNKNOWN = "unknown"

    /** [setting] = el ajuste de desarrollador (1 prendido), o null si Android no lo dejó leer. */
    fun state(sdk: Int, feature: Boolean, setting: Int?): String = when {
        sdk < MIN_SDK -> OLD
        feature -> FEATURE_ON
        setting == null -> UNKNOWN
        setting == 1 -> SETTING_ON
        else -> OFF
    }

    fun state(context: Context): String =
        state(Build.VERSION.SDK_INT, context.packageManager.hasSystemFeature(FEATURE), global(context, SETTING))

    /** Renglón del reporte: además dice si las Opciones de desarrollador están a la vista (ahí se prende). */
    fun describe(context: Context): String {
        val developer = when (global(context, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED)) {
            null -> "?"
            1 -> "sí"
            else -> "no"
        }
        return "Ventana libre: ${state(context)} (opciones de desarrollador=$developer)"
    }

    // Un ajuste que Android no deja leer avienta SecurityException en algunas versiones: eso es «no se sabe», no «apagado».
    private fun global(context: Context, key: String): Int? =
        runCatching { Settings.Global.getInt(context.contentResolver, key, 0) }.getOrNull()
}
