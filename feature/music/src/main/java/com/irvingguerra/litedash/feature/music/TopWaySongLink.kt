package com.irvingguerra.litedash.feature.music

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.SystemClock

/**
 * La canción del celular en las TopWay cuyo Bluetooth (`com.tw.bt`) no abre sesión ni pone aviso (#154, reporte 1D3B89): su
 * app solo la cuenta si se le pide ([ask]); desde ahí repite [TopWayBluetooth.SONG] con cada canción y cada segundo, hasta
 * que su proceso se reinicia. Si suena o no, lo dice el avance ([TopWaySong]). En las T3 se sabe que no contesta: ahí todo
 * queda como antes. Con sesión con título, la sesión sigue mandando.
 *
 * Solo en la familia TopWay ([of]). Desde el hilo principal.
 */
internal class TopWaySongLink private constructor(
    private val context: Context,
    private val main: Handler,
    private val onMeta: (BroadcastMeta) -> Unit,
    private val trace: (String) -> Unit,
) {
    private val song = TopWaySong()
    // Los lee también el reporte, en otro hilo.
    @Volatile private var asked = 0
    @Volatile private var answers = 0
    @Volatile private var told: Boolean? = null

    /** El avance se detuvo: el celular quedó en pausa. */
    private val still = Runnable { tell(song.stopped()) }

    /** Que cuente la canción (y siga avisando). */
    fun ask() {
        runCatching { context.sendBroadcast(Intent(GET).setPackage(HeadUnit.TOPWAY_BLUETOOTH)) }
            .onSuccess { asked++ }
            .onFailure { trace("bluetooth topway: no se pudo pedir la canción (${it.javaClass.simpleName})") }
    }

    /** Llegó su aviso. True = el celular se acaba de ir (lo que se mostraba de él ya no vale). */
    fun noticed(extras: Map<String, Any?>): Boolean {
        answers++
        val meta = song.read(extras, SystemClock.elapsedRealtime())
        if (song.none) {
            val left = told != null
            close()
            return left
        }
        // Solo si avanzó: en pausa los avisos siguen llegando cada segundo, y no deben alargar la espera.
        if (song.advanced) {
            main.removeCallbacks(still)
            main.postDelayed(still, TopWaySong.STILL_MS)
        }
        tell(meta)
        return false
    }

    private fun tell(meta: BroadcastMeta?) {
        if (meta == null) return
        told = meta.playing
        onMeta(meta)
    }

    /** Ya no hay piezas a la vista: no llegan sus avisos. */
    fun close() {
        main.removeCallbacks(still)
        song.forget()
        told = null
    }

    /** Para el reporte. */
    fun describe(): String = "Canción TopWay (com.tw.bt): pedida=$asked, avisos=$answers, suena=${told?.let(::yes) ?: "?"}"

    companion object {
        private const val GET = "com.unisound.intent.action.GET_ID3_INFO"

        /** Solo en la familia TopWay con `com.tw.bt`; si no, null. Consulta al instalador. */
        fun of(context: Context, family: HeadUnit, main: Handler, onMeta: (BroadcastMeta) -> Unit, trace: (String) -> Unit): TopWaySongLink? =
            if (family == HeadUnit.TOPWAY && context.hasPackage(HeadUnit.TOPWAY_BLUETOOTH)) TopWaySongLink(context, main, onMeta, trace) else null
    }
}

/**
 * De los avisos de `com.tw.bt` (uno por segundo, con la canción y su avance) a lo que suena. Su app repite la última canción
 * aunque el celular ya no esté: mientras el avance no se mueva, no hay canción que enseñar. Puro, para probarlo.
 */
internal class TopWaySong {
    private var title = ""
    private var artist = ""
    private var progress: Long? = null
    private var toldAt = 0L

    /** El avance se mueve: el celular suena. */
    var moving = false
        private set

    /** El último aviso movió el avance. */
    var advanced = false
        private set

    /** No hay canción: el celular no está (o aún no llega ningún aviso). */
    val none: Boolean get() = title.isEmpty()

    /** Lo que hay que contar de este aviso, a la hora [now]; null = nada nuevo (se repite cada segundo). */
    fun read(extras: Map<String, Any?>, now: Long): BroadcastMeta? {
        val (newTitle, newArtist) = songTexts(
            HeadUnit.TOPWAY_BLUETOOTH, extras.text(TopWayBluetooth.TITLE).orEmpty(), extras.text(TopWayBluetooth.ARTIST).orEmpty(),
        )
        val at = (extras[TopWayBluetooth.PROGRESS] as? Number)?.toLong()
        if (newTitle.isEmpty()) {
            forget()
            return null
        }
        val sameSong = newTitle == title && newArtist == artist
        val moved = at != null && progress != null && at != progress
        title = newTitle
        artist = newArtist
        progress = at
        advanced = moved
        val started = moved && !moving
        if (moved) moving = true
        if (!moving || sameSong && !started && now - toldAt < RENEW_MS) return null
        toldAt = now
        return meta(playing = true)
    }

    /** El avance se detuvo ([STILL_MS] sin moverse); null si no sonaba. */
    fun stopped(): BroadcastMeta? {
        if (!moving) return null
        moving = false
        return meta(playing = false)
    }

    fun forget() {
        title = ""
        artist = ""
        progress = null
        moving = false
        advanced = false
    }

    private fun meta(playing: Boolean) =
        BroadcastMeta(title = title, artist = artist.ifEmpty { null }, playing = playing, pkg = HeadUnit.TOPWAY_BLUETOOTH, bluetooth = true)

    companion object {
        /** Sin avanzar este rato = en pausa (avisa cada segundo). */
        const val STILL_MS = 3_000L
        /** Cada cuánto se vuelve a contar la misma canción, para que lo avisado no se dé por viejo. */
        const val RENEW_MS = 60_000L
    }
}
