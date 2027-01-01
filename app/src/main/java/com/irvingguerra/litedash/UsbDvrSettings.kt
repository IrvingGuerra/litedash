package com.irvingguerra.litedash

import android.Manifest
import android.content.Context
import android.os.Build
import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import com.irvingguerra.litedash.core.ui.Button
import com.irvingguerra.litedash.core.ui.Label
import com.irvingguerra.litedash.core.ui.LocalColors
import com.irvingguerra.litedash.core.ui.Segmented
import com.irvingguerra.litedash.core.ui.Typography
import java.util.GregorianCalendar

/** Los tramos que entiende la cámara, en minutos. */
private val CLIP_MINUTES = listOf(1, 3, 5)

/** Lo que saltan los botones del video. */
private const val SKIP_SECONDS = 10

/** Cuántos videos se enseñan de una vez. */
private const val VIDEOS_SHOWN = 12

/** Lo que va en lugar de la imagen mientras no hay. */
@Composable
internal fun dvrMessage(): String? = if (UsbDvr.playing != null) stringResource(R.string.dvr_opening).takeIf { UsbDvr.frame == null } else when (UsbDvr.status) {
    DvrStatus.LIVE -> null
    DvrStatus.SEARCHING -> stringResource(R.string.dvr_searching)
    DvrStatus.NOT_FOUND -> stringResource(R.string.dvr_not_found)
    DvrStatus.NO_IMAGE -> stringResource(R.string.dvr_no_image)
}

/** La imagen de la DVR USB, girada [turn] grados, con videos de [minutes] (0 = los suyos); solo se lee mientras esto se ve. */
@Composable
internal fun DvrLive(turn: Int, minutes: Int, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    LifecycleStartEffect(Unit) {
        UsbDvr.watch(context, minutes)
        onStopOrDispose { UsbDvr.unwatch() }
    }
    Canvas(modifier.fillMaxSize()) {
        val image = UsbDvr.frame?.image ?: return@Canvas
        drawIntoCanvas { canvas ->
            val matrix = turned(turn, size.width, size.height)
            matrix.preScale(size.width / image.width, size.height / image.height)
            canvas.nativeCanvas.drawBitmap(image, matrix, null)
        }
    }
}

/** Antes de poder leerla: el permiso de archivos, o que este Android todavía no deja. true = ya se puede. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ColumnScope.DvrAccess(): Boolean {
    val context = LocalContext.current
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        Label(stringResource(R.string.dvr_android), Typography.small, LocalColors.current.textMuted)
        return false
    }
    var granted by remember { mutableStateOf(UsbDvr.canRead(context)) }
    val ask = rememberPermissionAsk(Manifest.permission.READ_EXTERNAL_STORAGE) { granted = it }
    if (granted) return true
    Label(stringResource(R.string.dvr_permission), Typography.small, LocalColors.current.textMuted)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        PermissionButtons(ask, stringResource(R.string.dvr_allow))
    }
    return false
}

/** Cómo graba la cámara en su tarjeta y los videos que lleva. */
@Composable
internal fun ColumnScope.DvrControls(d: Dependencies) {
    val c = LocalColors.current
    if (UsbDvr.playing != null) return Player()
    when (UsbDvr.outcome) {
        DvrOutcome.SAVED -> R.string.dvr_saved
        DvrOutcome.NOT_SAVED -> R.string.dvr_not_saved
        DvrOutcome.NOT_PLAYED -> R.string.dvr_not_played
        null -> null
    }?.let { Label(stringResource(it), Typography.small, c.textMuted) }
    if (UsbDvr.status != DvrStatus.LIVE && UsbDvr.videos == null) return
    UsbDvr.recording?.let { Label(stringResource(if (it) R.string.dvr_recording else R.string.dvr_not_recording), Typography.small, c.textMuted) }
    Label(stringResource(R.string.dvr_clip), Typography.body)
    Segmented(CLIP_MINUTES.map { it to stringResource(R.string.dvr_minutes, it) }, d.prefs.dvrMinutes, { minutes ->
        d.prefs.dvrMinutes = minutes
        // Su app manda la duración y enseguida grabar: así empieza a valer.
        UsbDvr.send(DvrCommand.clipMinutes(minutes), DvrCommand.record())
    })
    val videos = UsbDvr.videos ?: return
    Label(stringResource(R.string.dvr_videos), Typography.body)
    if (videos.isEmpty()) Label(stringResource(R.string.dvr_no_videos), Typography.small, c.textMuted)
    var shown by remember { mutableStateOf(VIDEOS_SHOWN) }
    // Guardar necesita además poder escribir archivos; si ya se dio leer, Android no vuelve a preguntar.
    var toSave by remember { mutableStateOf<DvrVideo?>(null) }
    val ask = rememberPermissionAsk(Manifest.permission.WRITE_EXTERNAL_STORAGE) { granted -> toSave?.takeIf { granted }?.let { UsbDvr.play(it, save = true) } }
    for (video in videos.take(shown)) VideoRow(video) {
        toSave = video
        ask.ask()
    }
    if (videos.size > shown) Button(stringResource(R.string.dvr_more), { shown += VIDEOS_SHOWN })
}

/** Los controles del video que se está viendo o guardando. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Player() {
    val time = DateUtils.formatElapsedTime(UsbDvr.second.toLong())
    Label(if (UsbDvr.saving) stringResource(R.string.dvr_saving, time) else time, Typography.body)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (!UsbDvr.saving) {
            Button(stringResource(R.string.dvr_back, SKIP_SECONDS), { UsbDvr.skip(-SKIP_SECONDS) })
            Button(stringResource(R.string.dvr_forward, SKIP_SECONDS), { UsbDvr.skip(SKIP_SECONDS) })
        }
        Button(stringResource(if (UsbDvr.saving) R.string.dvr_stop_saving else R.string.dvr_close), { UsbDvr.backToLive() }, primary = true)
    }
}

@Composable
private fun VideoRow(video: DvrVideo, onSave: () -> Unit) {
    val context = LocalContext.current
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Label(videoDate(context, video), Typography.body, modifier = Modifier.weight(1f))
        Button(stringResource(R.string.dvr_play), { UsbDvr.play(video) })
        Button(stringResource(R.string.dvr_save), onSave)
        Button(stringResource(if (video.protected) R.string.dvr_release else R.string.dvr_keep), { UsbDvr.protect(video, !video.protected) }, primary = video.protected)
    }
}

private fun videoDate(context: Context, v: DvrVideo): String {
    val date = GregorianCalendar(v.year, v.month - 1, v.day, v.hour, v.minute, v.second).time
    return DateFormat.getMediumDateFormat(context).format(date) + " · " + DateFormat.getTimeFormat(context).format(date)
}
