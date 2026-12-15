package com.irvingguerra.litedash

import android.annotation.SuppressLint
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.location.Location
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import androidx.core.content.ContextCompat

/**
 * «Apagar pantalla» (botón de la barra), para manejar de noche sin la luz de la pantalla. La música y la radio siguen
 * sonando. Es la misma función en todas las pantallas; cada una la apaga lo mejor que puede:
 * - **Todas:** negro y el brillo de esta ventana al mínimo.
 * - **NWD y otras con la adición de Allwinner** (`android.os.Hardware.setLcdBacklightEnable`): apaga la luz del LCD de
 *   verdad, un nivel más abajo que el apagado de fábrica, así el kernel cree que sigue prendida y deja pasar las teclas
 *   del volante (siguiente, volumen).
 *
 * Un viaje contando o una ruta guiándose siguen con la pantalla apagada (el GPS no se suelta); si nada lo usaba, no se
 * prende. Sin guía, tras [STILL_MS] sin moverte (estacionado) se suelta; al tocar la pantalla el inicio lo vuelve a pedir.
 *
 * Se prende al tocar, con Atrás (lo de siempre de Android), en cuanto otra cosa la tapa (cámara de reversa, llamada, otra app: [onPause]) y con
 * las señales que conocemos de cada marca ([WAKE]). Al cerrarse esta actividad, [onDestroy] la prende (si el proceso muere de golpe, no alcanza a correr).
 */
class ScreenOffActivity : Activity() {
    private val wake = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = finish()
    }

    /** El GPS que esta pantalla sostiene (null = no había nada usándolo: no se prende). */
    private var heldTrip: TripRepository? = null

    /** La última lectura en la que ibas andando (o la primera) y cuándo (reloj de arranque). */
    private var anchor: Location? = null
    private var movedAt = 0L
    private val ticks = Handler(Looper.getMainLooper())
    private val checkStill = object : Runnable {
        override fun run() {
            val trip = heldTrip ?: return
            val now = SystemClock.elapsedRealtime()
            val p = trip.position
            val a = anchor
            if (p != null && (a == null || moved(a, p))) {
                anchor = p
                movedAt = now
            }
            // Guiando no se suelta: la guía avanza y habla con la pantalla apagada.
            if (Driving.session == null && now - movedAt >= STILL_MS) return releaseGps(now = true)
            ticks.postDelayed(this, CHECK_MS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // El inicio queda tapado y suelta el GPS: si algo lo usaba (un viaje contando, una ruta guiándose), se sostiene
        // aquí para que siga sin dibujar; al despertar, el inicio lo vuelve a pedir antes de que esta se destruya.
        val app = application as LiteDashApp
        if (app.dependenciesReady) app.dependencies.trip.takeIf { it.inUse }?.let {
            it.acquire()
            heldTrip = it
            holdingGps = true
            movedAt = SystemClock.elapsedRealtime()
            ticks.postDelayed(checkStill, CHECK_MS)
        }
        @Suppress("DEPRECATION") // la forma que sirve desde Android 6
        window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
        window.attributes = window.attributes.apply { screenBrightness = DARKEST }
        // Con «Mantener la pantalla encendida» Android tampoco se duerme aquí: se queda negra hasta que la toquen
        // (auditoría 1.12.1, 01-A2; reporte 7AA675).
        if (app.dependenciesReady && app.dependencies.prefs.keepScreenOn) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        val black = View(this).apply { setBackgroundColor(Color.BLACK) }
        setContentView(black)
        // Los botones de la barra de Android, atenuados. Ocultarla del todo no: la primera vez Android pone encima
        // un aviso blanco de «pantalla completa».
        @Suppress("DEPRECATION")
        black.systemUiVisibility = View.SYSTEM_UI_FLAG_LOW_PROFILE
        val filter = IntentFilter().apply { WAKE.forEach(::addAction) }
        ContextCompat.registerReceiver(this, wake, filter, ContextCompat.RECEIVER_EXPORTED)
    }

    override fun onResume() {
        super.onResume()
        backlight(false)
    }

    override fun onPause() {
        super.onPause()
        // Lo que se ponga encima (la cámara de reversa, una llamada, otra app) tiene que verse.
        backlight(true)
        if (!isFinishing) finish()
    }

    override fun onDestroy() {
        // Se cierre como se cierre (toque, Atrás, onPause, avisos), aquí se suelta: si otra app quedó encima, el GPS se apaga.
        releaseGps()
        runCatching { unregisterReceiver(wake) }
        backlight(true)
        super.onDestroy()
    }

    /** [now] = apagarlo ya, sin el rato de gracia (lleva [STILL_MS] quieto). */
    private fun releaseGps(now: Boolean = false) {
        ticks.removeCallbacks(checkStill)
        heldTrip?.release(now)
        heldTrip = null
        holdingGps = false
    }

    @SuppressLint("ClickableViewAccessibility") // tocar en cualquier lado solo la prende
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) finish()
        return true
    }

    companion object {
        /** ¿Esta pantalla sostiene el GPS ahora? (el pitido del límite sigue solo así: con lecturas de ahora). */
        @Volatile
        internal var holdingGps = false
            private set

        /** Tiempo quieto (sin guía) tras el que se suelta el GPS. */
        internal const val STILL_MS = 10 * 60_000L
        private const val CHECK_MS = 15_000L

        /** Andando = más de [MOVED_M] de la última lectura en movimiento o más de [MOVING_MPS] (el GPS quieto brinca unos metros). */
        private const val MOVED_M = 50f
        private const val MOVING_MPS = 1.5f

        internal fun moved(from: Location, to: Location): Boolean =
            (to.hasSpeed() && to.speed > MOVING_MPS) || from.distanceTo(to) > MOVED_M

        /** El brillo más bajo que acepta una ventana sin apagar del todo (0 lo toman algunas como «de fábrica»). */
        private const val DARKEST = 0.01f

        /**
         * Lo que la prende sola. Reversa y llamadas de las NWD; el apagado de Android (quitar la llave):
         * así al volver a dar contacto se ve el inicio.
         */
        internal val WAKE = listOf(
            "com.android.action.ACTION_BACKCAR_STATE_CHANGE",
            "com.bt.ACTION_BT_INCOMING_CALL",
            "com.bt.ACTION_BT_OUTGOING_CALL",
            Intent.ACTION_SCREEN_OFF,
        )

        /** La luz del LCD por la adición de Allwinner/NWD (no existe en otras pantallas: no hace nada). */
        private fun backlight(on: Boolean) {
            runCatching {
                Class.forName("android.os.Hardware").getMethod("setLcdBacklightEnable", Int::class.javaPrimitiveType).invoke(null, if (on) 1 else 0)
            }
        }
    }
}
