package com.irvingguerra.litedash.feature.music

import android.app.Notification
import android.content.Context
import android.service.notification.StatusBarNotification
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * ¿Ese aviso pone el punto en el icono de su app? Solo los que el usuario puede descartar: nada de los fijos (servicios
 * en primer plano), la música ([media], también en pausa), los resúmenes de grupo ni los de la propia LiteDash ([self]).
 */
fun countsForBadge(packageName: String, clearable: Boolean, flags: Int, self: String, media: Boolean = false): Boolean =
    clearable && !media && packageName != self &&
        flags and (Notification.FLAG_ONGOING_EVENT or Notification.FLAG_FOREGROUND_SERVICE or Notification.FLAG_GROUP_SUMMARY) == 0

/**
 * Las apps con avisos sin atender, para el punto de sus iconos (barra y cajón). Apagado ([enable] sin llamar) no se
 * calcula ni se guarda nada. Lo llama el hilo principal: el [NotificationService] avisa ahí.
 */
object NotificationBadges {
    /** Paquetes con al menos un aviso que cuenta ([countsForBadge]); solo cambia si de verdad cambió. */
    var packages by mutableStateOf(emptySet<String>())
        private set

    private var self: String? = null
    /** Quién lo tiene prendido: al reiniciar el inicio la ventana nueva llega antes de que se vaya la vieja. */
    private var users = 0
    /** Clave de cada aviso que cuenta → su paquete (vacío y sin usar mientras está apagado). */
    private val counted = HashMap<String, String>()

    /** Se prende: se leen una vez los avisos que ya hay (si el servicio no conecta, se le pide a Android). */
    fun enable(context: Context) {
        if (users++ > 0) return
        self = context.packageName
        NotificationService.rebindIfNeeded(context)
        reload()
    }

    fun disable() {
        if (users == 0 || --users > 0) return
        self = null
        counted.clear()
        publish()
    }

    /** Todo de nuevo con los avisos de ahora (al conectar el servicio). */
    internal fun reload() {
        if (self == null) return
        counted.clear()
        NotificationService.active().forEach(::track)
        publish()
    }

    /** El servicio se soltó: ya no se sabe qué hay. */
    internal fun clear() {
        if (self == null) return
        counted.clear()
        publish()
    }

    internal fun posted(sbn: StatusBarNotification) {
        if (self == null) return
        track(sbn)
        publish()
    }

    internal fun removed(sbn: StatusBarNotification) {
        if (self == null || counted.remove(sbn.key) == null) return
        publish()
    }

    // Un aviso que se pone al día puede dejar de contar (p. ej. pasa a fijo): se quita.
    private fun track(sbn: StatusBarNotification) {
        val me = self ?: return
        val flags = sbn.notification?.flags ?: 0
        if (countsForBadge(sbn.packageName, sbn.isClearable, flags, me, sbn.notification != null && sbn.isMedia())) counted[sbn.key] = sbn.packageName
        else counted.remove(sbn.key)
    }

    private fun publish() {
        val now = counted.values.toSet()
        if (now != packages) packages = now
    }
}
