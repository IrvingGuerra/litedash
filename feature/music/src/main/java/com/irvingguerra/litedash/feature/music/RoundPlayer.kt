package com.irvingguerra.litedash.feature.music

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.irvingguerra.litedash.core.ui.Disc
import com.irvingguerra.litedash.core.ui.Icon
import com.irvingguerra.litedash.core.ui.Icons
import com.irvingguerra.litedash.core.ui.Label
import com.irvingguerra.litedash.core.ui.LocalColors
import com.irvingguerra.litedash.core.ui.LocalTextShadow
import com.irvingguerra.litedash.core.ui.Typography
import kotlin.math.sqrt

/**
 * La música en un círculo: la carátula lo llena, el avance es su orilla (con el reloj de 1 s de siempre) y el título y
 * los botones van en la mitad de abajo, donde el velo los deja leer.
 */
@Composable
internal fun BoxScope.RoundPlayer(repo: MusicRepository, song: Song?, label: String, artwork: Boolean, skip: Boolean, minimal: Boolean) {
    BoxWithConstraints(Modifier.fillMaxSize().padding(8.dp), contentAlignment = Alignment.Center) {
        val size = minOf(maxWidth, maxHeight)
        Box(Modifier.size(size), contentAlignment = Alignment.Center) {
            val cover = song?.artwork?.takeIf { artwork }
            val ring = song != null && song.durationMs > 0
            val inside = Modifier.fillMaxSize().padding(if (ring) RING * 2 else 0.dp)
            if (cover != null) {
                val image = remember(cover) { cover.asImageBitmap() }
                Box(inside.clip(CircleShape)) {
                    Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    Box(Modifier.fillMaxSize().background(VEIL))
                }
            } else Disc(inside) {
                Icon(Icons.music, LocalColors.current.textMuted, size * 0.16f, Modifier.align(Alignment.TopCenter).padding(top = size * 0.14f))
            }
            if (ring) ProgressRing(song)
            val c = LocalColors.current
            val colors = if (cover == null) c else remember(c) { c.copy(background = ON_LIGHT, text = Color.White, textMuted = Color.White.copy(alpha = 0.8f)) }
            val density = LocalDensity.current
            val shadow = if (cover == null) LocalTextShadow.current
            else remember(density) { with(density) { Shadow(Color.Black.copy(alpha = 0.6f), Offset(0f, 1.dp.toPx()), 4.dp.toPx()) } }
            CompositionLocalProvider(LocalColors provides colors, LocalTextShadow provides shadow, LocalHiddenLabel provides label) {
                val big = size >= BIG
                val button = if (big) 64.dp else 52.dp
                val play = if (minimal) button * 1.3f else button
                val gap = if (big) 10.dp else 0.dp
                val width = if (skip) play + (button + gap) * 2 else play
                val bottom = roundControlsBottom(size, width)
                // El título cabe en lo ancho que tiene el círculo a la altura de su renglón de arriba.
                val text = chord(size, maxOf(bottom, play + TEXT - bottom)) - 24.dp
                Column(
                    Modifier.align(Alignment.BottomCenter).padding(bottom = size / 2 - bottom),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Column(Modifier.widthIn(max = maxOf(text, size * 0.6f)), horizontalAlignment = Alignment.CenterHorizontally) {
                        if (song == null) SongText(repo, null, tall = false, label)
                        else {
                            Label(song.title, if (big) Typography.title else Typography.subtitle, maxLines = 1)
                            SongDetail(repo, song)
                        }
                    }
                    if (repo.phoneOnly) PhoneLinkButton(repo) else Controls(
                        repo, song?.playing == true, loading = song?.buffering == true, compact = !skip, size = button, playSize = play, gap = gap,
                        playBackground = if (minimal) Color.Transparent else colors.text, playColor = if (minimal) colors.text else colors.background,
                    )
                }
            }
        }
    }
}

/** El avance en la orilla del círculo, desde las 12. */
@Composable
private fun ProgressRing(song: Song) {
    val c = LocalColors.current
    val pos by rememberPosition(song)
    val done = (pos.toFloat() / song.durationMs).coerceIn(0f, 1f)
    Box(Modifier.fillMaxSize().drawBehind {
        val w = RING.toPx()
        val box = Size(size.width - w, size.height - w)
        drawArc(c.line, 0f, 360f, false, Offset(w / 2, w / 2), box, style = Stroke(w))
        drawArc(c.accent, -90f, 360f * done, false, Offset(w / 2, w / 2), box, style = Stroke(w, cap = StrokeCap.Round))
    })
}

/** Lo ancho de un círculo de diámetro [size] a [off] de su centro. */
internal fun chord(size: Dp, off: Dp): Dp {
    val r = size.value / 2
    return (2 * sqrt((r * r - off.value * off.value).coerceAtLeast(0f))).dp
}

/** Qué tan abajo del centro termina la fila de botones de [width]: lo más abajo que cabe entera en el círculo, con aire. */
internal fun roundControlsBottom(size: Dp, width: Dp): Dp {
    val r = size.value / 2 - RING.value * 2
    val half = width.value / 2
    return minOf(r * 0.74f, sqrt((r * r - half * half).coerceAtLeast(0f)) - 2f).coerceAtLeast(0f).dp
}

/** El widget más bajo (o angosto) que va redondo. */
internal val ROUND_MIN = 150.dp
private val BIG = 280.dp
private val RING = 5.dp
/** Lo alto del título, el artista y su separación. */
private val TEXT = 60.dp
private val VEIL = Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.05f), 0.35f to Color.Black.copy(alpha = 0.25f), 0.7f to Color.Black.copy(alpha = 0.72f), 1f to Color.Black.copy(alpha = 0.8f))
