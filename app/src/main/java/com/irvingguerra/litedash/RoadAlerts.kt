package com.irvingguerra.litedash

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.irvingguerra.litedash.core.ui.Label
import com.irvingguerra.litedash.core.ui.SwitchRow
import com.irvingguerra.litedash.core.ui.Typography
import com.irvingguerra.litedash.feature.map.AlertKind
import com.irvingguerra.litedash.feature.map.CrossStreetSource
import com.irvingguerra.litedash.feature.map.MapLook
import com.irvingguerra.litedash.feature.map.MapPacks
import com.irvingguerra.litedash.feature.map.ROAD_SIGN_BLUE
import com.irvingguerra.litedash.feature.map.RoadAlert
import com.irvingguerra.litedash.feature.map.RoadMark
import com.irvingguerra.litedash.feature.map.RoadMarkSource
import com.irvingguerra.litedash.feature.map.cameraSign
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToLong
import kotlin.math.sin

/** Desde cuántos metros antes se avisa de cada cosa (un radar o una caseta, con más tiempo para frenar o tener cambio). */
internal fun alertRangeM(kind: AlertKind): Double = when (kind) {
    AlertKind.STOP -> 200.0
    AlertKind.BUMP -> 250.0
    AlertKind.CAMERA -> 600.0
    AlertKind.TOLL -> 1000.0
}

/** El aviso se queda hasta pasar la marca por esto (el GPS va un poco atrás). */
internal const val ALERT_PASSED_M = 15.0

/**
 * El siguiente aviso del camino que toca enseñar a [doneM] metros de la salida: el primero prendido ([on]) que no se ha
 * pasado y ya está dentro de su distancia; con los metros que faltan. [alerts] van en orden.
 */
internal fun nextRoadAlert(alerts: List<RoadAlert>, doneM: Double, on: (AlertKind) -> Boolean): Pair<RoadAlert, Double>? {
    var lo = 0
    var hi = alerts.size
    while (lo < hi) {
        val mid = (lo + hi) ushr 1
        if (alerts[mid].atM < doneM - ALERT_PASSED_M) lo = mid + 1 else hi = mid
    }
    for (i in lo until alerts.size) {
        val a = alerts[i]
        val ahead = a.atM - doneM
        // En orden: el que sigue está aún más lejos que el rango más grande, ya no hay nada que enseñar.
        if (ahead > MAX_RANGE_M) return null
        if (on(a.kind) && ahead <= alertRangeM(a.kind)) return a to ahead
    }
    return null
}

private val MAX_RANGE_M = AlertKind.entries.maxOf(::alertRangeM)

/** ¿Este aviso está prendido en Ajustes → Navegación → Guía? */
internal fun Preferences.alertOn(kind: AlertKind): Boolean = when (kind) {
    AlertKind.STOP -> alertStops
    AlertKind.BUMP -> alertBumps
    AlertKind.CAMERA -> alertCameras
    AlertKind.TOLL -> alertTolls
}

/**
 * El aviso de lo que viene en el camino guiando (alto, tope, radar o caseta), del tamaño del letrero del límite, con la
 * distancia abajo. Nada sin guía, sin marcas en el mapa o si no hay nada cerca. No se anima.
 */
@Composable
internal fun RoadAlertSign(d: Dependencies, size: Dp, modifier: Modifier = Modifier) {
    val session = Driving.session ?: return
    val s = session.state ?: return
    if (s.offRoute || s.arrived) return
    val (alert, ahead) = nextRoadAlert(session.route.alerts, s.doneM) { d.prefs.alertOn(it) } ?: return
    val miles = d.prefs.units.miles
    val name = stringResource(alertName(alert.kind))
    val word = when (alert.kind) {
        AlertKind.STOP -> stringResource(R.string.road_alert_stop_word)
        AlertKind.TOLL -> stringResource(R.string.road_alert_toll_word)
        else -> ""
    }
    val distance = distanceLabel(ahead.coerceAtLeast(0.0) / 1000, miles)
    val americas = androidx.compose.ui.text.intl.Locale.current.region in AMERICAS
    val measurer = rememberTextMeasurer()
    Column(
        modifier.semantics { contentDescription = "$name, $distance" },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Canvas(Modifier.size(size)) {
            val w = this.size.width
            when (alert.kind) {
                AlertKind.STOP -> {
                    drawPath(octagon(w), SIGN_RED)
                    drawPath(octagon(w, w * 0.05f), Color.White, style = Stroke(w * 0.04f))
                    val t = measurer.measure(word, TextStyle(color = Color.White, fontSize = (w * if (word.length > 4) 0.2f else 0.25f).toSp(), fontWeight = FontWeight.Bold))
                    drawText(t, topLeft = Offset((w - t.size.width) / 2f, (w - t.size.height) / 2f))
                }
                AlertKind.BUMP -> {
                    if (americas) warningDiamond(w) else warningTriangle(w)
                    bump(w)
                }
                AlertKind.CAMERA -> cameraSign(w)
                AlertKind.TOLL -> {
                    drawRoundRect(ROAD_SIGN_BLUE, cornerRadius = CornerRadius(w * 0.16f))
                    val t = measurer.measure(word, TextStyle(color = Color.White, fontSize = (w * if (word.length > 5) 0.17f else 0.21f).toSp(), fontWeight = FontWeight.Bold))
                    drawText(t, topLeft = Offset((w - t.size.width) / 2f, w * 0.62f - t.size.height / 2f))
                    tollBarrier(w)
                }
            }
        }
        Label(
            distance, Typography.label.copy(fontWeight = FontWeight.Bold), Color.White, maxLines = 1,
            modifier = Modifier.background(Color.Black.copy(alpha = 0.72f), RoundedCornerShape(50)).padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}

/** El letrero del límite y, a su lado, el aviso de lo que viene (los dos abajo a la izquierda en la guía). */
@Composable
internal fun GuideSigns(d: Dependencies, size: Dp, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
        SpeedLimitSign(d, size)
        RoadAlertSign(d, size)
    }
}

private fun alertName(kind: AlertKind) = when (kind) {
    AlertKind.STOP -> R.string.road_alert_stop
    AlertKind.BUMP -> R.string.road_alert_bump
    AlertKind.CAMERA -> R.string.road_alert_camera
    AlertKind.TOLL -> R.string.road_alert_toll
}

/** Donde los avisos preventivos son rombos amarillos (en el resto, triángulos con borde rojo). */
private val AMERICAS = setOf(
    "MX", "US", "CA", "GT", "BZ", "SV", "HN", "NI", "CR", "PA", "CO", "VE", "EC", "PE", "BO", "CL", "AR", "UY", "PY", "BR",
    "DO", "PR", "CU", "AU",
)

private val SIGN_YELLOW = Color(0xFFF7C600)

private fun octagon(w: Float, inset: Float = 0f): Path = Path().apply {
    val r = w / 2f - inset
    val c = w / 2f
    for (i in 0 until 8) {
        val a = Math.toRadians(22.5 + 45.0 * i)
        val x = c + r * cos(a).toFloat()
        val y = c + r * sin(a).toFloat()
        if (i == 0) moveTo(x, y) else lineTo(x, y)
    }
    close()
}

private fun DrawScope.warningDiamond(w: Float) {
    val p = Path().apply { moveTo(w / 2f, 0f); lineTo(w, w / 2f); lineTo(w / 2f, w); lineTo(0f, w / 2f); close() }
    drawPath(p, SIGN_YELLOW)
    drawPath(p, Color.Black, style = Stroke(w * 0.04f, join = StrokeJoin.Round))
}

private fun DrawScope.warningTriangle(w: Float) {
    val p = Path().apply { moveTo(w / 2f, w * 0.04f); lineTo(w * 0.98f, w * 0.9f); lineTo(w * 0.02f, w * 0.9f); close() }
    drawPath(p, Color.White)
    drawPath(p, SIGN_RED, style = Stroke(w * 0.09f, join = StrokeJoin.Round))
}

/** El tope: una loma sobre el piso. */
private fun DrawScope.bump(w: Float) {
    val base = w * 0.66f
    drawLine(Color.Black, Offset(w * 0.27f, base), Offset(w * 0.73f, base), w * 0.05f, StrokeCap.Round)
    val p = Path().apply { moveTo(w * 0.34f, base); cubicTo(w * 0.4f, w * 0.44f, w * 0.6f, w * 0.44f, w * 0.66f, base); close() }
    drawPath(p, Color.Black)
}

/** La pluma de la caseta, arriba de la palabra. */
private fun DrawScope.tollBarrier(w: Float) {
    drawLine(Color.White, Offset(w * 0.24f, w * 0.18f), Offset(w * 0.24f, w * 0.46f), w * 0.06f, StrokeCap.Round)
    drawLine(Color.White, Offset(w * 0.24f, w * 0.26f), Offset(w * 0.8f, w * 0.26f), w * 0.07f, StrokeCap.Round)
    for (i in 0 until 3) {
        val x = w * (0.38f + 0.14f * i)
        drawLine(SIGN_RED, Offset(x, w * 0.26f), Offset(x + w * 0.06f, w * 0.26f), w * 0.07f)
    }
}

/**
 * Los radares que se avisan manejando SIN ruta (D#131): el más cercano de los que tienes adelante, en tu dirección y no en
 * una calle de al lado, a lo más a [alertRangeM] y a no menos de [FREE_CAMERA_MIN_M]; cada uno una sola vez (se olvida al
 * quedar a más de [FREE_CAMERA_FORGET_M]). Sin Android, para probarlo con JUnit.
 */
internal class FreeCameraWatch {
    private val said = HashMap<Long, RoadMark>()

    fun next(lat: Double, lon: Double, headingDeg: Float, cameras: List<RoadMark>): RoadMark? {
        said.values.removeAll { metersTo(lat, lon, it) > FREE_CAMERA_FORGET_M }
        var best: RoadMark? = null
        var bestM = Double.MAX_VALUE
        for (c in cameras) {
            if (c.kind != AlertKind.CAMERA || key(c) in said) continue
            val m = metersTo(lat, lon, c)
            if (m > alertRangeM(AlertKind.CAMERA) || m < FREE_CAMERA_MIN_M || m >= bestM) continue
            val off = angleBetween(bearingTo(lat, lon, c), headingDeg)
            if (off > FREE_CAMERA_CONE_DEG || m * sin(Math.toRadians(off)) > FREE_CAMERA_SIDE_M) continue
            best = c
            bestM = m
        }
        best?.let { said[key(it)] = it }
        return best
    }

    private fun key(c: RoadMark): Long = ((c.lat * 1e5).roundToLong() shl 32) xor ((c.lon * 1e5).roundToLong() and 0xffffffffL)
}

private fun metersTo(lat: Double, lon: Double, c: RoadMark): Double = hypot(eastM(lat, lon, c), (c.lat - lat) * M_PER_DEG)

private fun eastM(lat: Double, lon: Double, c: RoadMark) = (c.lon - lon) * M_PER_DEG * cos(Math.toRadians(lat))

private fun bearingTo(lat: Double, lon: Double, c: RoadMark): Double =
    (Math.toDegrees(atan2(eastM(lat, lon, c), (c.lat - lat) * M_PER_DEG)) + 360.0) % 360.0

private fun angleBetween(a: Double, b: Float): Double {
    val d = abs(a - b) % 360.0
    return if (d > 180.0) 360.0 - d else d
}

/** Metros por grado de latitud; la usan también los radares por voz sin ruta ([FreeCameraVoice]). */
internal const val M_PER_DEG = 111_320.0

/** Más cerca que esto ya no da tiempo: no se avisa. */
internal const val FREE_CAMERA_MIN_M = 40.0

/** Ya pasado y a más de esto, se olvida (de regreso por la misma calle se vuelve a avisar). */
internal const val FREE_CAMERA_FORGET_M = 1_000.0

/** Lo más que se aparta de tu rumbo (grados) y de tu línea (metros): más, es otra calle. */
private const val FREE_CAMERA_CONE_DEG = 30.0
private const val FREE_CAMERA_SIDE_M = 35.0

/** Los radares de tus mapas bajados que van en el mapa (también sin ruta, D#92). */
private val MAP_CAMERAS = setOf(AlertKind.CAMERA)

/**
 * De dónde salen los radares que se dibujan en el mapa (widget, en grande, de fondo y la guía), aunque no haya ruta
 * (D#92): solo con el aviso de radares prendido en Ajustes → Navegación → Guía (apagado de fábrica); si no, null.
 */
@Composable
internal fun rememberMapCameras(d: Dependencies): RoadMarkSource? {
    val context = LocalContext.current
    val on = d.prefs.alertCameras
    val packs = remember(context, on) { if (on) MapPacks.get(context) else null }
    // Con la lista de mapas en la llave, bajar o borrar un mapa da una fuente nueva y el mapa vuelve a pedir sus radares
    // aunque no se mueva (auditoría 1.12.1).
    val installed = packs?.installed
    return remember(packs, installed) {
        packs?.let { p -> RoadMarkSource { s, n, w, e, max -> p.marksIn(s, n, w, e, MAP_CAMERAS, max) } }
    }
}

/**
 * De dónde salen las calles que vas a cruzar (los globitos del mapa; el mapa solo pregunta con «Calles que cruzan»
 * prendido en su aspecto). Con la lista de mapas en la llave: bajar o borrar uno da una fuente nueva.
 */
@Composable
internal fun rememberCrossStreets(look: MapLook): CrossStreetSource? {
    val context = LocalContext.current
    val packs = remember(context, look.cross) { if (look.cross) MapPacks.get(context) else null }
    val installed = packs?.installed
    return remember(packs, installed) { packs?.let { p -> CrossStreetSource(p::crossingsAt) } }
}

/** Ajustes → Navegación → Guía: qué avisos del camino se enseñan. */
@Composable
internal fun RoadAlertSettings(d: Dependencies) {
    SettingsCard(stringResource(R.string.road_alerts_title), stringResource(R.string.road_alerts_help)) {
        SwitchRow(stringResource(R.string.road_alert_stop), d.prefs.alertStops, { d.prefs.alertStops = it })
        SwitchRow(stringResource(R.string.road_alert_bump), d.prefs.alertBumps, { d.prefs.alertBumps = it })
        SwitchRow(stringResource(R.string.road_alert_toll), d.prefs.alertTolls, { d.prefs.alertTolls = it })
        SwitchRow(stringResource(R.string.road_alert_camera), d.prefs.alertCameras, { d.prefs.alertCameras = it }, help = stringResource(R.string.road_alert_camera_help))
        // Quien quiere la voz solo en la guía lo apaga (prendido de fábrica: como desde la 1.14.9).
        if (d.prefs.alertCameras && d.prefs.voiceGuide) {
            SwitchRow(stringResource(R.string.road_alert_camera_free), d.prefs.alertCamerasFree, { d.prefs.alertCamerasFree = it })
        }
    }
}
