package com.irvingguerra.litedash.feature.music

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.SystemClock

/**
 * La música del celular en las pantallas Microntek/HCT con `com.microntek.btmusic` (o `com.microntek.bluetooth`): las
 * órdenes son avisos sin extras, como los de su widget de fábrica, y la canción y el estado llegan por los avisos de
 * [MicrontekBluetooth]. Nunca por el Binder de `android.microntek.mtcser`: sus códigos cambian con cada ROM y uno
 * equivocado puede contestar una llamada. Reportes 394FA2 y D55102; sin probar en una pantalla nuestra.
 *
 * Solo se crea en la familia Microntek ([of]); con `com.microntek.bt` no: sus órdenes siguen como siempre, aunque sus
 * avisos sí se leen. Desde el hilo principal.
 */
internal class MicrontekBluetoothLink private constructor(
    private val context: Context,
    /** La app de Bluetooth de la pantalla: de quién son los avisos (no lo dicen). */
    val pkg: String,
    private val main: Handler,
    private val trace: (String) -> Unit,
) {
    // Los lee también el reporte, en otro hilo.
    /** Lo último que se sabe de si el celular suena: su aviso o la orden que se mandó; null = no se sabe. */
    @Volatile private var playing: Boolean? = null
    /** El celular está conectado para música (`connect_avstate`); null = aún no lo dice. */
    @Volatile private var phone: Boolean? = null
    @Volatile private var sent = 0
    @Volatile private var asked = 0
    @Volatile private var states = 0
    @Volatile private var songs = 0

    /** Cuándo se dejó de mandar una orden porque ya estaba así ([commandGoes]). */
    private var heldAt: Long? = null
    private val askLater = Runnable(::ask)

    /** Play, pausa, siguiente o anterior ([Command]). Play y pausa son el mismo aviso, que alterna. */
    fun music(command: Command) {
        val now = SystemClock.elapsedRealtime()
        if (commandGoes(command, playing, heldAt?.let { now - it })) {
            heldAt = null
            if (send(action(command))) sent++
            if (command == Command.PLAY || command == Command.PAUSE) playing = command == Command.PLAY
        } else {
            heldAt = now
            trace("bluetooth microntek: el celular ya está así, no se manda ${command.label}")
        }
        if (command != Command.PLAY && command != Command.PAUSE) return
        main.removeCallbacks(askLater)
        main.postDelayed(askLater, ANSWER_MS)
    }

    /** Que la pantalla vuelva a decir si suena y qué: contesta con los avisos de [MicrontekBluetooth]. */
    fun ask() {
        if (send(CHECK)) asked++
    }

    /** Llegó un aviso suyo. True = el celular se acaba de ir (lo que se mostraba de él ya no vale). */
    fun noticed(action: String, extras: Map<String, Any?>): Boolean {
        if (action == MicrontekBluetooth.STATE) {
            MicrontekBluetooth.playing(extras)?.let {
                playing = it
                states++
            }
            return false
        }
        if (MicrontekBluetooth.song(extras) != null) songs++
        val here = MicrontekBluetooth.connected(extras) ?: return false
        val left = phone == true && !here
        phone = here
        if (left) {
            playing = null
            trace("bluetooth microntek: el celular se desconectó")
        }
        return left
    }

    /** Ya no hay piezas a la vista: no llegan sus avisos y lo que se sabía puede cambiar sin enterarse. */
    fun close() {
        main.removeCallbacks(askLater)
        playing = null
        phone = null
        heldAt = null
    }

    /** Para el reporte. */
    fun describe(): String = "Bluetooth Microntek ($pkg): órdenes por aviso, mandadas=$sent, estado pedido=$asked; " +
        "avisos de estado=$states, de canción=$songs; suena=${told(playing)}, celular=${told(phone)}"

    private fun told(v: Boolean?) = v?.let(::yes) ?: "?"

    private fun send(action: String): Boolean = runCatching { context.sendBroadcast(Intent(action)) }
        .onFailure { trace("bluetooth microntek: aviso $action falló (${it.javaClass.simpleName})") }.isSuccess

    companion object {
        private const val CHECK = "com.microntek.widget.check"
        /** Lo que se espera tras play o pausa para preguntar cómo quedó. */
        private const val ANSWER_MS = 1_000L
        /** Las apps cuyos avisos se conocen; la primera instalada es la suya ([HeadUnit.bluetoothMusicApp]). */
        private val PACKAGES = setOf(MicrontekBluetooth.MUSIC_APP, MicrontekBluetooth.OLD_MUSIC_APP)

        /** El aviso de cada orden (el de siguiente va sin `bt`, así es el de la pantalla). */
        internal fun action(command: Command): String = when (command) {
            Command.PLAY, Command.PAUSE -> "com.microntek.widget.btplaypause"
            Command.PREVIOUS -> "com.microntek.widget.btprev"
            Command.NEXT -> "com.microntek.widget.next"
        }

        /**
         * ¿Se manda la orden? Play y pausa alternan: con el celular ya sonando ([playing]), el play lo pausaría (y al revés).
         * Sin saber, se manda; también si hace poco ([heldMs]) ya se dejó de mandar: la persona insiste y quizá el estado
         * es viejo.
         */
        internal fun commandGoes(command: Command, playing: Boolean?, heldMs: Long?): Boolean = when (command) {
            Command.PLAY -> playing != true || insists(heldMs)
            Command.PAUSE -> playing != false || insists(heldMs)
            Command.NEXT, Command.PREVIOUS -> true
        }

        private fun insists(heldMs: Long?) = heldMs != null && heldMs < NwdBluetoothLink.INSIST_MS

        /** La app cuyos avisos se conocen, o null: otra familia, o la app de marca que se usa ([known]) es otra. */
        internal fun appOf(family: HeadUnit, known: String?): String? = known?.takeIf { family == HeadUnit.MICRONTEK && it in PACKAGES }

        /** Solo en la familia Microntek con una de esas apps; si no, null. Consulta al instalador. */
        fun of(context: Context, family: HeadUnit, main: Handler, trace: (String) -> Unit): MicrontekBluetoothLink? =
            appOf(family, HeadUnit.bluetoothMusicApp(context))?.let { MicrontekBluetoothLink(context, it, main, trace) }
    }
}
