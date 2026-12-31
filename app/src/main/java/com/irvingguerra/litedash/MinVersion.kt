package com.irvingguerra.litedash

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.net.toUri
import com.irvingguerra.litedash.core.ui.Button
import com.irvingguerra.litedash.core.ui.Https
import com.irvingguerra.litedash.core.ui.Icons
import com.irvingguerra.litedash.core.ui.LocalColors
import com.irvingguerra.litedash.core.ui.isRecent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** Dónde dice el sitio cuál es la versión más vieja que sigue recibiendo autos y mejoras: `{"min": versionCode}`. */
private const val MIN_VERSION_URL = "https://litedash.dev/min.json"

/** La última respuesta leída, junto a los datos de la app: sin internet vale la que haya. */
private const val MIN_VERSION_FILE = "min.json"

/** Un `min.json` no pesa más que esto; lo que pase es otra cosa (la página de un wifi con registro). */
internal const val MIN_VERSION_MAX_BYTES = 4 * 1024

/** Tras un intento fallido (la pantalla enciende antes que el hotspot) se espera esto, no un día. */
internal const val MIN_VERSION_RETRY_MS = 60 * 60 * 1000L

/** Cuándo se preguntó por última vez desde que abrió la app: sin internet no se insiste en cada vuelta al inicio. */
@Volatile private var minVersionAsked = 0L

/** Si esa vez no se pudo leer (o sigue en camino). */
@Volatile private var minVersionFailed = false

/**
 * ¿Toca preguntar? No si lo guardado ([savedAt]) o el último intento que salió bien ([askedAt]) son de hoy, ni si el último
 * falló ([failed]) hace menos de [MIN_VERSION_RETRY_MS]. Una edad negativa (el reloj regresó) no cuenta como reciente.
 */
internal fun minVersionDue(savedAt: Long, askedAt: Long, failed: Boolean, now: Long): Boolean =
    !isRecent(savedAt, now, LIST_MAX_AGE_MS) && !isRecent(askedAt, now, if (failed) MIN_VERSION_RETRY_MS else LIST_MAX_AGE_MS)

/** ¿La versión [installed] (versionCode) quedó por debajo de la mínima [min]? Con 0 (o sin dato) nadie queda abajo. */
internal fun belowMinimum(installed: Int, min: Int) = installed < min

/** La mínima de un `min.json`; null si el texto no es ese archivo (p. ej. la página de un wifi con registro). */
internal fun parseMinVersion(text: String): Int? = try {
    JSONObject(text).getInt("min")
} catch (e: JSONException) {
    null
}

/** Copia [input] a [output]; lanza en cuanto pasa de [max] bytes. */
internal fun copyAtMost(input: InputStream, output: OutputStream, max: Int) {
    val buffer = ByteArray(1024)
    var total = 0
    while (true) {
        val n = input.read(buffer)
        if (n < 0) return
        total += n
        if (total > max) throw IOException("more than $max bytes")
        output.write(buffer, 0, n)
    }
}

private fun readMinVersion(file: File): Int? = try {
    if (file.exists()) parseMinVersion(file.readText()) else null
} catch (e: IOException) {
    null
}

/**
 * La versión mínima según el sitio: se pregunta a lo más una vez al día (si falla, a la hora) y, sin internet o con una
 * respuesta ilegible, se queda la última leída (null si nunca se ha podido leer).
 */
internal suspend fun minVersion(context: Context): Int? = withContext(Dispatchers.IO) {
    val file = File(context.filesDir, MIN_VERSION_FILE)
    val now = System.currentTimeMillis()
    val downloaded = if (!minVersionDue(file.lastModified(), minVersionAsked, minVersionFailed, now)) null else try {
        minVersionAsked = now
        minVersionFailed = true
        replaceFile(file) { temp ->
            Https.get(context, MIN_VERSION_URL).inputStream.use { input -> temp.outputStream().use { copyAtMost(input, it, MIN_VERSION_MAX_BYTES) } }
            readMinVersion(temp) ?: throw IOException("unreadable min.json")
        }.also { minVersionFailed = false }
    } catch (e: IOException) {
        Log.w(LOG_TAG, "No se pudo leer la versión mínima", e)
        null
    }
    downloaded ?: readMinVersion(file)
}

/** ¿Esta LiteDash ya es más vieja que la mínima? Se revisa al volver al inicio ([revision]), fuera del hilo principal. */
@Composable
fun rememberBelowMinimum(revision: Int): Boolean {
    val context = LocalContext.current
    val min by produceState(0, revision) { minVersion(context)?.let { value = it } }
    return belowMinimum(BuildConfig.VERSION_CODE, min)
}

/**
 * Aviso del inicio para una versión que ya no recibe autos ni mejoras. No se puede quitar: se va al actualizar. No
 * bloquea nada: todo lo demás sigue funcionando.
 */
@Composable
fun MinVersionNotice(onUpdate: () -> Unit) =
    Notice(stringResource(R.string.min_version_text), Icons.warning, LocalColors.current.warning) {
        Button(stringResource(R.string.confirm_update), onUpdate, primary = true)
    }

/** La ficha de LiteDash en la tienda (la versión de Play no trae actualizador); sin tienda, en el navegador. */
internal fun openStore(context: Context) {
    val id = context.packageName
    if (!openSystemScreen(context, Intent(Intent.ACTION_VIEW, "market://details?id=$id".toUri()))) {
        openSystemScreen(context, Intent(Intent.ACTION_VIEW, "https://play.google.com/store/apps/details?id=$id".toUri()))
    }
}
