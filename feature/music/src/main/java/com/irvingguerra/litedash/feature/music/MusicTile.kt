package com.irvingguerra.litedash.feature.music

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.irvingguerra.litedash.core.ui.Icons
import com.irvingguerra.litedash.core.ui.Label
import com.irvingguerra.litedash.core.ui.LocalColors
import com.irvingguerra.litedash.core.ui.Typography

/**
 * Tarjeta de música (ver [MediaTile]): lo que suena, con sus controles. [revision] cambia al volver
 * a la app, para notar si el usuario acaba de dar el permiso. Con Archivos, play sin nada que sonar
 * abre la pantalla Música en la biblioteca (lo atiende el inicio, ver [OnFilesEmpty]).
 */
@Composable
fun MusicTile(
    repo: MusicRepository,
    revision: Int,
    modifier: Modifier = Modifier,
    artwork: Boolean = true,
    skip: Boolean = true,
    /** Un toque fuera de los botones: la pantalla Música en grande (en su pestaña). */
    onOpen: (() -> Unit)? = null,
    /** Las ondas que eligió el widget ([WaveStyle.stored]); null = sin ondas (de fábrica). */
    waves: String? = null,
    /** Los tres botones como íconos sueltos, sin el círculo de play. */
    minimal: Boolean = false,
    /** La carátula sola, sin fondo ([MediaTile]). */
    bareCover: Boolean = false,
    /** La carátula llena la tarjeta, también sin vidrio ([MediaTile]). */
    fullCover: Boolean = false,
    /** En un círculo ([RoundPlayer]); en un widget muy bajo no se leería y va la tarjeta de siempre. */
    round: Boolean = false,
) {
    val tile: @Composable (Boolean) -> Unit = { disc -> MusicCard(repo, revision, modifier, artwork, skip, onOpen, waves, minimal, bareCover, fullCover, disc) }
    if (round) BoxWithConstraints(Modifier.fillMaxSize()) { tile(minOf(maxWidth, maxHeight) >= ROUND_MIN) } else tile(false)
}

@Composable
private fun MusicCard(
    repo: MusicRepository,
    revision: Int,
    modifier: Modifier,
    artwork: Boolean,
    skip: Boolean,
    onOpen: (() -> Unit)?,
    waves: String?,
    minimal: Boolean,
    bareCover: Boolean,
    fullCover: Boolean,
    round: Boolean,
) {
    val wave = WaveStyle.of(waves)
    val song = repo.song
    val label = sourceLabel(repo, song)
    PhoneOnlySound(repo)
    MediaTile(
        repo, revision, modifier, song, SoundPiece.MUSIC, Icons.music, stringResource(R.string.music), stringResource(R.string.music_explain),
        label = label,
        text = { tall -> SongText(repo, song, tall, label) },
        // Cargando se pinta como pausa: tocarlo cancela la carga.
        controls = { m, compact ->
            // Sin por dónde darle play a la app de Bluetooth de marca: sin ▶ (lo dice el texto, [SongText]), con la salida a Connect.
            // Los de aquí, no los del tema: sobre la carátula van en blanco ([CoverBleed]).
            val on = LocalColors.current
            if (repo.phoneOnly) PhoneLinkButton(repo, m) else Controls(
                repo, song?.playing == true, m, loading = song?.buffering == true, compact = compact,
                playSize = if (minimal) MINIMAL_PLAY else 56.dp, gap = if (minimal) MINIMAL_GAP else 0.dp,
                playBackground = if (minimal) Color.Transparent else on.text, playColor = if (minimal) on.text else on.background,
            )
        },
        needsAccess = repo.needsAccess,
        artwork = artwork,
        skip = skip,
        onOpen = onOpen,
        tinted = true,
        bareCover = bareCover,
        fullCover = fullCover,
        disc = if (round) ({ RoundPlayer(repo, song, label, artwork, skip, minimal) }) else null,
        onNext = { repo.next() },
        onPrevious = { repo.previous() },
        overlay = wave?.let { style -> { MusicWaves(style, song?.playing == true) } },
    )
}

/** Sin círculo, play se distingue por su tamaño. */
private val MINIMAL_PLAY = 76.dp
private val MINIMAL_GAP = 12.dp

/** De dónde suena, para la etiqueta: la app que suena (o la elegida) o el método; nunca repite el título. */
@Composable
private fun sourceLabel(repo: MusicRepository, song: Song?): String {
    val app = when {
        song == null -> if (repo.mode == MusicMode.APP) repo.preferredName() else ""
        repo.isOwn(song.pkg) -> MusicMode.FILES.label()
        else -> song.app
    }
    return app.takeIf { it.isNotBlank() && it != song?.title } ?: repo.mode.label()
}

/** Título, artista (o lo que esté pasando) y la barra de avance; sin nada, la pista que no repite [label]. */
@Composable
internal fun SongText(repo: MusicRepository, song: Song?, tall: Boolean, label: String) {
    val c = LocalColors.current
    val opening = repo.starting
    if (song == null && opening != null) {
        Label(stringResource(R.string.opening_app, opening), Typography.subtitle, c.accent, maxLines = 1)
        Label(stringResource(R.string.opening_wait), Typography.small, c.textMuted, maxLines = 1)
    } else if (song == null && repo.phoneOnly) {
        // Sin ▶: tocar el aviso vuelve a pedir la entrada de audio de la pantalla.
        Column(Modifier.clickable { repo.askBluetoothSound() }) {
            Label(stringResource(R.string.nothing_playing), if (tall) Typography.title else Typography.subtitle, maxLines = 1)
            Label(stringResource(R.string.music_from_phone), Typography.small, c.textMuted, maxLines = 1)
        }
    } else if (song == null) {
        Label(stringResource(R.string.nothing_playing), if (tall) Typography.title else Typography.subtitle, maxLines = 1)
        Label(idleHint(repo).takeIf { it != label }.orEmpty(), Typography.small, c.textMuted, maxLines = 1)
    } else {
        SongLines(repo, song, tall)
        if (song.durationMs > 0) {
            Spacer(Modifier.height(10.dp))
            Progress(song, tall)
        }
    }
}

/** Sin nada sonando: la memoria USB recién puesta, la app elegida o "pon música". */
@Composable
private fun idleHint(repo: MusicRepository): String {
    // Lo que toca según el método elegido (Archivos, Bluetooth o App).
    return when (repo.mode) {
        MusicMode.FILES -> repo.usbDrive?.let { stringResource(R.string.usb_drive_in, it) } ?: MusicMode.FILES.label()
        // Con [MusicRepository.phoneOnly] lo dice [SongText] (tocable).
        MusicMode.BLUETOOTH -> repo.bluetoothDevice ?: stringResource(R.string.bluetooth_connect_phone)
        MusicMode.APP -> repo.preferredName().ifBlank { stringResource(R.string.open_an_app) }
    }
}

/**
 * Barra de avance: se calcula con la hora, un repintado por segundo solo mientras suena. Alta ([withTimes]), más
 * gruesa y con el tiempo que va y el total debajo.
 */
@Composable
private fun Progress(song: Song, withTimes: Boolean) {
    val pos by rememberPosition(song)
    ProgressTrack((pos.toFloat() / song.durationMs).coerceIn(0f, 1f), if (withTimes) 4.dp else 3.dp)
    if (withTimes) {
        val c = LocalColors.current
        Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
            Label(formatTime(pos), Typography.small, c.textMuted, 1)
            Spacer(Modifier.weight(1f))
            Label(formatTime(song.durationMs), Typography.small, c.textMuted, 1)
        }
    }
}
