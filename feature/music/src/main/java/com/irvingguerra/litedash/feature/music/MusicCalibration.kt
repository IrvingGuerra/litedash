package com.irvingguerra.litedash.feature.music

import android.media.session.PlaybackState
import android.os.SystemClock

/** Un toque al aviso «Controla la música desde tu celular» cuenta para la calibración que empieza en este rato. */
internal const val ASKED_MS = 2_000L
/** Pospuesta con el aviso «Controla la música desde tu celular» a la vista: cada cuánto se vuelve a pedir y cuántas veces. */
private const val POSTPONED_RETRY_MS = 20_000L
internal const val POSTPONED_RETRIES = 9
/** Tras ceder a lo que suena en Android ([yieldsToAndroidAudio]): cada cuánto se vuelve a mirar y cuántas veces. */
private const val YIELD_RECHECK_MS = 5_000L
private const val YIELD_RECHECKS = 6
/** Esperando saber si la radio suena ([radioFirst]): cada cuánto se mira. */
private const val RADIO_CHECK_MS = 250L
/** Cuánto vale un aviso de que el celular suena. */
private const val NOTICE_FRESH_MS = 10 * 60_000L

internal fun MusicRepository.showCheck(piece: SoundPiece, check: SoundCheck?) {
    if (check != null || soundCheck?.piece == piece) soundCheck = check
}

/** La música Bluetooth empezó a sonar (un play de LiteDash, el celular por Connect o AVRCP): su receta y la revisión. */
internal fun MusicRepository.calibrateBluetooth() {
    if (!bluetoothCalibrates) return
    // De quién es esta calibración: la que ya va conserva lo suyo (sus pasos llegan después del toque).
    if (!btCalibration.pending) {
        calibratingSince = SystemClock.elapsedRealtime()
        calibrationAsked = calibratingSince - askedAt < ASKED_MS
    }
    // El celular ya suena por el Bluetooth de Android y Android tiene el audio: no hay nada que calibrar
    // (reporte E3F104: "plain no suena" con la sesión de com.android.bluetooth sonando).
    if (avrcpController?.playbackState?.state == PlaybackState.STATE_PLAYING && musicActive()) return trace("calibración bt: ya suena por Android")
    fun linked(id: String) = btRecipes[id]?.linked() != false
    val available = lastIfUnlinked(bluetoothKind.recipes.filter { btRecipes[it]?.available() == true }, ::linked)
    if (btCalibration.play(available, catalog?.bluetooth?.takeIf(::linked))) return
    btStore.saved?.id?.takeIf { it != Recipes.FAILED && it !in available && !btCalibration.pending }?.let { trace("calibración bt: $it ahora no se puede") }
    // Nada funcionó antes: la receta de la marca de todos modos (lo que se hacía antes de calibrar);
    // sin receta de marca, nada que probar.
    if (btStore.saved?.id == Recipes.FAILED && !btCalibration.pending) {
        bluetoothKind.recipes.firstOrNull { it in Recipes.BRAND && it in available && linked(it) }?.let(::useBluetooth)
    }
}

/**
 * La pieza empieza o deja de decir «Controla la música desde tu celular» ([MusicRepository.phoneOnly]): la app de
 * Bluetooth de marca no tiene por dónde recibir play y no hay Connect (TopWay `com.tw.bt`, reporte E48170). Sin ▶,
 * nada más pediría la entrada de audio al MCU: al entrar se aplica la receta UNA vez (no en cada repintado; otra vez
 * solo al salir y volver a entrar, al sonar la radio ([pause] de la radio) o si la persona toca el aviso
 * ([askBluetoothSound])). Si la radio de la pantalla suena, no se le quita la salida; en TopWay tampoco si Android ya
 * suena ([yieldsToAndroidAudio], #87). En TopWay con radio enlazada primero se espera a saber si suena ([radioFirst]).
 */
internal fun MusicRepository.phoneOnlyShown(on: Boolean) {
    mainHandler.removeCallbacks(phoneOnlyRetry)
    mainHandler.removeCallbacks(phoneOnlyYield)
    if (!on) {
        mainHandler.removeCallbacks(phoneOnlyRadio)
        phoneOnlyAsked = false
        return
    }
    if (phoneOnlyAsked) return
    phoneOnlyAsked = true
    phoneOnlyRetries = 0
    phoneOnlyYields = 0
    phoneOnlyHeld = false
    phoneOnlySince = SystemClock.elapsedRealtime()
    askUnlessRadio()
}

/** Pide la entrada de audio por el aviso, salvo que la radio suene; si aún no se sabe, quizá se espera ([radioFirst]). */
internal fun MusicRepository.askUnlessRadio() {
    val on = if (radioOn()) true else factoryFor(radio)?.on
    val linked = radioApp?.let { !isOwn(it) } == true
    when (radioFirst(bluetoothKind.family, linked, on, SystemClock.elapsedRealtime() - phoneOnlySince)) {
        RadioFirst.HOLD -> trace("bluetooth sin canal: la radio suena, no se pide la entrada")
        RadioFirst.WAIT -> mainHandler.postDelayed(phoneOnlyRadio, RADIO_CHECK_MS)
        RadioFirst.ASK -> askOrYield()
    }
}

/** La radio de la pantalla suena, hasta donde se sabe (su pieza o su perfil). */
private fun MusicRepository.radioOn(): Boolean = radio.song?.playing == true || factoryFor(radio)?.on == true

/**
 * Pide la entrada de audio por el aviso, salvo que toque ceder ([yieldsToAndroidAudio]). Al ceder se vuelve a mirar
 * cada [YIELD_RECHECK_MS], unas cuantas veces: lo que sonaba pudo ser algo que ya iba de salida (la app que se pausa
 * al cambiar a Bluetooth, un pitido, la voz) y sin esto nadie pediría la entrada hasta tocar el aviso.
 */
private fun MusicRepository.askOrYield() {
    if (yieldsToAndroidAudio(bluetoothKind.family, musicActive())) {
        if (phoneOnlyYields == 0) trace("bluetooth sin canal: Android ya suena, no se pide la entrada")
        if (phoneOnlyYields++ < YIELD_RECHECKS) mainHandler.postDelayed(phoneOnlyYield, YIELD_RECHECK_MS)
        return
    }
    trace("bluetooth sin canal: se pide la entrada de audio")
    calibrateBluetooth()
    if (btCalibration.postponed) mainHandler.postDelayed(phoneOnlyRetry, POSTPONED_RETRY_MS)
}

/** Se cedió hace [YIELD_RECHECK_MS] y el aviso sigue a la vista: si Android ya calló (y la radio no suena), se pide. */
internal fun MusicRepository.recheckYield() {
    if (!wantsInput || !phoneOnlyAsked) return
    if (radioOn()) return
    askOrYield()
}

/**
 * La receta quedó pospuesta (el auto se movía o no había dato de velocidad) y el aviso sigue a la vista: nadie más la
 * pediría (no hay ▶). Se vuelve a pedir cada [POSTPONED_RETRY_MS], unas cuantas veces: al detenerse el auto, pasa. Con
 * la radio sonando se espera a que se calle ([postponedRetry]).
 */
internal fun MusicRepository.retryPostponed() {
    val wanted = wantsInput && phoneOnlyAsked && btCalibration.postponed && retriesPostponed(speedUnknown(), calibrationAsked)
    when (postponedRetry(wanted, radioOn(), phoneOnlyRetries)) {
        PostponedRetry.DROP -> return
        PostponedRetry.WAIT -> {
            if (!phoneOnlyHeld) trace("bluetooth sin canal: la radio suena, el reintento espera")
            phoneOnlyHeld = true
            mainHandler.postDelayed(phoneOnlyRetry, POSTPONED_RETRY_MS)
            return
        }
        PostponedRetry.TRY -> phoneOnlyHeld = false
    }
    phoneOnlyRetries++
    if (yieldsToAndroidAudio(bluetoothKind.family, musicActive())) return trace("bluetooth sin canal: Android ya suena, no se pide la entrada")
    calibrateBluetooth()
    if (btCalibration.postponed) mainHandler.postDelayed(phoneOnlyRetry, POSTPONED_RETRY_MS)
}

/** Tocar el aviso «Controla la música desde tu celular»: vuelve a pedir la entrada de audio aunque ya se hubiera pedido. */
fun MusicRepository.askBluetoothSound() {
    trace("bluetooth sin canal: la persona pide la entrada de audio")
    askedAt = SystemClock.elapsedRealtime()
    // También si ya había una calibración a medias (pospuesta al entrar, sin toque): la persona lo pide ahora. Sin esto
    // el toque no contaba y la receta de abrir la app de fábrica seguía pospuesta (visto con una imitación en Android 6).
    calibrationAsked = true
    phoneOnlyAsked = true
    mainHandler.removeCallbacks(phoneOnlyYield)
    mainHandler.removeCallbacks(phoneOnlyRadio)
    btApplied?.renew()
    calibrateBluetooth()
}

/** Un aviso de Bluetooth dijo si el celular suena ([was] → [now]): si acaba de empezar, quizá se pide la entrada ([phoneStartAsks]). */
internal fun MusicRepository.phoneStarted(was: Boolean?, now: Boolean?) {
    val at = SystemClock.elapsedRealtime()
    if (now != null) {
        phoneNotice = now
        phoneNoticeAt = at
    }
    if (!phoneStartAsks(bluetoothKind, mode == MusicMode.BLUETOOTH, was, now, btStore.saved?.id, at - phoneStartedAt, inCall(), radioOn())) return
    phoneStartedAt = at
    trace("bluetooth: el celular empezó a sonar, se pide la entrada de audio")
    askedAt = at
    calibrationAsked = true
    btApplied?.renew()
    calibrateBluetooth()
}

/** Al dejar el método Bluetooth o irse el celular: se suelta la receta (y lo pendiente se deja). */
internal fun MusicRepository.releaseBluetoothRecipe() {
    mainHandler.removeCallbacks(phoneOnlyRetry)
    mainHandler.removeCallbacks(phoneOnlyYield)
    mainHandler.removeCallbacks(phoneOnlyRadio)
    btCalibration.abort()
    useBluetooth(null)
    phoneNotice = null
    // Lo que se pidió ya no está: al volver al aviso se pide otra vez.
    phoneOnlyAsked = false
}

internal fun MusicRepository.useBluetooth(id: String?): Long? {
    val recipe = id?.let(btRecipes::get)
    if (btApplied !== recipe) btApplied?.release()
    btApplied = recipe
    return recipe?.apply()
}

/**
 * ¿Suena el Bluetooth de verdad? ([bluetoothSounds]). Sin la prueba de que el celular suena, un celular apagado
 * llevaría a guardar [Recipes.FAILED] con un "No" que no era culpa de la pantalla.
 */
internal fun MusicRepository.bluetoothHeard(): Boolean? {
    if (!phonePlaying()) return null
    return bluetoothAudible()
}

/** Algo dice de verdad que el celular suena: Connect, el Bluetooth de Android, la canción de su app o un aviso ([phoneTold]). */
internal fun MusicRepository.phonePlaying(): Boolean {
    val song = music.song
    return phoneState.onBluetooth && modeState == MusicMode.BLUETOOTH ||
        avrcpController?.playbackState?.state == PlaybackState.STATE_PLAYING ||
        song?.playing == true && !song.blind ||
        phoneTold() == true
}

/** Lo último que un aviso de Bluetooth dijo de si el celular suena, si aún vale ([noticeTells]). */
internal fun MusicRepository.phoneTold(): Boolean? = noticeTells(phoneNotice, phoneNoticeAt, calibratingSince, SystemClock.elapsedRealtime())

/**
 * ¿Suena el celular según su aviso [notice], de las [at]? «Suena» vale un rato; «en pausa», solo si llegó después de dar
 * play ([since]): si no, es de antes. Las NWD lo avisan (`ACTION_BT_MUSIC_PLAY`/`PAUSE`) y no se usaba: con el celular en
 * pausa se preguntaba «¿Se escucha?» hasta guardar que nada funcionaba (reporte A3C776).
 */
internal fun noticeTells(notice: Boolean?, at: Long, since: Long, now: Long): Boolean? = when (notice) {
    true -> true.takeIf { now - at < NOTICE_FRESH_MS }
    false -> false.takeIf { at >= since }
    null -> null
}

/** Android tiene audio y no es de una app fuera del grupo del Bluetooth ([bluetoothSounds]). */
internal fun MusicRepository.bluetoothAudible(): Boolean =
    bluetoothSounds(true, musicActive(), othersPlaying(bluetoothGroup(avrcpPackage, knownBluetooth, sourceApps[SourceKind.BLUETOOTH]))) == true

/**
 * Hay cómo saber si el celular suena: está con LiteDash Connect, la pantalla trae el Bluetooth de Android (AVRCP) o su
 * app de marca muestra la canción de verdad. Sin nada de eso (TopWay con chip propio, reporte E48170) no se sabe nunca.
 */
internal fun MusicRepository.bluetoothKnowable(): Boolean =
    phoneState.here || avrcpController != null || music.song?.let { !it.blind } == true || phoneTold() != null

/** La radio de la pantalla tomó la salida de audio: la receta del Bluetooth se vuelve a pedir la próxima vez. */
internal fun MusicRepository.bluetoothSourceTaken() = btApplied?.sourceTaken()

internal fun MusicRepository.loadCatalog() {
    if (catalogAsked) return
    fun needs(piece: SoundPiece, users: Int, saved: SavedRecipe?) = users > 0 && saved == null && calibrates(piece)
    if (!needs(SoundPiece.MUSIC, musicUsers, btStore.saved) && !needs(SoundPiece.RADIO, radioUsers, fmStore.saved)) return
    catalogAsked = true
    Thread({
        val found = loadRecipeCatalog(context)
        val retry = found == null && !recipeCatalogCached(context)
        mainHandler.post {
            if (retry) catalogAsked = false
            catalog = found
            trace("catálogo de recetas: ${found?.let { "bt=${it.bluetooth ?: "-"} fm=${it.radio ?: "-"}" } ?: "nada para esta pantalla"}")
        }
    }, "audio-recipes").start()
}
