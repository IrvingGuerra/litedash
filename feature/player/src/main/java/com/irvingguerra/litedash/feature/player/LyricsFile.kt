package com.irvingguerra.litedash.feature.player

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import com.irvingguerra.litedash.feature.music.LRC_MAX_BYTES
import com.irvingguerra.litedash.feature.music.Lyrics
import com.irvingguerra.litedash.feature.music.lrcText
import com.irvingguerra.litedash.feature.music.parseLrc
import java.io.File
import java.io.InputStream
import java.util.Locale

/** «Rock/Tema.mp3» → «Rock/Tema.lrc»: el archivo de letra va junto a la canción, con su mismo nombre. */
internal fun lrcName(file: String): String = file.substringBeforeLast('.', file) + ".lrc"

/**
 * La letra de [track] si hay un `.lrc` junto a ella; null = no hay o no se puede leer. Abre archivos: fuera del hilo
 * principal. Con una carpeta elegida o una ruta se lee directo; con el índice de Android, por su ruta (en Android 11+
 * el sistema no deja leer ahí archivos que no son música: sin letra). [locale]: el idioma de la app ([lrcText]).
 */
internal fun lyricsOf(context: Context, track: Track, locale: Locale): Lyrics? = runCatching {
    val uri = track.uri
    val stream: InputStream? = when {
        uri.scheme == "file" -> File(lrcName(uri.path ?: return null)).takeIf { it.isFile }?.inputStream()
        DocumentsContract.isDocumentUri(context, uri) ->
            context.contentResolver.openInputStream(DocumentsContract.buildDocumentUriUsingTree(uri, lrcName(DocumentsContract.getDocumentId(uri))))
        else -> dataPath(context, uri)?.let { File(lrcName(it)) }?.takeIf { it.isFile && it.canRead() }?.inputStream()
    }
    stream?.use { input ->
        val bytes = input.readBytesUpTo(LRC_MAX_BYTES + 1)
        if (bytes.size > LRC_MAX_BYTES) null else parseLrc(lrcText(bytes, locale))
    }
}.getOrNull()

private fun dataPath(context: Context, uri: Uri): String? =
    context.contentResolver.query(uri, arrayOf(MediaStore.Audio.Media.DATA), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0) else null
    }

private fun InputStream.readBytesUpTo(max: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (out.size() < max) {
        val n = read(buffer, 0, minOf(buffer.size, max - out.size()))
        if (n < 0) break
        out.write(buffer, 0, n)
    }
    return out.toByteArray()
}
