package com.irvingguerra.litedash.feature.music

import android.content.Context

/**
 * El servicio de Bluetooth de las pantallas NWD (`com.bt.bc03`, interfaz `com.bt.BTFeature`): play, pausa, siguiente y
 * anterior de la música del celular sin abrir su app, y pedirle la canción (contesta con su aviso
 * [NwdBluetooth.ID3]). Sin probar en una NWD real.
 *
 * Solo se crea en la familia NWD con el servicio instalado ([of]) y no se conecta hasta la primera orden ([NwdBinder]).
 */
internal class NwdBluetoothLink private constructor(context: Context, trace: (String) -> Unit) {
    private val binder = NwdBinder(context, ACTION, PACKAGE, DESCRIPTOR, "bluetooth nwd", trace)

    /** Play, pausa, siguiente o anterior ([Command]) a la música del celular. */
    fun music(command: Command) = binder.send(CODE_MUSIC, "música ${command.label}") { it.writeInt(musicCode(command)) }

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
        /** `BTConstant.MusicCommand`: el código lleva 0 play, 1 pausa, 2 siguiente, 3 anterior. */
        private const val CODE_MUSIC = 23
        /** Pide la canción: el servicio contesta con su aviso [NwdBluetooth.ID3]. */
        private const val CODE_ID3 = 60

        /** El número que lleva cada orden en el código [CODE_MUSIC]. */
        internal fun musicCode(command: Command): Int = when (command) {
            Command.PLAY -> 0
            Command.PAUSE -> 1
            Command.NEXT -> 2
            Command.PREVIOUS -> 3
        }

        /** Solo en la familia NWD con el servicio instalado; si no, null. Consulta al instalador. */
        fun of(context: Context, family: HeadUnit, trace: (String) -> Unit): NwdBluetoothLink? =
            if (family == HeadUnit.NWD && context.hasPackage(PACKAGE)) NwdBluetoothLink(context, trace) else null
    }
}
