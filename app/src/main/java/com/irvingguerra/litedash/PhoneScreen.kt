package com.irvingguerra.litedash

import android.annotation.SuppressLint
import android.graphics.SurfaceTexture
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleStartEffect
import com.irvingguerra.litedash.core.ui.Button
import com.irvingguerra.litedash.core.ui.Card
import com.irvingguerra.litedash.core.ui.Icon
import com.irvingguerra.litedash.core.ui.IconButton
import com.irvingguerra.litedash.core.ui.Icons
import com.irvingguerra.litedash.core.ui.Label
import com.irvingguerra.litedash.core.ui.LocalColors
import com.irvingguerra.litedash.core.ui.TilePadding
import com.irvingguerra.litedash.core.ui.Typography
import com.irvingguerra.litedash.feature.dashboard.TileTypes
import com.irvingguerra.litedash.feature.link.PhoneLink
import com.irvingguerra.litedash.feature.link.PhoneMirror
import kotlinx.coroutines.delay
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Widget «Pantalla del celular» (PC3, PROTOCOLO_LINK §5n): lo que proyecta LiteDash Connect, solo para ver (PC-D3: sin
 * toque). Solo corre mientras se ve: la app al frente, la superficie lista y sin acomodar el inicio.
 */
@Composable
fun PhoneScreenTile(d: Dependencies, data: String, editing: Boolean) {
    val context = LocalContext.current
    // Sin vincular no se crea el enlace solo por tener el widget.
    val link = if (PhoneLink.isPaired(context)) d.phone else d.phoneIfCreated()
    val fill = WidgetFlags.value(data, WidgetFlags.PICTURE) == WidgetFlags.PICTURE_FILL
    Card(Modifier.fillMaxSize()) {
        val projection = link?.projection
        when {
            link == null || !link.paired -> Waiting(stringResource(R.string.phone_screen_pair))
            !link.connected -> Waiting(stringResource(R.string.phone_screen_offline))
            !link.canProject -> Waiting(stringResource(R.string.phone_screen_update))
            projection == null -> Waiting(stringResource(R.string.phone_screen_start))
            editing -> Waiting(stringResource(R.string.tile_phone_screen))
            else -> OneAtATime { Mirror(link, fill) }
        }
    }
}

/**
 * El celular empezó a proyectar y su widget no está en esta página: un aviso para verla ([onSee] con la página que tiene el
 * widget, o null = en grande). Antes no pasaba nada y parecía que no servía (reporte AE037C). La ✕ lo quita hasta que vuelva
 * a proyectar; al cerrar la vista en grande regresa (es el camino para volver a verla).
 */
@Composable
fun PhoneScreenNotice(d: Dependencies, onSee: (Int?) -> Unit) {
    // Sin celular vinculado no hay enlace que crear.
    val link = d.phoneIfCreated() ?: return
    if (link.projection == null || noticeClosed == link.projectionCount || d.dashboard.shown.any { it.type == TileTypes.PHONE_SCREEN }) return
    Notice(stringResource(R.string.tile_phone_screen), Icons.mobile, onClose = { noticeClosed = link.projectionCount }) {
        Button(stringResource(R.string.tires_see), {
            val page = d.dashboard.pageWhere { _, tiles -> tiles.any { it.type == TileTypes.PHONE_SCREEN } }
            noticeClosed = noticeClosedAfterSee(page, noticeClosed, link.projectionCount)
            onSee(page)
        }, primary = true)
    }
}

/** Lo que queda en [noticeClosed] tras «Ver»: con su widget en otra página ([page]) el aviso ya cumplió; en grande (null) no se cierra. */
internal fun noticeClosedAfterSee(page: Int?, closed: Int, projection: Int) = if (page == null) closed else projection

/** La última proyección ([PhoneLink.projectionCount]) cuyo aviso se cerró o llevó a su widget; 0 = ninguna. */
private var noticeClosed by mutableIntStateOf(0)

/** La pantalla del celular en grande (sin tener su widget puesto). Se cierra sola al dejar de proyectar. */
@Composable
fun PhoneExpanded(d: Dependencies, close: () -> Unit, modifier: Modifier = Modifier) {
    val link = d.phoneIfCreated()
    val on = link?.projection != null
    LaunchedEffect(on) { if (!on) close() }
    Box(modifier.fillMaxSize()) {
        Card(Modifier.fillMaxSize()) { if (link != null && on) OneAtATime { Mirror(link, fill = false) } }
        IconButton(
            Icons.close, close, Modifier.align(Alignment.TopEnd).padding(8.dp), size = 56.dp,
            background = LocalColors.current.surfaceHigh, label = stringResource(R.string.close),
        )
    }
}

/** El celular manda un solo video: si hay dos widgets a la vista, lo muestra el primero y el otro espera su turno. */
@Composable
private fun OneAtATime(content: @Composable () -> Unit) {
    val me = remember { Any() }
    LaunchedEffect(mirrorOwner) { if (mirrorOwner == null) mirrorOwner = me }
    DisposableEffect(Unit) { onDispose { if (mirrorOwner === me) mirrorOwner = null } }
    if (mirrorOwner === me) content() else Waiting(stringResource(R.string.tile_phone_screen))
}

private var mirrorOwner by mutableStateOf<Any?>(null)

/** El ícono del celular y qué falta para verlo. */
@Composable
private fun Waiting(text: String) {
    val c = LocalColors.current
    Column(
        Modifier.fillMaxSize().padding(TilePadding),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(Icons.mobile, c.textMuted, 40.dp)
        Spacer(Modifier.height(10.dp))
        Label(text, Typography.small.copy(textAlign = TextAlign.Center), c.textMuted, maxLines = 3)
    }
}

/** El video: [fill] llena el widget recortando; si no, se ve completo con franjas. */
@Composable
private fun Mirror(link: PhoneLink, fill: Boolean) {
    var surface by remember { mutableStateOf<Surface?>(null) }
    var started by remember { mutableStateOf(false) }
    var mirror by remember { mutableStateOf<PhoneMirror?>(null) }
    LifecycleStartEffect(Unit) {
        started = true
        onStopOrDispose { started = false }
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black).clipToBounds(), contentAlignment = Alignment.Center) {
        val density = LocalDensity.current
        val boxW = constraints.maxWidth
        val boxH = constraints.maxHeight
        val ready = surface
        DisposableEffect(ready, started) {
            val next = if (ready != null && started) PhoneMirror(link, ready, max(boxW, boxH)).also { it.start() } else null
            mirror = next
            onDispose {
                next?.stop()
                mirror = null
            }
        }
        val video = mirror?.video
        // Hasta saber el tamaño del video, todo el widget.
        val (w, h) = if (video == null) boxW to boxH else {
            val scale = if (fill) max(boxW.toFloat() / video.width, boxH.toFloat() / video.height)
            else min(boxW.toFloat() / video.width, boxH.toFloat() / video.height)
            (video.width * scale).roundToInt() to (video.height * scale).roundToInt()
        }
        AndroidView(
            factory = { ctx ->
                TextureView(ctx).apply {
                    isOpaque = true
                    surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                        // La superficie se suelta en onSurfaceTextureDestroyed.
                        @SuppressLint("Recycle")
                        override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
                            surface = Surface(texture)
                        }

                        override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) = Unit

                        override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
                            // El decodificador se suelta (DisposableEffect) antes de soltar su superficie.
                            val old = surface
                            surface = null
                            mirror?.stop()
                            old?.release()
                            return true
                        }

                        override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit
                    }
                }
            },
            modifier = with(density) { Modifier.requiredSize(w.toDp(), h.toDp()) },
        )
        if (mirror?.showing != true) Label(stringResource(R.string.phone_screen_loading), Typography.small, Color.White.copy(alpha = 0.7f))
        else MirrorNotice()
    }
}

/** «Úsala para mapas y música» (PC-D4): una vez por arranque de LiteDash, unos segundos. */
@Composable
private fun MirrorNotice() {
    var visible by remember { mutableStateOf(!noticeShown) }
    LaunchedEffect(Unit) {
        if (!visible) return@LaunchedEffect
        noticeShown = true
        delay(NOTICE_MS)
        visible = false
    }
    if (visible) Box(Modifier.fillMaxSize().padding(10.dp), contentAlignment = Alignment.BottomCenter) {
        Label(
            stringResource(R.string.phone_screen_notice), Typography.small, Color.White,
            modifier = Modifier.background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(50)).padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
}

private var noticeShown = false
private const val NOTICE_MS = 6_000L
