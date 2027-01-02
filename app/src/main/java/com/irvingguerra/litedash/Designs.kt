// Los Diseños: un toque pone acomodo, fondo, colores, mapa, velocímetro y color del auto. Solo mueven perillas que ya
// existen; después todo se cambia como siempre (son un punto de partida, no un candado).
package com.irvingguerra.litedash

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.irvingguerra.litedash.core.ui.CardStyle
import com.irvingguerra.litedash.core.ui.MIN_OPACITY
import com.irvingguerra.litedash.core.ui.holidaySeason
import com.irvingguerra.litedash.feature.car.StageColor
import com.irvingguerra.litedash.feature.dashboard.PageBackground
import com.irvingguerra.litedash.feature.dashboard.PageSnapshot
import com.irvingguerra.litedash.feature.dashboard.Template
import com.irvingguerra.litedash.feature.map.MapLook
import com.irvingguerra.litedash.feature.map.MapPalettes
import com.irvingguerra.litedash.feature.map.MapStyle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.util.Calendar

/**
 * Un Diseño: lo que pone de un toque. [template] es su acomodo (con el velocímetro
 * de su estilo); [wallpaper] el fondo de litedash.dev (null = no se toca o, con [bare], liso: los colores del tema, sin foto); lo demás, lo de toda la app. [carColor] solo se pone
 * si no se eligió un modelo del catálogo (ese es tu auto de verdad).
 */
@Immutable
class Design(
    /** Se guarda: va en inglés y no cambia. */
    val id: String,
    @StringRes val name: Int,
    @StringRes val tagline: Int,
    val template: Template,
    val theme: ThemeMode,
    val wallpaper: String?,
    val carColor: Color,
    val cardStyle: CardStyle = CardStyle.GLASS,
    val cardOpacity: Float = glass(0f),
    val cardColor: Color? = null,
    val accent: Color? = null,
    val mapPalette: MapPalettes = MapPalettes.FACTORY,
    /** El color (RGB) del mapa con [MapPalettes.CUSTOM]. */
    val mapColor: Int? = null,
    val mapStyle: MapStyle = MapStyle.THEME,
    val barStyle: BarStyle = BarStyle.FLOATING,
    /** Dónde va la barra de tus apps con este Diseño; null = donde la tengas. */
    val barPosition: BarPosition? = null,
    /** Sus otros tonos: el mismo acomodo con otros colores (en la galería, los puntos de su tarjeta). */
    val tones: List<Tone> = emptyList(),
    /** Solo luce en su [theme] (claro u oscuro): al ponerlo, «Día y noche» se cambia por ese modo. */
    val fixedTheme: Boolean = false,
    /** Tu auto sobre su plataforma de este color (con su orilla de luz); null = como la tengas. */
    val stage: StageColor? = null,
    /** Liso, sin foto de fondo aunque tengas una para todas las páginas: se ve completo en claro y en oscuro (el tema es tuyo). */
    val bare: Boolean = false,
    /** Tu auto en el mapa (en vez de la flecha); null = como lo tengas. */
    val mapCar: Boolean? = null,
) {
    /** Va en claro y en oscuro: pone «Día y noche», y elegir Claro u Oscuro después es tuyo (no cuenta como cambio). */
    val bothThemes get() = theme == ThemeMode.SUN

    /** Este Diseño con el [tone] puesto (mismo id: sigue siendo él). */
    fun toned(tone: Tone) = Design(
        id = id, name = name, tagline = tagline, template = template, theme = theme, wallpaper = tone.wallpaper ?: wallpaper,
        carColor = tone.carColor ?: carColor, cardStyle = cardStyle, cardOpacity = cardOpacity, cardColor = tone.cardColor ?: cardColor,
        accent = tone.accent, mapPalette = mapPalette, mapColor = tone.mapColor ?: mapColor, mapStyle = mapStyle, barStyle = barStyle,
        barPosition = barPosition, tones = tones, fixedTheme = fixedTheme, stage = stage, bare = bare, mapCar = mapCar,
    )

    /** Él y sus tonos, en el orden de los puntos de su tarjeta. */
    val variants: List<Design> by lazy { listOf(this) + tones.map(::toned) }
}

/** Un tono de un Diseño: su realce y, si cambian con él, tarjetas, mapa, fondo y auto (null = los del Diseño). */
@Immutable
class Tone(
    val accent: Color,
    val cardColor: Color? = null,
    val mapColor: Int? = null,
    val wallpaper: String? = null,
    val carColor: Color? = null,
)

private fun tones(vararg accents: Long) = accents.map { Tone(Color(it)) }

/** La opacidad del vidrio con el control «Cuánto se ven» en [x] (0 = puro cristal, 1 = lisa). */
private fun glass(x: Float) = MIN_OPACITY + (1f - MIN_OPACITY) * x

/** Los Diseños en el orden de su galería; el primero es el de fábrica. Todos gratis. */
val DESIGNS = listOf(
    // Tu auto blanco en la carretera, grande y al centro, con tu velocidad; abajo, tus widgets en fila.
    Design(
        "classic", R.string.design_classic, R.string.design_classic_tagline, Template.DESIGN_CLASSIC, ThemeMode.SUN,
        wallpaper = null, bare = true, mapCar = false, carColor = Color(0xFFF4F6F8), cardStyle = CardStyle.SOLID, cardOpacity = glass(1f),
        accent = Color(0xFF2F7BFF), mapPalette = MapPalettes.CUSTOM, mapColor = 0x1A1D22, barStyle = BarStyle.FULL, barPosition = BarPosition.BOTTOM,
        tones = tones(0xFFFF9F0A, 0xFFFF375F, 0xFF30B37A),
    ),
    // Mucho blanco y una sola cosa por columna: el mapa, la música y tu auto (con Llantas, sus presiones).
    Design(
        "simple", R.string.design_simple, R.string.design_simple_tagline, Template.DESIGN_SIMPLE, ThemeMode.SUN,
        wallpaper = null, bare = true, mapCar = false, carColor = Color(0xFFF4F6F8), cardStyle = CardStyle.SOLID, cardOpacity = glass(1f),
        accent = Color(0xFF2F7BFF), mapPalette = MapPalettes.CUSTOM, mapColor = 0x1A1D22, barStyle = BarStyle.FULL, barPosition = BarPosition.BOTTOM,
        tones = tones(0xFFFF9F0A, 0xFFFF375F, 0xFF30B37A),
    ),
    // El mapa grande, para manejar con él a la vista; a un lado, lo que se mira de reojo.
    Design(
        "route", R.string.design_route, R.string.design_route_tagline, Template.DESIGN_ROUTE, ThemeMode.SUN,
        wallpaper = null, bare = true, mapCar = false, carColor = Color(0xFFF4F6F8), cardStyle = CardStyle.SOLID, cardOpacity = glass(1f),
        accent = Color(0xFF2F7BFF), mapPalette = MapPalettes.CUSTOM, mapColor = 0x1A1D22, barStyle = BarStyle.FULL, barPosition = BarPosition.BOTTOM,
        tones = tones(0xFFFF9F0A, 0xFFFF375F, 0xFF30B37A),
    ),
    Design(
        "track", R.string.design_track, R.string.design_track_tagline, Template.DESIGN_TRACK, ThemeMode.DARK,
        wallpaper = "pista-ocaso", carColor = Color(0xFFA3141D), cardOpacity = glass(0.5f), accent = Color(0xFFFF453A),
        // El mapa grafito de su galería («Como mi interfaz» sin color de tarjetas tomaría el rojo de la interfaz).
        mapPalette = MapPalettes.CUSTOM, mapColor = 0x1A1D22,
        // Cada tono trae su auto: en Pista el auto va del color de la interfaz.
        tones = listOf(
            Tone(Color(0xFF3D8BFF), carColor = Color(0xFF1F4FA8)),
            Tone(Color(0xFFFFD60A), carColor = Color(0xFFD9A400)),
            Tone(Color(0xFF4CD98A), carColor = Color(0xFF1E7A4C)),
        ),
    ),
    // Los tres de la barra abajo: cada uno con su pieza protagonista (tu auto desde arriba junto al mapa, las tarjetas, el arco).
    Design(
        "zenith", R.string.design_zenith, R.string.design_zenith_tagline, Template.DESIGN_ZENITH, ThemeMode.SUN,
        wallpaper = "columna-acero", carColor = Color(0xFFF4F6F8), cardStyle = CardStyle.SOLID, cardOpacity = glass(0.85f),
        accent = Color(0xFFFF6A3D), mapPalette = MapPalettes.CUSTOM, mapColor = 0x16181C, barPosition = BarPosition.BOTTOM,
        tones = tones(0xFF4CC9FF, 0xFF7BE07B, 0xFFB18CFF),
    ),
    Design(
        "mosaic", R.string.design_mosaic, R.string.design_mosaic_tagline, Template.DESIGN_MOSAIC, ThemeMode.DARK,
        wallpaper = "pista-estela", carColor = Color(0xFFF4F6F8), cardOpacity = glass(0.1f), accent = Color(0xFFFF5A4F),
        // El mapa no es de vidrio: en gris, como el de los principales, para que el color lo ponga el fondo.
        mapPalette = MapPalettes.CUSTOM, mapColor = 0x1A1D22, barStyle = BarStyle.FULL, barPosition = BarPosition.BOTTOM,
        // Cada tono con las luces de su color: el vidrio toma lo que tiene atrás.
        tones = listOf(
            Tone(Color(0xFF4CA8FF), wallpaper = "nube-noche"),
            Tone(Color(0xFF3DDBB4), wallpaper = "bosque-luz"),
            Tone(Color(0xFFB07CFF), wallpaper = "neon-orbes"),
        ),
    ),
    // El velocímetro enorme de arco fino, liso y sin foto: el número es lo único que pesa.
    Design(
        "ring", R.string.design_ring, R.string.design_ring_tagline, Template.DESIGN_RING, ThemeMode.SUN,
        wallpaper = null, bare = true, mapCar = false, carColor = Color(0xFFF4F6F8), cardStyle = CardStyle.SOLID, cardOpacity = glass(1f),
        accent = Color(0xFFFF3B30), mapPalette = MapPalettes.CUSTOM, mapColor = 0x1A1D22, barPosition = BarPosition.SIDE,
        tones = tones(0xFFFF9F0A, 0xFF1FA8E0, 0xFF30B37A),
    ),
    // Dos círculos como los de un tablero y tu auto parado en la foto; el fondo, sin color para que mande lo redondo.
    Design(
        "round", R.string.design_round, R.string.design_round_tagline, Template.DESIGN_ROUND, ThemeMode.SUN,
        wallpaper = "grafito-cielo", carColor = Color(0xFFF4F6F8), cardOpacity = glass(0.3f), accent = Color(0xFFFF8A3D),
        mapPalette = MapPalettes.CUSTOM, mapColor = 0x1A1D22, barPosition = BarPosition.BOTTOM,
        tones = tones(0xFF4DA3FF, 0xFF3CCB8B, 0xFFFF5D73),
    ),
    // El rosa de la costa, siempre de noche: el atardecer morado es lo suyo (en claro se apaga).
    Design(
        "boardwalk", R.string.design_boardwalk, R.string.design_boardwalk_tagline, Template.DESIGN_BOARDWALK, ThemeMode.DARK,
        wallpaper = "malecon-neon", carColor = Color(0xFFC9CED4), cardOpacity = glass(0.42f), cardColor = Color(0xFF3B1470), accent = Color(0xFFFF4FA3),
        mapPalette = MapPalettes.COAST, barPosition = BarPosition.BOTTOM,
        tones = listOf(
            Tone(Color(0xFF2EE6D0), cardColor = Color(0xFF0E3A5C)),
            Tone(Color(0xFFFF9A3D), cardColor = Color(0xFF5A1E3C)),
        ),
        fixedTheme = true, stage = StageColor.BLACK,
    ),
    // El tablero de un auto: aguja gruesa, mapa al centro, todo en placas lisas y oscuras con un cian frío.
    Design(
        "cockpit", R.string.design_cockpit, R.string.design_cockpit_tagline, Template.DESIGN_COCKPIT, ThemeMode.DARK,
        wallpaper = "arena-noche", carColor = Color(0xFF2B2F36), cardStyle = CardStyle.SOLID, cardOpacity = glass(0.8f),
        accent = Color(0xFF35D0FF), mapPalette = MapPalettes.CUSTOM, mapColor = 0x10161D, barPosition = BarPosition.SIDE,
        tones = listOf(
            Tone(Color(0xFFFFB224), mapColor = 0x1A1610),
            Tone(Color(0xFFFF453A), mapColor = 0x1B1213),
            Tone(Color(0xFF3DDC84), mapColor = 0x101A15),
        ),
    ),
    // La hora enorme sobre el paisaje, que cambia con el día; lo demás, en vidrio y abajo.
    Design(
        "horizon", R.string.design_horizon, R.string.design_horizon_tagline, Template.DESIGN_HORIZON, ThemeMode.SUN,
        wallpaper = "nube-estrellas", carColor = Color(0xFFE8ECF1), cardOpacity = glass(0.25f), accent = Color(0xFF8E9BFF),
        mapPalette = MapPalettes.INTERFACE, barPosition = BarPosition.BOTTOM, tones = tones(0xFFFFB38A, 0xFF7FE3C4, 0xFFFF8FB8),
    ),
)

/**
 * Los fondos de los Diseños van en pareja, el de noche y el de día (mismas formas): con «Día y noche» la app pone sola
 * el que toca ([ThemedDesignWallpaper]), así un Diseño claro no deslumbra de noche ni uno oscuro se apaga de día.
 */
private val WALLPAPER_PAIRS = listOf(
    "grafito-cinta" to "grafito-plata", "nube-noche" to "nube-alba", "pista-estela" to "pista-dia", "columna-acero" to "columna-dia",
    "neon-orbes" to "neon-dia", "arena-noche" to "arena-dunas", "bosque-luz" to "bosque-dia",
    // Las fotos (1.5.28): paisajes con detalle, que es lo que el canto del cristal dobla. Los de arriba (por código) se
    // quedan para quien ya los tiene puestos y en la galería de fondos.
    "grafito-cielo" to "grafito-niebla", "nube-estrellas" to "nube-dunas", "pista-ocaso" to "pista-salar", "neon-luna" to "neon-alba",
    "cristal-aurora" to "cristal-niebla", "navidad-bosque" to "navidad-nieve", "malecon-noche" to "malecon-dia", "malecon-neon" to "malecon-costa",
)

/**
 * Los fondos de las parejas se rehicieron sin grano y más nítidos (1.5.26): son otros archivos, con este sufijo. Los de
 * la 1.5.23–1.5.25 (sin sufijo) siguen en el sitio para esas versiones.
 */
private const val WALLPAPER_HD = "-hd"

/**
 * El fondo que le toca al de un Diseño [id] con el tema oscuro o claro: él mismo o su pareja, siempre el de ahora
 * ([WALLPAPER_HD]; así quien tenía el de la 1.5.23–1.5.25 pasa solo al nuevo); null si no es de una pareja.
 */
internal fun themedWallpaper(id: String, dark: Boolean): String? {
    val base = id.removeSuffix(WALLPAPER_HD)
    return WALLPAPER_PAIRS.firstOrNull { base == it.first || base == it.second }?.let { (if (dark) it.first else it.second) + WALLPAPER_HD }
}

/** El archivo de ahora del fondo [id] de un Diseño (él mismo si no es de una pareja). */
internal fun currentWallpaper(id: String): String =
    if (WALLPAPER_PAIRS.any { id == it.first || id == it.second }) id + WALLPAPER_HD else id

/**
 * El Diseño de temporada: bosque nevado bajo la luna (de día, pinos con nieve) con el acomodo de Bosque. Solo sale en la
 * galería del 1 de diciembre al 6 de enero ([holidaySeason]); quien lo puso lo conserva después.
 */
val HOLIDAY_DESIGN = Design(
    "christmas", R.string.design_christmas, R.string.design_christmas_tagline, Template.DESIGN_FOREST, ThemeMode.DARK,
    wallpaper = "navidad-bosque", carColor = Color(0xFFB8232F), accent = Color(0xFFD64B5C),
    // Lo suyo: el mapa verde pino.
    mapPalette = MapPalettes.CUSTOM, mapColor = 0x12261C,
    tones = listOf(Tone(Color(0xFFE8B84A), carColor = Color(0xFFC9A227)), Tone(Color(0xFF4FBF7A), carColor = Color(0xFF1F6B45))),
)

/**
 * Los que ya no se ofrecen porque se parecían a otros (Grafito a Route, Nube a Clásico, Neón a Aro y Malecón; Esmeralda
 * era solo un color). Quien tiene uno puesto lo conserva, y sus fondos y colores los siguen usando los tonos de Mosaico.
 */
val RETIRED_DESIGNS = listOf(
    Design(
        "graphite", R.string.design_graphite, R.string.design_graphite_tagline, Template.DESIGN_GRAPHITE, ThemeMode.DARK,
        wallpaper = "grafito-cielo", carColor = Color(0xFFC9CED4), tones = tones(0xFF5AA9FF, 0xFFFF5A4F, 0xFF4CD98A),
    ),
    Design(
        "cloud", R.string.design_cloud, R.string.design_cloud_tagline, Template.DESIGN_CLOUD, ThemeMode.LIGHT,
        wallpaper = "nube-dunas", carColor = Color(0xFFF4F6F8), accent = Color(0xFFFF9F0A),
        tones = tones(0xFF0A84FF, 0xFFFF375F, 0xFF30B37A), fixedTheme = true,
    ),
    Design(
        "neon", R.string.design_neon, R.string.design_neon_tagline, Template.DESIGN_NEON, ThemeMode.DARK,
        wallpaper = "neon-luna", carColor = Color(0xFF1D2026), cardColor = Color(0xFF7A3FE0), accent = Color(0xFFFF4F9A),
        mapPalette = MapPalettes.INTERFACE,
        tones = listOf(
            Tone(Color(0xFF35E0FF), cardColor = Color(0xFF1466C8)),
            Tone(Color(0xFFB6FF4F), cardColor = Color(0xFF0F7A5A)),
            Tone(Color(0xFFFFB224), cardColor = Color(0xFFB3261E)),
        ),
    ),
    // Esmeralda, para lucir el vidrio: puro cristal sobre la aurora verde (de día, la niebla del valle), con muchas
    // tarjetas. (Sus fondos se llaman `cristal-…`: así nació y ya estaban en el sitio.)
    Design(
        "emerald", R.string.design_emerald, R.string.design_emerald_tagline, Template.DESIGN_SAND, ThemeMode.DARK,
        wallpaper = "cristal-aurora", carColor = Color(0xFFDDE6E4), accent = Color(0xFF3DDBB4),
        mapPalette = MapPalettes.INTERFACE,
    ),
)

/** Los Diseños que ofrece la galería [now] (hoy): los de siempre, el retirado que traes puesto ([using]) y, en temporada, el de Navidad. */
fun galleryDesigns(now: Calendar = Calendar.getInstance(), using: String? = null): List<Design> =
    DESIGNS + RETIRED_DESIGNS.filter { it.id == using } + if (holidaySeason(now)) listOf(HOLIDAY_DESIGN) else emptyList()

/** El Diseño con que arrancan las instalaciones nuevas. */
val FACTORY_DESIGN = DESIGNS.first()

fun designOf(id: String?): Design? = (DESIGNS + RETIRED_DESIGNS + HOLIDAY_DESIGN).firstOrNull { it.id == id }

/** ¿Es la primera vez que se abre LiteDash ([sawWelcome] y [hasDock] se guardan desde el primer arranque)? */
internal fun isFreshInstall(sawWelcome: Boolean, hasDock: Boolean) = !sawWelcome && !hasDock

/** Lo de toda la app que mueve un Diseño (los colores van en ARGB; null = el de fábrica). */
@Immutable
data class DesignLook(
    val theme: ThemeMode,
    val accent: Int?,
    val cards: Int?,
    val cardStyle: CardStyle,
    val cardOpacity: Float,
    /** El aspecto del mapa ([MapLook.encode]); null = el de fábrica. */
    val mapLook: String?,
    val barStyle: BarStyle,
    val carColor: Int,
    /** Dónde va la barra; null (lo guardado antes de que un Diseño pudiera moverla) = no se toca. */
    val barPosition: BarPosition? = null,
    /** La plataforma del auto: puesta o no, y su color ([StageColor.stored]); null (lo guardado antes) = no se toca. */
    val carStage: Boolean? = null,
    val carStageColor: String? = null,
)

val Preferences.look
    get() = DesignLook(
        theme, accentColor?.toArgb(), cardColor?.toArgb(), cardStyle, cardOpacity, mapLook, barStyle, carColor.toArgb(), barPosition,
        carStage, carStageColor.stored,
    )

fun Preferences.put(l: DesignLook) {
    theme = l.theme
    accentColor = l.accent?.let { Color(it) }
    cardColor = l.cards?.let { Color(it) }
    cardStyle = l.cardStyle
    cardOpacity = l.cardOpacity
    mapLook = l.mapLook
    barStyle = l.barStyle
    if (carColor.toArgb() != l.carColor) carColor = Color(l.carColor)
    l.barPosition?.let { if (barPosition != it) barPosition = it }
    l.carStage?.let { if (carStage != it) carStage = it }
    l.carStageColor?.let { StageColor.fromStored(it) }?.let { if (carStageColor != it) carStageColor = it }
}

/**
 * Lo de toda la app con este Diseño puesto sobre [now]. Del mapa solo cambia el estilo y la paleta (orientación, zoom y
 * la ruta que fluye son de uso, no de estilo); con [ownCar] (un modelo del catálogo) el auto no se toca. Con [keepSun]
 * quien usa «Día y noche» lo conserva (por luces, sensor o sol: un Diseño no debe quitárselo sin que lo note); los colores
 * del Diseño ya salen de claro u oscuro. En la bienvenida va sin [keepSun]: ahí se pone el tema del Diseño tal cual.
 */
fun Design.over(now: DesignLook, ownCar: Boolean, keepSun: Boolean = true) = now.copy(
    theme = if (keepSun && !fixedTheme && now.theme == ThemeMode.SUN) ThemeMode.SUN else theme,
    accent = accent?.toArgb(),
    cards = cardColor?.toArgb(),
    cardStyle = cardStyle,
    cardOpacity = cardOpacity,
    mapLook = MapLook.parse(now.mapLook.orEmpty()).let { it.copy(style = mapStyle, palette = mapPalette, custom = mapColor ?: it.custom, car = mapCar ?: it.car) }.encode().ifEmpty { null },
    barStyle = barStyle,
    carColor = if (ownCar) now.carColor else carColor.toArgb(),
    barPosition = barPosition ?: now.barPosition,
    carStage = if (stage != null) true else now.carStage,
    carStageColor = stage?.stored ?: now.carStageColor,
)

/**
 * Lo que tenías antes de que un Diseño te lo impusiera: la barra ([bar]), la plataforma del auto ([stage], [stageColor])
 * y «Día y noche» ([sun]; [gave] = al revés: no lo usabas y lo puso el Diseño). Se regresa al pasar a un Diseño que no lo define; null/false = nada que regresar.
 */
data class DesignKept(val bar: BarPosition? = null, val stage: Boolean? = null, val stageColor: String? = null, val sun: Boolean = false, val mapCar: Boolean? = null, val gave: Boolean = false) {
    fun encode(): String? = listOfNotNull(
        bar?.let { "bar=${it.stored}" }, stage?.let { "stage=$it" }, stageColor?.let { "color=$it" }, "sun=1".takeIf { sun },
        mapCar?.let { "mapcar=$it" }, "gave=1".takeIf { gave },
    ).joinToString(";").ifEmpty { null }

    companion object {
        fun decode(text: String?): DesignKept {
            val parts = text.orEmpty().split(';').filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') }
            return DesignKept(
                parts["bar"]?.let { BarPosition.fromStored(it) }, parts["stage"]?.toBooleanStrictOrNull(), parts["color"], parts["sun"] == "1", parts["mapcar"]?.toBooleanStrictOrNull(),
                parts["gave"] == "1",
            )
        }
    }
}

/**
 * [over], regresando lo que el Diseño de ahora ([current]) impuso y este no define: la barra, la plataforma, tu auto en
 * el mapa y «Día y noche» vuelven a como estaban ([kept]) solo si siguen como aquel los dejó (lo que cambiaste a mano después se queda).
 * Da también lo que queda guardado para la siguiente vez.
 */
fun Design.overKeeping(now: DesignLook, ownCar: Boolean, keepSun: Boolean, current: Design?, kept: DesignKept): Pair<DesignLook, DesignKept> {
    // Lo guardado solo vale mientras siga puesto lo que impuso el Diseño de ahora.
    val barHeld = kept.bar != null && current?.barPosition != null && current.barPosition == now.barPosition
    val stageHeld = kept.stage != null && current?.stage != null && now.carStage == true && now.carStageColor == current.stage.stored
    val sunHeld = kept.sun && current?.fixedTheme == true && now.theme == current.theme
    // «Día y noche» que puso el Diseño de ahora: no es tuyo, el que sigue trae su tema.
    val gaveHeld = kept.gave && current?.theme == ThemeMode.SUN && now.theme == ThemeMode.SUN
    val carNow = MapLook.parse(now.mapLook.orEmpty()).car
    val mapCarHeld = kept.mapCar != null && current?.mapCar != null && carNow == current.mapCar
    var base = now
    if (mapCar == null && mapCarHeld) base = base.copy(mapLook = withMapCar(now.mapLook, kept.mapCar))
    if (barPosition == null && barHeld) base = base.copy(barPosition = kept.bar)
    if (stage == null && stageHeld) base = base.copy(carStage = kept.stage, carStageColor = kept.stageColor ?: now.carStageColor)
    if (gaveHeld) base = base.copy(theme = theme)
    if (!fixedTheme && sunHeld && keepSun) base = base.copy(theme = ThemeMode.SUN)
    val next = DesignKept(
        bar = if (barPosition == null) null else if (barHeld) kept.bar else now.barPosition,
        stage = if (stage == null) null else if (stageHeld) kept.stage else now.carStage,
        stageColor = if (stage == null) null else if (stageHeld) kept.stageColor else now.carStageColor,
        sun = fixedTheme && !gaveHeld && (now.theme == ThemeMode.SUN || sunHeld),
        mapCar = if (mapCar == null) null else if (mapCarHeld) kept.mapCar else carNow,
        gave = theme == ThemeMode.SUN && (gaveHeld || (now.theme != ThemeMode.SUN && !sunHeld)),
    )
    // Cambiar de tono un Diseño liso tampoco te quita el claro o el oscuro que elegiste.
    val look = over(base, ownCar, keepSun).let { if (bothThemes && current?.id == id) it.copy(theme = now.theme) else it }
    // Cambiar de tono no te quita el auto del mapa si lo prendiste con este mismo Diseño puesto.
    return (if (mapCar != null && current?.id == id) look.copy(mapLook = withMapCar(look.mapLook, carNow)) else look) to next
}

private fun withMapCar(look: String?, car: Boolean?) =
    MapLook.parse(look.orEmpty()).let { it.copy(car = car ?: it.car) }.encode().ifEmpty { null }

/** ¿Sigue todo como lo puso el Diseño? (si no, en la galería sale «con tus cambios»). */
fun Design.matches(now: DesignLook, ownCar: Boolean) = over(now, ownCar).let { if (bothThemes) it.copy(theme = now.theme) else it } == now

/** El Diseño o el tono suyo que está puesto tal cual sobre [now]; null si ya tiene cambios tuyos. */
fun Design.variantOn(now: DesignLook, ownCar: Boolean): Design? = variants.firstOrNull { it.matches(now, ownCar) }

/**
 * Lo de antes del último Diseño, para «Deshacer» (un nivel): el Diseño de antes ([design]), lo de toda la app ([look]),
 * la página como estaba ([page], con su imagen propia) y cómo la dejó el Diseño ([applied], para saber si alguien la
 * movió después), el fondo que esperaba internet ([pending]) y [wallpaper]: solo lo escribían las versiones de antes del
 * fondo por página (el Diseño cambió el fondo de todas: al deshacer regresa tu foto, guardada aparte en [OwnWallpaper]).
 * [kept] es lo que había en [Preferences.designKept] ("" = nada); null = no se anotó: se queda lo que haya.
 */
internal data class DesignUndo(
    val design: String?,
    val look: DesignLook,
    val page: PageSnapshot,
    val applied: String,
    val wallpaper: Boolean = false,
    val pending: String? = null,
    val kept: String? = null,
) {
    fun encode(): String = JSONObject().apply {
        putOpt("design", design)
        putLook(look)
        putPage(page)
        put("applied", applied)
        put("wallpaper", wallpaper)
        putOpt("pending", pending)
        putOpt("kept", kept)
    }.toString()

    companion object {
        /** Lo guardado por [encode]; null si no hay o está dañado. */
        fun decode(text: String?): DesignUndo? {
            if (text.isNullOrEmpty()) return null
            return try {
                val o = JSONObject(text)
                val look = o.look() ?: return null
                val page = o.page() ?: return null
                DesignUndo(o.optStringOrNull("design"), look, page, o.getString("applied"), o.optBoolean("wallpaper"), o.optStringOrNull("pending"), o.optStringOrNull("kept"))
            } catch (e: JSONException) {
                null
            }
        }
    }
}

private fun JSONObject.optIntOrNull(key: String) = if (has(key) && !isNull(key)) getInt(key) else null
internal fun JSONObject.optStringOrNull(key: String) = if (has(key) && !isNull(key)) getString(key) else null

/** Lo de toda la app, con las claves de siempre de «Deshacer» (también las llevan los Diseños tuyos: [MyDesign]). */
internal fun JSONObject.putLook(look: DesignLook) {
    put("theme", look.theme.stored)
    putOpt("accent", look.accent)
    putOpt("cards", look.cards)
    put("cardStyle", look.cardStyle.stored)
    put("cardOpacity", look.cardOpacity.toDouble())
    putOpt("mapLook", look.mapLook)
    put("barStyle", look.barStyle.stored)
    put("carColor", look.carColor)
    putOpt("barPosition", look.barPosition?.stored)
    putOpt("carStage", look.carStage)
    putOpt("carStageColor", look.carStageColor)
}

/** Lo guardado por [putLook]; null si el tema no se conoce. Lanza [JSONException] si falta algo. */
internal fun JSONObject.look(): DesignLook? = DesignLook(
    theme = ThemeMode.fromStored(getString("theme")) ?: return null,
    accent = optIntOrNull("accent"),
    cards = optIntOrNull("cards"),
    cardStyle = CardStyle.fromStored(getString("cardStyle")),
    cardOpacity = getDouble("cardOpacity").toFloat(),
    mapLook = optStringOrNull("mapLook"),
    barStyle = BarStyle.fromStored(getString("barStyle")),
    carColor = getInt("carColor"),
    barPosition = optStringOrNull("barPosition")?.let(BarPosition::fromStored),
    carStage = if (has("carStage")) optBoolean("carStage") else null,
    carStageColor = optStringOrNull("carStageColor"),
)

/** Una página como estaba, con las claves de siempre de «Deshacer». */
internal fun JSONObject.putPage(page: PageSnapshot) {
    put("page", page.page)
    put("grid", page.grid.key)
    put("layout", page.layout)
    put("background", page.background.stored)
    putOpt("template", page.template?.name)
    putOpt("pageImage", page.image)
}

/** Lo guardado por [putPage]; null si la cuadrícula no se entiende. Lanza [JSONException] si falta algo. */
internal fun JSONObject.page(): PageSnapshot? = PageSnapshot(
    page = getInt("page"),
    grid = PageSnapshot.grid(getString("grid")) ?: return null,
    layout = getString("layout"),
    background = PageBackground.fromStored(getString("background")),
    template = optStringOrNull("template")?.let { n -> Template.entries.firstOrNull { it.name == n } },
    image = optStringOrNull("pageImage"),
)

/**
 * El aviso «Diseño aplicado · Deshacer» del inicio: qué Diseño (uno de fábrica, [design], o el nombre de uno tuyo,
 * [own]) y cuántas veces se ha pedido (cada una dura 10 s).
 */
object DesignNotice {
    var design by mutableStateOf<Design?>(null)
        private set
    var own by mutableStateOf<String?>(null)
        private set
    var shown by mutableIntStateOf(0)
        private set

    val active get() = design != null || own != null

    fun show(d: Design?) {
        design = d
        own = null
        shown++
    }

    /** Se aplicó el Diseño tuyo de nombre [name]. */
    fun showOwn(name: String) {
        design = null
        own = name
        shown++
    }

    /** Ya no se muestra (pasó su tiempo, o la bienvenida, que no lo usa). */
    fun hide() {
        design = null
        own = null
    }
}

/**
 * Cada aplicar o deshacer cuenta: lo que un Diseño sigue haciendo en segundo plano (copiar y bajar su fondo) se detiene
 * si después se aplicó otro o se deshizo.
 */
internal var designTurn = 0

/**
 * El fondo de un Diseño que espera internet ([Preferences.designWallpaper]): el [id] del fondo de LiteDash y la imagen
 * propia de página donde va ([key]; null = el fondo de todas, lo que guardaban las versiones de antes del fondo por página).
 */
internal data class PendingWallpaper(val key: String?, val id: String) {
    fun encode() = if (key == null) id else "$key/$id"

    companion object {
        fun decode(text: String?): PendingWallpaper? = when {
            text.isNullOrEmpty() -> null
            '/' in text -> PendingWallpaper(text.substringBefore('/'), text.substringAfter('/'))
            else -> PendingWallpaper(null, text)
        }
    }
}

/**
 * Aplica [design] a la página que se ve (no toca las demás) y a lo de toda la app, de una vez, y deja listo «Deshacer».
 * Su fondo va SOLO en esta página, como su imagen propia: se baja después y entonces se pone (el fondo de todas las
 * páginas, tu foto, no se toca; la imagen que tenía la página se queda para «Deshacer»). Sin internet la página queda
 * con el resplandor del tema hasta que haya red ([prefs.designWallpaper], se baja una sola vez). Con [keepSun], «Día y
 * noche» se queda ([Design.over]) y el fondo es el de la pareja que toca ahora ([dark] = la app va en oscuro). Desde el
 * hilo principal.
 */
internal fun applyDesign(d: Dependencies, context: Context, scope: CoroutineScope, design: Design, dark: Boolean, keepSun: Boolean = true) {
    val prefs = d.prefs
    val before = d.dashboard.snapshot() ?: return
    val now = prefs.look
    val (look, kept) = design.overKeeping(now, ownCar = !prefs.carModel.isNullOrEmpty(), keepSun, designOf(prefs.design), DesignKept.decode(prefs.designKept))
    val keptBefore = prefs.designKept.orEmpty()
    prefs.designKept = kept.encode()
    prefs.put(look)
    d.dashboard.template(design.template, gridWillChange = look.barPosition != now.barPosition)
    val applied = d.dashboard.snapshot()?.layout ?: return
    prefs.designUndo = DesignUndo(prefs.design, now, before, applied, pending = prefs.designWallpaper, kept = keptBefore).encode()
    prefs.design = design.id
    DesignNotice.show(design)
    val turn = ++designTurn
    // El fondo de otro Diseño que esperaba internet ya no: manda este, traiga fondo o no.
    prefs.designWallpaper = null
    // Liso: la página con su propia clave y sin imagen (si no, saldría la foto de todas las páginas).
    if (design.bare) d.dashboard.setImage(before.page, newPageKey())
    val own = design.wallpaper ?: return
    // Con «Día y noche» puesto el tema no cambia: va la pareja del tema de ahora; si no, el fondo del Diseño tal cual.
    val id = if (keepSun && !design.fixedTheme && look.theme == ThemeMode.SUN) themedWallpaper(own, dark) ?: own else currentWallpaper(own)
    val removals = d.dashboard.removals
    val key = newPageKey()
    // Termina aunque se cierre quien lo pidió (el panel, o el paso de la bienvenida): si no, la pareja no se guardaba.
    scope.launch {
        withContext(NonCancellable) {
            val got = putLiteDashWallpaper(context, id, key, byDesign = true) { turn == designTurn }
            if (turn != designTurn || got == WallpaperFetch.SKIPPED) return@withContext
            // Si mientras bajaba se quitó una página de antes, la suya tiene otro número; si se quitó la suya, ya no va.
            val page = d.dashboard.pageNow(before.page, removals) ?: return@withContext
            // Ya con su foto lista (o sin internet: sin imagen, el resplandor del tema, hasta que haya red) se le pone a la página.
            d.dashboard.setImage(page, key)
            if (got == WallpaperFetch.DONE) keepWallpaperPair(context, id)
            if (got == WallpaperFetch.OFFLINE) prefs.designWallpaper = PendingWallpaper(key, id).encode()
        }
    }
}

/** Guarda en la caché la pareja día/noche del fondo [id] de un Diseño: al anochecer (o amanecer) puede no haber red. */
internal suspend fun keepWallpaperPair(context: Context, id: String) {
    themedWallpaper(id, dark = themedWallpaper(id, true) != id)?.let { keepWallpaper(context, it) }
}

/** Lo guardado para «Deshacer», leído una vez por texto (se pregunta en cada dibujo del aviso y del panel). */
private var undoRead: Pair<String, DesignUndo?>? = null

private fun undoOf(text: String?): DesignUndo? {
    if (text.isNullOrEmpty()) return null
    undoRead?.let { (from, undo) -> if (from == text) return undo }
    return DesignUndo.decode(text).also { undoRead = text to it }
}

/**
 * Lo de «Deshacer», si aún se puede: hay algo guardado y nadie ha movido a mano la página donde se aplicó (cambiar
 * una opción de un widget no cuenta: [DashboardState.unchanged] solo mira dónde está cada uno).
 */
internal fun designUndo(d: Dependencies): DesignUndo? =
    undoOf(d.prefs.designUndo)?.takeIf { d.dashboard.unchanged(it.page.page, it.page.grid, it.applied) }

/**
 * Regresa todo a como estaba antes del último Diseño (lo de la app y la página) y, si el Diseño cambió el fondo, tu foto
 * (salvo que hayas elegido otro fondo después: ese se queda). Desde el hilo principal.
 */
internal fun undoDesign(d: Dependencies, context: Context, scope: CoroutineScope) {
    val undo = designUndo(d) ?: return
    designTurn++
    d.prefs.put(undo.look)
    d.dashboard.restore(undo.page)
    d.prefs.design = undo.design
    undo.kept?.let { d.prefs.designKept = it.ifEmpty { null } }
    // Con tu foto de vuelta, el fondo que otro Diseño esperaba ya no se pone encima.
    d.prefs.designWallpaper = if (undo.wallpaper) null else undo.pending
    d.prefs.designUndo = null
    DesignNotice.show(null)
    if (undo.wallpaper) scope.launch(NonCancellable) { restoreOwnWallpaper(context) }
}
