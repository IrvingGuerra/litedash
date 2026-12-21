package com.irvingguerra.litedash.feature.apps

import com.irvingguerra.litedash.core.ui.Radius
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import com.irvingguerra.litedash.core.ui.Label
import com.irvingguerra.litedash.core.ui.LocalColors
import com.irvingguerra.litedash.core.ui.Typography
import java.text.Normalizer
import java.util.Locale

private val ICON_SIZE = 56.dp

/** Lo más angosta que se hace una casilla en automático. */
private val MIN_CELL = 112.dp

/**
 * Lista compartida de apps; mientras la pantalla se ve, se actualiza sola al instalar o quitar
 * apps. Null mientras carga la primera vez (o si Android no la dio: se vuelve a pedir al volver a la vista).
 */
@Composable
fun rememberApps(repo: AppRepository): List<App>? {
    LifecycleStartEffect(repo) {
        repo.watch()
        onStopOrDispose { repo.unwatch() }
    }
    return repo.apps
}

// Acentos y demás marcas: compilada una sola vez, no en cada llamada.
private val MARKS = Regex("\\p{Mn}+")

/** Sin acentos ni mayúsculas: "musica" encuentra "Música". */
fun normalize(text: String) =
    Normalizer.normalize(text, Normalizer.Form.NFD).replace(MARKS, "").lowercase(Locale.ROOT)

@Composable
fun AppGrid(
    repo: AppRepository,
    apps: List<App>,
    query: String,
    onClick: (App) -> Unit,
    modifier: Modifier = Modifier,
    onLongPress: ((App) -> Unit)? = null,
    marked: Set<String> = emptySet(),
    badged: ((pkg: String) -> Boolean)? = null,
    /** Columnas fijas; 0 = las que quepan (de [MIN_CELL] en adelante). */
    columns: Int = 0,
) {
    val filter = remember(query) { normalize(query.trim()) }
    // Los nombres se normalizan una vez por lista, no en cada tecla.
    val names = remember(apps) { apps.map { normalize(it.name) } }
    val list = remember(apps, names, filter) { if (filter.isEmpty()) apps else apps.filterIndexed { i, _ -> filter in names[i] } }
    val c = LocalColors.current
    LazyVerticalGrid(
        columns = if (columns > 0) GridCells.Fixed(columns) else GridCells.Adaptive(MIN_CELL),
        modifier = modifier,
        contentPadding = PaddingValues(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(list, key = { it.key }) { app ->
            Column(
                Modifier
                    .clip(RoundedCornerShape(Radius.card))
                    .then(if (app.key in marked) Modifier.background(c.surfaceHigh) else Modifier)
                    .combinedClickable(onClick = { onClick(app) }, onLongClick = onLongPress?.let { { it(app) } })
                    .padding(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                AppIcon(repo, app, ICON_SIZE, badged = badged)
                Spacer(Modifier.height(6.dp))
                Label(app.name, Typography.small.copy(textAlign = TextAlign.Center), c.textMuted, maxLines = 1)
            }
        }
    }
}

/**
 * El ícono de una app. [badged] (por paquete): pone el punto de avisos sin atender; se pregunta al dibujar, así un aviso
 * nuevo solo redibuja el ícono, sin recomponerlo.
 */
@Composable
fun AppIcon(repo: AppRepository, app: App, side: Dp, modifier: Modifier = Modifier, badged: ((pkg: String) -> Boolean)? = null) {
    val sidePx = with(LocalDensity.current) { side.roundToPx() }
    // Ya en memoria se pinta en el primer cuadro (sin el cuadro gris al desplazarse); si no, se lee fuera del hilo principal.
    val cached = remember(app, sidePx) { repo.cachedIcon(app, sidePx)?.asImageBitmap() }
    val loaded by produceState<ImageBitmap?>(null, app, sidePx) {
        value = null
        if (cached == null) value = repo.icon(app, sidePx)?.asImageBitmap()
    }
    val c = LocalColors.current
    Box(modifier.size(side).then(if (badged != null) Modifier.notificationBadge(c.accent, c.background) { badged(app.pkg) } else Modifier)) {
        val bmp = cached ?: loaded
        if (bmp != null) {
            Image(bmp, contentDescription = app.name, Modifier.size(side))
        } else {
            Box(Modifier.size(side).clip(RoundedCornerShape(side / 4)).background(c.surfaceHigh))
        }
    }
}

/**
 * El punto de avisos: color de acento, arriba a la derecha, con un borde fino del color del fondo para que se distinga
 * sobre cualquier ícono; proporcional al ícono y sin animar. [shown] se lee al dibujar.
 */
private fun Modifier.notificationBadge(dot: Color, ring: Color, shown: () -> Boolean) = drawWithContent {
    drawContent()
    if (!shown()) return@drawWithContent
    val r = size.minDimension * BADGE_RADIUS
    val center = Offset(size.width - r, r)
    drawCircle(ring, r, center)
    drawCircle(dot, r * BADGE_INNER, center)
}

/** Radio del punto (con su borde) respecto al lado del ícono, y la parte que es color (el resto es el borde). */
private const val BADGE_RADIUS = 0.14f
private const val BADGE_INNER = 0.75f
