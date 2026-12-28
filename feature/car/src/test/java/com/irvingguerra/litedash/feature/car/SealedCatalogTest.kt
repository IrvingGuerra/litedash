package com.irvingguerra.litedash.feature.car

import com.irvingguerra.litedash.core.ui.HttpStatusException
import java.io.File
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** El segundo catálogo: si falta un momento o llega mal, manda el último bueno. */
class SealedCatalogTest {
    @get:Rule val tmp = TemporaryFolder()

    private val kept by lazy { File(tmp.root, "car-catalog2.json") }
    private val notes = mutableListOf<String>()

    private fun list(vararg ids: String) = ids.joinToString(",", """{"cars":[""", "]}") {
        """{"id":"$it","name":"Car","make":"Maker","year":2015,"url":"https://github.com/IrvingGuerra/litedash/releases/download/catalog2/c.ldc","bytes":2000,"sha256":"${"b".repeat(64)}"}"""
    }

    private fun ids(fetch: () -> String) = sealedCatalog(kept, { notes += it }, fetch).map { it.id }

    @Test
    fun audit14A1_theLastGoodListIsUsedWhenTheNewOneIsMissingOrBroken() {
        assertEquals(listOf("nissan/qashqai"), ids { list("nissan/qashqai") })
        val bad = listOf<() -> String>(
            { throw HttpStatusException(404) }, { throw HttpStatusException(403) }, { throw IOException("sin red") },
            { throw IllegalStateException() }, { "<html>login</html>" }, { "" }, { "{}" }, { list("a/b").dropLast(5) },
        )
        for (fetch in bad) assertEquals(listOf("nissan/qashqai"), ids(fetch))
        assertEquals(bad.size, notes.size)
        // La siguiente buena manda y se guarda, sin dejar temporales.
        assertEquals(listOf("a/b", "c/d"), ids { list("a/b", "c/d") })
        assertEquals(listOf("a/b", "c/d"), ids { throw HttpStatusException(404) })
        assertEquals(listOf(kept.name), tmp.root.list()!!.toList())
    }

    @Test
    fun audit14A1_withoutAGoodListThereIsNoSecondCatalog() {
        assertEquals(emptyList<String>(), ids { throw HttpStatusException(404) })
        kept.writeText("{")
        assertEquals(emptyList<String>(), ids { throw IOException("sin red") })
    }

    @Test
    fun audit14A1_theSecondCatalogCanStillBeRetired() {
        ids { list("a/b") }
        // Publicarlo vacío lo retira, y así se recuerda.
        assertEquals(emptyList<String>(), ids { list() })
        assertEquals(emptyList<String>(), ids { throw HttpStatusException(404) })
        ids { list("a/b") }
        assertTrue(kept.exists())
        assertEquals(emptyList<String>(), ids { throw HttpStatusException(410) })
        assertFalse(kept.exists())
    }
}
