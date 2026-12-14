package com.irvingguerra.litedash

import android.content.Context
import android.graphics.BitmapFactory
import android.util.Log
import com.irvingguerra.litedash.feature.link.PhoneLink
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Una foto del celular como fondo (PROTOCOLO_LINK.md §5k): el celular avisa qué va a mandar (`setWall`), la foto llega
 * en partes como un paquete más (§5f, kind `wall`) y, si es la que dijo (tamaño y SHA-256) y es una imagen, se pone en
 * la página pedida (su imagen propia) o como fondo de todas. Va después de [PhoneCarEdit]: los paquetes de autos siguen
 * llegándole a él.
 */
internal fun wirePhoneWall(link: PhoneLink, context: Context, deps: () -> Dependencies) {
    var waiting: WallAsk? = null
    // La rechazada en `setWall`: sus partes, que ya venían en camino, no se vuelven a contestar.
    var refused: String? = null
    link.onSetWall = wall@{ id, bytes, sha256, page ->
        // Una desmedida, o para una página que no existe, ni se espera.
        if (bytes > PhoneLink.WALL_MAX_BYTES || (page != null && page >= deps().dashboard.pageCount)) {
            // Solo la de este id: si ya se espera otra foto más nueva, sigue esperándose.
            link.forgetPackage(PhoneLink.KIND_WALL, id)
            refused = id
            link.sendWall(id, ok = false)
            return@wall
        }
        // Otra foto aceptada no limpia la rechazada: sus partes pueden llegar todavía (auditoría 1.12.1). Solo si
        // vuelve a pedirse la misma, ya cuenta como aceptada.
        if (refused == id) refused = null
        waiting = WallAsk(id, sha256, page)
    }
    val cars = link.onPackage
    link.onPackage = pkg@{ id, kind, file ->
        if (kind != PhoneLink.KIND_WALL) {
            cars?.invoke(id, kind, file)
            return@pkg
        }
        if (id == refused) {
            refused = null
            if (file != null) phoneScope.launch(Dispatchers.IO) { file.delete() }
            return@pkg
        }
        val ask = waiting?.takeIf { it.id == id }
        // Solo la suya: si ya se espera otra foto más nueva, esa sigue esperándose.
        if (ask != null) waiting = null
        link.forgetPackage(PhoneLink.KIND_WALL, id)
        phoneScope.launch {
            val ok = try {
                file != null && ask != null && place(context, deps(), ask, file)
            } catch (e: Exception) {
                Log.w(LOG_TAG, "No se pudo poner la foto del celular", e)
                false
            }
            withContext(Dispatchers.IO) { file?.delete() }
            link.sendWall(id, ok)
        }
    }
}

/** Lo que el celular dijo que mandaría. */
private class WallAsk(val id: String, val sha256: String, val page: Int?)

/** Revisa [file] contra [ask] y lo pone de fondo; false si no es lo que dijo, no es una imagen o no se pudo. */
private suspend fun place(context: Context, d: Dependencies, ask: WallAsk, file: File): Boolean {
    val good = withContext(Dispatchers.IO) { sha256(file) == ask.sha256 && isImage(file) }
    if (!good) return false
    val page = ask.page
    if (page == null) {
        if (!putOwnWallpaper(context, file)) return false
        // Elegido a mano: el fondo de un Diseño que esperaba internet ya no se pone solo.
        d.prefs.designWallpaper = null
        return true
    }
    if (page >= d.dashboard.pageCount) return false
    val key = newPageKey()
    putPagePhoto(context, key, file)
    d.dashboard.setImage(page, key)
    return true
}

private fun sha256(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

/** ¿Android lo puede leer como imagen? (solo sus medidas: no se decodifica entera). */
private fun isImage(file: File): Boolean {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    return bounds.outWidth > 0 && bounds.outHeight > 0
}
