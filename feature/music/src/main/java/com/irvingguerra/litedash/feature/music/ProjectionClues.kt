package com.irvingguerra.litedash.feature.music

import android.app.Notification
import android.os.SystemClock
import android.service.notification.StatusBarNotification
import java.util.TreeMap

/**
 * Solo para el reporte: qué dicen Z-Link y NowaLink (proyección de Android Auto / CarPlay en la pantalla), que no
 * publican sesión de música (1333A1, 9119A1, #87). Con esto se sabe si la canción llega por su aviso o su notificación.
 * Sin textos ni valores: solo qué campos traen y de qué largo (la canción es del usuario). No decide nada.
 */
object ProjectionClues {
    /** Avisos (broadcast) que mandan esas apps; se escuchan con los de la música, mientras haya una pieza a la vista. */
    val ACTIONS = listOf("com.zjinnova.zlink", "com.nwd.nowalink")

    private const val MAX_KEYS = 24
    private val NOTE_KEYS = listOf(
        Notification.EXTRA_TITLE, Notification.EXTRA_TEXT, Notification.EXTRA_SUB_TEXT,
        Notification.EXTRA_INFO_TEXT, Notification.EXTRA_BIG_TEXT,
    )

    private val notes = TreeMap<String, String>()
    private val casts = TreeMap<String, String>()

    /** ¿Es una de esas apps? (ZLink cambia de paquete según la marca: se busca por nombre). */
    fun watches(pkg: String): Boolean = pkg.contains("zlink", ignoreCase = true) || pkg.contains("nowalink", ignoreCase = true)

    /** La forma de su última notificación (las nuevas y, al empezar la música, las que ya estaban). */
    fun posted(sbn: StatusBarNotification) {
        val pkg = sbn.packageName ?: return
        if (!watches(pkg)) return
        val line = runCatching { noteShape(sbn.notification) }.getOrElse { "(no se pudo leer: ${it.javaClass.simpleName})" }
        synchronized(this) { notes[pkg] = "${stamp()} $line" }
    }

    /** La forma de su último aviso. */
    fun cast(action: String, extras: Map<String, Any?>) {
        synchronized(this) { casts[action] = "${stamp()} ${shape(extras)}" }
    }

    fun describe(): String = synchronized(this) {
        buildString {
            append("Proyección (Z-Link/NowaLink): notificaciones=")
            append(if (notes.isEmpty()) "ninguna" else notes.size)
            notes.forEach { (k, v) -> append("\n  ").append(k).append(": ").append(v) }
            append("\n  avisos=").append(if (casts.isEmpty()) "ninguno" else casts.size)
            casts.forEach { (k, v) -> append("\n  ").append(k).append(": ").append(v) }
        }
    }

    private fun stamp() = "${SystemClock.elapsedRealtime() / 1000 % 100_000}s"

    private fun noteShape(n: Notification): String {
        val x = n.extras
        val parts = NOTE_KEYS.mapNotNull { k -> x?.getCharSequence(k)?.takeIf { it.isNotEmpty() }?.let { "${k.removePrefix("android.")}(${it.length})" } }.toMutableList()
        if (x?.containsKey(Notification.EXTRA_MEDIA_SESSION) == true) parts += "sesión"
        n.category?.let { parts += "categoría=$it" }
        if (n.tickerText?.isNotEmpty() == true) parts += "ticker(${n.tickerText.length})"
        if (x?.containsKey(Notification.EXTRA_LARGE_ICON) == true || x?.containsKey("android.largeIcon.big") == true) parts += "imagen"
        return parts.joinToString(" ").ifEmpty { "(sin textos)" }
    }

    /** Llaves con su tipo y largo, sin valores; números y booleanos sí (no dicen nada del usuario). */
    internal fun shape(extras: Map<String, Any?>): String {
        if (extras.isEmpty()) return "(sin datos)"
        val keys = extras.keys.sorted()
        val shown = keys.take(MAX_KEYS).joinToString(" ") { k ->
            when (val v = extras[k]) {
                null -> "$k=null"
                is Number, is Boolean -> "$k=$v"
                is CharSequence -> "$k:texto(${v.length})"
                is Map<*, *> -> "$k:{${v.keys.joinToString(",")}}"
                else -> "$k:${v.javaClass.simpleName}"
            }
        }
        return if (keys.size > MAX_KEYS) "$shown … (+${keys.size - MAX_KEYS})" else shown
    }
}
