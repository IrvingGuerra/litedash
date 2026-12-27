package com.irvingguerra.litedash.feature.music

import com.irvingguerra.litedash.feature.music.Channel.OPEN
import com.irvingguerra.litedash.feature.music.Channel.OWN
import com.irvingguerra.litedash.feature.music.Channel.PHONE
import com.irvingguerra.litedash.feature.music.Channel.PROFILE
import com.irvingguerra.litedash.feature.music.Channel.RECEIVER
import com.irvingguerra.litedash.feature.music.Channel.SERVICE
import com.irvingguerra.litedash.feature.music.Channel.SESSION
import com.irvingguerra.litedash.feature.music.Channel.SESSION_KEY
import com.irvingguerra.litedash.feature.music.Channel.SYSTEM
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Las decisiones del motor (MusicRules.kt) con tablas de casos, incluidos los de reportes reales. */
class MusicRulesTest {

    // —— Play: a quién y por dónde ——

    @Test
    fun playRouteTable() {
        val cases = listOf(
            // Algo a la vista que obedece (Spotify en pausa): su sesión.
            "música, sesión que obedece" to (Target(radio = false, shown = true, obeys = true) to Plan(listOf(SESSION))),
            // Bluetooth de chip propio a ciegas (TopWay `com.tw.bt` sin sesión, Lancer de Irving): tecla explícita, al final el sistema.
            "música a ciegas (TopWay com.tw.bt)" to (Target(radio = false, shown = true, source = true) to Plan(listOf(RECEIVER, SESSION_KEY, SYSTEM))),
            // Bluetooth/FM de fábrica sin nada a la vista: se despierta (receptor, sesión y además su servicio; sin nada, el sistema).
            "fuente de la pantalla dormida" to (Target(radio = false, source = true) to Plan(listOf(RECEIVER, SESSION, SERVICE, SYSTEM), wake = true, serviceToo = true)),
            // App de música normal (Poweramp) cerrada: una sola orden, primero su servicio (doble play, auditoría 1.5.15).
            "app de música dormida" to (Target(radio = false) to Plan(listOf(SERVICE, RECEIVER, SYSTEM), wake = true)),
            // Con sesión que no se ve (el volante sin widget): solo su sesión.
            "app de música con sesión sin verse" to (Target(radio = false, session = true) to Plan(listOf(SESSION))),
            // TopWay com.tw.bt sin receptor, sesión, servicio ni Connect (E48170): nada, ni la tecla del sistema.
            "Bluetooth de marca sin ningún canal" to (Target(radio = false, source = true, silent = true) to Plan(emptyList())),
            "Bluetooth de marca sin canal, a ciegas" to (Target(radio = false, shown = true, source = true, silent = true) to Plan(emptyList())),
            "música sin app" to (Target(radio = false, app = false) to Plan(listOf(SYSTEM))),
            "Archivos" to (Target(radio = false, own = true) to Plan(listOf(OWN))),
            // La HCN: perfil antes que su receptor (con la app cerrada no le hace caso a la tecla).
            "radio HCN con perfil" to (Target(radio = true, profile = true) to Plan(listOf(PROFILE), wake = true)),
            "radio con perfil y sesión a la vista" to (Target(radio = true, shown = true, sessionShown = true, profile = true) to Plan(listOf(SESSION))),
            // Radio sin receptor ni sesión ni perfil (TopWay sin enlace, NWD sin servicio): al final se abre (calibración).
            "radio sin control" to (Target(radio = true) to Plan(listOf(RECEIVER, SESSION, SERVICE, OPEN), wake = true, serviceToo = true)),
            "radio a ciegas" to (Target(radio = true, shown = true) to Plan(listOf(RECEIVER, SESSION_KEY, SERVICE, OPEN))),
            "radio sin app" to (Target(radio = true, app = false) to Plan(emptyList())),
            "radio por internet" to (Target(radio = true, own = true) to Plan(listOf(OWN))),
        )
        for ((name, case) in cases) assertEquals(name, case.second, playPlan(case.first))
    }

    @Test
    fun phoneGoesFirstAndFallsBackToTheUsualRoute() {
        val plan = playPlan(Target(radio = false, phone = true, shown = true, obeys = true))
        assertEquals(listOf(PHONE, SESSION), plan.route)
        assertEquals(listOf(PHONE, RECEIVER, SESSION_KEY, SYSTEM), pausePlan(Target(radio = false, phone = true, shown = true)).route)
        assertEquals(listOf(PHONE, RECEIVER, SESSION_KEY, SYSTEM), skipPlan(Target(radio = false, phone = true)).route)
    }

    @Test
    fun pauseNeverWakesAnything() {
        val cases = listOf(
            Target(radio = true, shown = true, profile = true) to listOf(PROFILE),
            Target(radio = false, shown = true, obeys = true) to listOf(SESSION),
            Target(radio = false, shown = true) to listOf(RECEIVER, SESSION_KEY, SYSTEM),
            // La radio sin app: nada (antes una pausa fallida terminaba en play).
            Target(radio = true, shown = true, app = false) to emptyList(),
            Target(radio = true, shown = true, own = true) to listOf(SESSION),
        )
        for ((t, route) in cases) {
            val plan = pausePlan(t)
            assertEquals(t.toString(), route, plan.route)
            assertFalse(SERVICE in plan.route || OPEN in plan.route || plan.wake)
        }
    }

    @Test
    fun skipTable() {
        assertEquals(listOf(PROFILE), skipPlan(Target(radio = true, profile = true, obeys = true)).route)
        assertEquals(listOf(SESSION), skipPlan(Target(radio = false, obeys = true)).route)
        // La FM sin perfil: la tecla (siguiente es lo que la app haga con ella), nunca al sistema.
        assertEquals(listOf(RECEIVER, SESSION_KEY), skipPlan(Target(radio = true)).route)
        assertEquals(listOf(RECEIVER, SESSION_KEY, SYSTEM), skipPlan(Target(radio = false)).route)
    }

    @Test
    fun silentBluetoothGetsNoKeyOnPauseOrSkip() {
        // TopWay com.tw.bt sin canal con su canción a ciegas: la tecla del sistema pausaba o adelantaba otra app (Spotify).
        val silent = Target(radio = false, shown = true, source = true, silent = true)
        assertEquals(emptyList<Channel>(), pausePlan(silent).route)
        assertEquals(emptyList<Channel>(), skipPlan(silent).route)
        // El celular por Connect sigue primero aunque la app de marca no tenga canal.
        assertEquals(listOf(PHONE), pausePlan(silent.copy(phone = true)).route)
    }

    @Test
    fun topWaySourceIsRequestedAgainUntilTheLinkOpens() {
        // TWUtil no abrió al arrancar el auto: el siguiente intento la vuelve a pedir (antes quedaba «pedida» sin sonar).
        assertFalse(sourceStillHeld(held = true, lost = false, linked = false))
        assertTrue(sourceStillHeld(held = true, lost = false, linked = true))
        // Otra fuente la tomó (o la persona tocó el aviso): se vuelve a pedir.
        assertFalse(sourceStillHeld(held = true, lost = true, linked = true))
        assertFalse(sourceStillHeld(held = false, lost = false, linked = true))
    }

    @Test
    fun factoryAppWaitsForTheCarUnlessThePersonAsksWithoutSpeedData() {
        // En movimiento de verdad (hay dato): se pospone aunque la persona toque el aviso.
        assertTrue(holdsForMotion(moving = true, speedUnknown = false, asked = true))
        // Sin dato de velocidad: se pospone, salvo con el toque al aviso «Controla la música…» o al ▶ de la pantalla.
        assertTrue(holdsForMotion(moving = true, speedUnknown = true, asked = false))
        assertFalse(holdsForMotion(moving = true, speedUnknown = true, asked = true))
        // Detenido: nunca.
        assertFalse(holdsForMotion(moving = false, speedUnknown = false, asked = false))
    }

    @Test
    fun aPlayThroughTheAndroidBluetoothSessionIsBluetoothToo() {
        assertTrue(playsBluetooth(SourceKind.BLUETOOTH, standIn = false))
        // La sesión del Bluetooth de Android que toca por la app de marca (método Bluetooth): también pide la entrada.
        assertTrue(playsBluetooth(null, standIn = true))
        // Una app de música normal o la radio: no.
        assertFalse(playsBluetooth(null, standIn = false))
        assertFalse(playsBluetooth(SourceKind.RADIO, standIn = false))
    }

    @Test
    fun postponedRecipeRetriesOnlyWithSpeedDataOrAnAsk() {
        // Con dato de velocidad se vuelve a pedir (al detenerse, pasa).
        assertTrue(retriesPostponed(speedUnknown = false, asked = false))
        // Sin dato y sin el toque al aviso: no se insiste (abriría una app con el auto quizá andando).
        assertFalse(retriesPostponed(speedUnknown = true, asked = false))
        assertTrue(retriesPostponed(speedUnknown = true, asked = true))
    }

    @Test
    fun serviceBackupOnlyWhenTheAppStaysQuiet() {
        // Conectó, ignoró el play y sigue callada: la tecla a su receptor (una vez, después).
        assertTrue(serviceBackup(busy = false, audio = false, receiver = true))
        // Ya suena o carga, o hay audio: nada (dos órdenes a la vez eran el doble play).
        assertFalse(serviceBackup(busy = true, audio = false, receiver = true))
        assertFalse(serviceBackup(busy = false, audio = true, receiver = true))
        // Sin receptor no hay respaldo: a los 4 s se abre la app.
        assertFalse(serviceBackup(busy = false, audio = false, receiver = false))
    }

    @Test
    fun whatIsAssumedAfterPlay() {
        val wake = playPlan(Target(radio = false))
        val blind = playPlan(Target(radio = false, shown = true))
        // Despertar: la de la pantalla (no avisa) se da por sonando; una normal con servicio, no (su sesión dirá).
        assertTrue(assumesPlay(wake, RECEIVER, source = true, hasService = true))
        assertFalse(assumesPlay(wake, RECEIVER, source = false, hasService = true))
        assertTrue(assumesPlay(wake, SESSION, source = false, hasService = false))
        assertFalse(assumesPlay(wake, SYSTEM, source = true, hasService = false))
        assertFalse(assumesPlay(wake, null, source = true, hasService = false))
        // A ciegas: si la tecla llegó.
        assertTrue(assumesPlay(blind, SYSTEM, source = false, hasService = false))
        assertTrue(assumesPlay(blind, SESSION_KEY, source = true, hasService = true))
        // Abrir al acabarse el plazo: solo la de la pantalla cuando el play se fue al sistema.
        assertTrue(opensAfterWake(wake, SYSTEM, source = SourceKind.RADIO))
        assertFalse(opensAfterWake(wake, SYSTEM, source = null))
        assertFalse(opensAfterWake(wake, RECEIVER, source = SourceKind.RADIO))
        assertFalse(opensAfterWake(blind, SYSTEM, source = SourceKind.RADIO))
        // La app de Bluetooth de fábrica solo la abre su receta (open.factory), nunca el despertar.
        assertFalse(opensAfterWake(wake, SYSTEM, source = SourceKind.BLUETOOTH))
    }

    // —— Callar la radio (issue #17 y el riesgo de la 1.4.162) ——

    @Test
    fun radioIsQuietedOnlyWhenItIsKnownToSound() {
        val quietAt = 100L
        val cases = listOf(
            // 1.4.162: FM con receptor nunca tocada, sin perfil ni señal → antes PAUSE a ciegas (la prendía). Ahora nada.
            "sin ninguna señal" to (RadioSignals() to false),
            // HCN/TopWay antes del primer aviso (perfil sin decir): sin otra señal, nada.
            "sin perfil y sin decir" to (RadioSignals(profileOn = null) to false),
            "perfil abierto sin decir" to (RadioSignals(profileOpen = true) to true),
            "perfil abierto dice que no" to (RadioSignals(profileOn = false, profileOpen = true) to false),
            "perfil dice que no (aunque su sesión diga otra cosa)" to (RadioSignals(profileOn = false, sessionAt = 500) to false),
            // TopWay con perfil que dice que suena.
            "perfil dice que sí" to (RadioSignals(profileOn = true) to true),
            // Essgoo #17: la FM con sesión sonando.
            "su sesión suena" to (RadioSignals(sessionAt = 500) to true),
            "su aviso dice que suena" to (RadioSignals(heardAt = 500) to true),
            "LiteDash la prendió" to (RadioSignals(claimedAt = 500) to true),
            // Cada señal vale una vez: la de antes de la última vez que se calló ya no.
            "señal vieja" to (RadioSignals(sessionAt = 50, heardAt = 60, claimedAt = 90) to false),
        )
        for ((name, case) in cases) assertEquals(name, case.second, radioSounds(case.first, quietAt))
    }

    @Test
    fun aPlayThroughTwoPathsQuietsOnce() {
        // El play de la USB: [MusicRepository.play] no calla (lo hace el reproductor al empezar); si dos caminos llegaran, la
        // señal ya se gastó con la primera pausa.
        val signals = RadioSignals(sessionAt = 200)
        assertTrue(radioSounds(signals, quietAt = 0))
        assertFalse(radioSounds(signals, quietAt = 300))
    }

    @Test
    fun howTheRadioIsQuieted() {
        assertEquals(Quiet.PROFILE, quietBy(profileOpen = true, receiver = true, session = true, profileCanOpen = true))
        assertEquals(Quiet.RECEIVER, quietBy(profileOpen = false, receiver = true, session = true, profileCanOpen = true))
        assertEquals(Quiet.SESSION, quietBy(profileOpen = false, receiver = false, session = true, profileCanOpen = true))
        // Radio sin receptor ni sesión que LiteDash prendió y la pieza Radio no está a la vista: su perfil solo para callarla.
        assertEquals(Quiet.PROFILE_LATER, quietBy(profileOpen = false, receiver = false, session = false, profileCanOpen = true))
        assertNull(quietBy(profileOpen = false, receiver = false, session = false, profileCanOpen = false))
    }

    @Test
    fun whenTheRadioIsConsidered() {
        assertTrue(quietsFor("com.tw.radio", internet = false, target = "com.tw.bt"))
        assertFalse(quietsFor(null, internet = false, target = "com.spotify.music"))
        assertFalse(quietsFor("com.tw.radio", internet = true, target = "com.spotify.music"))
        // Una sola app para radio y Bluetooth: la pausa le llegaría a la que se acaba de prender.
        assertFalse(quietsFor("com.example.media", internet = false, target = "com.example.media"))
    }

    @Test
    fun profilePlayConfirmation() {
        // TopWay/HCN: la radio dice que tiene el audio desde que se pidió.
        assertTrue(profileConfirmed(audioAt = 1_000, askedAt = 900, confirmsByAudio = false, androidAudio = false))
        assertFalse(profileConfirmed(audioAt = 800, askedAt = 900, confirmsByAudio = false, androidAudio = true))
        // NWD sin la clave de la fuente: solo por el audio de Android.
        assertTrue(profileConfirmed(audioAt = 0, askedAt = 900, confirmsByAudio = true, androidAudio = true))
        assertFalse(profileConfirmed(audioAt = 0, askedAt = 900, confirmsByAudio = true, androidAudio = false))
    }

    // —— ¿Suena el Bluetooth? ——

    @Test
    fun bluetoothSoundsTable() {
        assertNull(bluetoothSounds(phonePlaying = false, androidAudio = true, othersPlaying = false))
        assertEquals(true, bluetoothSounds(phonePlaying = true, androidAudio = true, othersPlaying = false))
        assertEquals(false, bluetoothSounds(phonePlaying = true, androidAudio = false, othersPlaying = false))
        assertEquals(false, bluetoothSounds(phonePlaying = true, androidAudio = true, othersPlaying = true))
    }

    @Test
    fun hcnWithAndroidBluetoothCountsAsTheBluetooth() {
        // Reporte E3F104 (mt8163 HCN/autochips): la sesión de com.android.bluetooth sonando NO es "otra app".
        val group = bluetoothGroup(avrcp = null, brand = "com.autochips.bluetooth", linked = null)
        assertTrue("com.android.bluetooth" in group)
        assertTrue("com.autochips.bluetooth" in group)
        assertTrue(HeadUnit.TOPWAY_BLUETOOTH in group)
    }

    // —— Qué sesión toma cada pieza ——

    private fun v(pkg: String, titled: Boolean = false, playing: Boolean = false, busy: Boolean = playing) = SessionView(pkg, titled, playing, busy)

    private fun pick(list: List<SessionView>, fixed: String? = null, anyApp: Boolean = true) =
        pickSession(list, { it }, own = "own", fixed = fixed, anyApp = anyApp, avrcp = "com.android.bluetooth")

    @Test
    fun brandBluetoothWithoutSessionTakesAndroidBluetooth() {
        // Essgoo (E9C1EE): la app de marca no tiene sesión; la música del celular está en la del Bluetooth de Android.
        val android = v("com.android.bluetooth", titled = true, playing = true)
        val list = listOf(android, v("com.hcn.bluetoothservice"), v("com.spotify.music", titled = true, playing = true))
        fun pickBt(l: List<SessionView>) =
            pickSession(l, { it }, own = "own", fixed = "com.autochips.bluetooth", anyApp = false, avrcp = null, standIns = listOf("com.android.bluetooth"))
        assertEquals(android, pickBt(list))
        // Vacía y sin sonar no cuenta; y si la de marca sí tiene sesión, manda la suya.
        assertNull(pickBt(listOf(v("com.android.bluetooth"))))
        val brand = v("com.autochips.bluetooth")
        assertEquals(brand, pickBt(listOf(android, brand)))
    }

    @Test
    fun issue49_bluetoothWithoutAKnownAppTakesABluetoothSession() {
        // #49 (SPD msm8953, `com.spd.bt` fuera de la lista y sin AVRCP): en Bluetooth sin app la pieza no tomaba nada.
        val isBt = { pkg: String -> pkg == "com.android.bluetooth" || pkg == "com.spd.bluetooth" }
        fun pickBt(l: List<SessionView>) = pickSession(l, { it }, own = "own", fixed = null, anyApp = false, avrcp = null, bluetoothLike = isBt)
        val phone = v("com.spd.bluetooth", titled = true, playing = true)
        val spotify = v("com.spotify.music", titled = true, playing = true)
        assertEquals(phone, pickBt(listOf(spotify, phone)))
        // Una app de música normal nunca entra a la pestaña Bluetooth; una sesión de Bluetooth vacía y callada, tampoco.
        assertNull(pickBt(listOf(spotify)))
        assertNull(pickBt(listOf(v("com.android.bluetooth"))))
        // Sin decir qué es Bluetooth (las demás piezas), como antes: nada.
        assertNull(pickSession(listOf(phone), { it }, own = "own", fixed = null, anyApp = false, avrcp = null))
        // La pestaña App no cambia: sigue tomando lo que suene.
        assertEquals(spotify, pickSession(listOf(spotify, phone), { it }, own = "own", fixed = null, anyApp = true, avrcp = null, bluetoothLike = isBt))
    }

    @Test
    fun issue13_theStandInIsAwaitedUntilItBringsASong() {
        // #13 (Essgoo, reportes 3FE18D y 664682): la sesión del Bluetooth de Android existía vacía al elegir y la canción
        // llegaba después; sin vigilarla la pieza se quedaba sin sesión hasta cambiar de pestaña.
        val standIns = listOf("com.android.bluetooth")
        val none = { _: String -> false }
        fun awaited(l: List<SessionView>, taken: Boolean, fixed: String? = "com.autochips.bluetooth", anyApp: Boolean = false, bt: (String) -> Boolean = none) =
            awaitedSessions(l, { it }, taken, fixed, anyApp, standIns, bt)
        val empty = v("com.android.bluetooth")
        val spotify = v("com.spotify.music", titled = true, playing = true)
        assertEquals(listOf(empty), awaited(listOf(spotify, empty), taken = false))
        // Con sesión ya tomada, o si la app de marca sí tiene la suya, no se vigila nada.
        assertEquals(emptyList<SessionView>(), awaited(listOf(empty), taken = true))
        assertEquals(emptyList<SessionView>(), awaited(listOf(empty, v("com.autochips.bluetooth")), taken = false))
        // Sin app fija: en App nada; en Bluetooth (#49), las de un Bluetooth.
        assertEquals(emptyList<SessionView>(), awaited(listOf(empty), taken = false, fixed = null, anyApp = true))
        assertEquals(listOf(empty), awaited(listOf(spotify, empty), taken = false, fixed = null, bt = { it == "com.android.bluetooth" }))
    }

    @Test
    fun issue87_reportBC03AA_topwayLeavesTheOutputAloneWhileAndroidPlays() {
        // #87 / BC03AA (TopWay con Z-Link): el aviso «Controla la música desde tu celular» pedía la fuente 8 cada vez
        // que volvía a salir y le quitaba el sonido a Android Auto / CarPlay.
        assertTrue(yieldsToAndroidAudio(HeadUnit.TOPWAY, androidAudio = true))
        // Con solo el celular por el chip Bluetooth, Android no suena: se pide como siempre.
        assertFalse(yieldsToAndroidAudio(HeadUnit.TOPWAY, androidAudio = false))
        // Solo esa familia (regla 3: un arreglo por un reporte no se generaliza).
        for (other in HeadUnit.entries.filter { it != HeadUnit.TOPWAY }) assertFalse(other.name, yieldsToAndroidAudio(other, androidAudio = true))
    }

    @Test
    fun issue13_thePhoneStartingToPlayAsksForTheAudioInputOnAutochips() {
        // #13 (Essgoo, 3FE18D y 664682): el celular ya sonaba, la pieza mostraba ⏸ y nadie pedía la entrada de audio.
        fun asks(
            family: HeadUnit = HeadUnit.AUTOCHIPS, bluetooth: Boolean = true, was: Boolean? = false, now: Boolean? = true,
            saved: String? = Recipes.OPEN_FACTORY, since: Long = PHONE_START_GAP_MS, inCall: Boolean = false, radioOn: Boolean = false,
        ) = phoneStartAsks(FactoryBluetoothKind.forFamily(family), bluetooth, was, now, saved, since, inCall, radioOn)
        assertTrue(asks())
        // El primer aviso tras abrir LiteDash también cuenta (no se sabía si sonaba).
        assertTrue(asks(was = null))
        // Solo al empezar: seguir sonando, pausar o no saber, no.
        assertFalse(asks(was = true))
        assertFalse(asks(now = false))
        assertFalse(asks(now = null))
        // Solo esa familia (regla 3: un arreglo por un reporte no se generaliza) y solo con el método Bluetooth.
        for (other in HeadUnit.entries.filter { it != HeadUnit.AUTOCHIPS }) assertFalse(other.name, asks(family = other))
        assertFalse(asks(bluetooth = false))
        // Sin una receta que ya funcionó habría que preguntar «¿Se escucha?»: eso no se hace solo.
        assertFalse(asks(saved = null))
        assertFalse(asks(saved = Recipes.FAILED))
        // Ni en llamada, ni con la radio sonando, ni seguido.
        assertFalse(asks(inCall = true))
        assertFalse(asks(radioOn = true))
        assertFalse(asks(since = PHONE_START_GAP_MS - 1))
    }

    @Test
    fun ownPlayerPlayingAlwaysWins() {
        val own = v("own", busy = true)
        assertEquals(own, pick(listOf(v("com.tw.bt", titled = true, playing = true), own), fixed = "com.tw.bt"))
    }

    @Test
    fun topWayEmptySessionsArePassedOver() {
        // `com.tw.bt` acumula sesiones vacías: gana la que suena con canción.
        val good = v("com.tw.bt", titled = true, playing = true)
        val list = listOf(v("com.tw.bt"), v("com.tw.bt", playing = true), good, v("com.spotify.music", titled = true, playing = true))
        assertEquals(good, pick(list, fixed = "com.tw.bt"))
        assertEquals(list[1], pick(list.filter { !it.titled }, fixed = "com.tw.bt"))
        assertEquals(list[0], pick(listOf(list[0]), fixed = "com.tw.bt"))
    }

    @Test
    fun anyAppPrefersSoundingWithSongAndSkipsEmptyAvrcp() {
        val spotify = v("com.spotify.music", titled = true)
        val avrcpEmpty = v("com.android.bluetooth")
        assertEquals(spotify, pick(listOf(avrcpEmpty, spotify)))
        assertNull(pick(listOf(avrcpEmpty)))
        val sounding = v("com.example.radio", playing = true)
        assertEquals(sounding, pick(listOf(spotify, sounding)))
        // Archivos/Bluetooth sin app fija no muestran otras.
        assertNull(pick(listOf(spotify), anyApp = false))
    }

    // —— El celular con LiteDash Connect ——

    @Test
    fun phoneHoldsBluetoothWhilePlayingAndReturnsLater() {
        var s = PhoneState()
        // Llega en silencio: nada se toca.
        var step = phoneStep(s, connected = true, playing = false, bluetooth = true, mode = MusicMode.APP, held = false, recipeApplied = false)
        assertFalse(step.hold || step.started)
        s = step.state
        // Empieza a sonar por Bluetooth: se presta el método.
        step = phoneStep(s, connected = true, playing = true, bluetooth = true, mode = MusicMode.APP, held = false, recipeApplied = false)
        assertTrue(step.hold)
        assertTrue(step.started)
        s = step.state
        // Sigue sonando con la receta ya puesta: no vuelve a "empezar".
        step = phoneStep(s, connected = true, playing = true, bluetooth = true, mode = MusicMode.BLUETOOTH, held = true, recipeApplied = true)
        assertFalse(step.hold || step.started)
        // Se va con algo prestado: se regresa más tarde.
        step = phoneStep(step.state, connected = false, playing = false, bluetooth = false, mode = MusicMode.BLUETOOTH, held = true, recipeApplied = true)
        assertTrue(step.leaveLater)
        assertEquals(PhoneState(), step.state)
    }

    @Test
    fun userChoiceWinsUntilThePhoneLeaves() {
        val here = PhoneState(here = true, userChose = true)
        val step = phoneStep(here, connected = true, playing = true, bluetooth = true, mode = MusicMode.FILES, held = false, recipeApplied = false)
        assertFalse(step.hold)
        // Con Archivos elegido no empieza nada del Bluetooth.
        assertFalse(step.started)
        // Al volver a llegar, se olvida lo elegido.
        val back = phoneStep(PhoneState(userChose = true), connected = true, playing = true, bluetooth = true, mode = MusicMode.FILES, held = false, recipeApplied = false)
        assertTrue(back.hold)
    }

    @Test
    fun phoneOnItsOwnSpeakerHoldsButDoesNotCalibrate() {
        val step = phoneStep(PhoneState(), connected = true, playing = true, bluetooth = false, mode = MusicMode.APP, held = false, recipeApplied = false)
        assertTrue(step.hold)
        assertFalse(step.started)
        assertFalse(phoneStep(PhoneState(), connected = false, playing = false, bluetooth = false, mode = MusicMode.APP, held = false, recipeApplied = false).leaveLater)
    }

    // —— Abrir la app de Bluetooth, avance y carátula ——

    @Test
    fun essgooOpensTheBtMusicActivity() {
        // Issue #13 (Essgoo): "Bluetooth" y "BT Music" en la misma app.
        val classes = listOf("com.example.bt.MainActivity", "com.example.bt.Player")
        val labels = listOf("Bluetooth", "BT Music")
        assertEquals(1, pickMusicActivity(classes) { labels[it] })
        assertEquals(0, pickMusicActivity(listOf("com.syu.bt.act.BtMusicActivity", "com.syu.bt.Main")) { "" })
        assertEquals(-1, pickMusicActivity(listOf("a.Main", "a.Settings")) { "Bluetooth" })
    }

    @Test
    fun positionAdvancesButNotPastTheEnd() {
        val song = Song("t", "a", "app", null, playing = true, durationMs = 10_000, positionMs = 2_000, readAt = 1_000, speed = 1f, pkg = "p", seekable = true, actions = emptyList(), source = null, buffering = false, error = null)
        assertEquals(5_000, song.positionAt(4_000))
        assertEquals(10_000, song.positionAt(60_000))
        assertEquals(2_000, song.copy(playing = false).positionAt(60_000))
        assertEquals(59_000 + 2_000, song.copy(durationMs = 0).positionAt(60_000))
    }

    @Test
    fun coverKeyIgnoresCaseButNotSigns() {
        assertEquals(coverKey("Back In Black", "AC/DC"), coverKey("back in black", "ac/dc"))
        assertFalse(coverKey("Back In Black", "AC/DC") == coverKey("Back In Black", "ACDC"))
        assertNull(coverKey("", ""))
    }

    @Test
    fun toggleAsksTheAppWhenNothingReliableIsShown() {
        // Sin pieza a la vista: la sesión de la app manda (suena → el botón pausa).
        assertTrue(soundsNow(shown = null, session = true, audio = false, sessionsReadable = true))
        assertFalse(soundsNow(shown = null, session = false, audio = true, sessionsReadable = true))
        // La sesión le gana a lo que LiteDash suponía (el volante la prendió por fuera).
        assertTrue(soundsNow(shown = false, session = true, audio = null, sessionsReadable = true))
        // Sin sesión que diga algo: lo supuesto.
        assertTrue(soundsNow(shown = true, session = null, audio = false, sessionsReadable = true))
        // El audio de Android solo sin acceso a las sesiones: con acceso y sin sesión de la app, el audio es de otra (la FM).
        assertTrue(soundsNow(shown = null, session = null, audio = true, sessionsReadable = false))
        assertFalse(soundsNow(shown = null, session = null, audio = true, sessionsReadable = true))
        assertFalse(soundsNow(shown = null, session = null, audio = null, sessionsReadable = false))
    }

    @Test
    fun theScreenButtonDoesWhatItShows() {
        // Doble play (auditoría 1.5.15): app sin sesión y otra cosa sonando. El ▶ de la pantalla manda play aunque Android
        // tenga audio; antes preguntaba al sistema y mandaba pausa.
        assertTrue(pressPlays(shownPlaying = false) { true })
        assertFalse(pressPlays(shownPlaying = true) { false })
        // El volante no ve el ícono: pregunta en el momento.
        assertFalse(pressPlays(shownPlaying = null) { true })
        assertTrue(pressPlays(shownPlaying = null) { false })
    }

    @Test
    fun issue13_openAppFallsBackToTheFactoryBluetoothApp() {
        // Essgoo: la canción viene del Bluetooth de Android (sin pantalla) y la de fábrica es la que se quiere abrir.
        assertEquals(
            listOf("com.android.bluetooth", "com.autochips.bluetooth"),
            openCandidates("com.android.bluetooth", "com.android.bluetooth", "com.android.bluetooth", "com.autochips.bluetooth"),
        )
        // App de música normal: igual que antes, la que suena primero.
        assertEquals(listOf("com.spotify.music"), openCandidates("com.spotify.music", "com.spotify.music", null, null))
        assertEquals(listOf("com.spotify.music"), openCandidates(null, "", "com.spotify.music", null))
        assertTrue(openCandidates(null, null, null, null).isEmpty())
    }

    // —— Música al encender ——

    @Test
    fun audit08A1_playOnAccLeavesNwdFactoryRadioAlone() {
        // 08-A1: la FM de fábrica NWD se reanudó sola (el MCU oye la fuente 4): no se da play encima.
        assertEquals(AccPlay.NWD_RADIO, accPlay(on = true, factoryChosen = false, playing = false, nwdRadio = true))
        assertFalse(AccPlay.NWD_RADIO.played)
        // Sin la radio (o fuera de las NWD, donde siempre es false) todo sigue como antes.
        assertEquals(AccPlay.PLAY, accPlay(on = true, factoryChosen = false, playing = false, nwdRadio = false))
        assertTrue(AccPlay.PLAY.played)
        assertEquals(AccPlay.PLAYING, accPlay(on = true, factoryChosen = false, playing = true, nwdRadio = false))
        assertEquals(AccPlay.FACTORY_CHOSEN, accPlay(on = true, factoryChosen = true, playing = false, nwdRadio = false))
        assertEquals(AccPlay.OFF, accPlay(on = false, factoryChosen = false, playing = false, nwdRadio = true))
        // El reporte dice el motivo; «ya sonaba» se queda igual que antes.
        assertEquals("ya sonaba", AccPlay.PLAYING.note)
        assertEquals("sonaba la radio FM", AccPlay.NWD_RADIO.note)
    }

    @Test
    fun issue87_blindPlayYieldsToAndroidAudioOnTopWay() {
        // El play del volante con Z-Link sonando no pide la fuente 8; el ▶ recién tocado en pantalla sí.
        assertTrue(blindPlayYields(HeadUnit.TOPWAY, androidAudio = true, sinceAskedMs = 60_000))
        assertFalse(blindPlayYields(HeadUnit.TOPWAY, androidAudio = true, sinceAskedMs = 100))
        assertFalse(blindPlayYields(HeadUnit.TOPWAY, androidAudio = false, sinceAskedMs = 60_000))
        for (other in HeadUnit.entries.filter { it != HeadUnit.TOPWAY }) assertFalse(other.name, blindPlayYields(other, true, 60_000))
    }

    // 22B193 (sp7731e, Android Auto con Spotify): `com.android.bluetooth` en pausa, sin título y con play, y la pieza sin botones.
    @Test
    fun report22B193_thePausedPhoneIsTakenIfItAcceptsPlay() {
        val android = "com.android.bluetooth"
        fun pick(v: SessionView, standIns: List<String> = listOf(android)) =
            pickSession(listOf(v), { it }, "own", "com.tw.bt", anyApp = false, avrcp = null, standIns = standIns)
        val paused = SessionView(android, titled = false, playing = false, busy = false)
        assertNull(pick(paused))
        assertEquals(android, pick(paused.copy(ready = true))?.pkg)
        assertNull(pick(paused.copy(ready = true), standIns = emptyList()))
        assertTrue(phoneReady(silentBrand = true, connected = true, paused = true, takesPlay = true))
        // Con la app de marca que sí recibe play, sin celular, sin sesión en pausa o sin acciones: como antes.
        assertFalse(phoneReady(false, true, true, true))
        assertFalse(phoneReady(true, false, true, true))
        assertFalse(phoneReady(true, true, false, true))
        assertFalse(phoneReady(true, true, true, false))
    }

    // #87: pedir la fuente 8 calla Android Auto; el play a la sesión no la pide si ya se oía.
    @Test
    fun issue87_playOnTheSessionDoesNotMuteAndroidAuto() {
        assertTrue(sessionPlayYields(HeadUnit.TOPWAY, sounding = true, heardWithout = false))
        assertTrue(sessionPlayYields(HeadUnit.TOPWAY, sounding = false, heardWithout = true))
        assertFalse(sessionPlayYields(HeadUnit.TOPWAY, sounding = false, heardWithout = false))
        assertFalse(sessionPlayYields(HeadUnit.AUTOCHIPS, sounding = true, heardWithout = true))
    }
}
