package com.irvingguerra.litedash.feature.car

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.irvingguerra.litedash.core.ui.Label
import com.irvingguerra.litedash.core.ui.LocalColors
import com.irvingguerra.litedash.core.ui.Typography

/** Proporción (ancho / alto) de la caja donde se dibuja el auto en su pieza. */
const val CAR_ASPECT = 1.9f

/** Colores de pintura que se ofrecen; el usuario elige uno para su auto. */
val CarColors = listOf(
    Color(0xFFC9CED4), // plata
    Color(0xFFF4F6F8), // blanco
    Color(0xFF7A8590), // gris
    Color(0xFF1D2026), // negro
    Color(0xFFA3141D), // rojo
    Color(0xFF2457A6), // azul
)

/**
 * Lo más ancho que va el auto en su pieza, en altos de la pieza: la imagen trae aire arriba y abajo, así que llega casi
 * a las orillas sin salirse.
 */
private const val WIDTH_PER_HEIGHT = 2f

/**
 * Pieza del tablero: el auto y su nombre. Tocarla hace [onClick] (en el inicio,
 * verlo en grande). [drawing] reemplaza al auto de fábrica cuando hay un auto del
 * catálogo instalado.
 */
@Composable
fun CarTile(
    name: String,
    color: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    drawing: (@Composable (Modifier) -> Unit)? = null,
    /** El dibujo trae piso: sin nombre debajo (ahí caen la sombra y el reflejo). */
    hasFloor: Boolean = false,
) {
    val c = LocalColors.current
    BoxWithConstraints(
        modifier
            .fillMaxSize()
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        val height = maxHeight
        val showName = height > 140.dp && !hasFloor
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            if (drawing != null) {
                drawing(Modifier.widthIn(max = height * WIDTH_PER_HEIGHT).fillMaxWidth().aspectRatio(CAR_ASPECT).padding(horizontal = 8.dp))
            } else {
                FactoryCar(FactoryView.QUARTER, color, Modifier.widthIn(max = height * WIDTH_PER_HEIGHT).fillMaxWidth().padding(horizontal = 8.dp))
            }
            if (showName) Label(name, Typography.subtitle, c.textMuted, maxLines = 1, modifier = Modifier.padding(top = 8.dp))
        }
    }
}
