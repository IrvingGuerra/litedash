package com.irvingguerra.litedash

import com.irvingguerra.litedash.feature.map.RoadHere
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** El letrero del límite: que no brinque ([LimitFilter]) y cuándo se pone rojo ([overLimit]). */
class SpeedLimitUiTest {
    @Test
    fun aNewLimitOnAnotherStreetNeedsTwoReadings() {
        val f = LimitFilter()
        assertEquals(50, f.next(1, 50))
        // Otra calle con otro límite: a la primera lectura no cambia, a la segunda sí.
        assertEquals(50, f.next(2, 80))
        assertEquals(80, f.next(2, 80))
    }

    @Test
    fun aStrayReadingDoesNotStick() {
        val f = LimitFilter()
        f.next(1, 50)
        assertEquals(50, f.next(7, 30))
        assertEquals(50, f.next(1, 50))
    }

    @Test
    fun theSameStreetChangesAtOnce() {
        val f = LimitFilter()
        f.next(1, 50)
        assertEquals(60, f.next(1, 60))
    }

    @Test
    fun threeMissesHideIt() {
        val f = LimitFilter()
        f.next(1, 50)
        assertEquals(50, f.next(null, null))
        assertEquals(50, f.next(null, null))
        assertNull(f.next(null, null))
    }

    @Test
    fun noLimitOnTheStreetShowsNothing() {
        assertNull(LimitFilter().next(3, 0))
    }

    private fun road(edge: Int, limit: Int, roadClass: Int?) = RoadHere("test", edge, limit, roadClass)

    @Test
    fun atHighwaySpeedTheSideStreetDoesNotReplaceTheHighwayLimit() {
        val f = LimitFilter()
        assertEquals(110, f.heard(road(1, 110, MOTORWAY), 100f))
        // La lateral, muchas lecturas seguidas (también sin límite marcado): se queda el de la carretera.
        repeat(5) { assertEquals(110, f.heard(road(2, 30, RESIDENTIAL), 100f)) }
        repeat(5) { assertEquals(110, f.heard(road(3, 0, RESIDENTIAL), 70f)) }
        // Otra carretera sí cambia, a la segunda lectura como siempre.
        assertEquals(110, f.heard(road(4, 80, MOTORWAY), 100f))
        assertEquals(80, f.heard(road(4, 80, MOTORWAY), 100f))
    }

    @Test
    fun belowHighwaySpeedTheSideStreetCountsAsBefore() {
        for (speed in listOf(40f, 69.9f, null)) {
            val f = LimitFilter()
            f.heard(road(1, 110, MOTORWAY), speed)
            assertEquals(110, f.heard(road(2, 30, RESIDENTIAL), speed))
            assertEquals(30, f.heard(road(2, 30, RESIDENTIAL), speed))
        }
    }

    @Test
    fun withoutRoadClassItCountsAsBefore() {
        val f = LimitFilter()
        f.heard(road(1, 110, null), 100f)
        assertEquals(110, f.heard(road(2, 30, null), 100f))
        assertEquals(30, f.heard(road(2, 30, null), 100f))
    }

    @Test
    fun startingFastOnASideStreetShowsNothingAndNoRoadStillHidesIt() {
        val f = LimitFilter()
        assertNull(f.heard(road(2, 30, RESIDENTIAL), 100f))
        f.heard(road(1, 110, MOTORWAY), 100f)
        repeat(2) { assertEquals(110, f.heard(null, 100f)) }
        assertNull(f.heard(null, 100f))
    }

    @Test
    fun overLimitHonoursTheMarginAndTheUnits() {
        assertFalse(overLimit(54f, 50, SpeedAlert.SMALL, miles = false))
        assertTrue(overLimit(56f, 50, SpeedAlert.SMALL, miles = false))
        assertFalse(overLimit(50.3f, 50, SpeedAlert.AT, miles = false))
        assertTrue(overLimit(51f, 50, SpeedAlert.AT, miles = false))
        assertFalse(overLimit(200f, 50, SpeedAlert.OFF, miles = false))
        assertFalse(overLimit(null, 50, SpeedAlert.AT, miles = false))
        // 89 km/h = 55 mph de límite; +3 mph de margen = 58 mph (93.3 km/h).
        assertEquals(55, limitShown(89, miles = true))
        assertFalse(overLimit(93f, 89, SpeedAlert.SMALL, miles = true))
        assertTrue(overLimit(95f, 89, SpeedAlert.SMALL, miles = true))
    }

    @Test
    fun storedAlertFallsBackToFive() {
        assertEquals(SpeedAlert.SMALL, SpeedAlert.of(null))
        assertEquals(SpeedAlert.SMALL, SpeedAlert.of("roto"))
        assertEquals(SpeedAlert.OFF, SpeedAlert.of("OFF"))
    }

    @Test
    fun beepsOnceWhenRedAndAgainOnlyWayOver() {
        val b = OverBeep()
        assertFalse(b.next(over = false, wayOver = false, now = 0))
        assertTrue(b.next(over = true, wayOver = false, now = 1_000))
        // Rojo sin ir muy arriba: un solo pitido.
        assertFalse(b.next(over = true, wayOver = false, now = 7_000))
        // Muy arriba: cada 5 s.
        assertFalse(b.next(over = true, wayOver = true, now = 5_000 + 999))
        assertTrue(b.next(over = true, wayOver = true, now = 6_000))
        assertFalse(b.next(over = true, wayOver = true, now = 9_000))
        assertTrue(b.next(over = true, wayOver = true, now = 11_000))
        // Baja y vuelve a pasarse enseguida: no pita antes de 10 s.
        assertFalse(b.next(over = false, wayOver = false, now = 12_000))
        assertFalse(b.next(over = true, wayOver = false, now = 13_000))
        assertFalse(b.next(over = false, wayOver = false, now = 14_000))
        assertTrue(b.next(over = true, wayOver = false, now = 21_000))
    }

    @Test
    fun wayOverAddsItsMargin() {
        // Límite 50, rojo con +5 (55.5); muy arriba con otros +5 (60.5).
        assertTrue(overLimit(58f, 50, SpeedAlert.SMALL, miles = false))
        assertFalse(overLimit(58f, 50, SpeedAlert.SMALL, miles = false, extra = WAY_OVER_KMH))
        assertTrue(overLimit(61f, 50, SpeedAlert.SMALL, miles = false, extra = WAY_OVER_KMH))
    }

    @Test
    fun aSignThatGoesAwayForAMomentDoesNotBeepAgainBefore10s() {
        // SpeedBeep guarda el mismo OverBeep mientras el pitido esté prendido, también sin letrero (cuenta como «no vas
        // pasado»): que el letrero se vaya un momento (túnel, cruce) no adelanta el siguiente pitido.
        val b = OverBeep()
        assertTrue(b.next(over = true, wayOver = false, now = 0))
        assertFalse(b.next(over = false, wayOver = false, now = 2_000))
        assertFalse(b.next(over = true, wayOver = false, now = 4_000))
        assertFalse(b.next(over = false, wayOver = false, now = 6_000))
        assertTrue(b.next(over = true, wayOver = false, now = OverBeep.REARM_MS))
    }

    @Test
    fun quietNeverBeepsExactlyLikeBefore() {
        // Con «Nunca» (0) cada lectura da lo mismo que sin el tope.
        val before = OverBeep()
        val never = OverBeep()
        val reads = listOf(
            Triple(false, false, 0L), Triple(true, true, 1_000L), Triple(true, true, 6_000L), Triple(true, true, 40_000L),
            Triple(true, true, 90_000L), Triple(false, false, 91_000L), Triple(true, false, 95_000L), Triple(true, false, 102_000L),
        )
        for ((over, way, now) in reads) assertEquals(before.next(over, way, now), never.next(over, way, now, BeepQuiet.NEVER.ms))
    }

    @Test
    fun quietAfter30sStopsBeepingWhileStillOver() {
        val b = OverBeep()
        val q = BeepQuiet.S30.ms
        assertTrue(b.next(over = true, wayOver = true, now = 0, quietMs = q))
        assertTrue(b.next(over = true, wayOver = true, now = 25_000, quietMs = q))
        // Desde los 30 s seguidos pasado, ya no.
        assertFalse(b.next(over = true, wayOver = true, now = 30_000, quietMs = q))
        assertFalse(b.next(over = true, wayOver = true, now = 60_000, quietMs = q))
    }

    @Test
    fun quietComesBackAfterSlowingDownAndGoingOverAgain() {
        val b = OverBeep()
        val q = BeepQuiet.S30.ms
        assertTrue(b.next(over = true, wayOver = true, now = 0, quietMs = q))
        assertFalse(b.next(over = true, wayOver = true, now = 40_000, quietMs = q))
        assertFalse(b.next(over = false, wayOver = false, now = 41_000, quietMs = q))
        // Racha nueva: el primer pitido suena y vuelve a pitar cada 5 s hasta otros 30 s.
        assertTrue(b.next(over = true, wayOver = true, now = 42_000, quietMs = q))
        assertTrue(b.next(over = true, wayOver = true, now = 47_000, quietMs = q))
        assertFalse(b.next(over = true, wayOver = true, now = 72_000, quietMs = q))
    }

    @Test
    fun quietRespectsTheRearmAfterSlowingDown() {
        val b = OverBeep()
        val q = BeepQuiet.S30.ms
        assertTrue(b.next(over = true, wayOver = true, now = 0, quietMs = q))
        assertTrue(b.next(over = true, wayOver = true, now = 25_000, quietMs = q))
        assertFalse(b.next(over = false, wayOver = false, now = 31_000, quietMs = q))
        // Se pasa otra vez antes de 10 s del último pitido: no pita todavía.
        assertFalse(b.next(over = true, wayOver = false, now = 32_000, quietMs = q))
    }

    @Test
    fun theFirstBeepOfAStreakAlwaysSounds() {
        for (quiet in BeepQuiet.entries) {
            val b = OverBeep()
            assertTrue(b.next(over = true, wayOver = false, now = 0, quietMs = quiet.ms))
            assertFalse(b.next(over = false, wayOver = false, now = 1_000, quietMs = quiet.ms))
            assertTrue(b.next(over = true, wayOver = false, now = 120_000, quietMs = quiet.ms))
        }
    }

    @Test
    fun storedBeepChoicesFallBackToToday() {
        assertEquals(BeepPath.MUSIC, BeepPath.of(null))
        assertEquals(BeepPath.NAVIGATION, BeepPath.of("NAVIGATION"))
        assertEquals(BeepQuiet.NEVER, BeepQuiet.of(null))
        assertEquals(BeepQuiet.S60, BeepQuiet.of("S60"))
    }

    /** Auditoría 1.12.1, 07-A1: otra lectura no corta un pitido empezado, y el siguiente espera a que termine. */
    @Test
    fun aStartedBeepFinishesAndBeepsNeverOverlap() = runBlocking {
        val readings = MutableStateFlow(0)
        var playing = 0
        var overlapped = false
        val finished = mutableListOf<Int>()
        val job = launch {
            readings.collectLatest { reading ->
                wholeBeep {
                    if (++playing > 1) overlapped = true
                    delay(150)
                    playing--
                    finished += reading
                }
            }
        }
        // Hasta que la primera pitada empezó de verdad (con la máquina cargada, un delay fijo no alcanzaba).
        withTimeout(2_000) { while (playing == 0) delay(5) }
        readings.value = 1 // llega otra lectura a media pitada
        delay(50)
        readings.value = 2
        // La última lectura siempre suena; la primera, empezada, ya no se corta.
        withTimeout(2_000) { while (2 !in finished) delay(10) }
        job.cancel()
        assertEquals(0, finished.first())
        assertFalse(overlapped)
    }

    /**
     * #134 (78E675, NWD con la radio sonando): el primer pitido no se oye porque el MCU aún no pasa a Android. Se espera
     * a que suelte la radio para pitar otra vez; si no la suelta a tiempo, no se pita de nuevo.
     */
    @Test
    fun issue134_report78E675_waitsForTheRadioToLetGo() = runBlocking {
        var asked = 0
        // Seguía oyendo la radio: se espera hasta que la suelta (se pita otra vez).
        assertEquals(50L, leftWithin(capMs = 300, pollMs = 10) { ++asked <= 5 })
        assertEquals(6, asked)
        // No la soltó a tiempo: no se pita de nuevo.
        assertNull(leftWithin(capMs = 50, pollMs = 10) { true })
        // Ya la había soltado al acabar el primer tono (se oyó): cero espera, sin segundo pitido.
        assertEquals(0L, leftWithin(capMs = 300, pollMs = 10) { false })
    }

    /** #134, reporte C82622: el reporte dice qué pasó con el último pitido (antes no dejaba rastro). */
    @Test
    fun issue134_reportC82622_theReportSaysWhatTheLastBeepDid() {
        val plain = BeepTrace(BeepPath.MUSIC, 1_000)
        assertEquals("Pitido: último hace 4 s, como música", plain.describe(5_000))
        // NWD con otra fuente: se dice la fuente y nada más (no se esperó).
        val idle = BeepTrace(BeepPath.NAVIGATION, 0).apply { nwd = true; before = 0 }
        assertEquals("Pitido: último hace 0 s, como navegación; NWD, fuente antes=0", idle.describe(900))
        val radio = BeepTrace(BeepPath.MUSIC, 0).apply {
            nwd = true; before = 4; afterTone = 4; afterWait = 0; leftMs = 300; second = true
            checks += "1000 ms: fuente 0"; gaveBackMs = 1_000
        }
        assertEquals(
            "Pitido: último hace 2 s, como música; NWD, fuente antes=4, al acabar el tono=4; soltó la radio a los 300 ms (fuente 0); " +
                "segundo pitido=sí; después: 1000 ms: fuente 0; radio devuelta=a los 1000 ms",
            radio.describe(2_000),
        )
        val stuck = BeepTrace(BeepPath.MUSIC, 0).apply { nwd = true; before = 4; afterTone = 4; afterWait = 4; leftMs = BeepTrace.NEVER }
        assertTrue(stuck.describe(0).contains("no soltó la radio en 1500 ms; segundo pitido=no; radio devuelta=no"))
    }

    /** #134: un «segundo pitido=sí» que no se oyó se explica con la fuente de antes y de después, o con que no hubo tono. */
    @Test
    fun issue134_theReportSaysTheSourceAroundTheSecondBeepAndAMissingTone() {
        val t = BeepTrace(BeepPath.MUSIC, 0).apply {
            nwd = true; before = 4; afterTone = 4; afterWait = 0; leftMs = 300; second = true; beforeSecond = 0; afterSecond = 4
        }
        assertTrue(t.describe(0).contains("segundo pitido=sí, fuente antes=0 y al acabar=4; radio devuelta=no"))
        val mute = BeepTrace(BeepPath.NAVIGATION, 0).apply { noTone = true }
        assertEquals("Pitido: último hace 1 s, como navegación; la pantalla no dio el tono", mute.describe(1_000))
    }

    // #134 (43BF29, 78E675, C82622, 484385): se prueba primero lo de ahora, luego más espera y al final el otro camino.
    @Test
    fun issue134_waysAreTriedFromTheCurrentOne() {
        val now = BeepWay(BeepPath.MUSIC, 0)
        assertEquals(
            listOf(now, BeepWay(BeepPath.MUSIC, 600), BeepWay(BeepPath.MUSIC, 1_200), BeepWay(BeepPath.NAVIGATION, 0), BeepWay(BeepPath.NAVIGATION, 600), BeepWay(BeepPath.NAVIGATION, 1_200)),
            beepWays(now, radio = true),
        )
        // Sin la radio sonando, los dos caminos y nada más; lo aprendido de la espera no se pierde.
        assertEquals(listOf(now, BeepWay(BeepPath.NAVIGATION, 0)), beepWays(now, radio = false))
        val learned = BeepWay(BeepPath.NAVIGATION, 600)
        assertEquals(listOf(learned, BeepWay(BeepPath.MUSIC, 600)), beepWays(learned, radio = false))
        assertEquals(learned, beepWays(learned, radio = true).first())
        assertEquals(6, beepWays(learned, radio = true).size)
    }

    @Test
    fun issue134_theReportSaysTheLearnedWait() {
        val t = BeepTrace(BeepPath.MUSIC, 0, marginMs = 600).apply { nwd = true; before = 4; afterTone = 0; afterWait = 0; leftMs = 0; second = true }
        assertTrue(t.describe(1_000).contains("segundo pitido=sí (espera aprendida: 600 ms)"))
    }

    @Test
    fun audit07A2_noBeepWithoutARecentFix() {
        for (fromGps in listOf(true, false)) {
            assertFalse("sin ningún punto", placedToBeep(fromGps, 0L, 0L, 5_000))
            assertTrue(placedToBeep(fromGps, 100_000, 100_000, 100_000))
            assertTrue(placedToBeep(fromGps, 100_000, 100_000, 115_000))
            assertFalse(placedToBeep(fromGps, 100_000, 100_000, 115_001))
        }
    }

    private companion object {
        const val MOTORWAY = 0
        const val RESIDENTIAL = 6
    }
}
