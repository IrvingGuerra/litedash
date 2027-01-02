package com.irvingguerra.litedash.feature.music

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.Shader
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.irvingguerra.litedash.core.ui.Label
import com.irvingguerra.litedash.core.ui.LocalColors
import com.irvingguerra.litedash.core.ui.LocalTextShadow
import com.irvingguerra.litedash.core.ui.TilePadding
import com.irvingguerra.litedash.core.ui.softBlur
import com.irvingguerra.litedash.core.ui.Typography
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * De qué lado va el texto sobre la carátula: abajo (widget alto), a la izquierda (ancho) o, si a la izquierda no caben
 * los tres botones ([SMALL]), el título a la izquierda y los botones abajo, a todo lo ancho.
 */
internal enum class BleedSide { BOTTOM, LEFT, SMALL }

/** ¿Cabe la carátula a sangre en un widget de [width] × [height]? En los chicos se queda la carátula en su cuadro. */
internal fun bleedFits(width: Dp, height: Dp): Boolean = height >= BLEED_MIN_HEIGHT && width >= BLEED_MIN_WIDTH

/**
 * La tarjeta de música con piel de vidrio: la carátula llena toda la tarjeta y, del lado del texto, la misma carátula
 * desenfocada se funde con ella y lleva un velo oscuro para leer. La imagen se arma una vez por canción y tamaño,
 * fuera del hilo principal; nada por cuadro. El texto va en blanco con sombra (sobre una foto se lee en los dos temas).
 */
@Composable
internal fun CoverBleed(
    song: Song,
    label: String?,
    skip: Boolean,
    text: @Composable (tall: Boolean) -> Unit,
    controls: @Composable (Modifier, compact: Boolean) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val room = (maxWidth - maxHeight * ART_COVERED).coerceAtLeast(maxWidth * TEXT_MIN_SHARE)
        val side = when {
            maxWidth < maxHeight * 1.5f -> BleedSide.BOTTOM
            skip && room < COMPACT_BELOW -> BleedSide.SMALL
            else -> BleedSide.LEFT
        }
        val density = LocalDensity.current
        val w = with(density) { maxWidth.toPx() }.roundToInt()
        val h = with(density) { maxHeight.toPx() }.roundToInt()
        val image = rememberCoverBleed(song, side, w, h)
        image?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds) }
        val c = LocalColors.current
        val onImage = remember(c) { c.copy(background = ON_LIGHT, text = Color.White, textMuted = Color.White.copy(alpha = MUTED_ALPHA)) }
        val shadow = remember(density) { with(density) { Shadow(Color.Black.copy(alpha = SHADOW_ALPHA), Offset(0f, 1.dp.toPx()), 4.dp.toPx()) } }
        val tall = maxHeight > 150.dp
        CompositionLocalProvider(LocalColors provides onImage, LocalTextShadow provides shadow) {
            val title: @Composable () -> Unit = {
                if (label != null) Label(label.uppercase(), Typography.label, onImage.textMuted, 1, Modifier.padding(bottom = 2.dp))
                text(tall)
            }
            when (side) {
                BleedSide.BOTTOM -> Column(Modifier.fillMaxSize().padding(TilePadding), verticalArrangement = Arrangement.Bottom) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 6.dp)) { title() }
                    controls(Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp), !skip)
                }
                BleedSide.SMALL -> Column(Modifier.fillMaxSize().padding(TilePadding), verticalArrangement = Arrangement.Center) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 6.dp)) { title() }
                    controls(Modifier.align(Alignment.CenterHorizontally), false)
                }
                BleedSide.LEFT -> Box(Modifier.fillMaxSize()) {
                    // El texto ocupa lo que deja la carátula nítida de la derecha (puede pisar su orilla, que ya se fundió).
                    Column(Modifier.fillMaxHeight().width(room).padding(TilePadding).padding(start = 6.dp), verticalArrangement = Arrangement.Center) {
                        title()
                        controls(Modifier.padding(top = if (tall) 12.dp else 6.dp), !skip || room < COMPACT_BELOW)
                    }
                }
            }
        }
    }
}

/** La carátula armada para [song] a [w] × [h]; mientras se arma la nueva, se queda la de la canción anterior. */
@Composable
private fun rememberCoverBleed(song: Song, side: BleedSide, w: Int, h: Int): ImageBitmap? {
    var shown by remember { mutableStateOf<ImageBitmap?>(null) }
    val art = song.artwork
    // La llave es la canción y la huella de la carátula, no el Bitmap: cada play o pausa trae otra instancia de la
    // misma carátula, y Poweramp manda la canción nueva con la carátula anterior y la buena un momento después.
    LaunchedEffect(song.pkg, song.title, song.artist, artKey(art), side, w, h) {
        if (art == null || w <= 0 || h <= 0) return@LaunchedEffect
        shown = withContext(Dispatchers.Default) { runCatching { coverBleed(art, side, w, h).asImageBitmap() }.getOrNull() } ?: shown
    }
    return shown
}

/**
 * Huella barata de una carátula (tamaño y 16 puntos): la misma imagen en otra instancia da lo mismo; otra imagen, casi
 * siempre otra cosa. 0 = sin carátula o no se puede leer.
 */
internal fun artKey(art: Bitmap?): Int {
    if (art == null || art.width <= 0 || art.height <= 0) return 0
    return runCatching {
        var key = art.width * 31 + art.height
        for (y in 0 until ART_KEY_GRID) for (x in 0 until ART_KEY_GRID) {
            key = key * 31 + art.getPixel((2 * x + 1) * art.width / (2 * ART_KEY_GRID), (2 * y + 1) * art.height / (2 * ART_KEY_GRID))
        }
        key
    }.getOrDefault(System.identityHashCode(art))
}

/** El ícono sobre el círculo blanco de play, también con el tema claro. */
internal val ON_LIGHT = Color(0xFF15171A)

private const val ART_KEY_GRID = 4

/**
 * La imagen de la tarjeta, a lo más [BLEED_MAX] px de lado. Alta ([BleedSide.BOTTOM]): la carátula recortada al centro
 * llena la tarjeta y hacia abajo aparece la misma desenfocada, con velo. Ancha ([BleedSide.LEFT]): de fondo la carátula
 * desenfocada y con velo; a la derecha la carátula cuadrada y nítida a todo lo alto, que se funde hacia la izquierda
 * (estirada a lo ancho se veía borrosa).
 */
internal fun coverBleed(src: Bitmap, side: BleedSide, width: Int, height: Int): Bitmap {
    val scale = minOf(1f, BLEED_MAX.toFloat() / max(width, height))
    val w = max(1, (width * scale).roundToInt())
    val h = max(1, (height * scale).roundToInt())
    val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out)
    val filled = cropped(src, w, h)
    when (side) {
        BleedSide.BOTTOM -> {
            // La carátula tal cual: solo un velo abajo, donde va el texto.
            canvas.drawBitmap(filled, 0f, 0f, null)
            canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), Paint().apply { shader = eased(0f, h * 0.40f, 0f, h.toFloat(), rising = true, peak = VEIL ushr 24) })
        }
        BleedSide.LEFT, BleedSide.SMALL -> {
            val blurred = blurred(filled)
            canvas.drawBitmap(blurred, 0f, 0f, null)
            blurred.recycle()
            canvas.drawColor(BACKDROP_DIM)
            // La cuadrada nítida a la derecha, fundida en su orilla izquierda.
            val art = cropped(src, h, h)
            masked(art, eased(0f, 0f, h * ART_FADE, 0f, rising = true))
            canvas.drawBitmap(art, (w - h).toFloat(), 0f, null)
            art.recycle()
            val textEnd = (w - h * ART_COVERED).coerceAtLeast(w * TEXT_MIN_SHARE)
            canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), Paint().apply { shader = eased(0f, 0f, textEnd, 0f, rising = false, peak = VEIL ushr 24) })
            // Los botones pasan sobre la parte nítida: abajo también lleva velo.
            if (side == BleedSide.SMALL) canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), Paint().apply { shader = eased(0f, 0f, 0f, h.toFloat(), rising = true, peak = VEIL ushr 24) })
        }
    }
    filled.recycle()
    return out
}

/** [src] recortada al centro a la proporción de [w] × [h] y llevada a ese tamaño, sin deformar. */
private fun cropped(src: Bitmap, w: Int, h: Int): Bitmap {
    val aspect = w.toFloat() / h
    val crop = if (src.width.toFloat() / src.height > aspect) {
        val cw = (src.height * aspect).roundToInt()
        Rect((src.width - cw) / 2, 0, (src.width + cw) / 2, src.height)
    } else {
        val ch = (src.width / aspect).roundToInt()
        Rect(0, (src.height - ch) / 2, src.width, (src.height + ch) / 2)
    }
    val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    Canvas(out).drawBitmap(src, crop, Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG))
    return out
}

/** Desenfocada, solo para el fondo de la ancha (sin manchas cuadradas: un desenfoque de verdad a poca resolución). */
private fun blurred(src: Bitmap): Bitmap = softBlur(src, BLUR_WIDTH, BLUR_RADIUS)

/**
 * Un degradado de transparente a opaco ([rising]; si no, al revés) con curva suave en ambas puntas: uno recto deja ver
 * dónde empieza y dónde termina (una línea).
 */
private fun eased(x0: Float, y0: Float, x1: Float, y1: Float, rising: Boolean, peak: Int = 255): Shader {
    val stops = FloatArray(EASE_STOPS) { it / (EASE_STOPS - 1f) }
    val colors = IntArray(EASE_STOPS) {
        val t = stops[it]
        val a = t * t * (3f - 2f * t)
        ((if (rising) a else 1f - a) * peak).roundToInt() shl 24
    }
    return LinearGradient(x0, y0, x1, y1, colors, stops, Shader.TileMode.CLAMP)
}

private const val EASE_STOPS = 12

/** Deja de [bmp] solo lo que el degradado [alpha] marca como opaco. */
private fun masked(bmp: Bitmap, alpha: Shader) {
    Canvas(bmp).drawRect(0f, 0f, bmp.width.toFloat(), bmp.height.toFloat(), Paint().apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        shader = alpha
    })
}

/** El desenfoque: la copia chica de este ancho y su radio (≈ 1/8 del ancho por pasada). */
private const val BLUR_WIDTH = 72
private const val BLUR_RADIUS = 4

/** El lado más largo de la imagen armada (más no se nota en la tarjeta y gasta memoria). */
private const val BLEED_MAX = 640

/** El velo del lado del texto: negro al 45 % (la sombra del texto hace el resto). */
private const val VEIL = 0x73000000
private const val MUTED_ALPHA = 0.74f
private const val SHADOW_ALPHA = 0.5f

/** Ancha: cuánto de la carátula (en altos) se funde y cuánto de ella puede pisar el texto; el texto, al menos esta parte. */
private const val ART_FADE = 0.75f
private const val ART_COVERED = 0.8f
private const val TEXT_MIN_SHARE = 0.38f

/** Ancha: el fondo desenfocado, un poco más oscuro para que la carátula nítida resalte. */
private const val BACKDROP_DIM = 0x1A000000
private val COMPACT_BELOW = 300.dp
private val BLEED_MIN_HEIGHT = 140.dp
private val BLEED_MIN_WIDTH = 240.dp
