package com.irvingguerra.litedash.feature.music

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import java.util.concurrent.Executors

/**
 * Un servicio de las pantallas NWD por Binder (sin su AIDL, solo con los códigos de cada llamada).
 * No se conecta hasta la primera llamada; si el servicio dice ser otra interfaz ([descriptor]) o no contesta, ya no se
 * le manda nada (un código de otro firmware podría hacer otra cosa). Las llamadas van en su propio hilo, en orden; lo
 * que contestan regresa al hilo principal. Se crea y se usa desde el hilo principal.
 */
internal class NwdBinder(
    context: Context,
    private val action: String,
    private val pkg: String,
    private val descriptor: String,
    private val tag: String,
    private val trace: (String) -> Unit,
) {
    private val context = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { Thread(it, tag.replace(' ', '-')) }
    @Volatile private var service: IBinder? = null
    /** Llamadas que esperan la conexión. */
    private val waiting = PendingCalls<Waiting>()
    private var bound = false
    /** El servicio se cayó estando conectado; Android lo vuelve a conectar si regresa. */
    private var dropped = false
    /** El servicio no es el que se espera o no se deja conectar: ya no se intenta. */
    var refused = false
        private set
    val connected: Boolean get() = service != null

    /**
     * Manda [code] con lo que escribe [write]; [read] lee la respuesta y [done] la recibe (null = falló). Si espera la
     * conexión, una llamada con [key] reemplaza a la que espera con la misma.
     */
    fun <T> call(
        code: Int, label: String, write: (Parcel) -> Unit, read: (Parcel) -> T, key: Any? = null, done: ((T?) -> Unit)? = null,
    ) {
        val job = { b: IBinder ->
            val result = transact(b, code, label, write, read)
            if (done != null) main.post { done(result) }
        }
        if (refused) {
            done?.invoke(null)
            return
        }
        val b = service
        if (b != null) {
            worker.execute { job(b) }
            return
        }
        // Si no conecta, quien espera respuesta la recibe como fallida.
        // La llave solo cuenta con el servicio caído: en la primera conexión se manda todo lo que se pidió, como siempre.
        waiting.add(Waiting({ binder -> worker.execute { job(binder) } }, done?.let { d -> { d(null) } }), key.takeIf { dropped })
        if (bound) {
            // Caído: lo que espera tiene plazo (sin rechazarlo: Android lo vuelve a conectar si regresa).
            if (dropped) {
                main.removeCallbacks(droppedTimeout)
                main.postDelayed(droppedTimeout, CONNECT_TIMEOUT_MS)
            }
            return
        }
        bound = runCatching { context.bindService(Intent(action).setPackage(pkg), connection, Context.BIND_AUTO_CREATE) }.getOrDefault(false)
        if (!bound) return refuse("no se pudo conectar")
        main.postDelayed(connectTimeout, CONNECT_TIMEOUT_MS)
    }

    /** Solo manda (sin respuesta que leer); mientras espera la conexión solo vale la última con la misma [key]. */
    fun send(code: Int, label: String, key: Any = code, write: (Parcel) -> Unit) = call(code, label, write, read = {}, key = key)

    /** Una llamada que espera: [run] la manda al conectar; [fail] avisa a quien espera respuesta que falló. */
    private class Waiting(val run: (IBinder) -> Unit, val fail: (() -> Unit)?)

    private val connectTimeout = Runnable { if (service == null) refuse("no contestó en $CONNECT_TIMEOUT_MS ms") }

    /** Caído y sin regresar a tiempo: lo que espera falla, sin rechazar el servicio. */
    private val droppedTimeout = Runnable {
        if (service != null) return@Runnable
        trace("$tag: no regresó en $CONNECT_TIMEOUT_MS ms")
        failWaiting()
    }

    private fun failWaiting() = waiting.drain().forEach { it.fail?.invoke() }

    private fun refuse(why: String) {
        trace("$tag: $why")
        refused = true
        main.removeCallbacks(droppedTimeout)
        failWaiting()
        if (bound) runCatching { context.unbindService(connection) }
        bound = false
        service = null
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            main.removeCallbacks(connectTimeout)
            main.removeCallbacks(droppedTimeout)
            if (binder == null) return refuse("conectó sin servicio")
            worker.execute {
                val said = runCatching { binder.interfaceDescriptor }.getOrNull()
                main.post {
                    if (refused) return@post
                    if (said != descriptor) return@post refuse("su interfaz es $said")
                    service = binder
                    dropped = false
                    waiting.drain().forEach { it.run(binder) }
                }
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            // Android lo vuelve a conectar solo si regresa.
            service = null
            dropped = true
        }
    }

    private fun <T> transact(binder: IBinder, code: Int, label: String, write: (Parcel) -> Unit, read: (Parcel) -> T): T? {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(descriptor)
            write(data)
            check(binder.transact(code, data, reply, 0)) { "rechazó $code" }
            reply.readException()
            read(reply).also { trace("$tag: $label") }
        } catch (e: Exception) {
            trace("$tag: $label falló (${e.javaClass.simpleName})")
            null
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 3_000L
    }
}

/**
 * Lo que espera la conexión, en orden. Uno con llave reemplaza al que espera con la misma (de play, pausa, play… solo
 * vale la última); los que no traen llave (las lecturas) se conservan todos.
 */
internal class PendingCalls<T> {
    private val items = ArrayList<Pair<Any?, T>>()

    fun add(item: T, key: Any? = null) {
        if (key != null) items.removeAll { it.first == key }
        items += key to item
    }

    /** Lo que esperaba, en orden; queda vacío. */
    fun drain(): List<T> = items.map { it.second }.also { items.clear() }
}
