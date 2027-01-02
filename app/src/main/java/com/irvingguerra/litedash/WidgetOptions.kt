package com.irvingguerra.litedash

import com.irvingguerra.litedash.feature.music.WaveStyle
import com.irvingguerra.litedash.core.ui.LocalWidgetPreview
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.irvingguerra.litedash.core.ui.Button
import com.irvingguerra.litedash.core.ui.Label
import com.irvingguerra.litedash.core.ui.LocalCardLook
import com.irvingguerra.litedash.core.ui.LocalColors
import com.irvingguerra.litedash.core.ui.LocalPlainCard
import com.irvingguerra.litedash.core.ui.Segmented
import com.irvingguerra.litedash.core.ui.SwitchRow
import com.irvingguerra.litedash.core.ui.Typography
import com.irvingguerra.litedash.feature.apps.App
import com.irvingguerra.litedash.feature.dashboard.Tile
import com.irvingguerra.litedash.feature.dashboard.TileTypes

/**
 * Las opciones de un widget en su [Tile.data]: "clave=off" apaga una que de fábrica está prendida (lo de
 * fábrica no se escribe: los acomodos de antes se ven igual). El widget App lleva además la app al principio, sin "="
 * (Teléfono y Android Auto / CarPlay la llevaban hasta la 1.5.15: [Preferences.adoptWidgetApps] la adopta).
 */
object WidgetFlags {
    const val WEATHER = "weather"
    const val DATE = "date"
    const val GREETING = "greeting"
    const val DAYS = "days"
    const val RANGE = "range"
    const val TIME = "time"
    const val AVERAGE = "average"
    const val HEADING = "heading"

    /** Viaje: cuánto falta para el servicio por kilometraje (D#143); solo sale con ese recordatorio prendido. */
    const val SERVICE = "service"
    const val CAR = "car"
    const val ART = "art"
    const val SKIP = "skip"

    /** Las ondas del widget Música ("waves=wave|bars|blocks|sand"). De fábrica sin ondas: no se escribe. */
    const val WAVES = "waves"

    /** Música: los botones como íconos sueltos ("controls=minimal"). De fábrica, play en su círculo: no se escribe. */
    const val CONTROLS = "controls"
    const val CONTROLS_MINIMAL = "minimal"

    /** Si el reproductor [data] lleva los botones minimalistas ([CONTROLS]). */
    fun minimalControls(data: String) = value(data, CONTROLS) == CONTROLS_MINIMAL

    /** Música: la carátula con su cuadro de fondo y la tarjeta teñida (de fábrica), sola ("off") o llenando la tarjeta ("full"). */
    const val BACKDROP = "backdrop"
    const val BACKDROP_OFF = "off"
    const val BACKDROP_FULL = "full"

    fun fullCover(data: String) = value(data, BACKDROP) == BACKDROP_FULL

    /** Música: en un círculo ("shape=round"). De fábrica, su tarjeta: no se escribe. */
    const val SHAPE = "shape"
    const val SHAPE_ROUND = "round"

    fun round(data: String) = value(data, SHAPE) == SHAPE_ROUND

    /** Hora: con manecillas ("face=hands"). De fábrica, en números: no se escribe. */
    const val FACE = "face"
    const val FACE_HANDS = "hands"

    fun clockHands(data: String) = value(data, FACE) == FACE_HANDS

    /** Hora en números: al centro del widget ("align=center"). De fábrica, a la izquierda: no se escribe. */
    const val ALIGN = "align"
    const val ALIGN_CENTER = "center"

    fun clockCentered(data: String) = value(data, ALIGN) == ALIGN_CENTER
    const val NAME = "name"
    const val BUTTONS = "buttons"
    const val NUMBER = "number"
    const val BAR = "bar"

    /** El número al inicio de la barra (donde está el −) o al final (donde está el +). */
    const val NUMBER_START = "start"
    const val NUMBER_END = "end"
    const val NUMBER_OFF = "off"
    const val BAR_THIN = "thin"
    const val BAR_NORMAL = "normal"
    const val BAR_THICK = "thick"

    /** Pantalla del celular: el video completo con franjas o llenando el widget (recorta). */
    const val PICTURE = "picture"
    const val PICTURE_FIT = "fit"
    const val PICTURE_FILL = "fill"

    /**
     * El auto 3D o la carretera con la tarjeta de los demás widgets detrás ("card=on", con la piel elegida): sobre el mapa de fondo
     * no se confunde con tu posición (D#119). De fábrica sin tarjeta: no se escribe.
     */
    const val CARD = "card"
    const val CARD_ON = "on"

    /** El auto del inicio visto desde arriba ("view=top") en lugar del 3D que gira. De fábrica el 3D: no se escribe. */
    const val VIEW = "view"
    const val VIEW_TOP = "top"

    /** Si el auto [data] se ve desde arriba ([VIEW]). */
    fun carFromAbove(data: String) = value(data, VIEW) == VIEW_TOP

    /** Si un widget [type] con [data] tiene dónde llevar la presión de las llantas: el auto visto desde arriba no. */
    fun carriesTires(type: String, data: String) = !(type == TileTypes.CAR && carFromAbove(data))

    /** Los faros prendidos, con su haz de luz, en la vista desde arriba ("lights=on"). De fábrica apagados. */
    const val LIGHTS = "lights"
    const val LIGHTS_ON = "on"

    /** Si el auto [data] visto desde arriba lleva los faros prendidos ([LIGHTS]). */
    fun carLights(data: String) = value(data, LIGHTS) == LIGHTS_ON

    /** Tu velocidad adelante del auto visto desde arriba ("top_speed=on"). De fábrica sin ella: no se escribe. */
    const val TOP_SPEED = "top_speed"
    const val TOP_SPEED_ON = "on"

    /** Si el auto [data] visto desde arriba lleva tu velocidad adelante ([TOP_SPEED]). */
    fun carSpeed(data: String) = value(data, TOP_SPEED) == TOP_SPEED_ON

    /** Desde qué velocidad «Tu auto» pasa solo a la carretera ("road_at=20", [RoadAt]). De fábrica nunca: no se escribe. */
    const val ROAD_AT = "road_at"

    /** Si el auto 3D o la carretera [data] lleva tarjeta de fondo ([CARD]). */
    fun carCard(data: String) = value(data, CARD) == CARD_ON

    fun on(data: String, key: String) = data.split(';').none { it == "$key=off" }

    fun set(data: String, key: String, on: Boolean): String =
        (data.split(';').filter { it.isNotEmpty() && !it.startsWith("$key=") } + if (on) emptyList() else listOf("$key=off")).joinToString(";")

    /** El valor guardado de una opción que no es solo prendida/apagada, o null si no se eligió. */
    fun value(data: String, key: String): String? =
        data.split(';').firstOrNull { it.startsWith("$key=") }?.substringAfter('=')

    /** [data] con la opción [key] en [value] (null la borra); las demás no se tocan. */
    fun put(data: String, key: String, value: String?): String =
        (data.split(';').filter { it.isNotEmpty() && !it.startsWith("$key=") } + listOfNotNull(value?.let { "$key=$it" })).joinToString(";")
}

/** Un título y sus opciones excluyentes, guardadas en [key] ("" = la de fábrica: no se escribe). */
@Composable
private fun ChoiceRow(d: Dependencies, tile: Tile, title: Int, key: String, vararg options: Pair<String, Int>) {
    Label(stringResource(title), Typography.label, LocalColors.current.textMuted)
    Segmented(
        options.map { (value, name) -> value to stringResource(name) },
        WidgetFlags.value(tile.data, key).orEmpty(),
        { d.dashboard.setData(tile.id, WidgetFlags.put(tile.data, key, it.ifEmpty { null })) },
    )
}

/** Cómo va la carátula del widget Música. Con vidrio, la de fábrica ya llena la tarjeta: solo quedan dos. */
@Composable
private fun CoverRow(d: Dependencies, tile: Tile) {
    val glass = LocalCardLook.current.style.see
    val stored = WidgetFlags.value(tile.data, WidgetFlags.BACKDROP).orEmpty()
    Label(stringResource(R.string.option_cover), Typography.label, LocalColors.current.textMuted)
    Segmented(
        listOfNotNull(
            WidgetFlags.BACKDROP_OFF to stringResource(R.string.option_cover_alone),
            ("" to stringResource(R.string.option_cover_framed)).takeIf { !glass },
            WidgetFlags.BACKDROP_FULL to stringResource(R.string.option_cover_full),
        ),
        if (glass && stored.isEmpty()) WidgetFlags.BACKDROP_FULL else stored,
        { d.dashboard.setData(tile.id, WidgetFlags.put(tile.data, WidgetFlags.BACKDROP, it.ifEmpty { null })) },
    )
    if (!glass && stored.isEmpty()) Label(stringResource(R.string.option_cover_framed_help), Typography.small, LocalColors.current.textMuted, maxLines = 2)
}

/** La app que eligió el widget (lo de antes del primer ";", si no es una opción), o null. */
fun appKeyOf(data: String): String? = data.substringBefore(';').takeIf { it.isNotEmpty() && '=' !in it }

/** [data] con la app [key] (null = ninguna, la de fábrica), sin tocar sus opciones. */
fun withAppKey(data: String, key: String?): String =
    (listOfNotNull(key) + data.split(';').filter { '=' in it }).joinToString(";")

/** El clima que lleva el reloj [data]: null si se apagó o si ya hay un widget Clima a la vista. */
fun clockWeather(d: Dependencies, data: String): WeatherRepository? =
    d.weather.takeIf { WidgetFlags.on(data, WidgetFlags.WEATHER) && d.dashboard.shown.none { it.type == TileTypes.WEATHER } }

/** Los tipos que se personalizan aquí (los demás tienen su propio panel: medidores, mapa, imagen, auto). */
val WIDGET_OPTIONS = setOf(
    TileTypes.CLOCK, TileTypes.WEATHER, TileTypes.TRIP, TileTypes.TIRES, TileTypes.WORKSHOP, TileTypes.MUSIC,
    TileTypes.RADIO, TileTypes.VOLUME, TileTypes.APP, TileTypes.PHONE, TileTypes.PHONE_SCREEN, TileTypes.HOST_WIDGET, TileTypes.APP_WINDOW,
)

/**
 * Personalizar un widget ([tileId]): a un lado (o arriba) el widget mismo, en vivo y a su tamaño (achicado
 * si no cabe; no se puede tocar), y al otro sus opciones. Cada cambio se guarda al momento. [cell] es lo que
 * mide una celda del inicio; [onPickApp] abre el selector de app para este widget.
 */
@Composable
fun CustomizeWidgetPanel(
    d: Dependencies,
    tileId: String,
    apps: List<App>,
    cell: DpSize,
    close: () -> Unit,
    onPickApp: () -> Unit,
    onPickWidget: () -> Unit,
    /** Ajustes → Apps → Música (desde el widget Volumen: ahí se elige cómo cambia el volumen). */
    onSound: () -> Unit,
    preview: @Composable (Tile) -> Unit,
) {
    val tile = d.dashboard.tile(tileId)
    if (tile == null) {
        // Cerrar escribe estado: fuera de la composición.
        LaunchedEffect(Unit) { close() }
        return
    }
    // El nombre tal cual (sin pasarlo a minúsculas: en otros idiomas los sustantivos llevan mayúscula).
    PanelScaffold(stringResource(R.string.widget_customize, stringResource(TileSpecs.first { it.type == tile.type }.name)), close) {
        WidgetPanelLayout(
            preview = { m -> WidgetPreview(tile, cell, m) { preview(tile) } },
            options = { m -> Column(m.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) { WidgetOptionRows(d, tile, apps, onPickApp, onPickWidget, onSound) } },
        )
    }
}

/** Vista previa y opciones de un widget (también el panel del Mapa): lado a lado acostada; parada, una sobre otra. */
@Composable
internal fun ColumnScope.WidgetPanelLayout(preview: @Composable (Modifier) -> Unit, options: @Composable (Modifier) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
        if (maxWidth > maxHeight) Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            preview(Modifier.weight(1f).fillMaxHeight().padding(bottom = 16.dp))
            options(Modifier.weight(1f))
        } else Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            preview(Modifier.fillMaxWidth().weight(1f))
            options(Modifier.weight(1f))
        }
    }
}

/**
 * El widget a su tamaño real en el inicio ([cell] × celdas): así se ve igual que allá (cada widget cambia
 * según lo que mide). Si no cabe, se achica entero. Los toques no llegan a él.
 */
@Composable
internal fun WidgetPreview(tile: Tile, cell: DpSize, modifier: Modifier, content: @Composable () -> Unit) {
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val width = cell.width * tile.width
        val height = cell.height * tile.height
        val scale = minOf(1f, maxWidth / width, maxHeight / height)
        Box(
            Modifier
                .requiredSize(width, height)
                .graphicsLayer { scaleX = scale; scaleY = scale }
                .padding(6.dp),
        ) {
            // Sin semántica: con TalkBack sus botones (play, abrir app) tampoco se pueden activar.
            Box(Modifier.clearAndSetSemantics {}) {
                CompositionLocalProvider(LocalPlainCard provides tile.plain, LocalHostWidgetPreview provides true, LocalWidgetPreview provides true) { content() }
            }
            // Encima: se traga los toques (la vista previa no abre ni reproduce nada).
            Box(
                Modifier.matchParentSize().pointerInput(Unit) {
                    awaitEachGesture {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        event.changes.forEach { it.consume() }
                    }
                },
            )
        }
    }
}

/** Una opción prendida o apagada del widget ([WidgetFlags]); se guarda al momento. */
@Composable
private fun FlagRow(d: Dependencies, tile: Tile, key: String, title: Int) {
    SwitchRow(stringResource(title), WidgetFlags.on(tile.data, key), { d.dashboard.setData(tile.id, WidgetFlags.set(tile.data, key, it)) })
}

/** Las opciones de cada tipo de widget. */
@Composable
internal fun WidgetOptionRows(d: Dependencies, tile: Tile, apps: List<App> = emptyList(), onPickApp: () -> Unit = {}, onPickWidget: () -> Unit = {}, onSound: () -> Unit = {}) {
    val c = LocalColors.current
    when (tile.type) {
        TileTypes.CLOCK -> {
            ChoiceRow(d, tile, R.string.option_face, WidgetFlags.FACE, "" to R.string.option_face_numbers, WidgetFlags.FACE_HANDS to R.string.option_face_hands)
            // Las manecillas siempre van al centro.
            if (!WidgetFlags.clockHands(tile.data)) ChoiceRow(d, tile, R.string.bar_place, WidgetFlags.ALIGN, "" to R.string.split_left, WidgetFlags.ALIGN_CENTER to R.string.road_speed_center)
            // Sin el módulo Clima no hay nada que mostrar: el renglón no sale.
            if (d.weather.enabled) {
                FlagRow(d, tile, WidgetFlags.WEATHER, R.string.clock_show_weather)
                // Con el widget Clima en el inicio, el reloj no lo repite aunque esté prendido.
                if (d.dashboard.shown.any { it.type == TileTypes.WEATHER }) Label(stringResource(R.string.clock_weather_in_widget), Typography.small, c.textMuted)
            }
            FlagRow(d, tile, WidgetFlags.DATE, R.string.option_date)
            if (d.prefs.driverName != null) FlagRow(d, tile, WidgetFlags.GREETING, R.string.option_greeting)
        }
        TileTypes.WEATHER -> {
            FlagRow(d, tile, WidgetFlags.RANGE, R.string.option_range)
            FlagRow(d, tile, WidgetFlags.DAYS, R.string.option_days)
            Label(stringResource(R.string.option_days_help), Typography.small, c.textMuted)
        }
        TileTypes.TRIP -> {
            Label(stringResource(R.string.option_trip_help), Typography.small, c.textMuted)
            FlagRow(d, tile, WidgetFlags.TIME, R.string.trip_time)
            FlagRow(d, tile, WidgetFlags.AVERAGE, R.string.trip_average)
            FlagRow(d, tile, WidgetFlags.HEADING, R.string.trip_heading)
            // Sin el recordatorio por kilometraje no hay nada que mostrar: el renglón no sale.
            if (d.prefs.serviceKm > 0) FlagRow(d, tile, WidgetFlags.SERVICE, R.string.reminder_service)
            PreciseLocationNote(d.trip)
            ResetTripButton(d.trip)
        }
        TileTypes.TIRES, TileTypes.WORKSHOP -> FlagRow(d, tile, WidgetFlags.CAR, R.string.option_car)
        TileTypes.MUSIC, TileTypes.RADIO -> {
            FlagRow(d, tile, WidgetFlags.ART, if (tile.type == TileTypes.RADIO) R.string.option_logo else R.string.option_artwork)
            FlagRow(d, tile, WidgetFlags.SKIP, R.string.option_skip)
            // Solo la Música (la Radio es otro widget, con lo suyo).
            if (tile.type == TileTypes.MUSIC) {
                ChoiceRow(d, tile, R.string.option_shape, WidgetFlags.SHAPE, "" to R.string.option_shape_card, WidgetFlags.SHAPE_ROUND to R.string.option_shape_round)
                // Redonda, la carátula siempre llena el círculo y no lleva ondas: esas opciones no salen.
                val round = WidgetFlags.round(tile.data)
                if (!round && WidgetFlags.on(tile.data, WidgetFlags.ART)) CoverRow(d, tile)
                ChoiceRow(d, tile, R.string.option_controls, WidgetFlags.CONTROLS, "" to R.string.option_controls_classic, WidgetFlags.CONTROLS_MINIMAL to R.string.option_controls_minimal)
                if (round) return
                Label(stringResource(R.string.option_waves), Typography.label, c.textMuted)
                Segmented(
                    listOf(
                        "" to stringResource(R.string.option_waves_off),
                        WaveStyle.WAVE.stored to stringResource(R.string.option_waves_wave),
                        WaveStyle.BARS.stored to stringResource(R.string.option_waves_bars),
                        WaveStyle.BLOCKS.stored to stringResource(R.string.option_waves_blocks),
                        WaveStyle.SAND.stored to stringResource(R.string.option_waves_sand),
                    ),
                    WidgetFlags.value(tile.data, WidgetFlags.WAVES).orEmpty(),
                    { d.dashboard.setData(tile.id, WidgetFlags.put(tile.data, WidgetFlags.WAVES, it.ifEmpty { null })) },
                )
                Label(stringResource(R.string.option_waves_help), Typography.small, c.textMuted)
            }
        }
        TileTypes.VOLUME -> {
            FlagRow(d, tile, WidgetFlags.BUTTONS, R.string.option_volume_buttons)
            Label(stringResource(R.string.option_volume_number), Typography.label, c.textMuted)
            Segmented(
                listOf(
                    WidgetFlags.NUMBER_START to stringResource(R.string.option_volume_number_start),
                    WidgetFlags.NUMBER_END to stringResource(R.string.option_volume_number_end),
                    WidgetFlags.NUMBER_OFF to stringResource(R.string.option_volume_number_off),
                ),
                WidgetFlags.value(tile.data, WidgetFlags.NUMBER) ?: WidgetFlags.NUMBER_END,
                { d.dashboard.setData(tile.id, WidgetFlags.put(tile.data, WidgetFlags.NUMBER, it)) },
            )
            Label(stringResource(R.string.option_volume_bar), Typography.label, c.textMuted)
            Segmented(
                listOf(
                    WidgetFlags.BAR_THIN to stringResource(R.string.option_volume_bar_thin),
                    WidgetFlags.BAR_NORMAL to stringResource(R.string.option_volume_bar_normal),
                    WidgetFlags.BAR_THICK to stringResource(R.string.option_volume_bar_thick),
                ),
                WidgetFlags.value(tile.data, WidgetFlags.BAR) ?: WidgetFlags.BAR_NORMAL,
                { d.dashboard.setData(tile.id, WidgetFlags.put(tile.data, WidgetFlags.BAR, it)) },
            )
            // Quien ve subir el número sin que suba el sonido lo busca aquí: su ajuste vive en Ajustes → Apps → Música.
            Label(stringResource(R.string.option_volume_no_sound), Typography.small, c.textMuted)
            Button(stringResource(R.string.volume_keys), onSound)
        }
        TileTypes.PHONE_SCREEN -> {
            Label(stringResource(R.string.option_phone_screen_view), Typography.label, c.textMuted)
            Segmented(
                listOf(
                    WidgetFlags.PICTURE_FIT to stringResource(R.string.option_phone_screen_fit),
                    WidgetFlags.PICTURE_FILL to stringResource(R.string.option_phone_screen_fill),
                ),
                WidgetFlags.value(tile.data, WidgetFlags.PICTURE) ?: WidgetFlags.PICTURE_FIT,
                { d.dashboard.setData(tile.id, WidgetFlags.put(tile.data, WidgetFlags.PICTURE, it)) },
            )
        }
        TileTypes.HOST_WIDGET -> HostWidgetOptions(tile, onPickWidget)
        TileTypes.APP -> {
            FlagRow(d, tile, WidgetFlags.NAME, R.string.option_app_name)
            Button(stringResource(R.string.option_change_app), onPickApp)
        }
        TileTypes.APP_WINDOW -> {
            Button(stringResource(R.string.option_change_app), onPickApp)
            AppWindowForceOption()
        }
        TileTypes.PHONE -> {
            // Una sola app de llamadas para toda la app ([Preferences.phoneApp]): el widget, la barra y el volante.
            val chosen = phoneChoice(d, apps)
            val default = stringResource(R.string.option_opens_dialer)
            Label(stringResource(R.string.option_opens).uppercase(currentLocale()), Typography.label, c.textMuted)
            Label(chosen?.name ?: default, Typography.subtitle)
            Label(stringResource(R.string.option_phone_everywhere), Typography.small, c.textMuted)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(stringResource(R.string.option_change_app), onPickApp)
                // También si la elegida ya no está instalada (sigue guardada y volvería al reinstalarla).
                if (d.prefs.phoneApp != null) Button(default, { d.prefs.phoneApp = null })
            }
        }
    }
}
