// Insignias de notificaciones: el punto en el icono de las apps con avisos (barra y cajón), apagado de fábrica.
package com.irvingguerra.litedash

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.irvingguerra.litedash.core.ui.SwitchRow
import com.irvingguerra.litedash.feature.music.NotificationBadges

/** Una sola instancia: el ícono pregunta al dibujar (lee [NotificationBadges.packages] lo más abajo posible). */
private val badged: (String) -> Boolean = { it in NotificationBadges.packages }

/** Para [com.irvingguerra.litedash.feature.apps.AppIcon] y el cajón: null con la opción apagada (sin punto). */
internal fun badgedApps(prefs: Preferences): ((String) -> Boolean)? = if (prefs.notificationBadges) badged else null

/** Con la opción prendida y la ventana viva se siguen los avisos; apagada o al cerrarse, nada se calcula ni se guarda. */
@Composable
internal fun FollowNotificationBadges(prefs: Preferences) {
    val context = LocalContext.current
    val on = prefs.notificationBadges
    DisposableEffect(on) {
        if (on) NotificationBadges.enable(context)
        onDispose { if (on) NotificationBadges.disable() }
    }
}

/** El interruptor y, prendido sin el acceso a avisos, el botón que lo da (el mismo de la música y los mapas). */
@Composable
internal fun NotificationBadgesSetting(d: Dependencies) {
    val prefs = d.prefs
    SwitchRow(
        stringResource(R.string.notification_badges), prefs.notificationBadges, { prefs.notificationBadges = it },
        stringResource(R.string.notification_badges_help),
    )
    AllowNotificationsButton(d, wanted = prefs.notificationBadges)
}
