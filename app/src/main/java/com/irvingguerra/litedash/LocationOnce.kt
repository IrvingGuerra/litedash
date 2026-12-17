package com.irvingguerra.litedash

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * Los proveedores prendidos para pedir UNA ubicación, del más barato al más caro: la red, el «fused» (Android 12+) y el
 * GPS solo con la ubicación precisa (con la aproximada no se puede). Consulta al sistema: fuera del hilo principal.
 */
internal fun LocationManager.cheapProviders(context: Context): List<String> {
    val fused = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) listOf(LocationManager.FUSED_PROVIDER) else emptyList()
    val gps = if (context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) listOf(LocationManager.GPS_PROVIDER) else emptyList()
    return (listOf(LocationManager.NETWORK_PROVIDER) + fused + gps).filter {
        try {
            isProviderEnabled(it)
        } catch (e: IllegalArgumentException) {
            false
        }
    }
}

/**
 * UNA lectura, probando [cheapProviders] uno tras otro hasta que alguno conteste (normalmente la red, al primer intento);
 * cada uno espera a lo más [timeoutMs] y el escucha se suelta siempre. null sin permiso o si nadie contesta. Para las
 * pantallas donde nadie más pidió ubicación y el sistema no guarda una última conocida (Android 6–10, #133).
 */
internal suspend fun locateOnce(context: Context, timeoutMs: Long = LOCATE_TIMEOUT_MS): Location? {
    if (context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) return null
    val manager = context.getSystemService(LocationManager::class.java) ?: return null
    val providers = withContext(Dispatchers.IO) { manager.cheapProviders(context) }
    for (provider in providers) manager.readOnce(context, provider, timeoutMs)?.let { return it }
    return null
}

/** Una sola lectura de [provider] (o null si no llega en [timeoutMs]); el escucha se suelta siempre. */
@SuppressLint("MissingPermission") // quien llama revisa el permiso antes
internal suspend fun LocationManager.readOnce(context: Context, provider: String, timeoutMs: Long): Location? = withTimeoutOrNull(timeoutMs) {
    suspendCancellableCoroutine { cont ->
        val cancel = CancellationSignal()
        cont.invokeOnCancellation { cancel.cancel() }
        try {
            // En Android 11+ es getCurrentLocation; antes, requestSingleUpdate con su propio plazo.
            LocationManagerCompat.getCurrentLocation(this@readOnce, provider, cancel, ContextCompat.getMainExecutor(context)) { l ->
                if (cont.isActive) cont.resume(l?.takeUnless { it.latitude == 0.0 && it.longitude == 0.0 })
            }
        } catch (e: RuntimeException) {
            // Proveedor que no existe o permiso quitado entre medio: como si no contestara.
            if (cont.isActive) cont.resume(null)
        }
    }
}

/** Cuánto se espera una lectura de un proveedor antes de probar el siguiente. */
internal const val LOCATE_TIMEOUT_MS = 15_000L
