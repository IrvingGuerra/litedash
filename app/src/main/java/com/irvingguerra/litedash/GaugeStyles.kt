package com.irvingguerra.litedash

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.CacheDrawScope
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.irvingguerra.litedash.core.ui.Card
import com.irvingguerra.litedash.core.ui.Colors
import com.irvingguerra.litedash.core.ui.Label
import com.irvingguerra.litedash.core.ui.LocalColors
import com.irvingguerra.litedash.core.ui.LocalPlainCard
import com.irvingguerra.litedash.core.ui.TilePadding
import com.irvingguerra.litedash.core.ui.Typography
import com.irvingguerra.litedash.feature.car.CAR_ASPECT
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** Del arco del medidor: empieza abajo a la izquierda y da 240° (como un tablero real). */
private const val START_ANGLE = 150f
private const val SWEEP = 240f
/** El alto del arco en radios (de arriba a sus puntas, que bajan medio radio del centro) y el ancho que le toca por alto. */
private const val ARC_HEIGHT = 1.5f
private const val FILL_ASPECT = 2f / ARC_HEIGHT

/** Grados libres antes del arco de neón, para que su punta redonda no tome el color del final. */
private const val NEON_PAD = 30f

/** Capas del brillo del neón: muchas y finas, cada una apenas visible, para que se difumine sin anillos. */
private const val NEON_GLOW_LAYERS = 12

/**
 * Cómo se dibuja un medidor con lugar (en una fila todos son el anillo o el arco de [CompactGauge]).
 * [stored] es como se guarda en el acomodo (no se traduce). La Esfera es la de fábrica; su aro es [GaugeRim].
 */
enum class GaugeStyle(val stored: String, val title: Int) {
    /** Esfera tipo vidrio: aro ([GaugeRim]), marcas con sus números por dentro y el número con brillo. */
    DIAL("dial", R.string.gauge_style_dial),
    /** Aguja clásica con marcas y números, como un tablero de verdad. */
    NEEDLE("needle", R.string.gauge_style_needle),
    /** El número enorme y una barra de segmentos abajo (como un HUD). */
    DIGITAL("digital", R.string.gauge_style_digital),
    /** Luces de cambio deportivas: segmentos que crecen hacia la derecha. */
    BAR("bar", R.string.gauge_style_bar),
    /** Arco de rayitas que se encienden en degradado, sin aguja (elegante). */
    GRADIENT("gradient", R.string.gauge_style_gradient),
    /** Un arco delgado con rayitas finas que se encienden, un punto en la punta y el número enorme. */
    THIN("thin", R.string.gauge_style_thin),
}

/** El aro de la Esfera: liso (de fábrica), con brillo de neón o de cuadritos que se llenan. */
enum class GaugeRim(val stored: String, val title: Int) {
    SMOOTH("smooth", R.string.gauge_rim_smooth),
    NEON("neon", R.string.gauge_rim_neon),
    BLOCKS("blocks", R.string.gauge_rim_blocks),
}

/** De qué color va lo que se llena. DYNAMIC va de verde a ámbar a rojo con el valor. */
enum class GaugeColor(val stored: String, val title: Int) {
    ACCENT("amber", R.string.gauge_color_accent),
    CAR("car", R.string.gauge_color_car),
    DYNAMIC("dynamic", R.string.gauge_color_dynamic),
    GREEN("green", R.string.gauge_color_green),
    BLUE("blue", R.string.gauge_color_blue),
    RED("red", R.string.gauge_color_red),
    WHITE("white", R.string.gauge_color_white),
    PURPLE("purple", R.string.gauge_color_purple),
    CYAN("cyan", R.string.gauge_color_cyan),
}

private val Green = Color(0xFF3DD68C)
private val Blue = Color(0xFF4CA6FF)
private val Purple = listOf(Color(0xFFC05CFF), Color(0xFF7B5CFF), Color(0xFF2F7BFF))
private val Cyan = listOf(Color(0xFF35F0FF), Color(0xFF2F8BFF))

/** Al elegir este estilo o aro con el color de fábrica, se ve mejor con su degradado. */
fun GaugeLook.suggestedColor(): GaugeColor? = when {
    style == GaugeStyle.GRADIENT -> GaugeColor.PURPLE
    style != GaugeStyle.DIAL -> null
    rim == GaugeRim.NEON -> GaugeColor.CYAN
    rim == GaugeRim.BLOCKS -> GaugeColor.PURPLE
    else -> null
}

/**
 * Cómo se ve un medidor; cada pieza guarda el suyo en su [com.irvingguerra.litedash.feature.dashboard.Tile.data]
 * ("rpm;style=needle;color=dynamic"). Lo que queda como de fábrica no se escribe, así los
 * acomodos de antes (solo la señal) se leen igual.
 */
@Immutable
data class GaugeLook(
    val style: GaugeStyle = GaugeStyle.DIAL,
    val color: GaugeColor = GaugeColor.ACCENT,
    /** Máximo del velocímetro en km/h (en mph se ve su pareja, ver [speedMax]); null = 200 km/h o 120 mph. */
    val max: Int? = null,
    val ticks: Boolean = true,
    val numbers: Boolean = false,
    val redline: Boolean = false,
    /** Solo el velocímetro: lo que va parado al frente de la mitad de abajo (tu auto o tu imagen). */
    val front: GaugeFront = GaugeFront.NONE,
    /** La imagen al frente: files/images/NOMBRE.png ("" = aún sin elegir). Se guarda aunque se escoja otra cosa. */
    val image: String = "",
    /** El aro, solo de la Esfera (se guarda aunque se escoja otro estilo). */
    val rim: GaugeRim = GaugeRim.SMOOTH,
) {
    fun encode(signal: String = ""): String = buildList {
        if (signal.isNotEmpty()) add(signal)
        if (style != GaugeStyle.DIAL) add("style=${style.stored}")
        if (rim != GaugeRim.SMOOTH) add("rim=${rim.stored}")
        if (color != GaugeColor.ACCENT) add("color=${color.stored}")
        max?.let { add("$MAX_KMH=$it") }
        if (!ticks) add("ticks=0")
        if (numbers) add("numbers=1")
        if (redline) add("redline=1")
        if (front != GaugeFront.NONE) add("front=${front.stored}")
        if (image.isNotEmpty()) add("img=$image")
    }.joinToString(";")

    companion object {
        fun parse(data: String): GaugeLook {
            val f = data.split(';').mapNotNull { part ->
                part.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] }
            }.toMap()
            val stored = f["style"]
            return GaugeLook(
                // Hasta la 1.4.76 había Arco (el de fábrica), Anillo, Neón y Cuadros: ahora son la Esfera con su aro.
                // Quitar cuando < 5 % de las pantallas esté antes de la 1.4.140 según docs/usuarios.py.
                style = GaugeStyle.entries.firstOrNull { it.stored == stored } ?: GaugeStyle.DIAL,
                rim = GaugeRim.entries.firstOrNull { it.stored == f["rim"] }
                    ?: GaugeRim.entries.firstOrNull { it != GaugeRim.SMOOTH && it.stored == stored } ?: GaugeRim.SMOOTH,
                color = GaugeColor.entries.firstOrNull { it.stored == f["color"] } ?: GaugeColor.ACCENT,
                // El "max" de hasta la 1.4.61 lo pasa [migrateSpeedMax] al cargar el acomodo (con las unidades de verdad).
                max = f[MAX_KMH]?.toIntOrNull(),
                ticks = f["ticks"] != "0",
                numbers = f["numbers"] == "1",
                redline = f["redline"] == "1",
                // "car=1" es de la 1.4.74. Quitar cuando < 5 % de las pantallas esté antes de la 1.4.140 según docs/usuarios.py.
                front = GaugeFront.entries.firstOrNull { it.stored == f["front"] } ?: if (f["car"] == "1") GaugeFront.CAR else GaugeFront.NONE,
                image = f["img"].orEmpty(),
            )
        }
    }
}

/** Qué va al frente del velocímetro. [stored] es como se guarda (no se traduce). */
enum class GaugeFront(val stored: String, val title: Int) {
    NONE("none", R.string.gauge_front_none),
    CAR("car", R.string.gauge_front_car),
    IMAGE("image", R.string.gauge_front_image),
}

/** La señal de un medidor OBD guardada en su pieza (lo primero, sin "="). */
fun signalOf(data: String) = data.substringBefore(';').takeIf { '=' !in it } ?: ""

/** Máximos del velocímetro para elegir, en km/h o mph (en parejas, misma posición); el primero es el de fábrica. */
private val SPEED_MAX_KMH = listOf(200, 160, 240, 320)
private val SPEED_MAX_MPH = listOf(120, 100, 160, 200)

fun speedMaxOptions(miles: Boolean) = if (miles) SPEED_MAX_MPH else SPEED_MAX_KMH

/** Hasta dónde llega el velocímetro en la unidad que se ve: 240 km/h ↔ 160 mph. */
fun GaugeLook.speedMax(miles: Boolean): Int {
    val kmh = max ?: SPEED_MAX_KMH.first()
    if (!miles) return kmh
    return SPEED_MAX_MPH.getOrNull(SPEED_MAX_KMH.indexOf(kmh)) ?: (kmh / KM_PER_MILE).roundToInt()
}

/** El máximo elegido en la unidad que se ve, como se guarda (km/h; null = el de fábrica). */
fun speedMaxToStore(shown: Int, miles: Boolean): Int? {
    val kmh = if (miles) SPEED_MAX_KMH.getOrNull(SPEED_MAX_MPH.indexOf(shown)) ?: (shown * KM_PER_MILE).roundToInt() else shown
    return kmh.takeIf { it != SPEED_MAX_KMH.first() }
}

/** Un máximo viejo (en la unidad que se veía con [miles]) a km/h. */
private fun legacyMaxKmh(value: Int, miles: Boolean): Int =
    if (miles) SPEED_MAX_KMH.getOrNull(SPEED_MAX_MPH.indexOf(value)) ?: (value * KM_PER_MILE).roundToInt() else value

/**
 * Los datos de un velocímetro guardado hasta la 1.4.61 (máximo en la unidad que se veía) con
 * el máximo ya en km/h, según las unidades de ahora ([miles]); null si no hay nada que cambiar.
 * Quitar cuando < 5 % de las pantallas esté antes de la 1.4.140 según docs/usuarios.py.
 */
fun migrateSpeedMax(data: String, miles: Boolean): String? {
    val parts = data.split(';')
    val old = parts.firstOrNull { it.startsWith("$LEGACY_MAX=") } ?: return null
    val kmh = old.substringAfter('=').toIntOrNull()?.let { legacyMaxKmh(it, miles) }
    val rest = parts.filter { it != old && !it.startsWith("$MAX_KMH=") }
    val max = kmh?.takeIf { it != SPEED_MAX_KMH.first() }?.let { "$MAX_KMH=$it" }
    return (rest + listOfNotNull(max)).filter { it.isNotEmpty() }.joinToString(";")
}

private const val MAX_KMH = "maxkmh"
private const val LEGACY_MAX = "max"

/**
 * Cómo va la velocidad en la carretera: solo el número (de fábrica), el número al centro, como velocímetro u oculta
 * (para quien ya tiene el widget Velocímetro aparte). [title] = su opción cuando se ve.
 */
enum class RoadSpeed(val stored: String, val title: Int?) {
    TEXT("text", R.string.road_speed_text),
    CENTER("center", R.string.road_speed_center),
    GAUGE("gauge", R.string.road_speed_gauge),
    HIDDEN("hidden", null),
}

/** Los datos del viaje que puede llevar la carretera arriba a la derecha (como la pieza Viaje). */
enum class RoadTrip(val stored: String, val title: Int) {
    DISTANCE("distance", R.string.road_trip_distance),
    TIME("time", R.string.trip_time),
    AVERAGE("average", R.string.trip_average),
    HEADING("heading", R.string.trip_heading),
}

/** De fábrica, solo los km del viaje (como era antes). */
private val DEFAULT_TRIP = setOf(RoadTrip.DISTANCE)

/**
 * Si la carretera o el auto 3D llevan la presión de las llantas: "tires=on" u "tires=off" en su
 * [com.irvingguerra.litedash.feature.dashboard.Tile.data]. Sin guardar (null), lo de Ajustes → Llantas.
 */
object TileTires {
    /** El nombre de la opción en [WidgetFlags] ("tires=on" / "tires=off"). */
    const val NAME = "tires"
    private const val KEY = "$NAME="

    fun parse(data: String): Boolean? = data.split(';').firstOrNull { it.startsWith(KEY) }?.let { it == "${KEY}on" }

    fun value(on: Boolean) = if (on) "on" else "off"

    fun encode(on: Boolean) = KEY + value(on)
}

/**
 * El dato del widget Imagen: el nombre de su foto (files/images/NOMBRE.png; vacío = sin foto) y, después de
 * ";", si lleva la presión de las llantas ([TileTires]; de fábrica no: una foto no tiene ruedas).
 */
object ImageData {
    fun name(data: String) = data.substringBefore(';')

    fun encode(name: String, tires: Boolean?) = listOfNotNull(name, tires?.let { TileTires.encode(it) }).joinToString(";")
}

/**
 * Cómo se ve la carretera; se guarda en su [com.irvingguerra.litedash.feature.dashboard.Tile.data]
 * como un velocímetro ([gauge]) más "speed=…" ([speed]), "trip=…" ([trip]) y "tires=…" ([tires],
 * ver [TileTires]). Lo de fábrica no se escribe.
 */
@Immutable
data class RoadLook(
    val speed: RoadSpeed = RoadSpeed.TEXT,
    val gauge: GaugeLook = GaugeLook(),
    val trip: Set<RoadTrip> = DEFAULT_TRIP,
    val tires: Boolean? = null,
    /** Con la tarjeta de los demás widgets detrás ([WidgetFlags.CARD], como el auto 3D; D#119). De fábrica, sin ella. */
    val card: Boolean = false,
    /** Los faros de la vista desde arriba ([WidgetFlags.LIGHTS]): aquí no se ven, pero no se pierden al cambiar de vista. */
    val lights: Boolean = false,
    /** Desde qué velocidad el auto pasa solo a esta vista ([WidgetFlags.ROAD_AT]): tampoco se pierde. */
    val roadAt: RoadAt? = null,
) {
    fun encode(): String = (
        listOf(gauge.encode()) + listOfNotNull(
            speed.takeIf { it != RoadSpeed.TEXT }?.let { "$SPEED=${it.stored}" },
            tires?.let { TileTires.encode(it) },
            "${WidgetFlags.CARD}=${WidgetFlags.CARD_ON}".takeIf { card },
            "${WidgetFlags.LIGHTS}=${WidgetFlags.LIGHTS_ON}".takeIf { lights },
            roadAt?.let { "${WidgetFlags.ROAD_AT}=${it.kmh}" },
            // Vacío ("trip=") = sin datos del viaje.
            trip.takeIf { it != DEFAULT_TRIP }?.let { t -> "$TRIP=" + RoadTrip.entries.filter { it in t }.joinToString(",") { it.stored } },
        )
    )
        .filter { it.isNotEmpty() }
        .joinToString(";")

    companion object {
        private const val SPEED = "speed"
        private const val TRIP = "trip"

        fun parse(data: String): RoadLook {
            val parts = data.split(';')
            return RoadLook(
                speed = RoadSpeed.entries.firstOrNull { "$SPEED=${it.stored}" in parts } ?: RoadSpeed.TEXT,
                gauge = GaugeLook.parse(data),
                trip = parts.firstOrNull { it.startsWith("$TRIP=") }?.removePrefix("$TRIP=")?.split(',')
                    ?.mapNotNull { s -> RoadTrip.entries.firstOrNull { it.stored == s } }?.toSet()
                    ?: DEFAULT_TRIP,
                tires = TileTires.parse(data),
                card = WidgetFlags.carCard(data),
                lights = WidgetFlags.carLights(data),
                roadAt = RoadAt.parse(data),
            )
        }
    }
}

/**
 * Los colores de lo que se llena, de principio a fin del medidor, repartidos parejo.
 * Uno solo = color fijo; los estilos con degradado oscurecen un poco el inicio para que
 * se note el avance. Es la única fuente del color de cada valor (ver [gauge]).
 */
fun Colors.ramp(color: GaugeColor, car: Color): List<Color> = when (color) {
    GaugeColor.ACCENT -> listOf(accent)
    GaugeColor.CAR -> listOf(if (car.isSpecified) car else accent)
    GaugeColor.GREEN -> listOf(Green)
    GaugeColor.BLUE -> listOf(Blue)
    GaugeColor.RED -> listOf(danger)
    GaugeColor.WHITE -> listOf(text)
    // Verde → ámbar hasta el 60 % y ámbar → rojo en el resto. Con los colores repartidos
    // parejo (cada 20 %), los intermedios sobre la misma recta dan justo ese quiebre.
    // Siempre con el ámbar de advertencia, aunque la interfaz tenga otro color.
    GaugeColor.DYNAMIC -> listOf(Green, lerp(Green, warning, 1f / 3f), lerp(Green, warning, 2f / 3f), warning, lerp(warning, danger, 0.5f), danger)
    GaugeColor.PURPLE -> Purple
    GaugeColor.CYAN -> Cyan
}

/** El color de [ramp] en [f] (0–1). */
private fun colorAt(ramp: List<Color>, f: Float): Color {
    if (ramp.size == 1) return ramp[0]
    val x = f.coerceIn(0f, 1f) * (ramp.size - 1)
    val i = x.toInt().coerceAtMost(ramp.size - 2)
    return lerp(ramp[i], ramp[i + 1], x - i)
}

/** El degradado de un medidor: con un solo color, del color apagado al color. */
private fun Colors.shades(p: GaugeParts): List<Color> = when {
    p.warning -> listOf(danger, danger)
    else -> ramp(p.look.color, p.car).let { if (it.size == 1) listOf(lerp(it[0], background, 0.45f), it[0]) else it }
}

/** El color de lo que se llena para el valor [f] (0–1); lo que preocupa, siempre rojo. */
internal fun Colors.gauge(color: GaugeColor, car: Color, f: Float, warning: Boolean): Color =
    if (warning) danger else colorAt(ramp(color, car), f)

/** Lo mismo que [gauge] para cualquier valor con [colorAt]: se arma una vez fuera del dibujo, no por cuadro. */
private fun Colors.fillRamp(p: GaugeParts): List<Color> = if (p.warning) listOf(danger) else ramp(p.look.color, p.car)

/** Lo que cada estilo necesita para dibujarse, además del número. */
private class GaugeParts(
    val look: GaugeLook,
    val car: Color,
    val warning: Boolean,
    val ticks: Int,
    /** El número de cada marca, de la 0 a [ticks] (vacía si el medidor no lleva números). */
    val labels: List<String>,
    /** Desde qué parte (0–1) empieza la zona roja. */
    val redFrom: Float,
    val fraction: () -> Float,
    /** Alto de lo que va al frente (0 = nada): la lectura sube un poco y se achica para no quedar detrás. */
    val frontSpace: Dp,
    /** La etiqueta va junto a la unidad cuando no cabe debajo. */
    val tagBeside: Boolean = false,
)

/** El número de la marca [i] ("" si no hay). */
private fun GaugeParts.label(i: Int) = labels.getOrElse(i) { "" }

/** El color de la etiqueta (OBD, GPS…) junto al número: el de la mitad del medidor, igual en todos los estilos. */
private fun GaugeParts.readoutColor(c: Colors) = c.gauge(look.color, car, 0.5f, warning)

/**
 * Tarjeta de medidor en el estilo de [look]: en una fila (la de abajo en 7") el número
 * con una barra; con más alto, el estilo elegido. [fraction] (0–1) se anima y se lee
 * solo al dibujar: la pieza no se recompone en cada cuadro. [labels] son los números de
 * las marcas 0…[ticks] (para la aguja y "Números"); [warning] pinta de rojo lo que preocupa.
 * [front] dibuja lo del frente (tu auto o tu imagen, abajo al centro) en el [Modifier] que recibe; no va en una fila.
 */
@Composable
fun GaugeCard(
    number: String,
    unit: String,
    tag: String,
    fraction: Float,
    ticks: Int,
    look: GaugeLook = GaugeLook(),
    carColor: Color = Color.Unspecified,
    labels: List<String> = emptyList(),
    redFrom: Float = 0.8f,
    warning: Boolean = false,
    onClick: (() -> Unit)? = null,
    front: (@Composable (Modifier) -> Unit)? = null,
    /** El nombre en chico (VELOCIDAD, RPM…) que lleva en una fila. */
    title: String = "",
    /** En una fila: arco a la derecha (velocímetro) en vez de anillo a la izquierda (medidores). */
    arc: Boolean = false,
    /** Si la etiqueta no cabe debajo, va junto a la unidad («mpg · VIAJE»): para los medidores que la necesitan. */
    tagBeside: Boolean = false,
) {
    val shown = remember { Animatable(0f) }
    LaunchedEffect(fraction) { shown.animateTo(fraction.coerceIn(0f, 1f), tween(250)) }
    Card(Modifier.fillMaxSize(), onClick = onClick) {
        BoxWithConstraints(Modifier.fillMaxSize().padding(TilePadding), contentAlignment = Alignment.Center) {
            val compact = maxHeight < 130.dp
            // Lo del frente ocupa ~62 % del ancho de la esfera, con la proporción del auto.
            val frontWidth = minOf(maxWidth, maxHeight * 1.15f) * 0.62f
            val frontSpace = if (front != null && !compact) frontWidth / CAR_ASPECT else 0.dp
            // El mismo objeto mientras no cambie el aspecto: una lectura nueva (otro número) no rehace la caché de
            // dibujo de la escala, solo se anima la fracción.
            val parts = remember(look, carColor, warning, ticks, labels, redFrom, frontSpace, tagBeside) {
                GaugeParts(look, carColor, warning, ticks.coerceAtLeast(1), labels, redFrom.coerceIn(0f, 1f), { shown.value }, frontSpace, tagBeside)
            }
            // Digital y Barra se acomodan en lo que queda arriba de lo del frente.
            val above = maxHeight - frontSpace
            // Esfera y Degradado sin nada al frente llenan la pieza (el arco mide vez y media su radio de alto).
            val side = minOf(maxWidth, maxHeight * if (parts.fills) FILL_ASPECT else 1.15f)
            if (compact) CompactGauge(number, unit, tag, title, arc, parts, maxWidth, maxHeight)
            else when (look.style) {
                GaugeStyle.NEEDLE -> NeedleGauge(number, unit, tag, parts, side = minOf(maxWidth, maxHeight * 1.15f))
                GaugeStyle.DIGITAL -> DigitalGauge(number, unit, tag, parts, maxWidth, above)
                GaugeStyle.BAR -> BarGauge(number, unit, tag, parts, maxWidth, above)
                GaugeStyle.GRADIENT -> GradientGauge(number, unit, tag, parts, side)
                GaugeStyle.DIAL -> DialGauge(number, unit, tag, parts, side)
                GaugeStyle.THIN -> ThinGauge(number, unit, tag, parts, side)
            }
            if (front != null && frontSpace > 0.dp) front(Modifier.align(Alignment.BottomCenter).width(frontWidth).height(frontSpace))
        }
    }
}

/**
 * El círculo del arco (de la aguja también): centrado un poco abajo, del tamaño que quepa. Con [fill] ocupa todo el
 * alto (el arco, de 240°, mide vez y media su radio de alto: sin esto sobraba hueco abajo), menos [below] que se
 * guarda al pie (los números bajo las puntas).
 */
private class Dial(size: Size, stroke: Float, margin: Float = 0f, fill: Boolean = false, below: Float = 0f) {
    private val room = size.height - below
    private val whole = if (fill) minOf(size.width / 2, room / ARC_HEIGHT) else minOf(size.width, size.height * 1.15f) / 2
    val radius = whole - stroke - margin
    val center = Offset(size.width / 2, if (fill) room / 2 + whole * (1f - ARC_HEIGHT / 2) else size.height / 2 + radius * 0.12f)
    val topLeft = Offset(center.x - radius, center.y - radius)
    val box = Size(radius * 2, radius * 2)

    fun at(angle: Float, r: Float): Offset {
        val a = Math.toRadians(angle.toDouble())
        return Offset(center.x + r * cos(a).toFloat(), center.y + r * sin(a).toFloat())
    }
}

/** Qué tan «grande» es un medidor de lado [side] (0 hasta 150 dp, 1 desde 360 dp): con eso engordan sus trazos. */
private fun bigGauge(side: Dp) = ((side - 150.dp) / 210.dp).coerceIn(0f, 1f)

/** Un texto ya medido y dónde va. */
private class PlacedText(val layout: TextLayoutResult, val topLeft: Offset)

/**
 * Mide [text] para dibujarlo centrado en [at] (sin salirse por los lados del lienzo); null si está vacío.
 * [aside] (−1 izquierda, 1 derecha) aparta un texto ancho hacia ese lado, para que no toque el arco.
 * Va en el caché del dibujo: se mide una vez por tamaño, no en cada cuadro de la animación ni en cada lectura.
 */
private fun CacheDrawScope.place(measurer: TextMeasurer, text: String, at: Offset, style: TextStyle, aside: Float = 0f): PlacedText? {
    if (text.isEmpty()) return null
    val layout = measurer.measure(text, style)
    val wider = ((layout.size.width - layout.size.height) / 2f).coerceAtLeast(0f)
    val x = (at.x + aside * wider - layout.size.width / 2f).coerceIn(0f, (size.width - layout.size.width).coerceAtLeast(0f))
    return PlacedText(layout, Offset(x, at.y - layout.size.height / 2f))
}

private fun DrawScope.draw(text: PlacedText?) {
    if (text != null) drawText(text.layout, topLeft = text.topLeft)
}

/** Un texto ya medido, centrado en [at] sin salirse por los lados (como [place], pero medido fuera de la caché). */
private fun DrawScope.drawCentered(layout: TextLayoutResult, at: Offset) {
    val x = (at.x - layout.size.width / 2f).coerceIn(0f, (size.width - layout.size.width).coerceAtLeast(0f))
    drawText(layout, topLeft = Offset(x, at.y - layout.size.height / 2f))
}

/** Un brillo redondo del color que se pida: el degradado se vuelve a armar solo si cambia el color (con Dinámico). */
private class Glow(private val center: Offset, private val radius: Float, private val alpha: Float) {
    private var color = Color.Unspecified
    private var brush: Brush = SolidColor(Color.Transparent)

    fun of(c: Color): Brush {
        if (c != color) {
            color = c
            brush = Brush.radialGradient(listOf(c.copy(alpha = alpha), Color.Transparent), center, radius)
        }
        return brush
    }
}

/** El número grande, su unidad y la etiqueta (OBD, GPS…) debajo si cabe. */
@Composable
private fun Readout(number: String, unit: String, tag: String, size: Float, color: Color, showTag: Boolean, beside: Boolean, modifier: Modifier = Modifier, unitStyle: TextStyle = Typography.small) {
    val c = LocalColors.current
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Label(number, Typography.clock.copy(fontSize = size.sp), maxLines = 1)
        Label(if (beside && !showTag && tag.isNotEmpty()) stringResource(R.string.two_parts, unit, tag) else unit, unitStyle, c.textMuted, maxLines = 1)
        if (showTag && tag.isNotEmpty()) Box(Modifier.padding(top = 6.dp)) { Label(tag, Typography.label, color, maxLines = 1) }
    }
}

/** El estilo de los números de las marcas, del tamaño del medidor. */
private fun tickText(side: Dp, color: Color) =
    TextStyle(fontSize = (side.value * 0.055f).coerceIn(10f, 20f).sp, fontWeight = FontWeight.Medium, color = color)

@Composable
private fun NeedleGauge(number: String, unit: String, tag: String, p: GaugeParts, side: Dp) {
    val c = LocalColors.current
    val measurer = rememberTextMeasurer()
    val tickStyle = tickText(side, c.text.copy(alpha = 0.85f))
    // Con algo al frente, el hueco de abajo (donde la aguja no pasa) es suyo: la velocidad va dentro de un
    // centro grande de la aguja, como en muchos tableros.
    val hub = p.frontSpace > 0.dp
    val hubText = (side.value * 0.085f).coerceIn(20f, 42f)
    val hubNumber = Typography.clock.copy(fontSize = hubText.sp, color = c.text)
    val hubUnit = Typography.small.copy(color = c.textMuted)
    // El número del centro cambia con cada lectura: se mide aquí y la caché lo lee al dibujar (si entrara a la
    // caché, cada lectura la rehacía entera: escala, trazos y números).
    val hubTexts = rememberUpdatedState(
        if (!hub) null else remember(number, unit, hubNumber, hubUnit) { measurer.measure(number, hubNumber) to measurer.measure(unit, hubUnit) },
    )
    // Dentro del vidrio el centro no es un disco opaco: toma el relleno translúcido como los demás de la tarjeta.
    val glass = c.surfaceHigh.alpha < 1f
    val hubFill = if (glass) c.surfaceHigh else c.surface
    val dotFill = if (glass) c.surfaceHigh else c.background
    // Lo que no depende del valor (círculo, trazos y textos) se arma una vez por tamaño, no en cada cuadro ni lectura.
    Spacer(Modifier.fillMaxSize().drawWithCache {
        val stroke = (size.minDimension * 0.05f).coerceIn(3.dp.toPx(), 22.dp.toPx())
        // En grande solo engorda el aro (y apenas la aguja): con el del chico se veía de alambre. Las marcas, el
        // centro y los números se quedan finos, que es lo que lo hace verse de instrumento.
        val big = bigGauge(size.minDimension.toDp())
        // Los números van por fuera del arco: así la aguja nunca pasa encima de ellos.
        val margin = if (p.look.numbers) tickStyle.fontSize.toPx() * 1.7f else 0f
        val d = Dial(size, stroke, margin)
        val ring = stroke * (0.45f + 0.5f * big)
        val thin = Stroke(ring, cap = StrokeCap.Round)
        val redStroke = Stroke(ring + stroke * 0.45f)
        val needle = stroke * (0.42f + 0.1f * big)
        val steps = p.ticks * 2
        // Un número cada dos marcas largas.
        val numbers = if (!p.look.numbers) emptyList() else (0..steps step 4).map { i ->
            val angle = START_ANGLE + SWEEP * i / steps
            place(measurer, p.label(i / 2), d.at(angle, d.radius + stroke * 0.4f + margin * 0.55f), tickStyle, aside = cos(Math.toRadians(angle.toDouble())).toFloat())
        }
        val hubRadius = hubText.sp.toPx() * 1.25f
        val hubRing = Stroke(stroke * 0.3f)
        val hubNumberAt = d.center - Offset(0f, hubRadius * 0.12f)
        val hubUnitAt = d.center + Offset(0f, hubRadius * 0.52f)
        onDrawBehind {
            drawArc(c.surfaceHigh, START_ANGLE, SWEEP, false, d.topLeft, d.box, style = thin)
            if (p.look.redline) {
                drawArc(c.danger, START_ANGLE + SWEEP * p.redFrom, SWEEP * (1 - p.redFrom), false, d.topLeft, d.box, style = redStroke)
            }
            val f = p.fraction()
            val color = c.gauge(p.look.color, p.car, f, p.warning)
            if (f > 0.002f) drawArc(color, START_ANGLE, SWEEP * f, false, d.topLeft, d.box, style = thin)
            // Marcas: una larga con su número y una corta entre cada par.
            for (i in 0..steps) {
                val angle = START_ANGLE + SWEEP * i / steps
                val major = i % 2 == 0
                val outer = d.radius - ring / 2 - stroke * 0.675f
                if (p.look.ticks || major) {
                    val inner = outer - stroke * (if (major) 1.3f else 0.6f)
                    drawLine(
                        if (major) c.text.copy(alpha = 0.8f) else c.textMuted.copy(alpha = 0.6f),
                        d.at(angle, outer), d.at(angle, inner),
                        strokeWidth = stroke * (if (major) 0.22f else 0.14f), cap = StrokeCap.Round,
                    )
                }
            }
            numbers.forEach { draw(it) }
            val angle = START_ANGLE + SWEEP * f
            if (hub) {
                // La aguja sale del borde del centro, que lleva la velocidad y su unidad.
                drawLine(color, d.at(angle, hubRadius), d.at(angle, d.radius - stroke * 1.3f), strokeWidth = needle, cap = StrokeCap.Round)
                drawCircle(hubFill, hubRadius, d.center)
                drawCircle(color, hubRadius, d.center, style = hubRing)
                hubTexts.value?.let { (n, u) ->
                    drawCentered(n, hubNumberAt)
                    drawCentered(u, hubUnitAt)
                }
                return@onDrawBehind
            }
            // La aguja con su cola y el centro.
            drawLine(color, d.at(angle + 180f, stroke * 1.4f), d.at(angle, d.radius - stroke * 1.3f), strokeWidth = needle, cap = StrokeCap.Round)
            drawCircle(color, stroke * 1.05f, d.center)
            drawCircle(dotFill, stroke * 0.45f, d.center)
        }
    })
    // La lectura abajo del centro, donde la aguja no pasa.
    if (!hub) Readout(number, unit, tag, (side.value * 0.13f).coerceIn(22f, 64f), p.readoutColor(c), side > 260.dp, p.tagBeside, Modifier.offset(y = side * 0.24f))
}

@Composable
private fun DigitalGauge(number: String, unit: String, tag: String, p: GaugeParts, width: Dp, height: Dp) {
    val c = LocalColors.current
    Column(Modifier.fillMaxSize().padding(bottom = p.frontSpace), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Readout(number, unit, tag, minOf(height.value * 0.45f, width.value * 0.3f).coerceIn(36f, 200f), p.readoutColor(c), p.showTag(height > 220.dp), p.tagBeside)
        Box(Modifier.height((height.value * 0.06f).coerceIn(6f, 12f).dp))
        Segments(p, Modifier.fillMaxWidth(0.86f).height((height.value * 0.06f).coerceIn(6f, 22f).dp), count = 24, wedge = false)
    }
}

@Composable
private fun BarGauge(number: String, unit: String, tag: String, p: GaugeParts, width: Dp, height: Dp) {
    val c = LocalColors.current
    val measurer = rememberTextMeasurer()
    val tickStyle = tickText(minOf(width, height * 1.6f), c.textMuted)
    Column(Modifier.fillMaxSize().padding(bottom = p.frontSpace), verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically)) {
        Box(Modifier.fillMaxWidth().height(height * 0.5f)) {
            Segments(p, Modifier.fillMaxSize().padding(bottom = if (p.look.numbers) 22.dp else 0.dp), count = 16, wedge = true)
            if (p.look.numbers) Spacer(Modifier.fillMaxSize().drawWithCache {
                val numbers = (0..p.ticks step 2).map { i -> place(measurer, p.label(i), Offset(size.width * i / p.ticks, size.height - 10.dp.toPx()), tickStyle) }
                onDrawBehind { numbers.forEach { draw(it) } }
            })
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
            Label(number, Typography.clock.copy(fontSize = minOf(height.value * 0.3f, width.value * 0.25f).coerceIn(32f, 160f).sp), maxLines = 1)
            Column(Modifier.padding(start = 10.dp, bottom = 10.dp)) {
                Label(unit, Typography.small, c.textMuted, maxLines = 1)
                if (tag.isNotEmpty()) Label(tag, Typography.label, p.readoutColor(c), maxLines = 1)
            }
        }
    }
}

/** La etiqueta (OBD, GPS…) se ve si [fits] y no hay nada al frente (le quita espacio). */
private fun GaugeParts.showTag(fits: Boolean) = fits && frontSpace == 0.dp

/**
 * Tamaño del número al centro (Esfera y Degradado). Con algo al frente se achica un poco para caber entre
 * la escala y lo del frente; con aro Neón o Cuadros también, porque su escala queda más adentro.
 */
private fun GaugeParts.centerNumberSize(side: Dp): Float {
    val front = if (frontSpace > 0.dp) 0.9f else 1f
    if (look.style == GaugeStyle.THIN) return (side.value * 0.31f).coerceIn(30f, 260f) * front
    val rim = if (look.style == GaugeStyle.DIAL && look.rim != GaugeRim.SMOOTH) 0.9f else 1f
    return (side.value * 0.235f).coerceIn(28f, 108f) * front * rim
}

/**
 * Cuánto baja la lectura al centro del arco; con algo al frente sube un quinto de su alto (más arriba
 * chocaba con los números de la escala).
 */
private fun GaugeParts.centerOffset(side: Dp): Dp = if (fills) side * 0.105f else side * 0.04f - frontSpace * 0.2f

/** Sin nada al frente, Esfera y Degradado llenan la pieza ([Dial] con `fill`). */
private val GaugeParts.fills get() = frontSpace == 0.dp && look.style != GaugeStyle.NEEDLE

/** El número y su unidad al centro del arco, para los estilos sin aguja. */
@Composable
private fun CenterReadout(number: String, unit: String, tag: String, p: GaugeParts, side: Dp) {
    val c = LocalColors.current
    // Con el número enorme del arco fino, la unidad también crece.
    val unitStyle = if (p.look.style == GaugeStyle.THIN && side > 320.dp) Typography.title else Typography.small
    // Cuatro cifras (las revoluciones) no pisan las rayitas.
    val fits = if (p.look.style == GaugeStyle.THIN && number.count { it.isDigit() } > 3) 0.8f else 1f
    Readout(number, unit, tag, p.centerNumberSize(side) * fits, p.readoutColor(c), p.showTag(side > 220.dp), p.tagBeside, Modifier.offset(y = p.centerOffset(side)), unitStyle)
}

@Composable
private fun GradientGauge(number: String, unit: String, tag: String, p: GaugeParts, side: Dp) {
    val c = LocalColors.current
    val measurer = rememberTextMeasurer()
    val endStyle = tickText(side, c.text.copy(alpha = 0.85f))
    // Lo que no cambia con el valor se arma una vez por tamaño, no en cada cuadro ni en cada lectura.
    Spacer(Modifier.fillMaxSize().drawWithCache {
        val shades = c.shades(p)
        // En grande la banda es más ancha, con más rayas, más gruesas y menos apagadas: si no, parado se veía vacío.
        val big = bigGauge(size.minDimension.toDp())
        val band = (size.minDimension * (0.14f + 0.07f * big)).coerceIn(10.dp.toPx(), (64 + 56 * big).dp.toPx())
        val d = Dial(size, band * 0.25f, if (p.look.numbers) endStyle.fontSize.toPx() * 1.4f else 0f, p.fills, if (p.look.numbers) endStyle.fontSize.toPx() else 0f)
        val count = if (big > 0.5f) 64 else 44
        val outer = d.radius
        val inner = outer - band
        // Rayas gordas (hasta ~2/3 del paso entre una y otra, medido por dentro) sobre una pista lisa que le da cuerpo.
        val step = (inner * Math.toRadians(SWEEP.toDouble()) / count).toFloat()
        val line = (band * (0.11f + 0.11f * big)).coerceAtMost(step * 0.66f)
        val unlit = 0.13f + 0.15f * big
        val track = Stroke(band)
        val trackBox = Size((outer - band / 2) * 2, (outer - band / 2) * 2)
        val trackAt = Offset(d.center.x - outer + band / 2, d.center.y - outer + band / 2)
        val glowStroke = Stroke(band * 1.6f)
        // Un filo claro por fuera, como en los tableros nuevos.
        val rim = Stroke((band * (0.06f + 0.07f * big)).coerceAtLeast(1.5f), cap = StrokeCap.Round)
        val rimBox = Size((outer + band * 0.16f) * 2, (outer + band * 0.16f) * 2)
        val rimAt = Offset(d.center.x - outer - band * 0.16f, d.center.y - outer - band * 0.16f)
        // Los números del principio y del final, abajo de las puntas del arco.
        val dy = endStyle.fontSize.toPx() * 1.2f
        val ends = if (!p.look.numbers) emptyList() else listOf(
            place(measurer, p.label(0), d.at(START_ANGLE, inner + band / 2) + Offset(0f, dy), endStyle),
            place(measurer, p.label(p.ticks), d.at(START_ANGLE + SWEEP, inner + band / 2) + Offset(0f, dy), endStyle),
        )
        onDrawBehind {
            val f = p.fraction()
            // Resplandor suave detrás de lo encendido.
            if (f > 0.002f) drawArc(colorAt(shades, f).copy(alpha = 0.10f), START_ANGLE, SWEEP * f, false, trackAt, trackBox, style = glowStroke)
            if (big > 0f) drawArc(c.text.copy(alpha = 0.07f * big), START_ANGLE, SWEEP, false, trackAt, trackBox, style = track)
            for (k in 0..count) {
                val pos = k.toFloat() / count
                val angle = START_ANGLE + SWEEP * pos
                val lit = pos <= f && f > 0.002f
                val red = p.look.redline && pos >= p.redFrom
                val color = when {
                    lit && red -> c.danger
                    lit -> colorAt(shades, pos)
                    red -> c.danger.copy(alpha = 0.25f)
                    else -> colorAt(shades, pos).copy(alpha = unlit)
                }
                val long = p.look.ticks && k % 4 == 0
                drawLine(color, d.at(angle, outer), d.at(angle, inner - if (long) band * 0.18f else 0f), strokeWidth = line, cap = StrokeCap.Round)
            }
            drawArc(c.text.copy(alpha = 0.12f + 0.16f * big), START_ANGLE, SWEEP, false, rimAt, rimBox, style = rim)
            if (f > 0.002f) drawArc(c.text.copy(alpha = 0.85f), START_ANGLE, SWEEP * f, false, rimAt, rimBox, style = rim)
            ends.forEach { draw(it) }
        }
    })
    CenterReadout(number, unit, tag, p, side)
}

/** El arco fino: poca tinta y mucho número, para que la velocidad se lea de un vistazo. */
@Composable
private fun ThinGauge(number: String, unit: String, tag: String, p: GaugeParts, side: Dp) {
    val c = LocalColors.current
    val measurer = rememberTextMeasurer()
    val tickStyle = tickText(side, c.text.copy(alpha = 0.7f))
    // Como los demás: lo que no cambia con el valor se arma una vez por tamaño.
    Spacer(Modifier.fillMaxSize().drawWithCache {
        val shades = c.shades(p)
        val line = (size.minDimension * 0.016f).coerceIn(3.dp.toPx(), 12.dp.toPx())
        val knob = line * 1.35f
        val d = Dial(size, knob * 1.9f, fill = p.fills)
        val stroke = Stroke(line, cap = StrokeCap.Round)
        // Las rayitas, por dentro: una larga en cada marca y cuatro cortas entre una y otra.
        val steps = p.ticks * 5
        val outer = d.radius - line * 3f
        val long = (d.radius * 0.075f).coerceAtLeast(5.dp.toPx())
        val numbers = if (!p.look.numbers) emptyList() else (0..p.ticks step 2).map { i ->
            place(measurer, p.label(i), d.at(START_ANGLE + SWEEP * i / p.ticks, outer - long - tickStyle.fontSize.toPx() * 1.2f), tickStyle)
        }
        onDrawBehind {
            val f = p.fraction()
            val color = c.gauge(p.look.color, p.car, f, p.warning)
            drawArc(c.text.copy(alpha = 0.12f), START_ANGLE, SWEEP, false, d.topLeft, d.box, style = stroke)
            if (p.look.redline) drawArc(c.danger.copy(alpha = 0.45f), START_ANGLE + SWEEP * p.redFrom, SWEEP * (1 - p.redFrom), false, d.topLeft, d.box, style = stroke)
            if (p.look.ticks) for (i in 0..steps) {
                val pos = i.toFloat() / steps
                val major = i % 5 == 0
                val tick = when {
                    pos <= f && f > 0.002f -> colorAt(shades, pos)
                    p.look.redline && pos >= p.redFrom -> c.danger.copy(alpha = 0.6f)
                    else -> c.text.copy(alpha = if (major) 0.5f else 0.22f)
                }
                val angle = START_ANGLE + SWEEP * pos
                drawLine(tick, d.at(angle, outer), d.at(angle, outer - if (major) long else long * 0.55f), line * (if (major) 0.32f else 0.22f), StrokeCap.Round)
            }
            numbers.forEach { draw(it) }
            if (f > 0.002f) drawArc(color, START_ANGLE, SWEEP * f, false, d.topLeft, d.box, style = stroke)
            // El punto marca dónde vas, también en cero.
            val tip = d.at(START_ANGLE + SWEEP * f, d.radius)
            drawCircle(color.copy(alpha = 0.25f), knob * 1.9f, tip)
            drawCircle(color, knob, tip)
            drawCircle(Color.White, knob * 0.5f, tip)
        }
    })
    CenterReadout(number, unit, tag, p, side)
}

/**
 * La Esfera: el aro ([GaugeRim]: liso, neón o cuadros), marcas con sus números por dentro, un brillo
 * suave del color y el número al centro con su halo. Las marcas miden igual con cualquier aro.
 */
@Composable
private fun DialGauge(number: String, unit: String, tag: String, p: GaugeParts, side: Dp) {
    val c = LocalColors.current
    val measurer = rememberTextMeasurer()
    val tickStyle = tickText(side, c.text.copy(alpha = 0.8f))
    // Lo que no cambia con el valor (círculo, grosores, trazos, degradados y números) se arma una vez por
    // tamaño (no en cada lectura); en cada cuadro de la animación solo se dibuja.
    Spacer(Modifier.fillMaxSize().drawWithCache {
        val shades = c.shades(p)
        // [base] = el grosor del aro liso; las marcas usan [mark], que no engorda en grande.
        // En chico, delgado; de ~200 dp para arriba engorda hasta 2.4 veces a los ~500 dp (pantalla completa):
        // un aro de 12 dp en una esfera enorme se veía como un hilo (Irving, 2026-11-09).
        val grow = 1f + 1.4f * ((size.minDimension.toDp() - 200.dp) / 300.dp).coerceIn(0f, 1f)
        // En chico y mediano, nunca menos que [thick]: se veía como un hilo (Irving, 2026-11-28).
        fun thick(part: Float, most: Dp) = minOf(size.minDimension * part, most.toPx())
        val base = maxOf(size.minDimension * 0.025f * grow, thick(0.04f, 9.dp)).coerceIn(2.dp.toPx(), 36.dp.toPx())
        val neon = maxOf(size.minDimension * 0.035f * grow, thick(0.055f, 13.dp)).coerceIn(3.dp.toPx(), 44.dp.toPx())
        // Los cuadros ya son anchos: crecen la mitad que el aro liso (si no, en grande se veían toscos).
        val cell = (size.minDimension * 0.06f * (1f + (grow - 1f) / 2)).coerceIn(5.dp.toPx(), 36.dp.toPx())
        // Lo que el brillo del neón sale de su aro: fijo (el de siempre en chico), no engorda con el aro; si
        // creciera, la esfera se achicaba en grande y ya no medía lo mismo que con el aro liso o de cuadros.
        val glow = (size.minDimension * 0.035f).coerceIn(3.dp.toPx(), 16.dp.toPx()) * 1.7f
        // Las marcas no engordan con el aro: con su grosor de siempre se ven finas y elegantes.
        val mark = (size.minDimension * 0.025f).coerceIn(2.dp.toPx(), 12.dp.toPx())
        // El círculo de cada aro (el neón deja espacio por fuera para su brillo) y dónde empiezan las marcas.
        val d = when (p.look.rim) {
            // Sin aire de más: el aro llega a la orilla y lo tenue del brillo del neón cae en el margen de la pieza.
            GaugeRim.SMOOTH -> Dial(size, base / 2, fill = p.fills)
            GaugeRim.NEON -> Dial(size, neon / 2 + glow * 0.3f, fill = p.fills)
            GaugeRim.BLOCKS -> Dial(size, cell * 0.6f, fill = p.fills)
        }
        val outer = d.radius - when (p.look.rim) {
            GaugeRim.SMOOTH -> base * 2.2f
            GaugeRim.NEON -> neon * 1.6f
            GaugeRim.BLOCKS -> cell * 1.35f
        }
        val rimStroke = Stroke(if (p.look.rim == GaugeRim.NEON) neon else base, cap = StrokeCap.Round)
        val track = Track(d, rimStroke.width)
        val neonRim = if (p.look.rim == GaugeRim.NEON) NeonRim(shades, d, neon, glow) else null
        val steps = p.ticks * 2
        val long = mark * 2.6f
        val numbers = if (!p.look.numbers) emptyList() else (0..steps step 4).map { i ->
            place(measurer, p.label(i / 2), d.at(START_ANGLE + SWEEP * i / steps, outer - long - tickStyle.fontSize.toPx() * 1.1f), tickStyle)
        }
        // El brillo de la esfera y el halo detrás del número (degradados, sin desenfoque).
        val sphere = Glow(d.center, d.radius, 0.08f)
        val halo = p.centerNumberSize(side).sp.toPx() * 1.1f
        val haloAt = Offset(size.width / 2, size.height / 2 + p.centerOffset(side).toPx() - halo * 0.25f)
        val haloGlow = Glow(haloAt, halo, 0.16f)
        onDrawBehind {
            val f = p.fraction()
            val color = c.gauge(p.look.color, p.car, f, p.warning)
            drawCircle(sphere.of(color), d.radius, d.center)
            when (p.look.rim) {
                GaugeRim.SMOOTH -> {
                    track.draw(this, c, p)
                    if (f > 0.002f) drawArc(color, START_ANGLE, SWEEP * f, false, d.topLeft, d.box, style = rimStroke)
                }
                GaugeRim.NEON -> {
                    track.draw(this, c, p)
                    if (f > 0.002f) neonRim?.draw(this, f)
                }
                GaugeRim.BLOCKS -> blocksArc(c, p, shades, f, d, cell)
            }
            // Marcas por dentro del aro (larga en cada número, corta entre medio) y los números más adentro.
            if (p.look.ticks) for (i in 0..steps) {
                val pos = i.toFloat() / steps
                val angle = START_ANGLE + SWEEP * pos
                val major = i % 2 == 0
                val red = p.look.redline && pos >= p.redFrom
                val tick = when {
                    red -> c.danger.copy(alpha = if (major) 0.8f else 0.5f)
                    major -> c.text.copy(alpha = 0.7f)
                    else -> c.textMuted.copy(alpha = 0.5f)
                }
                drawLine(tick, d.at(angle, outer), d.at(angle, outer - if (major) long else long * 0.5f),
                    strokeWidth = mark * (if (major) 0.45f else 0.3f), cap = StrokeCap.Round)
            }
            numbers.forEach { draw(it) }
            drawCircle(haloGlow.of(color), halo, haloAt)
        }
    })
    CenterReadout(number, unit, tag, p, side)
}

/** La pista del aro (de grosor [stroke]) y, si se pide, su zona roja tenue; sus trazos se arman una vez. */
private class Track(private val d: Dial, stroke: Float) {
    private val line = Stroke(stroke, cap = StrokeCap.Round)
    private val red = Stroke(stroke)

    fun draw(scope: DrawScope, c: Colors, p: GaugeParts) = with(scope) {
        drawArc(c.surfaceHigh, START_ANGLE, SWEEP, false, d.topLeft, d.box, style = line)
        if (p.look.redline) drawArc(c.danger.copy(alpha = 0.35f), START_ANGLE + SWEEP * p.redFrom, SWEEP * (1 - p.redFrom), false, d.topLeft, d.box, style = red)
    }
}

/**
 * El aro de neón: capas anchas y tenues debajo (el brillo, sin desenfoque, que es caro) y un filo claro. El
 * degradado sigue al arco desde NEON_PAD° (el lienzo se gira para eso), y lo que queda antes (la punta redonda
 * del inicio) toma el primer color en vez del último. Degradado y trazos se arman una vez.
 */
private class NeonRim(shades: List<Color>, private val d: Dial, stroke: Float, glow: Float) {
    private val brush = Brush.sweepGradient(
        *(shades.mapIndexed { i, col -> (NEON_PAD + SWEEP * i / (shades.size - 1).coerceAtLeast(1)) / 360f to col } + (1f to shades.first())).toTypedArray(),
        center = d.center,
    )
    // El brillo: capas cada vez más anchas (hasta [glow] por cada lado) y casi transparentes; donde se
    // enciman se suman, así es más intenso pegado al aro y se pierde hacia afuera. De la más ancha a la más fina.
    private val layers = Array(NEON_GLOW_LAYERS) { i -> Stroke(stroke + 2 * glow * (NEON_GLOW_LAYERS - i) / NEON_GLOW_LAYERS, cap = StrokeCap.Round) }
    private val line = Stroke(stroke, cap = StrokeCap.Round)
    private val shine = Stroke(stroke * 0.25f, cap = StrokeCap.Round)

    /** El aro encendido hasta [f]. */
    fun draw(scope: DrawScope, f: Float) = with(scope) {
        rotate(START_ANGLE - NEON_PAD, d.center) {
            for (layer in layers) drawArc(brush, NEON_PAD, SWEEP * f, false, d.topLeft, d.box, alpha = 0.04f, style = layer)
            drawArc(brush, NEON_PAD, SWEEP * f, false, d.topLeft, d.box, style = line)
            drawArc(NEON_SHINE, NEON_PAD, SWEEP * f, false, d.topLeft, d.box, style = shine)
        }
    }
}

/** El filo claro del neón. */
private val NEON_SHINE = Color.White.copy(alpha = 0.55f)

/** El aro de cuadritos de lado [cell] a lo largo del arco: se encienden hasta [f], con la zona roja tenue. */
private fun DrawScope.blocksArc(c: Colors, p: GaugeParts, shades: List<Color>, f: Float, d: Dial, cell: Float) {
    val r = d.radius - cell / 2
    // Cuántos cuadros caben dejando un hueco entre cada uno.
    val count = ((Math.toRadians(SWEEP.toDouble()) * r) / (cell * 1.3f)).toInt().coerceIn(8, 36)
    for (k in 0 until count) {
        val pos = (k + 0.5f) / count
        val angle = START_ANGLE + SWEEP * pos
        val lit = pos <= f && f > 0.002f
        val red = p.look.redline && pos >= p.redFrom
        val color = when {
            lit && red -> c.danger
            lit -> colorAt(shades, pos)
            red -> c.danger.copy(alpha = 0.22f)
            else -> c.surfaceHigh
        }
        val at = d.at(angle, r)
        rotate(angle + 90f, at) {
            if (lit) drawRoundRect(color.copy(alpha = 0.18f), at - Offset(cell * 0.75f, cell * 0.75f), Size(cell * 1.5f, cell * 1.5f), CornerRadius(cell * 0.4f))
            drawRoundRect(color, at - Offset(cell / 2, cell / 2), Size(cell, cell), CornerRadius(cell * 0.24f))
        }
    }
}

/**
 * Barra de [count] segmentos que se encienden con el valor. [wedge] = crecen de alto
 * hacia la derecha (luces de cambio). Con "Dinámico" cada segmento toma el color de
 * su lugar; la zona roja se ve tenue aunque no esté encendida.
 */
@Composable
private fun Segments(p: GaugeParts, modifier: Modifier, count: Int, wedge: Boolean) {
    val c = LocalColors.current
    val ramp = c.fillRamp(p)
    Canvas(modifier) {
        val gap = size.width * 0.012f
        val w = (size.width - gap * (count - 1)) / count
        val f = p.fraction()
        for (k in 0 until count) {
            val pos = (k + 0.5f) / count
            val lit = pos <= f
            val red = p.look.redline && pos >= p.redFrom
            val color = when {
                lit && red -> c.danger
                lit -> colorAt(ramp, pos)
                red -> c.danger.copy(alpha = 0.22f)
                else -> c.surfaceHigh
            }
            val h = if (wedge) size.height * (0.35f + 0.65f * (k + 1f) / count) else size.height
            drawRoundRect(color, Offset(k * (w + gap), size.height - h), Size(w, h), CornerRadius(minOf(w, h) * 0.3f))
        }
    }
}

/**
 * Medidor de una fila (como una "complicación" de reloj): el nombre en chico arriba y el número grande con su
 * unidad; los medidores llevan a la izquierda un anillo de 3/4 que se llena y el velocímetro ([arc]) un arco a
 * la derecha. El número se achica para caber en lo que deja el anillo o el arco.
 */
@Composable
private fun CompactGauge(number: String, unit: String, tag: String, title: String, arc: Boolean, p: GaugeParts, width: Dp, height: Dp) {
    val c = LocalColors.current
    val ramp = c.fillRamp(p)
    // Digital sin tarjeta: solo el número, al centro; el arco quedaba suelto en la otra orilla.
    val alone = arc && p.look.style == GaugeStyle.DIGITAL && LocalPlainCard.current
    val ringSide = (height * 0.92f).coerceAtMost(72.dp)
    val arcWidth = if (arc && !alone) minOf(width * 0.42f, height * 2.4f) else 0.dp
    val textWidth = width - (if (arc) arcWidth + 12.dp else ringSide + 12.dp)
    // Lo que quepa a lo alto y a lo ancho (unos 0.62 del tamaño de letra por carácter, más la unidad).
    val numberSize = minOf(height.value * 0.54f, textWidth.value / ((number.length + 1) * 0.62f)).coerceIn(16f, 50f)
    Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        // Anillo de 3/4 que llena su cuadro.
        if (!arc) Spacer(Modifier.size(ringSide).fillArc(135f, 270f, p, ramp, c.surfaceHigh) {
            val stroke = size.minDimension * 0.13f
            ArcBox(Offset(stroke / 2, stroke / 2), Size(size.width - stroke, size.height - stroke), stroke)
        })
        Column(Modifier.weight(1f), horizontalAlignment = if (alone) Alignment.CenterHorizontally else Alignment.Start) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                // El nombre cede su lugar: la nota (Sin OBD, Conectando…) siempre se lee.
                if (title.isNotEmpty()) Label(title.uppercase(currentLocale()), Typography.label, c.textMuted, maxLines = 1, modifier = Modifier.weight(1f, fill = false))
                if (tag.isNotEmpty()) Label(tag, Typography.label, p.readoutColor(c), maxLines = 1)
            }
            Row(verticalAlignment = Alignment.Bottom) {
                Label(number, Typography.clock.copy(fontSize = numberSize.sp), maxLines = 1)
                Label(unit, Typography.small, c.textMuted, maxLines = 1, modifier = Modifier.padding(start = 4.dp, bottom = (numberSize * 0.12f).dp))
            }
        }
        // Medio círculo que llena el ancho, apoyado abajo.
        if (arc && !alone) Spacer(Modifier.width(arcWidth).fillMaxHeight().fillArc(180f, 180f, p, ramp, c.surfaceHigh) {
            val stroke = (size.height * 0.1f).coerceIn(4.dp.toPx(), 7.dp.toPx())
            val r = minOf(size.width / 2, size.height - stroke) - stroke / 2
            val center = Offset(size.width / 2, size.height - stroke / 2)
            ArcBox(Offset(center.x - r, center.y - r), Size(r * 2, r * 2), stroke)
        })
    }
}

/** Dónde va el círculo de un arco en su lienzo y de qué grosor. */
private class ArcBox(val topLeft: Offset, val box: Size, val stroke: Float)

/**
 * La pista de [sweep]° desde [start] (del color [track]) y lo lleno hasta el valor con el color de [ramp]. El
 * círculo ([ring]) y el trazo se arman una vez por tamaño; en cada cuadro solo se dibuja.
 */
private fun Modifier.fillArc(start: Float, sweep: Float, p: GaugeParts, ramp: List<Color>, track: Color, ring: CacheDrawScope.() -> ArcBox) =
    drawWithCache {
        val a = ring()
        val stroke = Stroke(a.stroke, cap = StrokeCap.Round)
        onDrawBehind {
            drawArc(track, start, sweep, false, a.topLeft, a.box, style = stroke)
            val f = p.fraction().coerceIn(0f, 1f)
            if (f > 0.002f) drawArc(colorAt(ramp, f), start, sweep * f, false, a.topLeft, a.box, style = stroke)
        }
    }
