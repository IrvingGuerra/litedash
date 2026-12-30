package com.irvingguerra.litedash

import android.content.Context
import android.media.AudioManager
import android.os.SystemClock
import com.irvingguerra.litedash.feature.music.NwdRadioSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * La radio de fábrica tras una frase de la guía: si sonaba antes ([before]) y al terminar ([after]) la pantalla ya no la
 * oye, se le devuelve, igual que tras el pitido ([beepKeepingRadio]). Revisa a los [checksMs] (uno tras otro) y ya. Dos
 * frases seguidas cuentan como una: la segunda ya no oye la radio, pero se debe desde la primera.
 */
internal class RadioReturn(private val scope: CoroutineScope, private val checksMs: LongArray, private val audio: Audio) {
    /** Lo que se le pregunta a la pantalla (todo en [scope], nunca en el hilo principal). */
    interface Audio {
        fun source(): Int?
        fun radioHeard(): Boolean
        /** Android ya toca otra cosa: la persona cambió de fuente durante la frase y no hay que quitársela. */
        fun androidPlays(): Boolean
        fun giveBackIfTaken(): Boolean
    }

    private var owed = false
    private var check: Job? = null
    @Volatile private var trace: String? = null

    /** Antes de pedir el audio para una frase. */
    @Synchronized
    fun before() {
        check?.cancel()
        check = null
        scope.launch {
            val source = audio.source()
            val heard = audio.radioHeard()
            synchronized(this@RadioReturn) { if (heard) owed = true }
            trace = "fuente antes=${source ?: "?"}"
        }
    }

    /** La frase terminó (o se cortó); llamarlo de más no hace nada. */
    @Synchronized
    fun after() {
        if (check?.isActive == true) return
        check = scope.launch {
            var since = 0L
            for (wait in checksMs) {
                delay(wait)
                since += wait
                if (!synchronized(this@RadioReturn) { owed }) return@launch
                val seen = "; $since ms después=${audio.source() ?: "?"}"
                val result = when {
                    audio.radioHeard() -> null
                    audio.androidPlays() -> ", Android toca otra cosa: no se devuelve"
                    audio.giveBackIfTaken() -> ", se le devolvió a la radio"
                    else -> null
                }
                trace += seen + result.orEmpty()
                if (result != null) break
            }
            synchronized(this@RadioReturn) { owed = false }
        }
    }

    /** Para el reporte; null si no ha hablado en esta sesión. */
    fun describe(): String? = trace
}

/** [RadioReturn] de esta pantalla: solo en la familia NWD (en las demás no se pregunta ni se revisa nada). */
internal object NwdVoiceReturn {
    @Volatile private var radio: RadioReturn? = null
    @Volatile private var spokeAt = 0L

    /** Al prender la voz: averigua la familia con tiempo, para no atrasar la primera frase. */
    fun prepare(context: Context) {
        if (radio == null) radioGuard.launch {
            if (SystemVolume.nwd(context) && radio == null) radio = RadioReturn(radioGuard, RADIO_CHECKS_MS, NwdAudio(context))
        }
    }

    fun before() {
        val r = radio ?: return
        spokeAt = SystemClock.elapsedRealtime()
        r.before()
    }

    fun after() {
        radio?.after()
    }

    /** El renglón del reporte; null si no es NWD o no ha hablado en esta sesión. */
    fun describe(): String? = radio?.describe()?.let { "Voz NWD: última hace ${(SystemClock.elapsedRealtime() - spokeAt) / 1000} s, $it" }

    private class NwdAudio(private val context: Context) : RadioReturn.Audio {
        override fun source() = NwdRadioSource.source(context)
        override fun radioHeard() = NwdRadioSource.heard(context)
        override fun androidPlays() = context.getSystemService(AudioManager::class.java).isMusicActive
        override fun giveBackIfTaken() = NwdRadioSource.giveBackIfTaken(context)
    }
}
