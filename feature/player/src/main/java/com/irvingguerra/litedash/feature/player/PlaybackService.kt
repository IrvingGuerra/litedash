package com.irvingguerra.litedash.feature.player

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat

private const val CHANNEL = "player"
private const val NOTIFICATION_ID = 7
private const val ACTION_TOGGLE = "toggle"
private const val ACTION_NEXT = "next"
private const val ACTION_PREVIOUS = "previous"
private const val ACTION_STOP = "stop"
/**
 * En pausa sigue en primer plano este rato: reanudar desde el volante o con otra app encima no
 * necesita volver a arrancar el servicio (Android 12+ no deja hacerlo desde segundo plano).
 */
private const val PAUSE_GRACE_MS = 10 * 60_000L

/**
 * Mantiene al [Player] en primer plano mientras suena, con el aviso de medios de Android
 * (carátula, título y botones). No reproduce nada él mismo: el reproductor es [Player];
 * este servicio existe para que Android no lo mate con otra app encima y para el aviso.
 * En pausa sigue en primer plano [PAUSE_GRACE_MS]; después lo deja (el aviso se queda, se puede
 * quitar) y Android puede pararlo.
 */
class PlaybackService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    /** Está en primer plano ahora. */
    private var foreground = false

    override fun onCreate() {
        super.onCreate()
        running = this
    }

    override fun onDestroy() {
        running = null
        starting = false
        handler.removeCallbacks(leaveForeground)
        // El aviso que quedó suelto en pausa se va con el servicio.
        getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
        super.onDestroy()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (orderOf(intent?.action, Player.ready)) {
            Order.TOGGLE -> Player.toggle()
            Order.NEXT -> Player.next()
            Order.PREVIOUS -> Player.previous()
            // Quitaron el aviso: [Player.stop] ya para el servicio; no se vuelve a pintar.
            Order.STOP -> {
                Player.stop()
                return START_NOT_STICKY
            }
            // Proceso nuevo sin reproductor: no suena nada; se van el servicio y el aviso viejo.
            Order.DISMISS -> {
                stop(this)
                return START_NOT_STICKY
            }
            Order.NONE -> Unit
        }
        // Arrancado con startForegroundService: Android exige startForeground aunque ya no haya
        // nada que tocar (si no, cierra la app); en ese caso se quita enseguida.
        goForeground()
        if (intent?.action == null) starting = false
        val s = Player.state
        when {
            s.current == null -> {
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
            !s.playing && !s.buffering -> paused()
        }
        return START_NOT_STICKY
    }

    /**
     * Entra (o sigue) en primer plano con el aviso al día. Si Android no lo deja (12+ desde
     * segundo plano), el aviso se pinta igual y queda en el registro: nunca suena sin aviso.
     */
    private fun goForeground() {
        handler.removeCallbacks(leaveForeground)
        val notification = notification(this)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            foreground = true
        } catch (e: Exception) {
            Log.w("LiteDash", "Reproductor sin primer plano", e)
            post(this)
        }
    }

    /** En pausa: el aviso (con play) al día y, pasado [PAUSE_GRACE_MS], sale del primer plano. */
    private fun paused() {
        post(this)
        handler.removeCallbacks(leaveForeground)
        if (foreground) handler.postDelayed(leaveForeground, PAUSE_GRACE_MS)
    }

    private val handler = Handler(Looper.getMainLooper())

    // Sigue en pausa tras la espera: deja el primer plano pero el aviso se queda.
    private val leaveForeground = Runnable {
        val s = Player.state
        if (s.playing || s.buffering) return@Runnable
        if (foreground) ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_DETACH)
        foreground = false
        post(this)
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Si cierran LiteDash desde recientes, la música se queda (como cualquier reproductor).
    }

    companion object {
        // El servicio vivo (lo pone y quita él mismo); solo se usa en el hilo principal.
        @SuppressLint("StaticFieldLeak")
        private var running: PlaybackService? = null

        /** Se pidió con startForegroundService y aún no llega a [onStartCommand]. Solo en el hilo principal. */
        private var starting = false

        /**
         * Cambió lo que suena o si está en pausa. Sonando o cargando: primer plano con su aviso
         * (si ya lo está, solo se repinta el aviso). En pausa: el aviso al día y, tras la espera,
         * deja el primer plano. Sin nada: se va.
         */
        fun update(context: Context) {
            val s = Player.state
            val service = running
            when {
                s.current == null -> stop(context)
                s.playing || s.buffering -> when {
                    service?.foreground == true -> { service.handler.removeCallbacks(service.leaveForeground); post(context) }
                    // Vivo pero ya fuera del primer plano (pasó la espera): vuelve él mismo.
                    service != null -> service.goForeground()
                    else -> try {
                        ContextCompat.startForegroundService(context, Intent(context, PlaybackService::class.java))
                        starting = true
                    } catch (e: Exception) {
                        // Android 12+ no deja arrancarlo desde segundo plano: suena con su aviso igual.
                        Log.w("LiteDash", "Reproductor sin primer plano", e)
                        post(context)
                    }
                }
                else -> service?.paused() ?: post(context)
            }
        }

        /** Vuelve a pintar el aviso con lo que suena. */
        private fun post(context: Context) {
            runCatching { context.getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(context)) }
        }

        /** El canal del aviso ya se creó en este arranque (cada play o pausa repinta el aviso). */
        private var channelReady = false

        // Los textos con el contexto de la app: ese sale en el idioma que se eligió en LiteDash (el del servicio no).
        private fun notification(context: Context): Notification = with(context.applicationContext) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !channelReady) {
                getSystemService(NotificationManager::class.java).createNotificationChannel(
                    NotificationChannel(CHANNEL, getString(R.string.player_channel), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) },
                )
                channelReady = true
            }
            val s = Player.state
            val item = s.current
            val shown = Player.nowShown()
            @Suppress("DEPRECATION")
            val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) Notification.Builder(context, CHANNEL) else Notification.Builder(context).setPriority(Notification.PRIORITY_LOW)
            builder
                .setSmallIcon(R.drawable.ic_player_notification)
                .setContentTitle(shown?.first ?: item?.title ?: getString(R.string.player_name))
                .setContentText(shown?.second ?: item?.subtitle ?: "")
                .setLargeIcon(shown?.third)
                .setOngoing(s.playing)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setShowWhen(false)
                .setDeleteIntent(action(context, ACTION_STOP))
                .addAction(android.R.drawable.ic_media_previous, getString(R.string.player_previous), action(context, ACTION_PREVIOUS))
                .addAction(
                    if (s.playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                    getString(if (s.playing) R.string.player_pause else R.string.player_play),
                    action(context, ACTION_TOGGLE),
                )
                .addAction(android.R.drawable.ic_media_next, getString(R.string.player_next), action(context, ACTION_NEXT))
            Player.sessionToken?.let { token ->
                builder.setStyle(Notification.MediaStyle().setMediaSession(token).setShowActionsInCompactView(0, 1, 2))
            }
            openLiteDash(context)?.let(builder::setContentIntent)
            builder.build()
        }

        private fun action(context: Context, name: String): PendingIntent =
            PendingIntent.getService(context, name.hashCode(), Intent(context, PlaybackService::class.java).setAction(name), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

        fun stop(context: Context) {
            // Pararlo antes de que llegue a startForeground cierra la app (Android 8+): al llegar, sin nada sonando, se quita solo.
            if (!starting) runCatching { context.stopService(Intent(context, PlaybackService::class.java)) }
            // Sin servicio (no lo dejaron arrancar) el aviso suelto también se va.
            runCatching { context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID) }
        }
    }
}

/** Qué hace el servicio con lo que le llega del aviso. */
internal enum class Order { TOGGLE, NEXT, PREVIOUS, STOP, DISMISS, NONE }

/**
 * La orden de [action]. Sin [Player.init] ([playerReady] falso: Android arrancó el proceso solo para el servicio, desde
 * un botón del aviso que quedó de antes) cualquier botón solo quita el aviso: antes `Player.stop` cerraba la app con
 * «lateinit property app has not been initialized» (Play, PlaybackService.onStartCommand / Player.abandonFocus,
 * 10501899 y 10502699).
 */
internal fun orderOf(action: String?, playerReady: Boolean): Order = when {
    action == null -> Order.NONE
    !playerReady -> Order.DISMISS
    action == ACTION_TOGGLE -> Order.TOGGLE
    action == ACTION_NEXT -> Order.NEXT
    action == ACTION_PREVIOUS -> Order.PREVIOUS
    action == ACTION_STOP -> Order.STOP
    else -> Order.NONE
}

/** Abrir LiteDash desde el aviso o la sesión; se arma una vez (solo en el hilo principal). */
private var openIntent: PendingIntent? = null

internal fun openLiteDash(context: Context): PendingIntent? = openIntent
    ?: context.packageManager.getLaunchIntentForPackage(context.packageName)
        ?.let { PendingIntent.getActivity(context.applicationContext, 0, it, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE) }
        ?.also { openIntent = it }
