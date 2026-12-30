package com.irvingguerra.litedash.feature.music

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.Parcel
import android.os.SystemClock
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** Un dato que se le pide a un servicio TS: su código de llamada (sin argumentos) y si contesta texto o número. */
internal class TsField(val label: String, val code: Int, val text: Boolean = false)

/** Un servicio de `com.ts.MainUI`; [fields] solo se piden si dice ser [descriptor]. */
internal class TsService(val name: String, val cls: String, val action: String?, val descriptor: String, val fields: List<TsField>)

/**
 * Para los reportes (issue #81: Junsun V1 Pro y demás con el firmware TS): si la radio de fábrica, dentro de
 * `com.ts.MainUI`, se deja leer desde fuera. Solo lee: nunca manda una orden ni llama otro código que los de
 * [SERVICES], y nada si el servicio dice ser otra interfaz. Los códigos no se han visto contestar en una pantalla.
 */
internal object TsRadioReport {
    private const val PACKAGE = "com.ts.MainUI"
    /** Para conectarse y todas las llamadas: LiteDash Connect solo espera 3 s el reporte de la pantalla. */
    private const val TIMEOUT_MS = 1_500L
    private const val MAX_TEXT = 40

    private const val NO_SERVICE = "sin servicio"
    private const val NO_ANSWER = "no contestó"

    val MAIN_UI = TsService(
        "MainUI", "com.ts.main.common.MainUI", "android.intent.action.MAIN_UI", "com.ts.main.common.ITsCommon",
        // Modo: 0 ninguno (Android), 1 radio, 2 disco, 3 USB, 4 SD, 5 Bluetooth, 8 AUX.
        listOf(TsField("modo", 10), TsField("banda", 33, text = true), TsField("frecuencia", 34, text = true)),
    )
    val SPEECH_RADIO = TsService(
        "TsRadioService", "com.ts.tsspeechlib.radio.TsRadioService", null, "com.ts.tsspeechlib.radio.ITsSpeechRadio",
        // Estado: 1 = en la radio.
        listOf(TsField("estado", 8)),
    )
    private val SERVICES = listOf(MAIN_UI, SPEECH_RADIO)

    /** La línea del reporte; null si la pantalla no es TS. Espera a los servicios: nunca en el hilo principal. */
    fun describe(context: Context): String? {
        if (!context.hasPackage(PACKAGE)) return null
        // Los dos a la vez, para no sumar sus plazos.
        val pool = Executors.newFixedThreadPool(SERVICES.size)
        val asked = SERVICES.map { it.name to pool.submit<String> { probe(context.applicationContext, it) } }
        pool.shutdown()
        return line(asked.map { (name, said) -> name to runCatching { said.get() }.getOrElse(::word) })
    }

    fun line(parts: List<Pair<String, String>>): String = parts.joinToString(" · ", "Radio TS: ") { (name, said) -> "$name=$said" }

    /** Lo que dice [service] ya conectado, que se presenta como [said]; [read] pide un dato (solo si es la interfaz esperada). */
    fun answer(service: TsService, said: String?, read: (TsField) -> Any?): String {
        if (said != service.descriptor) return "otra interfaz: ${clean(said)}"
        return clean(said) + service.fields.joinToString("") { f ->
            " ${f.label}=" + try { clean(read(f)?.toString()) } catch (e: Exception) { word(e) }
        }
    }

    /** Una falla en pocas palabras. */
    fun word(e: Throwable): String = when (e) {
        is SecurityException -> "sin permiso"
        is TimeoutException -> NO_ANSWER
        else -> "falló (${e.javaClass.simpleName})"
    }

    /** En un renglón, sin caracteres de control y corto; "-" = vacío. */
    fun clean(text: String?): String =
        text.orEmpty().filterNot(Char::isISOControl).trim().take(MAX_TEXT).ifEmpty { "-" }

    /** Se conecta a [service], lo lee y siempre se desconecta. */
    private fun probe(context: Context, service: TsService): String {
        val deadline = SystemClock.elapsedRealtime() + TIMEOUT_MS
        fun left() = (deadline - SystemClock.elapsedRealtime()).coerceAtLeast(0)
        val connection = Connection()
        // Las llamadas van en su hilo: si el servicio se cuelga, el reporte no se queda esperando.
        val worker = Executors.newSingleThreadExecutor { Thread(it, "ts-radio-report").apply { isDaemon = true } }
        return try {
            val intent = Intent(service.action).setComponent(ComponentName(PACKAGE, service.cls))
            if (!context.bindService(intent, connection, Context.BIND_AUTO_CREATE)) return NO_SERVICE
            if (!connection.done.await(left(), TimeUnit.MILLISECONDS)) return NO_ANSWER
            val binder = connection.binder ?: return NO_SERVICE
            fun <T> ask(call: () -> T): T {
                // Lo que falló dentro del hilo sale tal cual, no envuelto en ExecutionException.
                val asked = worker.submit<Result<T>> { runCatching(call) }
                return asked.get(left(), TimeUnit.MILLISECONDS).getOrThrow()
            }
            answer(service, ask { binder.interfaceDescriptor }) { field -> ask { read(binder, service.descriptor, field) } }
        } catch (e: Exception) {
            word(e)
        } finally {
            // Lo que aún no se pedía ya no se pide.
            worker.shutdownNow()
            runCatching { context.unbindService(connection) }
        }
    }

    private fun read(binder: IBinder, descriptor: String, field: TsField): Any? {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(descriptor)
            if (!binder.transact(field.code, data, reply, 0)) return "no lo conoce"
            reply.readException()
            // Una respuesta vacía se leería como 0.
            if (reply.dataAvail() == 0) return null
            return if (field.text) reply.readString() else reply.readInt()
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    private class Connection : ServiceConnection {
        val done = CountDownLatch(1)
        @Volatile var binder: IBinder? = null

        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            binder = service
            done.countDown()
        }

        override fun onServiceDisconnected(name: ComponentName?) = Unit

        // Existe pero no se deja usar (Android 8+; antes, vence el plazo).
        override fun onNullBinding(name: ComponentName?) = done.countDown()
    }
}
