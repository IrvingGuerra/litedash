package com.irvingguerra.litedash.feature.music

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Binder
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import java.util.concurrent.Executors

/**
 * La música del celular en las pantallas FYT (UIS7862, UIS8581A…): su Bluetooth va por un módulo aparte, sin sesión de
 * medios ni AVRCP de Android, y su app (`com.syu.bt`) lo lee del servicio de sistema `com.syu.ms` por Binder (acción
 * `com.syu.ms.toolkit`, interfaz `com.syu.ipc.IRemoteToolkit`, módulo 2 = Bluetooth). Aquí se hace lo mismo:
 * - Leer: se registra a sus avisos (0 título, 1 artista, 13 estado con 1 = sonando, 34 A2DP con 0 = sin celular) y los
 *   pasa como un aviso más ([BroadcastMeta]) al mismo camino que los demás ([onMeta]).
 * - Mandar: transacción 1 con 0 anterior, 1 siguiente, 2 play/pausa (alterna: solo se manda si el estado lo pide, y el
 *   estado cambia al mandarlo).
 *
 * Solo se crea en la familia FYT con `com.syu.bt` y `com.syu.ms` instalados ([of]); se conecta mientras la música está a
 * la vista ([open]/[close]). Si el servicio dice ser otra interfaz, ya no se le manda nada (un código de otro firmware
 * podría hacer otra cosa). Se crea y se usa desde el hilo principal; los avisos llegan en el hilo de Binder.
 */
internal class FytBluetoothLink private constructor(
    context: Context,
    private val onMeta: (BroadcastMeta) -> Unit,
    private val trace: (String) -> Unit,
) {
    private val context = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "bluetooth-fyt") }
    @Volatile private var module: IBinder? = null
    private var bound = false
    /** El servicio no es el que se espera o no dio el módulo: ya no se intenta. */
    private var refused = false
    /** El último estado que avisó (null = aún no se sabe): play/pausa alterna, así que solo se manda lo que cambia algo. */
    @Volatile private var playing: Boolean? = null
    /** El módulo está conectado y lo último que avisó es que el celular suena. */
    val sounding: Boolean get() = module != null && playing == true
    @Volatile private var heard = 0
    /** Título y artista llegan en avisos aparte: se mandan siempre juntos ([FytSong]). */
    private val song = FytSong()

    /** Mientras la música está a la vista: se conecta y se registra a sus avisos. */
    fun open() {
        if (bound || refused) return
        bound = bindTo(Intent(ACTION).setPackage(PACKAGE)) || bindTo(Intent().setComponent(ComponentName(PACKAGE, SERVICE_CLASS)))
        if (!bound) refuse("no se pudo conectar")
    }

    /** La música salió de la pantalla: se quita de sus avisos y se desconecta. */
    fun close() {
        val m = module
        module = null
        song.reset()
        if (m != null) worker.execute { CODES.forEach { register(m, it, on = false) } }
        if (bound) runCatching { context.unbindService(connection) }
        bound = false
    }

    /**
     * Play, pausa, siguiente o anterior; false = no se pudo (sin módulo, o play/pausa sin saber si suena) y la orden sigue
     * por el camino de siempre.
     */
    fun music(command: Command): Boolean {
        val m = module ?: return false
        val code = when (command) {
            Command.PREVIOUS -> 0
            Command.NEXT -> 1
            Command.PLAY -> if (playing == false) 2 else return false
            Command.PAUSE -> if (playing == true) 2 else return false
        }
        // 2 alterna: se da por hecho al mandarlo (el aviso del módulo lo corrige), o un segundo toque antes del aviso
        // alternaría otra vez.
        if (code == 2) playing = !playing!!
        worker.execute {
            val data = Parcel.obtain()
            try {
                data.writeInterfaceToken(MODULE)
                data.writeInt(code)
                data.writeIntArray(null)
                data.writeFloatArray(null)
                data.writeStringArray(null)
                m.transact(TX_COMMAND, data, null, IBinder.FLAG_ONEWAY)
                trace("bluetooth fyt: ${command.label}")
            } catch (e: Exception) {
                trace("bluetooth fyt: ${command.label} falló (${e.javaClass.simpleName})")
            } finally {
                data.recycle()
            }
        }
        return true
    }

    /** Para el reporte. */
    fun describe(): String = "Bluetooth FYT ($PACKAGE): " + when {
        refused -> "no se usa"
        module != null -> "conectado, avisos=$heard, sonando=${playing ?: "-"}"
        bound -> "conectando"
        else -> "sin conectar"
    } + " (${BluetoothFytMeta.lastFrom ?: "sin avisos al launcher"})"

    private fun bindTo(intent: Intent): Boolean =
        runCatching { context.bindService(intent, connection, Context.BIND_AUTO_CREATE) }.getOrDefault(false).also {
            if (!it) runCatching { context.unbindService(connection) }
        }

    private fun refuse(why: String) {
        trace("bluetooth fyt: $why")
        refused = true
        close()
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            if (binder == null) return refuse("conectó sin servicio")
            worker.execute {
                val said = runCatching { binder.interfaceDescriptor }.getOrNull()
                val m = if (said == TOOLKIT) moduleOf(binder) else null
                val modSaid = m?.let { runCatching { it.interfaceDescriptor }.getOrNull() }
                main.post {
                    if (refused || !bound) return@post
                    if (said != TOOLKIT) return@post refuse("su interfaz es $said")
                    if (m == null || modSaid != MODULE) return@post refuse("el módulo Bluetooth no contestó ($modSaid)")
                    module = m
                    trace("bluetooth fyt: conectado")
                    worker.execute { CODES.forEach { register(m, it, on = true) } }
                }
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            // Android lo vuelve a conectar solo si regresa (onServiceConnected otra vez).
            module = null
        }
    }

    /** El módulo Bluetooth del servicio (transacción 1 con el número del módulo); null si no lo da. */
    private fun moduleOf(toolkit: IBinder): IBinder? {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(TOOLKIT)
            data.writeInt(MODULE_BLUETOOTH)
            if (!toolkit.transact(TX_MODULE, data, reply, 0)) return null
            reply.readException()
            reply.readStrongBinder()
        } catch (_: Exception) {
            null
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    /** Registrarse (3, pidiendo el valor de ahora) o quitarse (4) del aviso [code]. */
    private fun register(module: IBinder, code: Int, on: Boolean) {
        val data = Parcel.obtain()
        try {
            data.writeInterfaceToken(MODULE)
            data.writeStrongBinder(callback)
            data.writeInt(code)
            if (on) data.writeInt(1)
            module.transact(if (on) TX_REGISTER else TX_UNREGISTER, data, null, IBinder.FLAG_ONEWAY)
        } catch (_: Exception) {
        } finally {
            data.recycle()
        }
    }

    /** Lo que avisa el módulo (en el hilo de Binder): se pasa al hilo principal como un aviso más. */
    private val callback = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code == INTERFACE_TRANSACTION) {
                reply?.writeString(CALLBACK)
                return true
            }
            if (code != TX_UPDATE) return super.onTransact(code, data, reply, flags)
            val meta = runCatching {
                data.enforceInterface(CALLBACK)
                val what = data.readInt()
                val ints = data.createIntArray()
                data.createFloatArray()
                val strs = data.createStringArray()
                BluetoothFytMeta.fromModule(what, ints?.firstOrNull(), strs?.firstOrNull())?.let { song.join(what, it) }
            }.getOrNull() ?: return true
            heard++
            meta.playing?.let { playing = it }
            main.post { if (module != null) onMeta(meta) }
            return true
        }
    }

    companion object {
        private const val PACKAGE = "com.syu.ms"
        private const val ACTION = "com.syu.ms.toolkit"
        /** Si la acción no se deja usar: el servicio por su nombre (así lo exponen algunas versiones). */
        private const val SERVICE_CLASS = "app.ToolkitService"
        private const val TOOLKIT = "com.syu.ipc.IRemoteToolkit"
        private const val MODULE = "com.syu.ipc.IRemoteModule"
        private const val CALLBACK = "com.syu.ipc.IModuleCallback"
        private const val MODULE_BLUETOOTH = 2
        private const val TX_MODULE = 1
        private const val TX_COMMAND = 1
        private const val TX_REGISTER = 3
        private const val TX_UNREGISTER = 4
        private const val TX_UPDATE = 1
        private val CODES = intArrayOf(
            BluetoothFytMeta.TITLE, BluetoothFytMeta.ARTIST, BluetoothFytMeta.STATE, BluetoothFytMeta.A2DP,
        )

        /** Solo en la familia FYT con su app de Bluetooth y su servicio; si no, null. Consulta al instalador. */
        fun of(context: Context, family: HeadUnit, onMeta: (BroadcastMeta) -> Unit, trace: (String) -> Unit): FytBluetoothLink? =
            if (family == HeadUnit.FYT && context.hasPackage(HeadUnit.FYT_BLUETOOTH) && context.hasPackage(PACKAGE)) {
                FytBluetoothLink(context, onMeta, trace)
            } else {
                null
            }
    }
}

/**
 * El módulo FYT avisa título y artista por separado y en cualquier orden: esto los junta para que cada aviso lleve los
 * dos (puro, probado en `FytBluetoothTest`). Un título nuevo borra el artista, salvo que el artista haya llegado antes
 * que él (el título de ahora ya tenía el suyo) o que aún no hubiera título (al conectar). Avisos en el hilo de Binder.
 */
internal class FytSong {
    private var title: String? = null
    private var artist: String? = null
    /** El título de ahora ya recibió su artista. */
    private var titleHasArtist = false
    /** Llegó otro artista cuando el título ya tenía el suyo: es el de la canción que sigue. */
    private var artistAhead = false

    @Synchronized
    fun join(what: Int, meta: BroadcastMeta): BroadcastMeta = when (what) {
        BluetoothFytMeta.TITLE -> {
            if (meta.title != title) {
                val keep = artistAhead || title == null
                if (!keep) artist = null
                titleHasArtist = keep && artist != null
                title = meta.title
                artistAhead = false
            }
            meta.copy(artist = artist)
        }
        BluetoothFytMeta.ARTIST -> {
            if (titleHasArtist) artistAhead = true else titleHasArtist = true
            artist = meta.artist
            meta.copy(title = title)
        }
        else -> meta
    }

    @Synchronized
    fun reset() {
        title = null
        artist = null
        titleHasArtist = false
        artistAhead = false
    }
}

/**
 * De lo que dicen las apps FYT a un [BroadcastMeta] (puro, probado en `FytBluetoothTest`): el módulo Bluetooth de
 * `com.syu.ms` y los dos servicios con que sus apps le avisan al launcher de la pantalla ([FytLauncherService]).
 */
internal object BluetoothFytMeta {
    const val TITLE = 0
    const val ARTIST = 1
    const val STATE = 13
    const val A2DP = 34
    /** La música USB de fábrica (`com.syu.music`). */
    const val USB_MUSIC = "com.syu.music"
    /** `com.syu.music` le avisa al launcher así: title, play_artist, play_state (boolean). */
    const val LAUNCHER_MUSIC = "com.fyt.launcher.music"
    /** `com.syu.bt` le avisa al launcher así, un dato por vez: btav, btav_art, btav_playpause ("1" = sonando). */
    const val LAUNCHER_BLUETOOTH = "com.syu.widget.BtavService"

    /** Para el reporte: de dónde llegó el último aviso al launcher. */
    @Volatile var lastFrom: String? = null

    /**
     * Un aviso del módulo: [what] = el código, [int] y [text] = el primer valor de cada tipo. Null = no es de los nuestros.
     * Van a nombre de `com.syu.bt` (la app que toca esa música): así las órdenes siguen por el módulo y no por el
     * Bluetooth de Android, si la pantalla también lo trae.
     */
    fun fromModule(what: Int, int: Int?, text: String?): BroadcastMeta? = when (what) {
        TITLE -> BroadcastMeta(title = text?.trim()?.ifEmpty { null }, artist = null, playing = null, pkg = HeadUnit.FYT_BLUETOOTH, bluetooth = true)
        ARTIST -> BroadcastMeta(title = null, artist = text?.trim()?.ifEmpty { null }, playing = null, pkg = HeadUnit.FYT_BLUETOOTH, bluetooth = true)
        STATE -> int?.let { BroadcastMeta(title = null, artist = null, playing = it == 1, pkg = HeadUnit.FYT_BLUETOOTH, bluetooth = true) }
        // Sin celular conectado no suena nada.
        A2DP -> if (int == 0) BroadcastMeta(title = null, artist = null, playing = false, pkg = HeadUnit.FYT_BLUETOOTH, bluetooth = true) else null
        else -> null
    }

    /** Un aviso de los servicios del launcher ([action], con sus [extras]); null si no trae nada. */
    fun fromLauncher(action: String?, extras: Map<String, Any?>): BroadcastMeta? {
        val meta = when (action) {
            LAUNCHER_BLUETOOTH -> BroadcastMeta(
                title = extras.text("btav"), artist = extras.text("btav_art"),
                playing = extras["btav_playpause"]?.toString()?.trim()?.let { it == "1" },
                pkg = HeadUnit.FYT_BLUETOOTH, bluetooth = true,
            )
            LAUNCHER_MUSIC -> BroadcastMeta(
                title = extras.text("title"), artist = extras.text("play_artist"),
                playing = playingFlag(extras["play_state"]),
                pkg = USB_MUSIC, bluetooth = false,
            )
            else -> null
        }
        return meta?.takeIf { it.title != null || it.artist != null || it.playing != null }
    }
}
