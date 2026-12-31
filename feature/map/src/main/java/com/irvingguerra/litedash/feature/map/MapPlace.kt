package com.irvingguerra.litedash.feature.map

import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import java.io.File

/**
 * Una memoria donde pueden vivir los mapas bajados (D#139): la interna ([root] null) o la carpeta de LiteDash en una
 * tarjeta SD o USB que Android ofrezca. [label] = el nombre que le da Android (null = sin nombre: «Memoria externa»).
 */
class MapPlace(val root: File?, val label: String?, val free: Long)

/** Mover los mapas de una memoria a otra: cuánto va (0–1) o por qué se detuvo. */
class PlaceMove(val progress: Float, val error: PlaceError? = null)

/** Por qué no se movieron los mapas: no caben allá, o falló la copia (se quedan donde estaban). */
enum class PlaceError { SPACE, FAILED }

/**
 * Las memorias que Android ofrece además de la interna: las carpetas propias de la app en cada tarjeta o USB montada.
 * La «externa» que es la misma memoria interna (emulada) no cuenta: no da más lugar. Lee disco: fuera del hilo principal.
 */
fun mapPlaces(context: Context): List<MapPlace> {
    val cards = runCatching { context.getExternalFilesDirs(null) }.getOrNull().orEmpty().filterNotNull().filter { dir ->
        runCatching { Environment.getExternalStorageState(dir) == Environment.MEDIA_MOUNTED && !Environment.isExternalStorageEmulated(dir) }
            .getOrDefault(false)
    }
    return listOf(MapPlace(null, null, context.filesDir.usableSpace)) + cards.map { MapPlace(it, cardLabel(context, it), it.usableSpace) }
}

private fun cardLabel(context: Context, dir: File): String? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return null
    return runCatching { context.getSystemService(StorageManager::class.java)?.getStorageVolume(dir)?.getDescription(context) }
        .getOrNull()?.takeIf { it.isNotBlank() }
}

/**
 * La memoria elegida, de lo anotado en [MapPacks] (una ruta; vacío o null = la interna). Solo vale si Android la ofrece
 * ahora mismo ([offered]): una ruta que ya no está (se sacó la tarjeta, se restauró en otra pantalla) no se usa a ciegas.
 */
internal fun chosenPlace(noted: String?, offered: List<String>): String? = noted?.trim()?.takeIf { it.isNotEmpty() && it in offered }

/**
 * Lo que se mueve con los mapas: todo lo terminado de la carpeta. Lo que está a medias (`.part`, `.tmp`, una mudanza
 * que se cortó) y la nota de dónde viven los mapas no viajan.
 */
internal fun travels(name: String): Boolean =
    name != PLACE_NOTE && name != "pending.json" && !name.endsWith(".part") && !name.endsWith(".tmp") && !name.endsWith(MOVING)

/** Dónde viven los mapas, anotado en la carpeta interna (no en las preferencias: no viaja en los respaldos). */
internal const val PLACE_NOTE = "place"

/** Un archivo que se está copiando a la otra memoria. */
internal const val MOVING = ".moving"
