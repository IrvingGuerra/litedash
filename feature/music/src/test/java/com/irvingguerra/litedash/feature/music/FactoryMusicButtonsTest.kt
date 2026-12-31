package com.irvingguerra.litedash.feature.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Los botones propios de la música de fábrica de NWD (reporte 68EAD2, T3 k2001-nwd) y FYT. */
class FactoryMusicButtonsTest {
    private val nwd = "com.nwd.android.music.ui"
    private val fyt = "com.syu.music"

    @Test
    fun report68EAD2_nwdMusicUsesItsWidgetReceiverOnlyIfItIsOpen() {
        // Cada orden decía «receptor=no sesión=no»: nadie la recibía.
        assertEquals(ButtonPath.RECEIVER, buttonPath(nwd) { true })
        // Sin el receptor (o cerrado): como siempre.
        assertNull(buttonPath(nwd) { false })
    }

    @Test
    fun report68EAD2_onlyThoseTwoApps() {
        assertEquals(ButtonPath.SERVICE, buttonPath(fyt) { false })
        for (other in listOf("com.nwd.radio", "com.nwd.bt.music", "com.syu.radio", "com.syu.bt", "com.spotify.music", null)) {
            assertNull("$other", buttonPath(other) { true })
        }
    }

    @Test
    fun report68EAD2_buttonsKeepTheirNumbersAndActions() {
        assertEquals(listOf(2, 2, 0, 1), listOf(Command.PLAY, Command.PAUSE, Command.NEXT, Command.PREVIOUS).map(FactoryMusicButtons::nwdCode))
        assertEquals(
            listOf("com.syu.music.playpause", "com.syu.music.playpause", "com.syu.music.next", "com.syu.music.prev"),
            listOf(Command.PLAY, Command.PAUSE, Command.NEXT, Command.PREVIOUS).map(FactoryMusicButtons::fytAction),
        )
    }

    @Test
    fun report68EAD2_buttonsGoFirstAndTheUsualRouteStaysBehind() {
        val app = Target(radio = false)
        for (plan in listOf(playPlan(app), playPlan(app.copy(shown = true, obeys = true)), pausePlan(app), skipPlan(app))) {
            assertEquals(Plan(listOf(Channel.FACTORY) + plan.route, plan.wake, plan.serviceToo), withFactoryButtons(plan))
        }
        // Lo que se ve viene del celular: la orden sigue siendo para él.
        assertEquals(listOf(Channel.PHONE, Channel.FACTORY), withFactoryButtons(skipPlan(app.copy(phone = true))).route.take(2))
    }

    @Test
    fun report68EAD2_buttonsOnlyWhenThereIsNoOtherWay() {
        // El reporte: «receptor=no sesión=no».
        assertTrue(needsFactoryButtons(session = false, receiver = false))
        // Lo que ya servía sigue por donde iba.
        assertFalse(needsFactoryButtons(session = true, receiver = false))
        assertFalse(needsFactoryButtons(session = false, receiver = true))
    }

    @Test
    fun report68EAD2_pauseIsNotSentIfItWouldStartTheMusic() {
        // FYT: sin audio en Android, o si el audio es de otra app, ya está en pausa.
        assertTrue(pauseByButtons(ButtonPath.SERVICE, audio = true, others = false, automatic = false))
        assertFalse(pauseByButtons(ButtonPath.SERVICE, audio = false, others = false, automatic = false))
        assertFalse(pauseByButtons(ButtonPath.SERVICE, audio = true, others = true, automatic = true))
        // NWD: Android no ve su audio; la del botón sí, la de cambiar de método no.
        assertTrue(pauseByButtons(ButtonPath.RECEIVER, audio = false, others = false, automatic = false))
        assertFalse(pauseByButtons(ButtonPath.RECEIVER, audio = true, others = false, automatic = true))
    }

    @Test
    fun report68EAD2_playIsNotSentIfItAlreadySounds() {
        fun sounds(session: Boolean = false, audio: Boolean = false, others: Boolean = false, readable: Boolean = true, phone: Boolean = false) =
            factoryMusicSounds(session, audio, others, readable, phone)
        assertFalse(sounds())
        assertTrue(sounds(session = true))
        assertTrue(sounds(audio = true))
        // El audio es de otra app, o no se puede saber de quién.
        assertFalse(sounds(audio = true, others = true))
        assertFalse(sounds(audio = true, readable = false))
        // El audio es del celular por Bluetooth: el play sí se manda. Si su propia sesión dice que suena, no.
        assertFalse(sounds(audio = true, phone = true))
        assertTrue(sounds(session = true, audio = true, phone = true))
    }

    @Test
    fun report68EAD2_afterTheButtonThePieceShowsItPlaying() {
        val plan = withFactoryButtons(playPlan(Target(radio = false)))
        assertTrue(assumesPlay(plan, Channel.FACTORY, source = false, hasService = false))
    }
}
