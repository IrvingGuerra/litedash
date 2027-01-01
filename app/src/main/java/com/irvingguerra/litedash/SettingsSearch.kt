// El buscador de Ajustes: qué hay en cada sección y pestaña, y cómo se encuentra.
package com.irvingguerra.litedash

import android.os.Build
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.irvingguerra.litedash.core.ui.Card
import com.irvingguerra.litedash.core.ui.Icon
import com.irvingguerra.litedash.core.ui.Icons
import com.irvingguerra.litedash.core.ui.Label
import com.irvingguerra.litedash.core.ui.LocalColors
import com.irvingguerra.litedash.core.ui.TextInput
import com.irvingguerra.litedash.core.ui.Typography
import com.irvingguerra.litedash.core.ui.holidaySeason
import com.irvingguerra.litedash.core.vehicle.LOCAL_NETWORK_SDK
import com.irvingguerra.litedash.feature.music.SoundPiece
import com.irvingguerra.litedash.feature.tpms.TpmsSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Un ajuste que se puede buscar: su título (el mismo texto que se ve allá), su sección y el título de su pestaña (null = sección sin pestañas). */
internal class SettingsEntry(val title: Int, val section: SettingsSection, val tab: Int?)

/** Dónde se recuerda la pestaña de una sección ([selectTab]) y sus pestañas a la vista, en orden. */
internal class SectionTabs(val key: String, val titles: List<Int>)

internal fun SettingsSection.tabs(): SectionTabs? = when (this) {
    SettingsSection.CAR -> SectionTabs(CAR_TABS, CAR_TAB_TITLES)
    SettingsSection.APPEARANCE -> SectionTabs(APPEARANCE_TABS, AppearanceTab.entries.map { it.title })
    SettingsSection.APPS -> SectionTabs(APPS_TABS, shownAppsTabs.map { it.title })
    SettingsSection.NAVIGATION -> SectionTabs(NAVIGATION_TABS, NAVIGATION_TAB_TITLES)
    SettingsSection.WORKSHOP -> SectionTabs(WORKSHOP_TABS, WORKSHOP_TAB_TITLES)
    SettingsSection.TIRES -> SectionTabs(TIRES_TABS, TIRES_TAB_TITLES)
    SettingsSection.MODULES -> SectionTabs(MODULES_TABS, MODULES_TAB_TITLES)
    SettingsSection.SYSTEM -> SectionTabs(SYSTEM_TABS, SystemTab.entries.map { it.title })
    SettingsSection.CAMERAS, SettingsSection.WHEEL, SettingsSection.PHONE -> null
}

private fun entries(section: SettingsSection, tab: Int?, vararg titles: Int) = titles.map { SettingsEntry(it, section, tab) }

/**
 * Todo lo que se puede buscar, en el orden de Ajustes. Lo que depende de algo que se elige ahí mismo (el método de
 * música, la barra oculta) sale siempre: su pestaña abre donde se cambia. Lo que esta pantalla no tiene, en [available].
 */
internal val SETTINGS_INDEX: List<SettingsEntry> = listOf(
    entries(
        SettingsSection.CAR, R.string.tab_my_car,
        R.string.name, R.string.color, R.string.finish, R.string.car_spin, R.string.car_stage, R.string.spin_quality,
    ),
    entries(SettingsSection.CAR, R.string.tab_models, R.string.your_models, R.string.catalog),
    entries(SettingsSection.CAR, R.string.reminders, R.string.reminders, R.string.service_distance),
    entries(
        SettingsSection.APPEARANCE, R.string.tab_home,
        R.string.design_title, R.string.holiday_lights, R.string.layout, R.string.arrange, R.string.templates, R.string.add_widget, R.string.wallpaper_title,
        R.string.logo_intro, R.string.your_name, R.string.parked_mode, R.string.home_after_idle, R.string.welcome_home_title, R.string.open_on_boot,
    ),
    entries(
        SettingsSection.APPEARANCE, R.string.tab_language_units,
        R.string.units_title, R.string.units_speed, R.string.speed_correction, R.string.units_temp, R.string.gauge_consumption, R.string.language,
    ),
    entries(
        SettingsSection.APPEARANCE, R.string.tab_bar_drawer,
        R.string.bar_hide, R.string.hide_status_bar, R.string.notification_badges, R.string.drawer_columns, R.string.bar_buttons,
        R.string.bar_item_pages, R.string.bar_item_favorites, R.string.bar_place, R.string.bar_style, R.string.bar_size,
    ),
    entries(
        SettingsSection.APPEARANCE, R.string.tab_interface,
        R.string.cards_title, R.string.cards_border, R.string.cards_themes, R.string.accent_title, R.string.scale,
    ),
    entries(
        SettingsSection.APPEARANCE, R.string.tab_theme_brightness,
        R.string.theme, R.string.brightness, R.string.night_source, R.string.keep_screen_on,
    ),
    entries(
        SettingsSection.APPS, R.string.music,
        R.string.music_mode_title, R.string.files_library, R.string.bt_pair, R.string.sound_calibration, R.string.music_app_title,
        R.string.play_on_acc, R.string.volume_keys, R.string.eq_title,
    ),
    entries(
        SettingsSection.APPS, R.string.tile_radio,
        R.string.radio_mode_title, R.string.radio_fm_app, R.string.radio_return, R.string.sound_calibration,
    ),
    entries(SettingsSection.APPS, R.string.tile_projection, R.string.projection_app_title),
    entries(SettingsSection.APPS, R.string.tab_split, R.string.split_title),
    entries(
        SettingsSection.NAVIGATION, R.string.tile_map,
        R.string.map_mode_title, R.string.map_app_title, R.string.places, R.string.map_tab_style, R.string.map_view,
        R.string.map_orientation, R.string.map_zoom, R.string.map_you, R.string.map_car_size, R.string.map_guide_zoom,
    ),
    entries(SettingsSection.NAVIGATION, R.string.map_offline, R.string.map_offline, R.string.map_request_country),
    entries(
        SettingsSection.NAVIGATION, R.string.guide_tab,
        R.string.speed_limit_title, R.string.speed_alert_title, R.string.speed_beep, R.string.voice_guide, R.string.guide_lanes,
        R.string.road_alerts_title, R.string.road_alert_stop, R.string.road_alert_bump, R.string.road_alert_toll, R.string.road_alert_camera,
    ),
    entries(SettingsSection.WORKSHOP, R.string.tab_health, R.string.tab_health),
    entries(SettingsSection.WORKSHOP, R.string.obd_codes, R.string.obd_codes, R.string.obd_inspection),
    entries(SettingsSection.WORKSHOP, R.string.tab_sensors, R.string.obd_live, R.string.own_title),
    entries(SettingsSection.WORKSHOP, R.string.tab_charts, R.string.obd_charts),
    entries(
        SettingsSection.WORKSHOP, R.string.tab_adapter,
        R.string.obd_adapter, R.string.engine_alerts, R.string.gauge_fuel, R.string.engine_size,
    ),
    entries(
        SettingsSection.WORKSHOP, R.string.tab_trips_hours,
        R.string.accel_title, R.string.accel_title_mph, R.string.trips_title, R.string.fuel_price, R.string.engine_hours, R.string.top_car_data,
    ),
    entries(SettingsSection.TIRES, R.string.tab_sensors, R.string.tires_source, R.string.tires_rotate),
    entries(
        SettingsSection.TIRES, R.string.tires_pressure,
        R.string.tires_pressure, R.string.tires_low_percent, R.string.tires_high_temp, R.string.tires_show_spare, R.string.tires_alerts, R.string.tires_banner,
    ),
    entries(SettingsSection.TIRES, R.string.tires_calibrate, R.string.tires_offset),
    entries(SettingsSection.TIRES, R.string.tires_on_home, R.string.tires_on_car, R.string.tires_tile),
    entries(SettingsSection.TIRES, R.string.tires_diagnostics, R.string.tires_diagnostics),
    entries(SettingsSection.CAMERAS, null, R.string.cameras),
    entries(SettingsSection.WHEEL, null, R.string.wheel, R.string.wheel_assigned),
    entries(SettingsSection.MODULES, R.string.modules, R.string.module_obd, R.string.module_tpms, R.string.cameras, R.string.weather_switch),
    entries(
        SettingsSection.MODULES, R.string.tab_permissions,
        R.string.tab_permissions, R.string.module_notifications, R.string.module_location, R.string.module_bluetooth,
        R.string.module_local_network, R.string.module_files,
    ),
    entries(SettingsSection.PHONE, null, R.string.phone_section, R.string.trip_history),
    entries(SettingsSection.SYSTEM, R.string.tab_about, R.string.tab_about, R.string.backup_title, R.string.stats_title),
    entries(SettingsSection.SYSTEM, R.string.android_settings, R.string.android_settings),
    entries(SettingsSection.SYSTEM, R.string.tab_report_problem, R.string.tab_report_problem, R.string.pro_title),
).flatten()

/**
 * ¿Está de verdad en esta pantalla, con este auto y lo que tiene conectado? Con las mismas condiciones que su tarjeta.
 * Pregunta por apps instaladas (ecualizador, calibración): fuera del hilo principal. No crea ningún módulo.
 */
private fun SettingsEntry.available(d: Dependencies): Boolean {
    if (!section.moduleOn(d)) return false
    // Pantalla dividida solo tiene pestaña donde Android la deja.
    if (tab != null && tab !in section.tabs()?.titles.orEmpty()) return false
    val car = d.cars.pkg(d.prefs.carModel)
    val known = car?.let { d.cars.knownEntry(it.id) }
    return when (title) {
        R.string.car_spin, R.string.car_stage -> car != null
        R.string.finish -> car != null && (car.finish || d.cars.offersFinish(car, known))
        R.string.spin_quality -> car != null && (car.high || known?.high != null)
        R.string.holiday_lights -> holidaySeason()
        R.string.eq_title -> d.music.equalizer != null
        R.string.sound_calibration -> d.music.calibrates(if (tab == R.string.tile_radio) SoundPiece.RADIO else SoundPiece.MUSIC)
        R.string.engine_size -> d.prefs.engineLiters > 0f || d.obdIfCreated()?.airNeedsEngineSize == true
        R.string.accel_title -> !d.prefs.units.miles
        R.string.accel_title_mph -> d.prefs.units.miles
        // Por OBD cada llanta ya viene en su lugar.
        R.string.tires_rotate -> d.tpmsIfCreated()?.source != TpmsSource.OBD
        R.string.module_bluetooth -> Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        R.string.module_local_network -> Build.VERSION.SDK_INT >= LOCAL_NETWORK_SDK
        R.string.trip_history -> d.phoneIfCreated()?.paired == true
        R.string.pro_title -> !d.pro.byAccount
        else -> true
    }
}

/** Deja puesta la pestaña de este ajuste para cuando se abra su sección. */
private fun SettingsEntry.prepare() {
    val tabs = section.tabs() ?: return
    val index = tabs.titles.indexOf(tab)
    when {
        // Está al final de una pestaña larga: se trae a la vista.
        title == R.string.volume_keys -> openVolumeKeys()
        // El Taller escoge su pestaña al abrir (sin adaptador, «Adaptador»): aquí manda la que se buscó.
        section == SettingsSection.WORKSHOP -> openWorkshopTab(index)
        else -> selectTab(tabs.key, index)
    }
}

/** Un ajuste con sus textos en el idioma de la app. [place] = sección y pestaña, también se buscan. */
internal class SettingsHit(val title: String, val place: List<String>, val entry: SettingsEntry) {
    private val foldedTitle = foldText(title)
    private val foldedPlace = foldText(place.joinToString(" "))

    /** Qué tan bien cae [word]: al principio de una palabra antes que en medio y, en cada caso, el título antes que el lugar; null = no está. */
    fun rank(word: String): Int? = when {
        startsWord(foldedTitle, word) -> 0
        startsWord(foldedPlace, word) -> 1
        word in foldedTitle -> 2
        word in foldedPlace -> 3
        else -> null
    }

    private fun startsWord(text: String, word: String): Boolean =
        generateSequence(text.indexOf(word)) { text.indexOf(word, it + 1) }.takeWhile { it >= 0 }.any { it == 0 || !text[it - 1].isLetterOrDigit() }
}

/**
 * Los ajustes que llevan todas las palabras de [query] (sin acentos ni mayúsculas, en cualquier orden), los mejores
 * primero. Las de una o dos letras («de», «la») solo cuentan si no hay otra más larga.
 */
internal fun searchSettings(all: List<SettingsHit>, query: String): List<SettingsHit> {
    val typed = foldText(query).split(' ').filter { it.isNotEmpty() }
    val words = typed.filter { it.length > 2 }.ifEmpty { typed }
    if (words.isEmpty()) return emptyList()
    return all.mapNotNull { hit ->
        val ranks = words.map { hit.rank(it) ?: return@mapNotNull null }
        hit to ranks.sum()
    }.sortedBy { it.second }.take(FOUND_MAX).map { it.first }
}

/** A lo más tantos resultados (una letra suelta está en casi todos). */
private const val FOUND_MAX = 30

/** El buscador: el campo con el cursor puesto y lo encontrado; tocar uno abre su sección ([open]) en su pestaña. */
@Composable
internal fun SettingsSearch(d: Dependencies, open: (SettingsSection) -> Unit) {
    val c = LocalColors.current
    val res = LocalResources.current
    var query by rememberSaveable { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val all by produceState<List<SettingsHit>?>(null, d, res) {
        value = withContext(Dispatchers.IO) {
            SETTINGS_INDEX.filter { it.available(d) }.map { e ->
                SettingsHit(res.getString(e.title), listOfNotNull(e.section.title, e.tab).map(res::getString), e)
            }
        }
    }
    TextInput(query, { query = it.take(QUERY_MAX) }, stringResource(R.string.settings_search), Modifier.fillMaxWidth().widthIn(max = 860.dp).focusRequester(focus), icon = true)
    val found = remember(all, query) { all?.let { searchSettings(it, query) } }
    when {
        query.isBlank() -> Label(stringResource(R.string.settings_search_help), Typography.small, c.textMuted)
        found == null -> Unit
        found.isEmpty() -> Label(stringResource(R.string.settings_search_none), Typography.body, c.textMuted)
        else -> Card(Modifier.fillMaxWidth().widthIn(max = 860.dp)) {
            Column(Modifier.padding(vertical = 8.dp)) {
                for (hit in found) HitRow(hit) {
                    hit.entry.prepare()
                    open(hit.entry.section)
                }
            }
        }
    }
}

/** Un resultado: su título y debajo dónde está («Inicio y apariencia › Barra y cajón»), sin repetir el título. */
@Composable
private fun HitRow(hit: SettingsHit, onClick: () -> Unit) {
    val c = LocalColors.current
    val place = hit.place.distinct().filter { it != hit.title }.joinToString(" › ")
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 60.dp).padding(horizontal = 22.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Label(hit.title, Typography.subtitle, maxLines = 1)
            if (place.isNotEmpty()) Label(place, Typography.small, c.textMuted, maxLines = 1)
        }
        Icon(Icons.chevron, c.textMuted, 20.dp)
    }
}
