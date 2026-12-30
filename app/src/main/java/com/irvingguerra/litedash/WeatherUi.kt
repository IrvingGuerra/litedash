package com.irvingguerra.litedash

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.irvingguerra.litedash.core.ui.Card
import com.irvingguerra.litedash.core.ui.CardStyle
import com.irvingguerra.litedash.core.ui.Colors
import com.irvingguerra.litedash.core.ui.Icon
import com.irvingguerra.litedash.core.ui.Icons
import com.irvingguerra.litedash.core.ui.Label
import com.irvingguerra.litedash.core.ui.LocalCardLook
import com.irvingguerra.litedash.core.ui.LocalColors
import com.irvingguerra.litedash.core.ui.LocalPlainCard
import com.irvingguerra.litedash.core.ui.TilePadding
import com.irvingguerra.litedash.core.ui.Typography
import com.irvingguerra.litedash.core.ui.fitFont
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat

fun iconOf(sky: Sky, day: Boolean) = when (sky) {
    Sky.CLEAR -> if (day) Icons.sun else Icons.moon
    Sky.PARTLY -> Icons.partlyCloudy
    Sky.CLOUDY -> Icons.cloud
    Sky.FOG -> Icons.fog
    Sky.RAIN -> Icons.rain
    Sky.STORM -> Icons.storm
    Sky.SNOW -> Icons.snow
}

fun textOf(sky: Sky) = when (sky) {
    Sky.CLEAR -> R.string.weather_clear
    Sky.PARTLY -> R.string.weather_partly
    Sky.CLOUDY -> R.string.weather_cloudy
    Sky.FOG -> R.string.weather_fog
    Sky.RAIN -> R.string.weather_rain
    Sky.STORM -> R.string.weather_storm
    Sky.SNOW -> R.string.weather_snow
}

/**
 * Pide la ubicación (precisa y aproximada, como el mapa) y, si dan cualquiera, trae el clima al momento. Antes pedía
 * solo la aproximada y quien prendía el clima primero se quedaba sin la precisa: el mapa no lo encontraba (ABE48D).
 */
@Composable
fun rememberEnableWeather(repo: WeatherRepository): () -> Unit {
    val scope = rememberCoroutineScope()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (result.values.any { it }) {
            repo.enable()
            scope.launch { repo.refreshIfStale(force = true) }
        }
    }
    return { launcher.launch(LOCATION_PERMISSIONS) }
}

/**
 * Mantiene el clima al día mientras el inicio se ve: al volver ([revision]) y cada
 * [WeatherRepository.STALE_MS] con LiteDash al frente. Apagado o en segundo plano, nada. Si un widget ya
 * tiene el GPS prendido se usa esa posición en vez de pedir otra.
 */
@Composable
fun WeatherRefresh(repo: WeatherRepository, revision: Int, trip: TripRepository) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val on = repo.enabled
    LaunchedEffect(repo, revision, on) {
        if (!on) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                // Si falló (sin red o sin ubicación), se reintenta antes: si no, "Buscando el clima…" duraba media hora.
                val ok = repo.refreshIfStale(known = trip.position)
                delay(if (ok) WeatherRepository.STALE_MS else WeatherRepository.RETRY_MS)
            }
        }
    }
}

/**
 * El clima vigente (ver [Forecast.at]). Se pone al día cuando llega otro, al vencer la temperatura, a
 * medianoche y al volver a la app (con la pantalla dormida la espera no avanza); nada corre entre medio.
 */
@Composable
fun rememberWeather(repo: WeatherRepository): Weather? {
    val forecast = repo.forecast
    val fahrenheit = repo.fahrenheit
    val starts = rememberStarts()
    val initial = remember { repo.weatherAt(System.currentTimeMillis()) }
    val weather by produceState(initial, forecast, fahrenheit, starts) {
        while (true) {
            val now = System.currentTimeMillis()
            value = repo.weatherAt(now)
            delay((forecast ?: break).nextChange(now) - now)
        }
    }
    return weather
}

/** Ícono y temperatura, para la barra de arriba (solo con una temperatura vigente). */
@Composable
fun WeatherChip(repo: WeatherRepository) {
    if (!repo.active) return
    WeatherChip(rememberWeather(repo) ?: return)
}

/** Ícono y temperatura de [w] (nada si su temperatura ya venció); el reloj lo usa con el clima que ya leyó. */
@Composable
fun WeatherChip(w: Weather) {
    val temperature = w.temperature ?: return
    val c = LocalColors.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(iconOf(skyOf(w.code), w.day), c.accent, 22.dp)
        Label(stringResource(R.string.weather_degrees, temperature), Typography.subtitle, maxLines = 1, modifier = Modifier.padding(start = 6.dp))
    }
}

/**
 * Pieza Clima: hoy en grande y, si cabe, los próximos días. Sin permiso es un
 * botón para activarlo (lo pide solo entonces). Si la temperatura de ahora ya venció (sin red), en
 * grande va lo pronosticado para hoy; sin nada vigente, como si aún no llegara.
 */
@Composable
fun WeatherTile(repo: WeatherRepository, days: Boolean = true, range: Boolean = true) {
    val c = LocalColors.current
    val enable = rememberEnableWeather(repo)
    val w = if (repo.active) rememberWeather(repo) else null
    if (w == null) {
        val hint = when {
            !repo.active -> R.string.tap_to_enable
            repo.offline -> R.string.weather_offline
            else -> R.string.weather_loading
        }
        return ShortcutTile(Icons.sun, stringResource(R.string.tile_weather), stringResource(hint), enable)
    }
    val sky = skyOf(w.code)
    val today = w.today
    val big = w.temperature?.let { stringResource(R.string.weather_degrees, it) }
        ?: stringResource(R.string.weather_range, today!!.max, today.min)
    val skyText = stringResource(textOf(sky))
    // La máxima y la mínima van abajo solo si arriba va la temperatura de ahora (si no, ya están en grande).
    val detail = if (range && today != null && w.temperature != null) {
        stringResource(R.string.two_parts, skyText, stringResource(R.string.weather_range, today.max, today.min))
    } else skyText
    val locale = currentLocale()
    // El formato se crea una vez por idioma, no en cada recomposición.
    val weekday = remember(locale) { SimpleDateFormat("EEE", locale) }
    fun dayName(date: String) = try {
        weekday.format(Day.parse(date).toDate()).replaceFirstChar { it.uppercase(locale) }
    } catch (e: IllegalArgumentException) {
        "" // una fecha que no se entiende: el día va sin nombre
    }
    Card(Modifier.fillMaxSize()) {
        // Un tinte suave del color del cielo desde la esquina (como el clima de iOS); nada se anima.
        // (Sin tarjeta no: sería un rectángulo de color sobre el fondo; de vidrio tampoco: se veía como una tarjeta de
        // otro color junto a las demás, #33.) Hasta la esquina contraria, en cualquier pantalla.
        if (!LocalPlainCard.current && !LocalCardLook.current.style.see) Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(skyTint(sky, w.day, c), Color.Transparent), end = Offset.Infinite)))
        BoxWithConstraints(Modifier.fillMaxSize().padding(TilePadding)) {
            // El tamaño se lee aquí: dentro de las filas y columnas no se alcanza.
            val width = maxWidth
            val height = maxHeight
            val tall = height > 120.dp
            val nextDays = if (days) w.next else emptyList()
            if (!tall) {
                // Una fila: ícono, temperatura y cómo está; si es ancha, los próximos días.
                Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Icon(iconOf(sky, w.day), c.accent, 34.dp)
                    Column(Modifier.weight(1f)) {
                        Label(big, Typography.clock.copy(fontSize = fitFont(big, width / 3, height, 0.5f, max = 40f).sp), maxLines = 1)
                        Label(detail, Typography.small, c.textMuted, maxLines = 1)
                    }
                    // Los días solo si caben a lo alto (si no, salían cortados).
                    if (width > 340.dp && height > 64.dp) for (d in nextDays.take(((width - ROW_TODAY) / ROW_DAY).toInt())) DayColumn(dayName(d.date), iconOf(skyOf(d.code), true), stringResource(R.string.weather_degrees, d.max))
                }
                return@BoxWithConstraints
            }
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                    Column(Modifier.weight(1f)) {
                        Label(stringResource(R.string.tile_weather).uppercase(locale), Typography.label, c.textMuted, maxLines = 1)
                        Label(big, Typography.clock.copy(fontSize = fitFont(big, width * 0.6f, height, 0.32f, min = 28f, max = 72f).sp), maxLines = 1)
                    }
                    Icon(iconOf(sky, w.day), c.accent, (height * 0.22f).coerceIn(32.dp, 56.dp))
                }
                Label(detail, Typography.small, c.textMuted, maxLines = 1)
                // Alto: los próximos días en lista, uno por renglón con su máxima y mínima, repartidos en lo que sobra
                // (en un renglón abajo quedaba un hueco grande en medio).
                val rows = ((height - LIST_TOP) / LIST_ROW).toInt().coerceAtMost(nextDays.size)
                if (rows >= LIST_MIN_ROWS) {
                    Column(Modifier.fillMaxWidth().weight(1f).padding(top = 8.dp), verticalArrangement = Arrangement.SpaceEvenly) {
                        for (d in nextDays.take(rows)) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Label(dayName(d.date), Typography.body, c.textMuted, maxLines = 1, modifier = Modifier.weight(1f))
                            Icon(iconOf(skyOf(d.code), true), c.text, 22.dp)
                            Label(stringResource(R.string.weather_range, d.max, d.min), Typography.body, maxLines = 1)
                        }
                    }
                    return@BoxWithConstraints
                }
                // Lo de hoy junto arriba; los próximos días, abajo.
                Spacer(Modifier.weight(1f))
                // Los próximos días en renglón, si hay lugar (a lo ancho cabe uno por cada ~80 dp).
                val fit = (width / 80.dp).toInt().coerceAtMost(nextDays.size)
                if (fit > 0 && height > 150.dp) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    for (d in nextDays.take(fit)) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Label(dayName(d.date), Typography.small, c.textMuted, maxLines = 1)
                        Icon(iconOf(skyOf(d.code), true), c.text, 18.dp)
                        Label(stringResource(R.string.weather_degrees, d.max), Typography.small, maxLines = 1)
                    }
                }
            }
        }
    }
}

/** El widget de una fila: lo que ocupa lo de hoy y el ancho de cada día que sigue (a 340 dp caben tres, como antes). */
private val ROW_TODAY = 148.dp
private val ROW_DAY = 64.dp

/** La lista de días del widget alto: lo que ocupa lo de hoy arriba, el alto de cada renglón y desde cuántos se usa. */
private val LIST_TOP = 130.dp
private val LIST_ROW = 40.dp
private const val LIST_MIN_ROWS = 3

/** Un día del pronóstico en una fila: nombre, ícono y máxima, uno sobre otro. */
@Composable
private fun DayColumn(name: String, icon: ImageVector, max: String) {
    val c = LocalColors.current
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Label(name, Typography.small, c.textMuted, maxLines = 1)
        Icon(icon, c.text, 22.dp)
        Label(max, Typography.small, maxLines = 1)
    }
}

/** El tinte del cielo: ámbar con sol, azul con nubes, lluvia o noche despejada, gris con niebla; de noche, más tenue. */
private fun skyTint(sky: Sky, day: Boolean, c: Colors): Color {
    val base = when (sky) {
        Sky.CLEAR -> if (day) c.accent else SkyBlue
        Sky.PARTLY, Sky.CLOUDY, Sky.RAIN, Sky.STORM -> SkyBlue
        Sky.FOG, Sky.SNOW -> c.textMuted
    }
    return base.copy(alpha = if (day) 0.16f else 0.1f)
}

private val SkyBlue = Color(0xFF5B8CFF)
