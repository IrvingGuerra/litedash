package com.irvingguerra.litedash.feature.car

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Una entrada de catalogo.json tal como la publica el catálogo (y la manda el celular, §5e). */
class CatalogEntryJsonTest {
    /** Un paquete cerrado que el servidor no deja abrir pide actualizar; no se confunde con red ni con archivo dañado. */
    @org.junit.Test
    fun aSealedPackageThisVersionCannotOpenAsksToUpdate() {
        org.junit.Assert.assertEquals(InstallError.OUTDATED, installError(Outdated()))
        org.junit.Assert.assertEquals(InstallError.OTHER, installError(com.irvingguerra.litedash.core.ui.HttpStatusException(404)))
        org.junit.Assert.assertEquals(InstallError.OTHER, installError(IllegalStateException()))
    }

    /** El segundo catálogo trae los campos en inglés: la misma entrada se lee igual. */
    @org.junit.Test
    fun englishFieldsReadTheSame() {
        val sealed = "https://github.com/IrvingGuerra/litedash/releases/download/catalog2/"
        fun extra(name: String) = JSONObject().put("url", sealed + name).put("bytes", 1000).put("sha256", "a".repeat(64))
        val entry = CatalogEntry.fromJson(
            JSONObject().put("id", "test/car").put("name", "Car").put("make", "Maker").put("year", 2015).put("years", "2008–2015")
                .put("author", "Someone").put("license", "CC").put("thumbnail", "https://x/t.webp")
                .put("url", sealed + "car.ldc").put("bytes", 2000).put("sha256", "b".repeat(64))
                .put("extras", org.json.JSONArray().put(extra("car-smooth1.ldc").put("level", 1)))
                .put("topView", extra("car-top.ldc")).put("wheels", extra("car-wheels.ldc")).put("finish", extra("car-finish.ldc")),
        )
        org.junit.Assert.assertEquals("Car", entry.name)
        org.junit.Assert.assertEquals("Maker", entry.make)
        org.junit.Assert.assertEquals(2015, entry.year)
        org.junit.Assert.assertEquals("2008–2015", entry.years)
        org.junit.Assert.assertEquals("Someone", entry.author)
        org.junit.Assert.assertEquals("https://x/t.webp", entry.thumbnail)
        org.junit.Assert.assertEquals(sealed + "car-smooth1.ldc", entry.high?.url)
        org.junit.Assert.assertEquals(sealed + "car-top.ldc", entry.topView?.url)
        org.junit.Assert.assertEquals(sealed + "car-finish.ldc", entry.finish?.url)
    }

    /**
     * Un auto del catálogo de siempre que pasa a paquete cerrado (lista "moved") sigue siendo el mismo modelo para quien
     * ya lo tiene: toma el lugar del abierto, guarda la huella del zip de antes y reconoce al abierto que manda un
     * celular que no sabe de cerrados. Las versiones que solo leen "cars" no lo ven.
     */
    @Test
    fun aCarMovedToASealedPackageIsStillTheSameModel() {
        val sealed = "https://github.com/IrvingGuerra/litedash/releases/download/catalog2/"
        fun car(id: String) = JSONObject().put("id", id).put("name", "Car").put("make", "Maker").put("year", 2015)
            .put("url", sealed + "car.ldc").put("bytes", 2033).put("sha256", "b".repeat(64))
        val second = catalogEntries(
            JSONObject().put("cars", org.json.JSONArray().put(car("new/car")))
                .put("moved", org.json.JSONArray().put(car("mitsubishi/lancer-evo-2010").put("plain", sha))),
        )
        assertEquals(listOf("new/car", "mitsubishi/lancer-evo-2010"), second.map { it.id })
        val open = CatalogEntry.fromJson(json())
        val other = CatalogEntry.fromJson(json().put("id", "other/car"))
        val merged = mergedCatalog(listOf(open, other), second)
        assertEquals(listOf("mitsubishi/lancer-evo-2010", "other/car", "new/car"), merged.map { it.id })
        // El día que el catálogo de siempre quede vacío, los cerrados siguen ahí completos.
        assertEquals(second.map { it.id }, mergedCatalog(catalogEntries(JSONObject().put("autos", org.json.JSONArray())), second).map { it.id })
        val moved = merged.first()
        assertTrue(moved.url.endsWith(".ldc"))
        assertTrue(moved.isSafe)
        // La huella que se guarda al instalar es la del zip abierto: quien ya lo tenía no ve «modelo nuevo».
        assertEquals(sha, moved.model)
        assertEquals(open.model, moved.model)
        assertTrue(open.isOpenTwinOf(moved))
        assertFalse(moved.isOpenTwinOf(open))
        assertFalse(other.isOpenTwinOf(moved))
        // Un auto que nació cerrado no tiene gemelo abierto y su huella es la del paquete.
        assertEquals("b".repeat(64), second.first().model)
        assertFalse(car("x/y").put("plain", "nope").let(CatalogEntry::fromJson).isSafe)
        // La huella se compara en minúsculas, venga como venga; un catálogo solo con "moved" se lee; un id repetido, una vez.
        assertEquals(sha, car("x/y").put("plain", sha.uppercase()).let(CatalogEntry::fromJson).model)
        val onlyMoved = JSONObject().put("moved", org.json.JSONArray().put(car("a/b").put("plain", sha)).put(car("a/b").put("plain", sha)))
        assertEquals(listOf("a/b"), catalogEntries(onlyMoved).map { it.id })
    }

    private val sha = "707145da6072c3f6e76d25066b4f7f77b41a03f158a59dcc4af02fa4da8de24f"
    private val base = "https://github.com/IrvingGuerra/litedash/releases/download/catalogo/"

    private fun json() = JSONObject()
        .put("id", "mitsubishi/lancer-evo-2010").put("nombre", "Lancer Evolution X").put("marca", "Mitsubishi")
        .put("anio", 2015).put("anios", "2008–2015").put("url", base + "evo.zip").put("bytes", 2218383).put("sha256", sha)
        .put("extras", org.json.JSONArray().put(JSONObject().put("nivel", 1).put("url", base + "evo-fluidez1.zip").put("bytes", 2130628).put("sha256", sha)))
        .put("acabado", JSONObject().put("url", base + "evo-acabado.zip").put("bytes", 882692).put("sha256", sha))

    @Test
    fun readsTheCatalogFields() {
        val e = CatalogEntry.fromJson(json())
        assertEquals("mitsubishi/lancer-evo-2010", e.id)
        assertEquals("Mitsubishi", e.make)
        assertEquals("2008–2015", e.years)
        assertEquals(2218383L, e.bytes)
        assertNotNull(e.high)
        assertEquals(882692L, e.finish?.bytes)
        assertTrue(e.isSafe)
    }

    @Test
    fun unsafeWhenAnyFileIsNot() {
        assertFalse(CatalogEntry.fromJson(json().put("url", "http://10.0.0.1/evo.zip")).isSafe)
        // Solo la release del catálogo de LiteDash: un zip de otro lado (aunque sea https) no se baja.
        assertFalse(CatalogEntry.fromJson(json().put("url", "https://example.com/evo.zip")).isSafe)
        assertFalse(CatalogEntry.fromJson(json().put("url", "https://github.com/otro/repo/releases/download/x/evo.zip")).isSafe)
        assertFalse(CatalogEntry.fromJson(json().put("sha256", "abc")).isSafe)
        assertFalse(CatalogEntry.fromJson(json().put("bytes", 0)).isSafe)
        assertFalse(CatalogEntry.fromJson(json().put("bytes", 65L shl 20)).isSafe)
        val badFinish = json().put("acabado", JSONObject().put("url", "file:///sdcard/x.zip").put("bytes", 10).put("sha256", sha))
        assertFalse(CatalogEntry.fromJson(badFinish).isSafe)
    }

    @Test(expected = Exception::class)
    fun missingFieldsThrow() {
        CatalogEntry.fromJson(JSONObject().put("id", "x"))
    }
}
