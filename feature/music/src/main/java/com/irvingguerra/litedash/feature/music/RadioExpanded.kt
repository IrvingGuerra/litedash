package com.irvingguerra.litedash.feature.music

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.irvingguerra.litedash.core.ui.Button
import com.irvingguerra.litedash.core.ui.Icon
import com.irvingguerra.litedash.core.ui.Icons
import com.irvingguerra.litedash.core.ui.Label
import com.irvingguerra.litedash.core.ui.LocalColors
import com.irvingguerra.litedash.core.ui.Typography

/**
 * La radio en grande: la FM de la pantalla o la radio por internet de LiteDash (la que esté
 * escogida en Ajustes → Apps → Radio). Carátula, estación y controles, sin barra de avance (la
 * radio no tiene). [browser] es la lista de estaciones por internet (null = solo FM): se
 * abre con el botón de lista, o sola si la pieza está en internet y no suena nada.
 * [onSettings] abre los ajustes para enlazar la radio de la pantalla.
 */
@Composable
fun RadioExpanded(
    repo: MusicRepository,
    onSettings: () -> Unit,
    modifier: Modifier = Modifier,
    browser: (@Composable (onPicked: () -> Unit) -> Unit)? = null,
    /** Las opciones del widget Radio (null = sin engrane). */
    onOptions: (() -> Unit)? = null,
) {
    val c = LocalColors.current
    val song = repo.radio.song
    val target = repo.radioApp
    // Con qué suena la pieza: la radio escogida en Ajustes (una sola: FM o internet).
    val internet = target != null && repo.isOwn(target)
    val canBrowse = browser != null && internet
    // La lista de estaciones; al entrar (o al cambiar a internet) sin nada sonando, se abre sola.
    var browsing by remember(canBrowse) { mutableStateOf(canBrowse && song == null && repo.radio.starting == null) }
    ExpandedCard(repo, SoundPiece.RADIO, modifier) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Label(stringResource(R.string.radio).uppercase(), Typography.label, c.textMuted, maxLines = 1, modifier = Modifier.weight(1f).padding(start = 4.dp))
            if (canBrowse) HeaderButton(if (browsing) Icons.radio else Icons.list) { browsing = !browsing }
            if (onOptions != null) HeaderButton(Icons.settings, onOptions)
            if (!internet && repo.sourceApps[SourceKind.RADIO] != null) HeaderButton(Icons.openExternal) { repo.openRadioApp() }
        }
        Spacer(Modifier.height(12.dp))
        val check = repo.soundCheckFor(SoundPiece.RADIO)
        check?.let { SoundCheckPrompt(repo, it, Modifier.fillMaxWidth().padding(bottom = 12.dp)) }
        browser?.takeIf { canBrowse && browsing }?.let { list ->
            list { browsing = false }
            return@ExpandedCard
        }
        if (song == null && target == null) {
            NoRadio(onSettings, Modifier.weight(1f).fillMaxWidth())
            return@ExpandedCard
        }
        val onIdle: () -> Unit = { if (canBrowse) browsing = true }
        // Título (~120) y botones (~92); la radio no tiene barra de tiempo.
        NowPlaying(
            song, Icons.radio,
            detailsHeight = 212.dp,
            title = { m, compact -> ExpandedTitle(repo, song, repo.radio.starting, stringResource(R.string.radio), radioHint(repo), m, compact) },
            // Deslizar sobre la carátula: estación siguiente o anterior, como en el widget.
            onNext = { repo.radio.next() }.takeIf { check == null },
            onPrevious = { repo.radio.previous() },
        ) { fit ->
            val compact = fit != ControlsFit.FULL
            val wide = LocalWide.current
            Spacer(Modifier.height(if (compact) 8.dp else if (wide) 28.dp else 16.dp))
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                val m = fit.sizes(wide)
                RadioControls(repo, song, onIdle, size = m.size, playSize = m.play, gap = m.gap)
            }
        }
    }
}

/** Sin FM enlazada ni radio por internet: qué hacer y el botón a Ajustes. */
@Composable
private fun NoRadio(onSettings: () -> Unit, modifier: Modifier) {
    val c = LocalColors.current
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(Icons.radio, c.textMuted, 56.dp)
        Spacer(Modifier.height(16.dp))
        Label(stringResource(R.string.radio_unlinked), Typography.subtitle.copy(textAlign = TextAlign.Center), c.textMuted, maxLines = 3)
        Spacer(Modifier.height(20.dp))
        Button(stringResource(R.string.radio_settings), onSettings, primary = true)
    }
}

