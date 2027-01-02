package com.irvingguerra.litedash.feature.music

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.irvingguerra.litedash.core.ui.Button
import com.irvingguerra.litedash.core.ui.Card
import com.irvingguerra.litedash.core.ui.Disc
import com.irvingguerra.litedash.core.ui.Radius
import com.irvingguerra.litedash.core.ui.Icon
import com.irvingguerra.litedash.core.ui.IconButton
import com.irvingguerra.litedash.core.ui.Icons
import com.irvingguerra.litedash.core.ui.Label
import com.irvingguerra.litedash.core.ui.LocalColors
import com.irvingguerra.litedash.core.ui.LocalPlainCard
import com.irvingguerra.litedash.core.ui.LocalCardLook
import com.irvingguerra.litedash.core.ui.TilePadding
import com.irvingguerra.litedash.core.ui.Segmented
import com.irvingguerra.litedash.core.ui.Typography
import com.irvingguerra.litedash.core.ui.horizontalSwipe

// Partes que comparten la pieza de música y la música en grande.

/** Carátula con esquinas [radius]; sin carátula, [icon] (la música o la radio). Con [bare], sin su cuadro gris detrás. */
@Composable
internal fun Artwork(song: Song?, modifier: Modifier, radius: Dp, icon: ImageVector = Icons.music, bare: Boolean = false) {
    val c = LocalColors.current
    BoxWithConstraints(modifier.clip(RoundedCornerShape(radius)).background(if (bare) Color.Transparent else c.surfaceHigh), contentAlignment = Alignment.Center) {
        val bmp = song?.artwork
        if (bmp != null) {
            Image(bmp.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            Icon(icon, c.textMuted, (minOf(maxWidth, maxHeight) * 0.4f).coerceAtMost(if (bare) 120.dp else 56.dp))
        }
    }
}

/**
 * Anterior, play/pausa y siguiente; [compact] deja solo play/pausa. Con [loading]
 * (conectando) se ve pausa, porque tocarlo cancela la carga. [lens] es la vista que
 * controla: la música (por omisión) o la radio. [playBackground] y [playColor] pintan el
 * círculo de play; [skipBackground], el de anterior y siguiente.
 */
@Composable
internal fun Controls(
    repo: MusicRepository,
    playing: Boolean,
    modifier: Modifier = Modifier,
    loading: Boolean = false,
    compact: Boolean = false,
    size: Dp = 56.dp,
    playSize: Dp = 56.dp,
    gap: Dp = 0.dp,
    lens: MusicRepository.Lens = repo.music,
    playBackground: Color = LocalColors.current.primary,
    playColor: Color = LocalColors.current.onPrimary,
    skipBackground: Color = Color.Transparent,
) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        if (!compact) IconButton(Icons.previous, { lens.previous() }, size = size, background = skipBackground)
        if (!compact) Spacer(Modifier.width(gap))
        IconButton(if (playing || loading) Icons.pause else Icons.play, { lens.toggle(shownPlaying = playing || loading) }, size = playSize, background = playBackground, color = playColor)
        if (!compact) Spacer(Modifier.width(gap))
        if (!compact) IconButton(Icons.next, { lens.next() }, size = size, background = skipBackground)
    }
}

/** La pista de avance: fondo y la parte recorrida ([fraction] de 0 a 1). */
@Composable
internal fun ProgressTrack(fraction: Float, height: Dp, modifier: Modifier = Modifier) {
    val c = LocalColors.current
    Box(modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(height / 2)).background(c.line)) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(fraction).background(c.primary))
    }
}

/**
 * Qué decir debajo del título cuando la app no manda artista: en Bluetooth, el celular
 * conectado (o que lo conecte); en la radio, nada (la estación ya es el título); en lo demás, "sin datos".
 */
@Composable
internal fun subtitleFor(repo: MusicRepository, song: Song): String = when {
    song.artist.isNotBlank() -> song.artist
    song.source == SourceKind.BLUETOOTH -> repo.bluetoothDevice ?: stringResource(R.string.bluetooth_connect_phone)
    repo.isRadio(song.pkg) -> ""
    else -> stringResource(R.string.no_song_info)
}

/** Nombre corto del método de música (Archivos, Bluetooth, App). */
@Composable
fun MusicMode.label(): String = stringResource(
    when (this) {
        MusicMode.FILES -> R.string.source_files
        MusicMode.BLUETOOTH -> R.string.source_bluetooth
        MusicMode.APP -> R.string.mode_app
    },
)

/**
 * De dónde suena la música, arriba de la música en grande: Archivos, Bluetooth o App (con App, el nombre de
 * tu app), y ahí mismo se cambia (lo mismo que en Ajustes → Apps → Música).
 */
@Composable
internal fun ModePicker(repo: MusicRepository, modifier: Modifier = Modifier) {
    val app = repo.preferred?.let(repo::appName)?.ifBlank { null }
    Segmented(
        MusicMode.entries.map { it to if (it == MusicMode.APP && app != null) app else it.label() },
        repo.mode, { repo.mode = it }, modifier, check = true,
    )
}

/** La vista de [piece] cuenta como usuaria de [repo] mientras está en pantalla (lo suyo corre solo entonces). */
@Composable
internal fun UseRepo(repo: MusicRepository, piece: SoundPiece) {
    DisposableEffect(repo, piece) {
        repo.use(piece)
        onDispose { repo.release(piece) }
    }
}

/**
 * La base de las piezas Música y Radio. Se acomoda a su tamaño: chica es una fila con carátula
 * y play (o los tres botones si cabe); alta y no tan ancha, carátula arriba y lo demás abajo.
 * Un toque fuera de los botones la abre en grande ([onOpen]). [revision] cambia al volver a la
 * app, para notar si el usuario acaba de dar el permiso. [label] es la etiqueta chica arriba del
 * texto (de dónde suena; se omite si no cabe), [text] lo escrito y [controls] los botones (con
 * [Modifier] y si van compactos). Con [tinted], la carátula tiñe la tarjeta. La biblioteca y las
 * estaciones no van aquí (aunque el widget sea grande): viven en la pantalla Música.
 */
@Composable
internal fun MediaTile(
    repo: MusicRepository,
    revision: Int,
    modifier: Modifier,
    song: Song?,
    /** Qué pieza es: si la calibración del sonido le pregunta algo, va en su lugar ([SoundCheckPrompt]). */
    piece: SoundPiece,
    icon: ImageVector,
    title: String,
    explain: String,
    label: String?,
    text: @Composable (tall: Boolean) -> Unit,
    controls: @Composable (Modifier, compact: Boolean) -> Unit,
    /** Sin acceso a notificaciones no se ve nada (Archivos y el Bluetooth de Android no lo necesitan). */
    needsAccess: Boolean = true,
    /** Opciones del widget: con carátula y con anterior/siguiente (sin ellos, solo play/pausa). */
    artwork: Boolean = true,
    skip: Boolean = true,
    tinted: Boolean = false,
    /** La carátula sola: cuadrada, sin cuadro detrás, sin teñir la tarjeta ni llenarla (opción del widget). */
    bareCover: Boolean = false,
    /** La carátula llena la tarjeta aunque no sea de vidrio (opción del widget). */
    fullCover: Boolean = false,
    /** En lugar de la tarjeta con su acomodo, este dibujo (la música redonda). */
    disc: (@Composable BoxScope.() -> Unit)? = null,
    /** Un toque fuera de los botones: la pantalla Música en grande. */
    onOpen: (() -> Unit)? = null,
    /** Deslizar a lo ancho: siguiente y anterior, igual que sus botones (también sin datos de la canción). */
    onNext: (() -> Unit)? = null,
    onPrevious: (() -> Unit)? = null,
    /** Un dibujo encima del contenido, dentro de la tarjeta (las ondas de la música). */
    overlay: (@Composable BoxScope.() -> Unit)? = null,
) {
    UseRepo(repo, piece)
    val permission = remember(revision, needsAccess) { !needsAccess || repo.hasPermission().also { if (it) repo.recheck() } }
    val check = repo.soundCheckFor(piece)
    // Sin controles (sin permiso), con la pregunta del sonido a la vista o con anterior/siguiente apagados en las
    // opciones del widget ("solo play/pausa"), no se desliza.
    val swipe = Modifier.horizontalSwipe(onNext.takeIf { skip && permission && check == null }, onPrevious)
    Card(modifier.fillMaxSize().then(swipe), onClick = onOpen.takeIf { permission }) {
        if (!permission) return@Card if (disc != null) RoundNoPermission(repo, icon, title, explain) else NoPermission(repo, icon, title, explain)
        if (check != null) {
            return@Card Box(Modifier.fillMaxSize().padding(TilePadding), contentAlignment = Alignment.CenterStart) { SoundCheckPrompt(repo, check) }
        }
        if (disc != null) return@Card disc()
        if (tinted && !bareCover && !LocalPlainCard.current) song?.let { ArtworkTint(it) }
        // Con piel de vidrio, si así se eligió, o si en su cuadro quedaría muy chica (Irving, 2027-01-01), la carátula
        // llena la tarjeta ([CoverBleed]). La radio, no: ahí son logos.
        val cover = song?.takeIf { artwork && !bareCover && it.artwork != null && !LocalPlainCard.current }
        val always = fullCover || LocalCardLook.current.style.see
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val fills = always || tinted && coverIsTiny(maxWidth - TilePadding * 2, maxHeight - TilePadding * 2)
            if (cover != null && fills && bleedFits(maxWidth, maxHeight)) return@BoxWithConstraints CoverBleed(cover, label, skip, text, controls)
            BoxWithConstraints(Modifier.fillMaxSize().padding(TilePadding)) {
                val tall = maxHeight > 150.dp
                // La etiqueta solo si deja lugar al título, el subtítulo y la barra.
                val labeled: @Composable () -> Unit = {
                    val shown = label != null && (tall || maxHeight >= LABEL_MIN)
                    if (shown) Label(label.uppercase(), Typography.label, LocalColors.current.textMuted, 1, Modifier.padding(bottom = 2.dp))
                    // Si no cupo, la app va en la línea de abajo ([SongDetail]): siempre se sabe qué suena.
                    CompositionLocalProvider(LocalHiddenLabel provides label.takeIf { !shown }) { text(tall) }
                }
                if (tall && maxWidth < maxHeight * 1.5f) {
                    // Una columna del tablero: carátula arriba, el resto abajo y centrado.
                    return@BoxWithConstraints Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        // La carátula toma lo que sobra arriba; si es una rendija (se veía cortada) o no se quiere, el título
                        // y los botones van al centro de la columna.
                        if (artwork) BoxWithConstraints(Modifier.fillMaxWidth().weight(1f, fill = false)) {
                            if (maxHeight >= ARTWORK_MIN) {
                                if (bareCover) Artwork(song, Modifier.align(Alignment.Center).size(minOf(maxWidth, maxHeight)), Radius.inner, icon, bare = true)
                                else Artwork(song, Modifier.fillMaxSize(), Radius.inner, icon)
                            }
                        }
                        Column(Modifier.fillMaxWidth().padding(start = 6.dp, end = 6.dp, top = 14.dp)) { labeled() }
                        controls(Modifier.padding(top = 8.dp), !skip)
                    }
                }
                // Mediana y angosta (en fila el título no se leería): carátula chica junto al título y los botones abajo,
                // al centro ([top] = lo que los separa).
                val stacked: @Composable (Dp) -> Unit = { top ->
                    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Artwork(song, Modifier.size(ARTWORK_ROW_MIN), Radius.inner, icon, bareCover)
                            Column(Modifier.weight(1f).padding(start = 12.dp)) { labeled() }
                        }
                        controls(Modifier.align(Alignment.CenterHorizontally).padding(top = top), !skip)
                    }
                }
                if (artwork && !tall && coverIsTiny(maxWidth, maxHeight)) return@BoxWithConstraints stacked(8.dp)
                // Angosta (la fila de abajo en 7"): solo play/pausa, para que el título se lea.
                val compact = !skip || !tall && maxWidth < 400.dp
                // Carátula cuadrada con esquinas, dentro de la tarjeta: se achica a lo que deje libre el título (y los
                // botones, si van al lado) en vez de desaparecer; solo se quita si quedaría más chica que el mínimo.
                val text = if (tall) TALL_TEXT_MIN else if (compact) 170.dp else 230.dp
                val art = minOf(maxHeight, 240.dp, maxWidth - text)
                val withArtwork = artwork && art >= if (tall) ARTWORK_MIN else ARTWORK_ROW_MIN
                // Alta pero sin ancho para la carátula a un lado: una chica junto al título y los botones abajo, al centro.
                if (artwork && tall && !withArtwork && maxHeight >= STACKED_TALL_MIN) return@BoxWithConstraints stacked(10.dp)
                Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                    if (withArtwork) Artwork(song, Modifier.size(art), Radius.inner, icon, bareCover)
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp), verticalArrangement = Arrangement.Center) {
                        labeled()
                        if (tall) {
                            Spacer(Modifier.height(12.dp))
                            // Sin carátula al lado, los botones al centro del widget (con ella, bajo el título).
                            controls(if (withArtwork) Modifier else Modifier.align(Alignment.CenterHorizontally), !skip)
                        }
                    }
                    if (!tall) controls(Modifier, compact)
                }
            }
        }
        // Encima de todo y sin recibir toques: las ondas de la música.
        overlay?.invoke(this)
    }
}

/**
 * Con Archivos, play sin nada que tocar llama [open] (abre la biblioteca) mientras [enabled]. El inicio
 * lo registra siempre (abre la pantalla Música) y la pantalla Música encima mientras está abierta.
 */
@Composable
fun OnFilesEmpty(repo: MusicRepository, enabled: Boolean, open: () -> Unit) {
    DisposableEffect(repo, enabled) {
        // La de antes (otra vista: pantalla dividida o la vista previa de las opciones) se regresa al irse esta.
        val previous = repo.onFilesEmpty
        if (enabled) repo.onFilesEmpty = open
        onDispose { if (repo.onFilesEmpty === open) repo.onFilesEmpty = previous }
    }
}

/**
 * Lo que necesita la columna del título con los tres controles abajo, la carátula más chica que vale la
 * pena y la altura desde la que cabe la etiqueta arriba del texto.
 */
private val TALL_TEXT_MIN = 200.dp
private val ARTWORK_MIN = 72.dp
/** Desde este alto, un widget alto y angosto lleva la carátula chica junto al título (con el avance y sus tiempos). */
private val STACKED_TALL_MIN = 190.dp
/** En fila (título y botones al lado) la carátula puede ser más chica: junto al texto se ve bien. */
private val ARTWORK_ROW_MIN = 52.dp
/** Desde este alto y hasta este ancho, el widget pone los botones abajo del título (ver [MediaTile]). */
private val STACKED_MIN_HEIGHT = 116.dp
private val STACKED_MAX_WIDTH = 320.dp

/** ¿Mediana y angosta? Ahí la carátula va en [ARTWORK_ROW_MIN], junto al título. Medidas sin el margen. */
internal fun coverIsTiny(width: Dp, height: Dp): Boolean = height >= STACKED_MIN_HEIGHT && height <= 150.dp && width < STACKED_MAX_WIDTH

/** En grande: ancha desde aquí (carátula a un lado); arriba solo si queda de [ARTWORK_ABOVE_MIN] o más; si no, chica junto al título. */
private val WIDE_MIN = 480.dp
private val ARTWORK_ABOVE_MIN = 140.dp
private val ARTWORK_SMALL = 96.dp
/** Más bajo que esto, la vista muy baja (ver [NowPlaying]), con la carátula hasta [ARTWORK_SHORT]. */
private val SHORT_MAX = 190.dp
private val ARTWORK_SHORT = 140.dp
private val LABEL_MIN = 88.dp

/**
 * El color promedio de la carátula de [song] en degradado suave desde la esquina superior izquierda (como Apple
 * Music); sin carátula, nada. Con la piel de vidrio tampoco (como el clima, #33): sobre el cristal se veía como una
 * tarjeta de otro color y el contraste del texto se calcula sin él.
 */
@Composable
private fun ArtworkTint(song: Song) {
    if (LocalCardLook.current.style.see) return
    val artwork = song.artwork ?: return
    val dark = LocalColors.current.dark
    // Una vez por carátula: se reduce a 16×16 y se promedia (si no se puede leer, sin tinte). La llave es la
    // canción y la huella de la carátula ([artKey]), no el Bitmap: cada play o pausa trae otra instancia de la misma.
    val average = remember(song.pkg, song.title, song.artist, artKey(artwork)) { runCatching { averageColor(artwork) }.getOrNull() } ?: return
    val brush = remember(average, dark) {
        Brush.linearGradient(listOf(average.copy(alpha = if (dark) 0.30f else 0.22f), Color.Transparent), Offset.Zero, Offset.Infinite)
    }
    Box(Modifier.fillMaxSize().background(brush))
}

private fun averageColor(bmp: Bitmap): Color {
    val side = 16
    val pixels = IntArray(side * side)
    Bitmap.createScaledBitmap(bmp, side, side, true).getPixels(pixels, 0, side, 0, 0, side, side)
    var r = 0
    var g = 0
    var b = 0
    for (p in pixels) {
        r += p shr 16 and 0xFF
        g += p shr 8 and 0xFF
        b += p and 0xFF
    }
    return Color(r / pixels.size, g / pixels.size, b / pixels.size)
}

/** Sin acceso a notificaciones: qué hace la pieza y el botón para activarlo. */
@Composable
private fun NoPermission(repo: MusicRepository, icon: ImageVector, title: String, explain: String) {
    val c = LocalColors.current
    Row(
        Modifier.fillMaxSize().padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Icon(icon, c.accent, 32.dp)
        Column(Modifier.weight(1f)) {
            Label(title, Typography.subtitle, maxLines = 1)
            Label(explain, Typography.small, c.textMuted, maxLines = 2)
        }
        Button(stringResource(R.string.enable), { repo.requestPermission() }, primary = true)
    }
}

/** [NoPermission] en el círculo de [RoundPlayer]; la explicación, solo si cabe. */
@Composable
private fun RoundNoPermission(repo: MusicRepository, icon: ImageVector, title: String, explain: String) {
    BoxWithConstraints(Modifier.fillMaxSize().padding(8.dp), contentAlignment = Alignment.Center) {
        val size = minOf(maxWidth, maxHeight)
        Disc(Modifier.size(size)) {
            Column(
                Modifier.width(size * 0.76f), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val c = LocalColors.current
                Icon(icon, c.accent, 28.dp)
                Label(title, Typography.subtitle, maxLines = 1)
                if (size >= 240.dp) Label(explain, Typography.small, c.textMuted, maxLines = 2)
                Button(stringResource(R.string.enable), { repo.requestPermission() }, primary = true)
            }
        }
    }
}

/** Título de lo que suena y, debajo, [SongDetail]. */
@Composable
internal fun SongLines(repo: MusicRepository, song: Song, tall: Boolean) {
    Label(song.title, if (tall) Typography.title else Typography.subtitle, maxLines = 1)
    SongDetail(repo, song)
}

/**
 * La etiqueta de la fuente (la app) cuando la tarjeta es tan baja que no cupo arriba: [SongDetail] la agrega
 * a su línea. null = ya se ve arriba.
 */
internal val LocalHiddenLabel = compositionLocalOf<String?> { null }

/** Debajo del título: el error, "Conectando…" o el artista (con la app si no cupo arriba). */
@Composable
internal fun SongDetail(repo: MusicRepository, song: Song) {
    val c = LocalColors.current
    val error = song.error
    when {
        error != null -> Label(error, Typography.small, c.danger, maxLines = 1)
        song.buffering -> Label(stringResource(R.string.player_connecting), Typography.small, c.textMuted, maxLines = 1)
        else -> {
            // Sin canción (Bluetooth sin datos) el título ya es la app: no repetirla.
            val detail = subtitleFor(repo, song).takeIf { it != song.title }
            val app = LocalHiddenLabel.current?.takeIf { it != song.title && it != detail }
            Label(listOfNotNull(detail?.ifBlank { null }, app).joinToString(" · "), Typography.small, c.textMuted, maxLines = 1)
        }
    }
}

/**
 * La base de la música y la radio en grande: la tarjeta (teñida con la carátula de [tint], como el widget) con
 * su margen. [content] va en una columna que llena la tarjeta.
 */
@Composable
internal fun ExpandedCard(repo: MusicRepository, piece: SoundPiece, modifier: Modifier, tint: Song? = null, content: @Composable ColumnScope.() -> Unit) {
    UseRepo(repo, piece)
    Card(modifier.fillMaxSize()) {
        if (tint != null && !LocalPlainCard.current) ArtworkTint(tint)
        Column(Modifier.fillMaxSize().padding(20.dp)) { content() }
    }
}

/** Las medidas de anterior/siguiente ([size]), play y su separación en la vista en grande. */
internal class ControlSizes(val size: Dp, val play: Dp, val gap: Dp)

/** Los botones de la música y la radio en grande según el lugar ([wide] = la vista ancha, ver [LocalWide]). */
internal fun ControlsFit.sizes(wide: Boolean) = when {
    this != ControlsFit.FULL -> ControlSizes(52.dp, 60.dp, 8.dp)
    wide -> ControlSizes(72.dp, 88.dp, 36.dp)
    else -> ControlSizes(64.dp, 76.dp, 12.dp)
}

/** Cuánto lugar tienen los controles de la vista en grande (ver [NowPlaying]). */
internal enum class ControlsFit {
    /** Todo: barra para adelantar, botones grandes y los botones propios de la app. */
    FULL,
    /** Lo mismo con botones más chicos y menos aire. */
    COMPACT,
    /** Pantallas muy bajas (un celular acostado): solo anterior, play y siguiente, chicos. */
    MINI,
}

/**
 * Carátula, [title] y [controls] en lo que quede de la tarjeta, en pantallas acostadas y paradas. Primero se
 * aparta lo que necesitan título y controles ([detailsHeight]) y la carátula toma lo que sobra: nunca tapa el
 * título ni aplasta los botones.
 * - Ancha: carátula a un lado y título con controles al otro.
 * - Alta con lugar: carátula arriba, título y controles abajo.
 * - Alta sin lugar: carátula chica junto al título y los controles abajo a todo lo ancho.
 * - Muy baja: carátula a un lado y, junto a ella, el título en una línea y los controles chicos.
 */
@Composable
internal fun ColumnScope.NowPlaying(
    song: Song?,
    icon: ImageVector,
    detailsHeight: Dp,
    title: @Composable (Modifier, compact: Boolean) -> Unit,
    /** Deslizar sobre la carátula: siguiente y anterior ([horizontalSwipe]: siguiente a la izquierda; null = no se desliza). */
    onNext: (() -> Unit)? = null,
    onPrevious: (() -> Unit)? = null,
    /** La letra en el lugar de la carátula, donde la carátula va grande; null = la carátula. */
    lyrics: Lyrics? = null,
    /** Avisa si la carátula va grande, donde cabe la letra. */
    onLargeCover: (Boolean) -> Unit = {},
    controls: @Composable ColumnScope.(ControlsFit) -> Unit,
) {
    val artModifier = Modifier.horizontalSwipe(onNext, onPrevious)
    val cover: @Composable (Modifier) -> Unit = { m ->
        if (lyrics != null && song != null) LyricsPanel(lyrics, song, m, Radius.card) else Artwork(song, m, Radius.card, icon)
    }
    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
        val width = maxWidth
        val height = maxHeight
        val wide = width > height * 1.1f && width >= WIDE_MIN
        val above = minOf(width, height - detailsHeight - 16.dp)
        val fit = if (height < detailsHeight) ControlsFit.COMPACT else ControlsFit.FULL
        val largeCover = height >= SHORT_MAX && (wide || above >= ARTWORK_ABOVE_MIN)
        SideEffect { onLargeCover(largeCover) }
        when {
            height < SHORT_MAX -> Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                val art = minOf(height, width * 0.3f, ARTWORK_SHORT)
                if (art >= ARTWORK_MIN) {
                    Artwork(song, Modifier.size(art).then(artModifier), Radius.inner, icon)
                    Spacer(Modifier.width(16.dp))
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
                    title(Modifier.fillMaxWidth(), true)
                    controls(ControlsFit.MINI)
                }
            }
            // Con lugar (como un reproductor de escritorio): carátula grande y, al lado, todo centrado y con aire.
            wide -> Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                cover(Modifier.size(minOf(height, width * 0.45f)).then(artModifier))
                Spacer(Modifier.width(32.dp))
                Column(Modifier.weight(1f).padding(horizontal = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    CompositionLocalProvider(LocalWide provides (fit == ControlsFit.FULL)) {
                        title(Modifier.fillMaxWidth(), fit != ControlsFit.FULL)
                        controls(fit)
                    }
                }
            }
            above >= ARTWORK_ABOVE_MIN -> Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                cover(Modifier.size(above).then(artModifier))
                Spacer(Modifier.height(16.dp))
                title(Modifier.fillMaxWidth(), false)
                controls(ControlsFit.FULL)
            }
            else -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val small = minOf(ARTWORK_SMALL, width * 0.28f)
                    if (small >= ARTWORK_MIN) {
                        Artwork(song, Modifier.size(small).then(artModifier), Radius.inner, icon)
                        Spacer(Modifier.width(16.dp))
                    }
                    title(Modifier.weight(1f), true)
                }
                controls(fit)
            }
        }
    }
}

/** Título y subtítulo de lo que suena (o el error, "Conectando…", "Abriendo X…" o, sin nada, [idleTitle] e [idleSubtitle]). */
@Composable
internal fun ExpandedTitle(repo: MusicRepository, song: Song?, opening: String?, idleTitle: String, idleSubtitle: String, modifier: Modifier, compact: Boolean) {
    val title = when {
        song != null -> song.title
        opening != null -> stringResource(R.string.opening_app, opening)
        else -> idleTitle
    }
    val error = song?.error
    val subtitle = when {
        error != null -> error
        song?.buffering == true -> stringResource(R.string.player_connecting)
        song != null -> subtitleFor(repo, song)
        opening != null -> stringResource(R.string.opening_wait)
        else -> idleSubtitle
    }
    Column(modifier) { BigTitle(title, subtitle, error != null, compact) }
}

/**
 * La vista en grande con lugar de sobra ([NowPlaying] ancha): título más grande y centrado, barra de avance con
 * tiempos y botones con más aire.
 */
internal val LocalWide = compositionLocalOf { false }

/** Título y subtítulo grandes, con dos líneas reservadas cada uno: los botones no se mueven. */
@Composable
internal fun BigTitle(title: String, subtitle: String, error: Boolean, compact: Boolean) {
    val c = LocalColors.current
    if (LocalWide.current && !compact) {
        val center = TextAlign.Center
        Box(Modifier.fillMaxWidth().heightIn(min = 84.dp), contentAlignment = Alignment.BottomCenter) {
            Label(title, Typography.title.copy(fontSize = 34.sp, lineHeight = 40.sp, textAlign = center), maxLines = 2)
        }
        Spacer(Modifier.height(6.dp))
        Box(Modifier.fillMaxWidth().heightIn(min = 28.dp), contentAlignment = Alignment.TopCenter) {
            Label(subtitle, Typography.subtitle.copy(fontSize = 20.sp, textAlign = center), if (error) c.danger else c.textMuted, maxLines = 1)
        }
        return
    }
    if (compact) {
        // Sin lugar: una línea de cada uno y sin reservar espacio.
        Label(title, Typography.title.copy(fontSize = 22.sp), maxLines = 1)
        Label(subtitle, Typography.subtitle, if (error) c.danger else c.textMuted, maxLines = 1)
        return
    }
    Box(Modifier.heightIn(min = 68.dp), contentAlignment = Alignment.BottomStart) {
        Label(title, Typography.title.copy(fontSize = 26.sp), maxLines = 2)
    }
    Spacer(Modifier.height(4.dp))
    Box(Modifier.heightIn(min = 48.dp)) {
        Label(subtitle, Typography.subtitle, if (error) c.danger else c.textMuted, maxLines = 2)
    }
}

/** Botón redondo del encabezado de la vista en grande (lista, abrir app, cerrar). */
@Composable
internal fun HeaderButton(icon: ImageVector, onClick: () -> Unit) {
    IconButton(icon, onClick, size = 48.dp, background = LocalColors.current.surfaceHigh)
}

/** Al entrar a «Controla la música desde tu celular» se pide una vez la entrada de audio ([phoneOnlyShown]). */
@Composable
internal fun PhoneOnlySound(repo: MusicRepository) {
    val on = repo.wantsInput
    LaunchedEffect(on) { repo.phoneOnlyShown(on) }
}

/**
 * Con [MusicRepository.phoneOnly] no hay ▶: la salida es LiteDash Connect, que controla la música desde el celular. Lleva a
 * Ajustes → Celular (donde se vincula); sin quién lo abra, nada.
 */
@Composable
internal fun PhoneLinkButton(repo: MusicRepository, modifier: Modifier = Modifier) {
    val open = repo.onPhoneLink ?: return
    Button(stringResource(R.string.music_phone_link), open, modifier)
}
