package com.irvingguerra.litedash.feature.music

import android.content.Context
import android.os.SystemClock

/**
 * El servicio de Bluetooth de las pantallas NWD (`com.bt.bc03`, interfaz `com.bt.BTFeature`): play, pausa, siguiente y
 * anterior de la música del celular sin abrir su app, y pedirle la canción (contesta con su aviso
 * [NwdBluetooth.ID3]). Sin probar en una NWD real.
 *
 * Solo se crea en la familia NWD con el servicio instalado ([of]) y no se conecta hasta la primera orden ([NwdBinder]).
 */
internal class NwdBluetoothLink private constructor(context: Context, private val trace: (String) -> Unit) {
    private val binder = NwdBinder(context, ACTION, PACKAGE, DESCRIPTOR, "bluetooth nwd", trace)

    /** La última orden (para tirar un play que esperaba respuesta y ya no viene al caso). */
    private var order = 0
    private var last: Command? = null
    private var heldAt: Long? = null

    /**
     * Play, pausa, siguiente o anterior ([Command]) a la música del celular. Su «play» alterna: con el celular ya sonando
     * lo pausaba (reportes A3C776 y AF35B0), así que antes se pregunta si suena ([playGoes]). Desde el hilo principal.
     */
    fun music(command: Command) {
        val mine = ++order
        val before = last
        last = command
        if (command != Command.PLAY) return send(command)
        binder.call(CODE_PLAYING, "¿suena el celular?", write = {}, read = { it.readInt() != 0 }, key = CODE_PLAYING) { playing ->
            if (mine != order) return@call
            val now = SystemClock.elapsedRealtime()
            if (playGoes(playing, before, heldAt?.let { now - it })) {
                heldAt = null
                send(Command.PLAY)
            } else {
                heldAt = now
                trace("bluetooth nwd: el celular ya suena, no se manda play")
                // Sin orden no hay aviso nuevo: se le pide la canción para que se vea.
                askSong()
            }
        }
    }

    private fun send(command: Command) = binder.send(CODE_MUSIC, "música ${command.label}") { it.writeInt(musicCode(command)) }

    /** Que el servicio vuelva a mandar la canción del celular por su aviso. */
    fun askSong() = binder.send(CODE_ID3, "pedir canción") {}

    /** Para el reporte. */
    fun describe(): String = "Bluetooth NWD ($PACKAGE): " + when {
        binder.refused -> "no se usa (no contestó o no es $DESCRIPTOR)"
        binder.connected -> "conectado"
        else -> "sin conectar"
    }

    companion object {
        const val PACKAGE = "com.bt.bc03"
        private const val ACTION = "com.bt.ACTION_START_SERVICE"
        private const val DESCRIPTOR = "com.bt.BTFeature"
        /** El código lleva 0 play (alterna: si ya suena, pausa), 1 pausa, 2 siguiente, 3 anterior. */
        private const val CODE_MUSIC = 23
        /** ¿Suena la música del celular? Contesta un entero: 0 = no. */
        private const val CODE_PLAYING = 24
        /** Pide la canción: el servicio contesta con su aviso [NwdBluetooth.ID3]. */
        private const val CODE_ID3 = 60

        /** El número que lleva cada orden en el código [CODE_MUSIC]. */
        internal fun musicCode(command: Command): Int = when (command) {
            Command.PLAY -> 0
            Command.PAUSE -> 1
            Command.NEXT -> 2
            Command.PREVIOUS -> 3
        }

        /** Tras no mandar un play, otro en este rato sí se manda: la persona insiste, quizá el servicio contestó mal. */
        internal const val INSIST_MS = 10_000L

        /**
         * ¿Se manda el play? No, si el servicio dice que ya suena ([playing]; null = no contestó, se manda como siempre).
         * Se manda de todos modos si lo último fue nuestra pausa ([before]) o si hace poco ([heldMs]) ya se dejó de mandar.
         */
        internal fun playGoes(playing: Boolean?, before: Command?, heldMs: Long?): Boolean =
            playing != true || before == Command.PAUSE || heldMs != null && heldMs < INSIST_MS

        /** Solo en la familia NWD con el servicio instalado; si no, null. Consulta al instalador. */
        fun of(context: Context, family: HeadUnit, trace: (String) -> Unit): NwdBluetoothLink? =
            if (family == HeadUnit.NWD && context.hasPackage(PACKAGE)) NwdBluetoothLink(context, trace) else null
    }
}
