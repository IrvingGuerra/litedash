package com.irvingguerra.litedash.feature.music

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.annotation.SuppressLint
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.annotation.RequiresApi

/**
 * En las pantallas FYT, la música USB de fábrica (`com.syu.music`) y la app de Bluetooth (`com.syu.bt`) le avisan qué
 * suena al launcher de la pantalla arrancando un servicio suyo ([BluetoothFytMeta.LAUNCHER_MUSIC],
 * [BluetoothFytMeta.LAUNCHER_BLUETOOTH]). Este es ese servicio: solo lee los datos, los pasa a la música si está a la
 * vista ([sink]) y se cierra. No hace nada más con lo que reciba.
 *
 * Con LiteDash detrás, Android 8+ solo deja arrancarlo como servicio en primer plano, y hay que ponerse en primer plano
 * en menos de 5 s o Android cierra LiteDash: por eso un aviso mínimo (sin sonido ni ícono) que se quita al terminar.
 * Solo en la versión de GitHub (lo declara su manifiesto).
 */
class FytLauncherService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private val done = Runnable {
        @Suppress("DEPRECATION")
        runCatching { stopForeground(true) }
        stopSelf()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Si Android no deja el primer plano, queda en el reporte (renglón «Bluetooth FYT»).
        val denied = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) goForeground().exceptionOrNull() else null
        val meta = BluetoothFytMeta.fromLauncher(intent?.action, intent?.extras.toMap())
        val note = denied?.let { "primer plano negado: ${it.javaClass.simpleName}" }
        if (meta != null) {
            BluetoothFytMeta.lastFrom = "último aviso al launcher: ${intent?.action}" + (note?.let { ", $it" } ?: "")
            sink?.invoke(meta)
        } else if (note != null) {
            BluetoothFytMeta.lastFrom = note
        }
        main.removeCallbacks(done)
        main.postDelayed(done, STOP_AFTER_MS)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        main.removeCallbacks(done)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    // El tipo de primer plano lo declara el manifiesto de GitHub (único que lleva este servicio), que lint de este módulo no ve.
    @SuppressLint("ForegroundServiceType")
    @RequiresApi(Build.VERSION_CODES.O)
    private fun goForeground() = runCatching {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, getString(R.string.music), NotificationManager.IMPORTANCE_MIN).apply { setShowBadge(false) },
            )
        }
        val note = Notification.Builder(this, CHANNEL).setSmallIcon(applicationInfo.icon).setContentTitle(getString(R.string.music)).build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTE_ID, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            startForeground(NOTE_ID, note)
        }
    }

    companion object {
        /** A dónde van los datos: la música mientras está a la vista ([MusicRepository.hear]); null = se descartan. */
        @Volatile internal var sink: ((BroadcastMeta) -> Unit)? = null

        /**
         * Viene apagado (en ninguna otra pantalla debe arrancar): se prende la primera vez que la música ve una pantalla FYT
         * y se queda así. En la versión de Play el servicio no existe y no hace nada. Bloquea: consulta al instalador.
         */
        internal fun enable(context: Context) {
            runCatching {
                val c = ComponentName(context, FytLauncherService::class.java)
                val pm = context.packageManager
                if (pm.getComponentEnabledSetting(c) != PackageManager.COMPONENT_ENABLED_STATE_ENABLED) {
                    pm.setComponentEnabledSetting(c, PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
                }
            }
        }
        private const val CHANNEL = "factory_music"
        private const val NOTE_ID = 7312
        private const val STOP_AFTER_MS = 4_000L
    }
}
