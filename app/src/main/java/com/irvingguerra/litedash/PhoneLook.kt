package com.irvingguerra.litedash

import android.content.Context
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.irvingguerra.litedash.core.ui.CardBorder
import com.irvingguerra.litedash.core.ui.CardStyle
import com.irvingguerra.litedash.core.ui.GlassDepth
import com.irvingguerra.litedash.core.ui.MIN_OPACITY
import com.irvingguerra.litedash.feature.link.PhoneLink
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * El aspecto de la pantalla en LiteDash Connect (PROTOCOLO_LINK.md §5j): si el celular lo pidió, se le manda al
 * conectarse y cuando cambia (ya quieto: los selectores pintan en vivo); y lo que el celular pida cambiar (`setLook`) se
 * aplica con las mismas perillas de Ajustes. Un Diseño se aplica a la página que se ve, con su «Deshacer» de siempre.
 */
internal fun wirePhoneLook(link: PhoneLink, context: Context, deps: () -> Dependencies) {
    phoneScope.launch {
        snapshotFlow { if (link.connected && link.wantsLook) readLook(context, deps()) else null }
            .collectLatest { look ->
                look ?: return@collectLatest
                delay(LOOK_SETTLE_MS)
                link.sendLook(look.json())
            }
    }
    link.onSetLook = { message -> applyLook(context, deps(), PhoneLookEdit.parse(message)) }
}

/** Un Diseño para elegir desde el celular: su id y su nombre como se ve en la pantalla. */
internal data class PhoneDesign(val id: String, val name: String)

/** El aspecto de ahora, como viaja en `look` (§5j). Los colores, "RRGGBB" ("" = el del tema). */
internal data class PhoneLook(
    val theme: String,
    val accent: String,
    val cards: String,
    val glass: Boolean,
    /** `glass`/`frosted`/`solid` (después de la 1.7.0; `glass` sigue para los celulares que no lo conocen). */
    val style: String,
    /** El borde de los widgets: `none`/`thin`/`thick`, y su color ("" = el de la interfaz). */
    val border: String,
    val borderColor: String,
    /** «Cuánto se ven» las tarjetas de vidrio: 0 = puro cristal, 1 = lisas. */
    val solid: Double,
    val depth: String,
    val design: String,
    val designs: List<PhoneDesign>,
    val page: Int,
    val pages: Int,
) {
    fun json(): JSONObject = JSONObject()
        .put("theme", theme).put("accent", accent).put("cards", cards).put("glass", glass).put("style", style).put("solid", solid).put("depth", depth)
        .put("border", border).put("borderColor", borderColor)
        .put("design", design)
        .put("designs", JSONArray(designs.map { JSONObject().put("id", it.id).put("name", it.name) }))
        .put("page", page).put("pages", pages)
}

/** Lo de ahora (en estado de Compose: se vuelve a leer cuando cambia algo). */
private fun readLook(context: Context, d: Dependencies): PhoneLook {
    val prefs = d.prefs
    return PhoneLook(
        theme = prefs.theme.stored,
        accent = prefs.accentColor.hex(),
        cards = prefs.cardColor.hex(),
        glass = prefs.cardStyle.see,
        style = prefs.cardStyle.stored,
        border = prefs.cardBorder.stored,
        borderColor = prefs.cardBorderColor.hex(),
        solid = solidOf(prefs.cardOpacity),
        depth = prefs.glassDepth.stored,
        design = prefs.design.orEmpty(),
        designs = galleryDesigns(using = prefs.design).map { PhoneDesign(it.id, context.getString(it.name)) } + prefs.mine.map { PhoneDesign(it.id, it.name) },
        page = d.dashboard.page,
        pages = d.dashboard.pageCount,
    )
}

private fun Color?.hex(): String = this?.let { "%06X".format(it.toArgb() and 0xFFFFFF) }.orEmpty()

/** La opacidad guardada como el control «Cuánto se ven» (0–1, con dos decimales). */
internal fun solidOf(opacity: Float): Double =
    (((opacity - MIN_OPACITY) / (1f - MIN_OPACITY)).coerceIn(0f, 1f) * 100).roundToInt() / 100.0

/** El control «Cuánto se ven» (0–1) como la opacidad que se guarda. */
internal fun opacityOf(solid: Double): Float = MIN_OPACITY + (1f - MIN_OPACITY) * solid.coerceIn(0.0, 1.0).toFloat()

/**
 * Lo que el celular pide cambiar (`setLook`, §5j): solo lo que viene y se entiende; lo demás es null y no se toca. Un
 * color "" = regresar al del tema ([accentNone] / [cardsNone]).
 */
internal data class PhoneLookEdit(
    val theme: ThemeMode? = null,
    val accent: Int? = null,
    val accentNone: Boolean = false,
    val cards: Int? = null,
    val cardsNone: Boolean = false,
    val glass: Boolean? = null,
    /** Gana sobre [glass] (el celular nuevo manda los dos, para que una pantalla vieja al menos quede translúcida). */
    val style: CardStyle? = null,
    val border: CardBorder? = null,
    val borderColor: Int? = null,
    val borderColorNone: Boolean = false,
    val solid: Double? = null,
    val depth: GlassDepth? = null,
    val design: String? = null,
    val page: Int? = null,
) {
    companion object {
        private val COLOR = Regex("[0-9A-Fa-f]{6}")
        private const val ID_MAX = 40

        fun parse(m: JSONObject): PhoneLookEdit {
            fun color(name: String) = m.optString(name).takeIf { m.has(name) && COLOR.matches(it) }?.toInt(16)?.or(0xFF000000.toInt())
            fun none(name: String) = m.has(name) && m.optString(name).isEmpty()
            return PhoneLookEdit(
                theme = if (m.has("theme")) ThemeMode.fromStored(m.optString("theme")) else null,
                accent = color("accent"),
                accentNone = none("accent"),
                cards = color("cards"),
                cardsNone = none("cards"),
                glass = if (m.has("glass")) m.optBoolean("glass") else null,
                style = if (m.has("style")) CardStyle.entries.firstOrNull { it.stored == m.optString("style") } else null,
                border = if (m.has("border")) CardBorder.entries.firstOrNull { it.stored == m.optString("border") } else null,
                borderColor = color("borderColor"),
                borderColorNone = none("borderColor"),
                solid = m.optDouble("solid", Double.NaN).takeIf { it in 0.0..1.0 },
                depth = if (m.has("depth")) GlassDepth.entries.firstOrNull { it.stored == m.optString("depth") } else null,
                design = m.optString("design").takeIf { it.isNotEmpty() && it.length <= ID_MAX },
                page = if (m.has("page")) m.optInt("page", -1).takeIf { it >= 0 } else null,
            )
        }
    }
}

/** Aplica [edit] (hilo principal): primero la página (el Diseño va en la que se ve), luego el Diseño y al final lo suelto. */
private fun applyLook(context: Context, d: Dependencies, edit: PhoneLookEdit) {
    val prefs = d.prefs
    edit.page?.let(d.dashboard::goTo)
    edit.design?.let { id ->
        val factory = designOf(id)
        val mine = if (factory == null) prefs.mine.firstOrNull { it.id == id } else null
        // «Día y noche» se queda si lo tenías; su fondo de día o de noche lo acomoda solo el inicio.
        if (factory != null) applyDesign(d, context, phoneScope, factory, dark = factory.theme != ThemeMode.LIGHT)
        if (mine != null) applyMyDesign(d, context, phoneScope, mine)
    }
    edit.theme?.let { prefs.theme = it }
    if (edit.accentNone) prefs.accentColor = null else edit.accent?.let { prefs.accentColor = Color(it) }
    if (edit.cardsNone) prefs.cardColor = null else edit.cards?.let { prefs.cardColor = Color(it) }
    // Un celular viejo solo sabe vidrio o lisas: con «vidrio» deja el esmerilado si ya lo tenías.
    if (edit.style != null) prefs.cardStyle = edit.style
    else edit.glass?.let { if (it != prefs.cardStyle.see) prefs.cardStyle = if (it) CardStyle.GLASS else CardStyle.SOLID }
    edit.border?.let { prefs.cardBorder = it }
    if (edit.borderColorNone) prefs.cardBorderColor = null else edit.borderColor?.let { prefs.cardBorderColor = Color(it) }
    edit.solid?.let { prefs.cardOpacity = opacityOf(it) }
    edit.depth?.let { prefs.glassDepth = it }
}

/** Los selectores de color y de «Cuánto se ven» pintan en vivo: se manda cuando se quedan quietos. */
private const val LOOK_SETTLE_MS = 800L
