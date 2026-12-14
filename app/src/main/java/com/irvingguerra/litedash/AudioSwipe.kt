// La música y la radio en un solo widget: se desliza de una a otra con el dedo (opción «Deslizar a la radio» o «a la
// música», WidgetFlags.SWIPE).
package com.irvingguerra.litedash

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.irvingguerra.litedash.core.ui.LocalColors

/**
 * [first] (lo que es el widget) y, deslizando, [second]. Mientras se acomoda el inicio ([editing]) no se desliza: el dedo
 * mueve el widget. Abajo, dos puntitos dicen en cuál vas. Lo que se desliza no llega al cambio de página del inicio; en
 * las orillas (la primera hacia atrás, la segunda hacia adelante) sí.
 */
@Composable
fun AudioSwipe(first: @Composable () -> Unit, second: @Composable () -> Unit, editing: Boolean) {
    val pager = rememberPagerState { 2 }
    val c = LocalColors.current
    Box(Modifier.fillMaxSize()) {
        HorizontalPager(pager, Modifier.fillMaxSize(), userScrollEnabled = !editing, beyondViewportPageCount = 0) { page ->
            Box(Modifier.fillMaxSize()) { if (page == 0) first() else second() }
        }
        Row(Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            repeat(2) { i ->
                Box(Modifier.size(6.dp).clip(CircleShape).background(if (i == pager.currentPage) c.accent else c.textMuted.copy(alpha = 0.4f)))
            }
        }
    }
}
