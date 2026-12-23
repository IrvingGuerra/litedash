package com.irvingguerra.litedash

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** El respaldo de los ajustes (D#143): lo que se guarda vuelve igual, y un archivo ajeno no hace daño. */
class BackupTest {
    @get:Rule val tmp = TemporaryFolder()

    private val info = Backup.Info(Backup.FORMAT, 11403599, "1.14.35", 1_798_000_000_000, "ACME|X1|x1")

    private fun zipOf(prefs: Map<String, Map<String, *>>, files: File, info: Backup.Info = this.info): ByteArray =
        ByteArrayOutputStream().also { Backup.writeZip(it, info, prefs, files) }.toByteArray()

    private fun rawZip(vararg entries: Pair<String, String>): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { zip ->
            for ((name, text) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(text.toByteArray())
                zip.closeEntry()
            }
        }
    }.toByteArray()

    @Test
    fun d143_everySettingComesBackWithItsType() {
        val values = mapOf(
            "on" to true, "count" to 7, "when" to 1_798_000_000_000L, "angle" to 0.375f, "tiny" to 1.0E-7f,
            "name" to "Mi Evo\tcon\nsaltos", "set" to setOf("a", "b"), "one" to 1.0f,
        )
        val back = Backup.decodePrefs(JSONObject(Backup.encodePrefs(values).toString()))
        assertEquals(values, back)
        // Un entero que regresa como Long (o un Float como Double) tronaría al leerse: el tipo es parte del ajuste.
        assertTrue(back["count"] is Int && back["when"] is Long && back["angle"] is Float && back["one"] is Float)
    }

    @Test
    fun d143_aBackupRoundTripsPrefsAndTheUsersFiles() {
        val files = tmp.newFolder("files")
        File(files, "wallpaper.jpg").writeText("fondo")
        File(files, "intro.png").writeText("entrada")
        File(files, "images").mkdirs(); File(files, "images/a1.png").writeText("imagen")
        File(files, "pages").mkdirs(); File(files, "pages/p1.img").writeText("pagina")
        // Lo que se baja o es de esta instalación no va.
        File(files, "trips.log").writeText("viajes")
        File(files, "cars/x").mkdirs(); File(files, "cars/x/big.webp").writeText("auto")
        val zip = zipOf(mapOf("settings" to mapOf("theme" to "dark"), "dashboard" to mapOf("pages" to 5)), files)

        val staged = tmp.newFolder("staged")
        val result = Backup.unpack(ByteArrayInputStream(zip), staged, appCode = 11403599)
        assertTrue(result is Backup.Staged.Ready)
        assertEquals("1.14.35", (result as Backup.Staged.Ready).info.version)
        assertEquals(mapOf("theme" to "dark"), Backup.decodePrefs(JSONObject(File(staged, "prefs/settings.json").readText())))
        assertEquals(mapOf("pages" to 5), Backup.decodePrefs(JSONObject(File(staged, "prefs/dashboard.json").readText())))
        assertFalse(File(staged, "files/trips.log").exists())
        assertFalse(File(staged, "files/cars").exists())

        // En la otra pantalla: lo suyo se cambia por lo del respaldo; lo que no es del respaldo ni se toca.
        val other = tmp.newFolder("other")
        File(other, "wallpaper.jpg").writeText("viejo")
        File(other, "wallpaper.own").writeText("sobra")
        File(other, "images").mkdirs(); File(other, "images/old.png").writeText("sobra")
        File(other, "trips.log").writeText("sus viajes")
        Backup.replaceFiles(File(staged, "files"), other)
        assertEquals("fondo", File(other, "wallpaper.jpg").readText())
        assertEquals("entrada", File(other, "intro.png").readText())
        assertEquals("imagen", File(other, "images/a1.png").readText())
        assertEquals("pagina", File(other, "pages/p1.img").readText())
        assertFalse(File(other, "wallpaper.own").exists())
        assertFalse(File(other, "images/old.png").exists())
        assertEquals("sus viajes", File(other, "trips.log").readText())
    }

    @Test
    fun aStrangeFileNeverWritesOutsideOrTouchesOtherStores() {
        val manifest = Backup.encodeInfo(info).toString()
        val zip = rawZip(
            "litedash-backup.json" to manifest,
            "prefs/link.json" to "{}", "prefs/pro.json" to "{}", "prefs/../../evil.json" to "{}", "prefs/settings.xml" to "{}",
            "files/../escape.txt" to "x", "files/images/../../escape2.txt" to "x", "files/cars/a.webp" to "x",
            "files/images/deep/er.png" to "x", "files/last_crash.txt" to "x", "files/images/ok.png" to "ok",
            "other/thing" to "x", "litedash-backup.end" to "{\"../escape3.txt\":5,\"images/ok.png\":1700000000000}",
        )
        val root = tmp.newFolder("root")
        val staged = File(root, "staged")
        assertTrue(Backup.unpack(ByteArrayInputStream(zip), staged, appCode = 11403599) is Backup.Staged.Ready)
        val written = staged.walkTopDown().filter { it.isFile }.map { it.relativeTo(staged).invariantSeparatorsPath }.toSet()
        assertEquals(setOf("litedash-backup.json", "files/images/ok.png"), written)
        assertEquals(listOf("staged"), root.list()!!.toList())
        for (bad in listOf("", "a/../b", "../a", "images/a/b", "cars/a", "images\\a", "trips.log", "images/")) assertFalse(bad, Backup.wanted(bad))
        for (good in listOf("wallpaper.jpg", "wallpaper.own.jpg", "parked.png", "designs/my-1.img", "pages/p.id")) assertTrue(good, Backup.wanted(good))
    }

    @Test
    fun notABackup_orFromANewerVersion() {
        val staged = tmp.newFolder("s")
        assertEquals(Backup.Staged.NotValid, runCatching { Backup.unpack(ByteArrayInputStream("hola".toByteArray()), staged, 1) }.getOrDefault(Backup.Staged.NotValid))
        assertEquals(Backup.Staged.NotValid, Backup.unpack(ByteArrayInputStream(rawZip("prefs/settings.json" to "{}")), staged, 1))
        val files = tmp.newFolder("f")
        // De una app más nueva, o de un formato que esta no conoce: se dice, no se pone a medias.
        assertEquals(Backup.Staged.Newer, Backup.unpack(ByteArrayInputStream(zipOf(emptyMap(), files)), staged, appCode = 11403499))
        val future = Backup.Info(Backup.FORMAT + 1, 1, "9", 0, "x")
        assertEquals(Backup.Staged.Newer, Backup.unpack(ByteArrayInputStream(zipOf(emptyMap(), files, future)), staged, appCode = 99))
        // De una más vieja sí.
        assertTrue(Backup.unpack(ByteArrayInputStream(zipOf(emptyMap(), files)), staged, appCode = 11403699) is Backup.Staged.Ready)
    }

    @Test
    fun aBackupCutShortWhileSavingIsNotUsed() {
        // Se quedó sin su final (falló al guardarse): ponerlo borraría las imágenes que no alcanzaron a entrar.
        val manifest = Backup.encodeInfo(info).toString()
        val cut = rawZip("litedash-backup.json" to manifest, "prefs/settings.json" to "{}", "files/wallpaper.jpg" to "x")
        assertEquals(Backup.Staged.NotValid, Backup.unpack(ByteArrayInputStream(cut), tmp.newFolder("cut"), appCode = 11403599))
    }

    @Test
    fun filesKeepTheirDate_soDesignsStillKnowTheirWallpaper() {
        val files = tmp.newFolder("dated")
        val wallpaper = File(files, "wallpaper.jpg").apply { writeText("fondo"); setLastModified(1_700_000_123_000) }
        val staged = tmp.newFolder("dated-staged")
        assertTrue(Backup.unpack(ByteArrayInputStream(zipOf(emptyMap(), files)), staged, appCode = 11403599) is Backup.Staged.Ready)
        val other = tmp.newFolder("dated-other")
        Backup.replaceFiles(File(staged, "files"), other)
        assertEquals(wallpaper.lastModified(), File(other, "wallpaper.jpg").lastModified())
    }

    @Test
    fun aDamagedBackupCannotChangeTheTypeOfASetting_andScreenSettingsStay() {
        val current = mapOf("theme" to "dark", "scale" to 1.0f, "lights_key" to "screen_brightness", "gone" to 3)
        val backup = mapOf<String, Any>("theme" to 7, "scale" to 1.2f, "lights_key" to "other", "new" to true, "tags" to setOf("a"))
        // Leer un texto donde había un número cerraría LiteDash en cada arranque: se queda lo de aquí.
        assertEquals(
            mapOf("theme" to "dark", "scale" to 1.2f, "lights_key" to "other", "new" to true, "tags" to setOf("a")),
            Backup.merged(backup, current, keep = emptySet()),
        )
        // En otra pantalla, lo que es de la pantalla (cómo se leen sus faros) no se cambia; y si aquí no hay, no se trae.
        val elsewhere = Backup.merged(backup, current, keep = Backup.SCREEN_KEYS)
        assertEquals("screen_brightness", elsewhere["lights_key"])
        assertFalse("lights_key" in Backup.merged(backup, mapOf("theme" to "dark"), keep = Backup.SCREEN_KEYS))
        // Un decimal que no es número no entra.
        assertFalse("x" in Backup.decodePrefs(JSONObject("""{"x":{"t":"f","v":"NaN"}}""")))
    }

    @Test
    fun onAnotherScreenTheFactorySoundSettingsStay() {
        val names = listOf("settings.json", "music.json", "dashboard.json", "link.json", "nope.json")
        assertEquals(listOf("settings", "music", "dashboard"), Backup.restorable(names, sameScreen = true))
        assertEquals(listOf("settings", "dashboard"), Backup.restorable(names, sameScreen = false))
        // Lo de esta instalación nunca va en el respaldo.
        for (store in listOf("link", "pro", "stats", "host_widgets", "cars")) assertFalse(store, store in Backup.STORES)
    }
}
