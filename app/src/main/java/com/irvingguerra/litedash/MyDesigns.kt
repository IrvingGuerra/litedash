// Tus Diseños: tu inicio guardado con nombre (acomodo, colores y su foto), para volver a él de un toque. Viven junto a
// los de fábrica en la galería; nunca se borran solos y uno de fábrica nunca los pisa.
package com.irvingguerra.litedash

import android.content.Context
import com.irvingguerra.litedash.feature.dashboard.PageSnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * Un Diseño tuyo: su [name], lo de toda la app ([look]), la página como estaba ([page]: su acomodo en la cuadrícula de
 * cuando se guardó, su fondo de página y su plantilla), si lleva foto ([image]: una copia del fondo de entonces,
 * [designThumb]) y [wallpaper]: el fondo de LiteDash que era, solo si lo había puesto un Diseño (entonces, al aplicarlo,
 * sigue cambiando por su pareja de día o de noche con el tema; una foto o un fondo que elegiste a mano se queda fijo).
 */
internal data class MyDesign(val id: String, val name: String, val look: DesignLook, val page: PageSnapshot, val image: Boolean, val wallpaper: String? = null) {
    /** ¿Sigue todo como en este Diseño? El color del auto no cuenta con un modelo del catálogo ([ownCar]): ese no se toca. */
    fun matches(now: DesignLook, ownCar: Boolean) = now == over(now, ownCar)

    /** Lo de toda la app con este Diseño puesto sobre [now]: todo lo suyo, salvo el color de tu auto del catálogo. */
    fun over(now: DesignLook, ownCar: Boolean) = look.copy(
        carColor = if (ownCar) now.carColor else look.carColor,
        // Los guardados antes de que un Diseño pudiera mover la barra o la plataforma no las traen: se quedan las de ahora
        // (si no, nunca calzaban y salían siempre «con tus cambios»).
        barPosition = look.barPosition ?: now.barPosition,
        carStage = look.carStage ?: now.carStage,
        carStageColor = look.carStageColor ?: now.carStageColor,
    )

    private fun json() = JSONObject().apply {
        put("id", id)
        put("name", name)
        putLook(look)
        putPage(page)
        put("image", image)
        putOpt("wallpaperId", wallpaper)
    }

    companion object {
        /** Los ids de los tuyos empiezan así (los de fábrica son palabras: [Design.id]). */
        const val PREFIX = "my-"

        fun encode(all: List<MyDesign>): String? = if (all.isEmpty()) null else JSONArray().apply { all.forEach { put(it.json()) } }.toString()

        /** Lo guardado por [encode]; uno dañado se salta (los demás se conservan). */
        fun decode(text: String?): List<MyDesign> {
            if (text.isNullOrEmpty()) return emptyList()
            val array = try {
                JSONArray(text)
            } catch (e: JSONException) {
                return emptyList()
            }
            return (0 until array.length()).mapNotNull { i ->
                try {
                    val o = array.getJSONObject(i)
                    MyDesign(o.getString("id"), o.getString("name"), o.look() ?: return@mapNotNull null, o.page() ?: return@mapNotNull null, o.optBoolean("image"), o.optStringOrNull("wallpaperId"))
                } catch (e: JSONException) {
                    null
                }
            }
        }
    }
}

/** Lo más largo que se guarda el nombre de un Diseño tuyo. */
internal const val MY_DESIGN_NAME_MAX = 24

/** [typed] como nombre de un Diseño: sin espacios de sobra y recortado; null si queda vacío. */
internal fun designName(typed: String): String? = typed.trim().replace(Regex("\\s+"), " ").take(MY_DESIGN_NAME_MAX).trim().ifEmpty { null }

/** Tus Diseños, leídos una vez por texto (se preguntan en cada dibujo de la galería). */
private var read: Pair<String, List<MyDesign>>? = null

internal val Preferences.mine: List<MyDesign>
    get() {
        val text = myDesigns ?: return emptyList()
        read?.let { (from, all) -> if (from == text) return all }
        return MyDesign.decode(text).also { read = text to it }
    }

/**
 * Guarda tu inicio de ahora como un Diseño tuyo llamado [name]: la página que se ve, lo de toda la app y una copia del
 * fondo que se ve en ella. Queda como el Diseño puesto. Si la foto no se pudo copiar, no se guarda nada. Desde el hilo principal.
 */
internal fun saveMyDesign(d: Dependencies, context: Context, scope: CoroutineScope, name: String) {
    val prefs = d.prefs
    val page = d.dashboard.snapshot() ?: return
    val look = prefs.look
    val id = MyDesign.PREFIX + System.currentTimeMillis().toString(36)
    // Termina aunque se cierre el panel: si no, la foto quedaba copiada y el Diseño sin guardar.
    scope.launch {
        withContext(NonCancellable) {
            val image = keepDesignImage(context, id, page.image) ?: return@withContext
            val wallpaper = if (image) designWallpaperOf(context, page.image) else null
            // Los widgets de otras apps se guardan sin su número (es de esta pantalla y se puede soltar): como lugares pendientes.
            val saved = page.copy(page = 0, image = null, layout = HostWidgets.forDesign(page.layout))
            prefs.myDesigns = MyDesign.encode(prefs.mine + MyDesign(id, name, look, saved, image, wallpaper))
            prefs.design = id
        }
    }
}

/**
 * Aplica tu Diseño [mine] a la página que se ve y a lo de toda la app, y deja listo «Deshacer», igual que uno de fábrica
 * ([applyDesign]); su foto se pone después, solo en esta página. Desde el hilo principal.
 */
internal fun applyMyDesign(d: Dependencies, context: Context, scope: CoroutineScope, mine: MyDesign) {
    val prefs = d.prefs
    val before = d.dashboard.snapshot() ?: return
    val now = prefs.look
    prefs.put(mine.over(now, ownCar = !prefs.carModel.isNullOrEmpty()))
    d.dashboard.place(mine.page.copy(layout = HostWidgets.fromDesign(d, mine.page.layout, before.page)))
    val applied = d.dashboard.snapshot()?.layout ?: return
    prefs.designUndo = DesignUndo(prefs.design, now, before, applied, pending = prefs.designWallpaper).encode()
    prefs.design = mine.id
    DesignNotice.showOwn(mine.name)
    val turn = ++designTurn
    // El fondo de un Diseño de fábrica que esperaba internet ya no: manda este.
    prefs.designWallpaper = null
    // Su foto va solo en esta página, como su imagen propia (sin foto: sin imagen, el resplandor del tema).
    val page = before.page
    val key = newPageKey()
    // Termina aunque se cierre el panel: si no, la página se quedaba sin su foto.
    scope.launch {
        withContext(NonCancellable) {
            putDesignImage(context, key, mine.id.takeIf { mine.image }, mine.wallpaper)
            if (turn == designTurn) d.dashboard.setImage(page, key)
        }
    }
}

/** Le cambia el nombre a tu Diseño [id]. */
internal fun renameMyDesign(prefs: Preferences, id: String, name: String) {
    prefs.myDesigns = MyDesign.encode(prefs.mine.map { if (it.id == id) it.copy(name = name) else it })
}

/** Elimina tu Diseño [id] y su foto (tu inicio de ahora no cambia). Desde el hilo principal. */
internal fun deleteMyDesign(prefs: Preferences, context: Context, scope: CoroutineScope, id: String) {
    prefs.myDesigns = MyDesign.encode(prefs.mine.filterNot { it.id == id })
    if (prefs.design == id) prefs.design = null
    // Termina aunque se cierre el panel: si no, la foto se quedaba en disco para siempre.
    scope.launch(NonCancellable) { dropDesignImage(context, id) }
}
