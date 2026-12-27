package com.irvingguerra.litedash.feature.music

import com.irvingguerra.litedash.feature.music.Calibrator.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Reporte 22B193 (sp7731e, `com.tw.radio`): ahí la radio es la fuente 10 y el play siempre acababa abriendo su app. */
class TopWayRadioSourceTest {
    private class Memory(override var saved: SavedRecipe? = null) : RecipeStore {
        override fun save(recipe: SavedRecipe?) {
            saved = recipe
        }
    }

    private val radio = listOf(Recipes.PROFILE, Recipes.OPEN_FACTORY)

    @Test
    fun report22B193_source10ConfirmsThePlay() {
        // Lo que contestó su pantalla: `769 10 0`.
        assertTrue(TopWayRadio.holdsAudio(10, source = 10))
        for (other in listOf(0, 8, 138)) assertFalse(TopWayRadio.holdsAudio(other, source = 10))
    }

    @Test
    fun report22B193_otherTopWayKeepOnlyTheirSource1() {
        assertTrue(TopWayRadio.holdsAudio(1, source = 1))
        for (other in listOf(0, 8, 10, 129)) assertFalse(TopWayRadio.holdsAudio(other, source = 1))
    }

    @Test
    fun report22B193_anyNumberItsAppUsesIsLearned() {
        assertTrue(TopWayRadio.holdsAudio(7, source = 7))
        for (n in listOf(1, 2, 10, 0x7F)) assertTrue("$n", TopWayRadio.couldBeRadio(n))
        // El silencio, el Bluetooth y los de salir (138 = 10 con 0x80) no son de la radio.
        for (n in listOf(0, 8, 0x80, 129, 138)) assertFalse("$n", TopWayRadio.couldBeRadio(n))
    }

    @Test
    fun report22B193_theNumberTravelsInTheRecipe() {
        assertEquals("profile", Recipes.profile(null))
        assertEquals("profile:10", Recipes.profile(10))
        assertEquals(10, Recipes.number("profile:10"))
        assertEquals("profile", Recipes.base("profile:10"))
        for (id in listOf("profile", "profile:", "profile:x", "profile:200", "tw.source8")) assertNull(id, Recipes.number(id))
        // Las reglas de Firestore aceptan hasta 32 letras.
        assertTrue(Recipes.profile(0x7F).length <= 32)
    }

    @Test
    fun report22B193_whatItsAppSaidBeatsTheCatalog() {
        assertEquals(listOf("profile"), TopWayRadio.profiles(learned = 1, hint = "profile:10"))
        assertEquals(listOf("profile:10"), TopWayRadio.profiles(learned = 10, hint = "profile"))
        // Sin saberlo: el de pantallas iguales y luego el de fábrica.
        assertEquals(listOf("profile:10", "profile"), TopWayRadio.profiles(learned = null, hint = "profile:10"))
        for (hint in listOf(null, "profile", "open.factory", "profile:8")) assertEquals(listOf("profile"), TopWayRadio.profiles(null, hint))
    }

    private val learned = listOf("profile:10", Recipes.OPEN_FACTORY)

    // Su receta venía guardada del catálogo, con el 1: con el número nuevo se pregunta una vez y con «Sí» ya no se abre nada.
    @Test
    fun report22B193_asksOnceAndYesKeepsTheProfile() {
        for (by in SavedBy.entries) {
            val store = Memory(SavedRecipe(Recipes.PROFILE, by))
            val c = Calibrator(store, trustsSignal = true) { false }
            assertEquals(Step.Apply("profile:10"), c.play(learned, Recipes.PROFILE))
            assertEquals(Step.Ask, c.doubt())
            assertEquals(Step.Done, c.answer(yes = true))
            assertEquals(SavedRecipe("profile:10", SavedBy.USER), store.saved)
            assertEquals(Step.Apply("profile:10"), c.play(learned, Recipes.PROFILE))
            assertEquals(Step.Done, c.doubt())
            assertFalse(c.pending)
        }
    }

    @Test
    fun report22B193_noOpensTheRadioAppAsBefore() {
        val store = Memory()
        val c = Calibrator(store, trustsSignal = true) { false }
        c.play(learned, null)
        assertEquals(Step.Ask, c.doubt())
        assertEquals(Step.Apply(Recipes.OPEN_FACTORY), c.answer(yes = false))
        assertEquals(Step.Done, c.signal(heard = true))
        assertEquals(SavedRecipe(Recipes.OPEN_FACTORY, SavedBy.SIGNAL), store.saved)
    }

    // El catálogo se equivocó de número: tras el «No» se prueba el de fábrica antes de abrir la app.
    @Test
    fun report22B193_aWrongHintFallsBackToTheFactoryNumber() {
        val c = Calibrator(Memory(), trustsSignal = true) { false }
        val available = TopWayRadio.profiles(null, "profile:10") + Recipes.OPEN_FACTORY
        assertEquals(Step.Apply("profile:10"), c.play(available, "profile:10"))
        assertEquals(Step.Ask, c.doubt())
        assertEquals(Step.Apply(Recipes.PROFILE), c.answer(yes = false))
    }

    // Una TopWay que ya sonaba con su receta no nota nada.
    @Test
    fun report22B193_screensAlreadyWorkingAreNotAsked() {
        for (by in SavedBy.entries) {
            val store = Memory(SavedRecipe(Recipes.PROFILE, by))
            val c = Calibrator(store, trustsSignal = true) { false }
            assertEquals(Step.Apply(Recipes.PROFILE), c.play(radio, null))
            assertEquals(Step.Done, c.signal(heard = true))
            assertEquals(SavedRecipe(Recipes.PROFILE, by), store.saved)
        }
    }

    @Test
    fun report22B193_withoutAnswerItAsksAgain() {
        val store = Memory()
        val c = Calibrator(store, trustsSignal = true) { false }
        c.play(learned, null)
        c.doubt()
        c.abort()
        assertNull(store.saved)
        assertEquals(Step.Apply("profile:10"), c.play(learned, null))
        assertEquals(Step.Ask, c.doubt())
    }

    // Reportes 0BFE5D, 916506 y otros 10: «nada funcionó» era para siempre. Una vez por revisión de recetas, no en cada play.
    @Test
    fun report916506_nothingWorkedIsTriedAgainOncePerRevision() {
        val store = Memory(SavedRecipe(Recipes.FAILED, SavedBy.USER, revision = 0))
        val c = Calibrator(store, trustsSignal = false) { false }
        assertEquals(Step.Apply(Recipes.PLAIN), c.play(listOf(Recipes.PLAIN), null))
        // Nadie contestó: no se repite en cada play, solo en el siguiente arranque.
        c.abort()
        assertEquals(Step.Done, c.play(listOf(Recipes.PLAIN), null))
        val c2 = Calibrator(store, trustsSignal = false) { false }
        assertEquals(Step.Apply(Recipes.PLAIN), c2.play(listOf(Recipes.PLAIN), null))
        assertEquals(Step.Ask, c2.signal(heard = false))
        assertEquals(Step.Failed, c2.answer(yes = false))
        assertEquals(SavedRecipe(Recipes.FAILED, SavedBy.USER), store.saved)
        assertEquals(Step.Done, Calibrator(store, trustsSignal = false) { false }.play(listOf(Recipes.PLAIN), null))
    }

    // Reportes B0D2DE, 70F2D9 y BEF2C4: quedarse sin corriente a medio abrir vetaba el enlace para siempre.
    @Test
    fun reportB0D2DE_aPowerCutGetsAnotherChanceButACrashDoesNot() {
        assertTrue(OpenGuard.vetoed(marked = 5, now = 5, tries = 1))
        assertFalse(OpenGuard.vetoed(marked = 5, now = 6, tries = 1))
        assertTrue(OpenGuard.vetoed(marked = 6, now = 7, tries = 2))
        // De antes de la 1.15.3: otra oportunidad. Sin número de encendido (Android 6): como antes.
        assertFalse(OpenGuard.vetoed(marked = OpenGuard.UNKNOWN, now = 7, tries = 1))
        assertTrue(OpenGuard.vetoed(marked = OpenGuard.UNKNOWN, now = OpenGuard.UNKNOWN, tries = 1))
    }

    // Reporte A3C776: el celular contestó «en pausa» al play y aun así se preguntó tres veces si se escuchaba.
    @Test
    fun reportA3C776_thePhoneNoticeSaysIfItPlays() {
        assertEquals(false, noticeTells(notice = false, at = 480_100, since = 480_000, now = 483_000))
        // Una pausa de antes del play no dice nada.
        assertNull(noticeTells(notice = false, at = 37_000, since = 480_000, now = 483_000))
        assertEquals(true, noticeTells(notice = true, at = 470_000, since = 480_000, now = 483_000))
        assertNull(noticeTells(notice = true, at = 0, since = 900_000, now = 900_000))
        assertNull(noticeTells(null, 1, 0, 2))
    }

    @Test
    fun repeatedLinesOnlyCount() {
        assertEquals("33528s topway 769 10 0", Traced(33528, "topway 769 10 0").toString())
        assertEquals("33528s topway 769 10 0 (×3, última 33530s)", Traced(33528, "topway 769 10 0", 3, 33530).toString())
    }

    // #87: con el Bluetooth de Android enlazado, la fuente 8 le quita el sonido: después de lo normal, antes de abrir la app.
    @Test
    fun report4F2D4C_theBrandRecipeWaitsIfItsAppIsNotTheLinkedOne() {
        val ids = listOf(Recipes.TW_SOURCE8, Recipes.PLAIN, Recipes.OPEN_FACTORY)
        assertEquals(ids, lastIfUnlinked(ids) { true })
        assertEquals(listOf(Recipes.PLAIN, Recipes.TW_SOURCE8, Recipes.OPEN_FACTORY), lastIfUnlinked(ids) { it != Recipes.TW_SOURCE8 })
    }

    // 91743A: al regresar de su app llegó `40448 138` (10 con 0x80) y la radio quedó muda.
    @Test
    fun report91743A_itsAppLettingGoIsRecognized() {
        assertTrue(TopWayRadio.letGo(138, source = 10))
        assertTrue(TopWayRadio.letGo(129, source = 1))
        for (other in listOf(10, 0, 136, 129)) assertFalse("$other", TopWayRadio.letGo(other, source = 10))
    }

    // 91743A venía de la 1.15.2 con «abrir la app» guardado y el 10 aprendido: se calibra de nuevo y con «Sí» ya no se abre.
    @Test
    fun report91743A_openingTheAppGivesWayToTheLearnedNumber() {
        val store = Memory(SavedRecipe(Recipes.OPEN_FACTORY, SavedBy.SIGNAL, revision = 0))
        val c = Calibrator(store, trustsSignal = true) { false }
        c.reset()
        val available = TopWayRadio.profiles(learned = 10, hint = "profile") + Recipes.OPEN_FACTORY
        assertEquals(Step.Apply("profile:10"), c.play(available, Recipes.PROFILE))
        assertEquals(Step.Ask, c.doubt())
        assertEquals(Step.Done, c.answer(yes = true))
        assertEquals(SavedRecipe("profile:10", SavedBy.USER), store.saved)
    }
}
