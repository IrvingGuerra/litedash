package com.irvingguerra.litedash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** El buscador de Ajustes: cómo ordena lo encontrado y que cada entrada abra una pestaña que existe. */
class SettingsSearchTest {

    private fun hit(title: String, place: List<String>) = SettingsHit(title, place, SETTINGS_INDEX.first())

    private val hits = listOf(
        hit("Ocultar la barra de apps", listOf("Inicio y apariencia", "Barra y cajón")),
        hit("Tamaño", listOf("Inicio y apariencia", "Barra y cajón")),
        hit("Tamaño de la interfaz", listOf("Inicio y apariencia", "Interfaz")),
        hit("¿Cuándo es de noche?", listOf("Inicio y apariencia", "Tema y brillo")),
        hit("Brillo", listOf("Inicio y apariencia", "Tema y brillo")),
        hit("Cómo cambia el volumen", listOf("Apps", "Música")),
    )

    private fun search(query: String) = searchSettings(hits, query).map { it.title }

    @Test
    fun ignoresAccentsAndCase() {
        assertEquals(listOf("¿Cuándo es de noche?"), search("CUANDO"))
        assertEquals(listOf("Cómo cambia el volumen"), search("músICA"))
    }

    @Test
    fun wordsInAnyOrder() {
        assertEquals(listOf("Tamaño de la interfaz"), search("interfaz tamano"))
        assertEquals(listOf("Tamaño"), search("tamaño de la barra"))
    }

    @Test
    fun titleFirstThenPlace() {
        assertEquals(listOf("Brillo", "¿Cuándo es de noche?"), search("brillo"))
        assertEquals(listOf("Ocultar la barra de apps", "Tamaño"), search("barra"))
    }

    @Test
    fun wordStartBeforeMiddle() {
        val mixed = listOf(hit("Desbloquear", emptyList()), hit("Ver", listOf("Bloques")), hit("Bloque", emptyList()))
        assertEquals(listOf("Bloque", "Ver", "Desbloquear"), searchSettings(mixed, "bloq").map { it.title })
    }

    @Test
    fun nothingWithoutWordsOrMatches() {
        assertTrue(search("").isEmpty())
        assertTrue(search("   ").isEmpty())
        assertTrue(search("brillo xyz").isEmpty())
    }

    @Test
    fun everyEntryOpensAnExistingTab() {
        for (e in SETTINGS_INDEX) {
            // Todas las de Apps: la de pantalla dividida no se ve en la prueba (depende de Android).
            val tabs = if (e.section == SettingsSection.APPS) AppsTab.entries.map { it.title } else e.section.tabs()?.titles
            if (tabs == null) assertEquals("${e.section}", null, e.tab)
            else assertEquals("${e.section} ${e.title}", 1, tabs.count { it == e.tab })
        }
    }

    @Test
    fun noRepeatedEntriesAndEverySectionIsThere() {
        assertEquals(SETTINGS_INDEX.size, SETTINGS_INDEX.distinctBy { Triple(it.title, it.section, it.tab) }.size)
        for (s in SettingsSection.entries) {
            val tabs = if (s == SettingsSection.APPS) AppsTab.entries.map { it.title } else s.tabs()?.titles ?: listOf(null)
            for (t in tabs) assertTrue("$s $t", SETTINGS_INDEX.any { it.section == s && it.tab == t })
        }
    }
}
