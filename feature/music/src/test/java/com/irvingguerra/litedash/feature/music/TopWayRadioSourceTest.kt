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

    // Su receta venía guardada del catálogo por un «suena» sin comprobar: se pregunta una vez y con «Sí» ya no se abre nada.
    @Test
    fun report22B193_asksOnceAndYesKeepsTheProfile() {
        val store = Memory(SavedRecipe(Recipes.PROFILE, SavedBy.CATALOG))
        val c = Calibrator(store, trustsSignal = true) { false }
        assertEquals(Step.Apply(Recipes.PROFILE), c.play(radio, Recipes.PROFILE))
        assertEquals(Step.Ask, c.doubt())
        assertEquals(Step.Done, c.answer(yes = true))
        assertEquals(SavedRecipe(Recipes.PROFILE, SavedBy.USER), store.saved)
        c.play(radio, Recipes.PROFILE)
        assertEquals(Step.Done, c.doubt())
        assertFalse(c.pending)
    }

    @Test
    fun report22B193_noOpensTheRadioAppAsBefore() {
        for (saved in listOf(SavedRecipe(Recipes.PROFILE, SavedBy.CATALOG), null)) {
            val store = Memory(saved)
            val c = Calibrator(store, trustsSignal = true) { false }
            c.play(radio, Recipes.PROFILE)
            assertEquals(Step.Ask, c.doubt())
            assertEquals(Step.Apply(Recipes.OPEN_FACTORY), c.answer(yes = false))
            assertEquals(Step.Done, c.signal(heard = true))
            assertEquals(SavedRecipe(Recipes.OPEN_FACTORY, SavedBy.SIGNAL), store.saved)
        }
    }

    @Test
    fun report22B193_withoutAnswerItAsksAgain() {
        val store = Memory(SavedRecipe(Recipes.PROFILE, SavedBy.CATALOG))
        val c = Calibrator(store, trustsSignal = true) { false }
        c.play(radio, Recipes.PROFILE)
        c.doubt()
        c.abort()
        assertNull(store.saved)
        assertEquals(Step.Apply(Recipes.PROFILE), c.play(radio, Recipes.PROFILE))
        assertEquals(Step.Ask, c.doubt())
    }
}
