package com.irvingguerra.litedash

import android.content.SharedPreferences
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipException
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
        val app = App("other")
        val other = app.files
        File(other, "wallpaper.jpg").writeText("viejo")
        File(other, "wallpaper.own").writeText("sobra")
        File(other, "images").mkdirs(); File(other, "images/old.png").writeText("sobra")
        File(other, "trips.log").writeText("sus viajes")
        app.arm(zip)
        assertTrue(app.start())
        assertEquals("dark", app.store("settings").values["theme"])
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
        val app = App("dated-other")
        app.arm(zipOf(emptyMap(), files))
        assertTrue(app.start())
        assertEquals(wallpaper.lastModified(), File(app.files, "wallpaper.jpg").lastModified())
    }

    /** Una pantalla con LiteDash: su carpeta, sus ajustes y sus arranques. */
    private inner class App(name: String, val install: Long = 7) {
        val files: File = tmp.newFolder(name)
        val undo = File(files, "restore-undo")
        private val stores = HashMap<String, FakePrefs>()
        fun store(name: String) = stores.getOrPut(name) { FakePrefs() }
        fun arm(zip: ByteArray) =
            assertTrue(Backup.unpack(ByteArrayInputStream(zip), File(files, "restore-pending"), appCode = 11403599) is Backup.Staged.Ready)
        fun start() = Backup.applyPending(files, { install }, ::store)
    }

    /** El respaldo que se pone en las pruebas de vuelta atrás: otro tema y otro fondo. */
    private fun otherBackup(install: Long = 0): ByteArray {
        val from = tmp.newFolder()
        File(from, "wallpaper.png").writeText("del respaldo")
        File(from, "images").mkdirs(); File(from, "images/new.png").writeText("del respaldo")
        val made = Backup.Info(Backup.FORMAT, 11403599, "1.14.35", 0, Backup.screen(), install)
        return zipOf(mapOf("settings" to mapOf("theme" to "light")), from, made)
    }

    private fun usedApp(name: String) = App(name).apply {
        store("settings").values["theme"] = "dark"
        store("host_widgets").values["ready"] = true
        File(files, "wallpaper.jpg").writeText("mio")
        File(files, "images").mkdirs(); File(files, "images/a.png").writeText("mia")
        File(files, "images/b.png").writeText("mia tambien")
    }

    private fun assertAsBefore(app: App) {
        assertEquals("dark", app.store("settings").values["theme"])
        assertEquals("mio", File(app.files, "wallpaper.jpg").readText())
        assertEquals("mia", File(app.files, "images/a.png").readText())
        assertEquals("mia tambien", File(app.files, "images/b.png").readText())
        assertFalse(File(app.files, "wallpaper.png").exists())
        assertFalse(File(app.files, "images/new.png").exists())
        assertFalse(app.undo.exists())
    }

    @Test
    fun aRestoreThatDoesNotSettleIsUndone() {
        val app = usedApp("undone")
        app.arm(otherBackup())
        assertTrue(app.start())
        assertEquals("light", app.store("settings").values["theme"])
        assertFalse(File(app.files, "wallpaper.jpg").exists())
        // De otra instalación: los widgets de otras apps pasan a «toca para ponerlo»…
        assertFalse("ready" in app.store("host_widgets").values)
        assertFalse(app.start())
        assertAsBefore(app)
        // …y al deshacerlo, los de aquí vuelven a valer.
        assertEquals(true, app.store("host_widgets").values["ready"])
        assertFalse(app.start())
        assertAsBefore(app)
    }

    @Test
    fun aRestoreThatSettledStays() {
        val app = usedApp("settled")
        app.arm(otherBackup(install = 7))
        assertTrue(app.start())
        Backup.settled(app.files)
        assertFalse(app.start())
        assertEquals("light", app.store("settings").values["theme"])
        assertEquals("del respaldo", File(app.files, "wallpaper.png").readText())
        // De esta misma instalación: los widgets de otras apps siguen valiendo.
        assertEquals(true, app.store("host_widgets").values["ready"])
        assertEquals(setOf("wallpaper.png", "images"), app.files.list()!!.toSet())
    }

    @Test
    fun anUndoCutHalfwayKeepsWhatAlreadyCameBack() {
        val app = usedApp("cut-undo")
        app.arm(otherBackup())
        assertTrue(app.start())
        // Un archivo que no se deja regresar (en su lugar hay una carpeta con algo): los demás vuelven y él espera.
        val blocked = File(app.files, "images/b.png/x").apply { parentFile!!.mkdirs(); writeText("estorba") }
        assertFalse(app.start())
        assertEquals("mio", File(app.files, "wallpaper.jpg").readText())
        assertTrue(app.undo.exists())
        // El siguiente arranque no borra lo ya regresado ni pisa lo que el usuario cambió mientras tanto.
        app.store("settings").values["theme"] = "sun"
        blocked.parentFile!!.deleteRecursively()
        assertFalse(app.start())
        assertEquals("sun", app.store("settings").values["theme"])
        app.store("settings").values["theme"] = "dark"
        assertAsBefore(app)
    }

    @Test
    fun anUndoThatNeverWorksStopsTrying() {
        val app = usedApp("stuck")
        app.arm(otherBackup())
        assertTrue(app.start())
        File(app.files, "images/b.png/x").apply { parentFile!!.mkdirs(); writeText("estorba") }
        repeat(3) { assertTrue(app.undo.exists()); assertFalse(app.start()) }
        assertFalse(app.undo.exists())
        assertEquals("mio", File(app.files, "wallpaper.jpg").readText())
    }

    /** Un respaldo con todo lo que se pone: ajustes de dos almacenes, un fondo, imágenes y un diseño. */
    private fun fullBackup(): ByteArray {
        val from = tmp.newFolder()
        File(from, "wallpaper.png").writeText("del respaldo")
        for (path in listOf("images/a.png", "images/new.png", "designs/d.img")) File(from, path).apply { parentFile!!.mkdirs(); writeText("del respaldo") }
        val made = Backup.Info(Backup.FORMAT, 11403599, "1.14.35", 0, Backup.screen(), 0)
        return zipOf(mapOf("settings" to mapOf("theme" to "light", PrefKeys.BRIGHTNESS_ORIGINAL to "1,90"), "dashboard" to mapOf("pages" to 9)), from, made)
    }

    private fun assertNothingLeft(app: App) {
        assertAsBefore(app)
        assertEquals(true, app.store("host_widgets").values["ready"])
        assertEquals(emptyMap<String, Any?>(), app.store("dashboard").values)
        assertFalse(PrefKeys.BRIGHTNESS_ORIGINAL in app.store("settings").values)
        for (gone in listOf("restore-pending", "restore-undo.tmp", "designs/d.img")) assertFalse(gone, File(app.files, gone).exists())
    }

    @Test
    fun audit01A2_aRestoreThatCannotWriteAFileGoesBackAtOnce() {
        val app = usedApp("no-space")
        app.arm(fullBackup())
        // Aquí no se puede escribir (como sin espacio): el respaldo se queda a la mitad.
        val designs = File(app.files, "designs").apply { mkdirs(); setWritable(false) }
        assertFalse(app.start())
        designs.setWritable(true)
        assertNothingLeft(app)
        // Y los siguientes arranques no tocan nada.
        assertFalse(app.start())
        assertNothingLeft(app)
    }

    @Test
    fun audit01A2_aRestoreThatCannotSaveTheSettingsGoesBackAtOnce() {
        // Falla al guardar cada uno de los almacenes, también la marca de los widgets.
        for (store in listOf("settings", "dashboard", "host_widgets")) {
            val app = usedApp("commit-$store")
            app.arm(fullBackup())
            app.store(store).failedCommits = 1
            assertFalse(store, app.start())
            assertNothingLeft(app)
        }
    }

    @Test
    fun audit01A2_whatCannotGoBackYetIsKeptForTheNextStart() {
        val app = usedApp("still-full")
        app.arm(fullBackup())
        // Sin espacio ni para regresar los ajustes: su copia se queda y el siguiente arranque termina.
        app.store("settings").failedCommits = 2
        assertFalse(app.start())
        assertTrue(app.undo.isDirectory)
        assertEquals("mio", File(app.files, "wallpaper.jpg").readText())
        assertTrue(Backup.undoneLine(app.files)!!.endsWith("; faltó regresar algo"))
        app.store("settings").values["theme"] = "light"
        assertFalse(app.start())
        assertNothingLeft(app)
        val line = Backup.undoneLine(app.files)!!
        assertTrue(line, "no se pudo poner" in line && "faltó" !in line)
    }

    @Test
    fun audit01A2_aBackupThatCannotBeReadChangesNothing() {
        val app = usedApp("unreadable")
        app.arm(fullBackup())
        File(app.files, "restore-pending/prefs/dashboard.json").writeText("{")
        assertFalse(app.start())
        assertNothingLeft(app)
    }

    @Test
    fun audit01A6_theBeepAndTheVolumeKeysStayOnTheirScreen() {
        val learned = mapOf(PrefKeys.SPEED_BEEP_PATH to "alarm", PrefKeys.SPEED_BEEP_MARGIN to 300, PrefKeys.VOLUME_KEYS to 2)
        val backup = learned + mapOf(PrefKeys.WHEEL_KEYS to "next=87", "theme" to "dark")
        fun after(now: Map<String, *>, sameScreen: Boolean) = Backup.merged(backup, now, Backup.kept("settings", now, sameScreen, sameInstall = false))
        // En la misma pantalla vuelve todo; en otra, los botones del volante sí y lo aprendido no.
        assertEquals(backup, after(emptyMap<String, Any>(), sameScreen = true))
        assertEquals(mapOf(PrefKeys.WHEEL_KEYS to "next=87", "theme" to "dark"), after(emptyMap<String, Any>(), sameScreen = false))
        val here = mapOf(PrefKeys.SPEED_BEEP_PATH to "music", PrefKeys.SPEED_BEEP_MARGIN to 0, PrefKeys.VOLUME_KEYS to 1)
        assertEquals(here + mapOf(PrefKeys.WHEEL_KEYS to "next=87", "theme" to "dark"), after(here, sameScreen = false))
    }

    @Test
    fun theSeenNewsStaysOnThisInstall() {
        fun after(backup: Map<String, Any>, now: Map<String, *>) =
            Backup.merged(backup, now, Backup.kept("settings", now, sameScreen = true, sameInstall = true))[PrefKeys.WHATS_NEW_SEEN]
        // Un respaldo de antes de verla no la regresa, y uno que la traiga no la esconde donde no se ha visto.
        assertEquals(1, after(mapOf("theme" to "dark"), mapOf(PrefKeys.WHATS_NEW_SEEN to 1)))
        assertEquals(null, after(mapOf(PrefKeys.WHATS_NEW_SEEN to 1), mapOf("theme" to "dark")))
    }

    @Test
    fun audit01A9_theReportSaysTheRestoreWasUndoneAndWhen() {
        val app = usedApp("told")
        assertEquals(null, Backup.undoneLine(app.files))
        app.arm(otherBackup())
        assertTrue(app.start())
        assertEquals(null, Backup.undoneLine(app.files))
        assertFalse(app.start())
        val line = Backup.undoneLine(app.files)!!
        assertTrue(line, Regex("""Respaldo: se deshizo el \d{4}-\d\d-\d\d \d\d:\d\d \(LiteDash no duró 10 s abierta\)""").matches(line))
        // Uno que sí se quedó: ya no se dice.
        app.arm(otherBackup())
        assertTrue(app.start())
        Backup.settled(app.files)
        assertEquals(null, Backup.undoneLine(app.files))
    }

    @Test
    fun audit05A7_onAndroid11TheNoteDoesNotAskForAUsbCopy() {
        assertEquals(R.string.backup_local_note, localNote(29))
        assertEquals(R.string.backup_local_note_closed, localNote(30))
    }

    @Test
    fun theUsersOwnBrightnessSurvivesARestore() {
        val original = PrefKeys.BRIGHTNESS_ORIGINAL
        fun after(now: Map<String, String>, backup: Map<String, Any>, sameInstall: Boolean) =
            Backup.merged(backup, now, Backup.kept("settings", now, sameScreen = true, sameInstall = sameInstall))[original]
        // LiteDash tiene la pantalla en su brillo de noche: sin este valor ya no podría regresarle el suyo.
        assertEquals("0,180", after(mapOf(original to "0,180"), emptyMap(), sameInstall = true))
        assertEquals("0,180", after(mapOf(original to "0,180"), mapOf(original to "1,90"), sameInstall = false))
        // LiteDash no lo está cambiando: uno viejo del respaldo no vale.
        assertEquals(null, after(emptyMap(), mapOf(original to "1,90"), sameInstall = true))
        // Recién reinstalada: el del respaldo es el único que recuerda el del usuario.
        assertEquals("1,90", after(emptyMap(), mapOf(original to "1,90"), sameInstall = false))
        // Al deshacer un respaldo, el que se guardó mientras estuvo puesto.
        val app = usedApp("brightness")
        app.arm(otherBackup())
        assertTrue(app.start())
        app.store("settings").values[original] = "0,180"
        assertFalse(app.start())
        assertEquals("0,180", app.store("settings").values[original])
    }

    @Test
    fun aReadErrorIsNotABadBackup() {
        val broken = object : InputStream() {
            private val zip = ByteArrayInputStream(otherBackup())
            private var left = 60
            override fun read(): Int = if (left-- > 0) zip.read() else throw IOException("EIO")
        }
        val error = runCatching { Backup.unpack(broken, tmp.newFolder("eio"), appCode = 11403599) }.exceptionOrNull()!!
        assertEquals(Backup.Staged.Unreadable, Backup.failure(error))
        assertEquals(Backup.Staged.Unreadable, Backup.failure(SecurityException()))
        // Cortado o roto sí es del archivo.
        assertEquals(Backup.Staged.NotValid, Backup.failure(EOFException()))
        assertEquals(Backup.Staged.NotValid, Backup.failure(ZipException()))
        assertEquals(Backup.Staged.NotValid, Backup.failure(org.json.JSONException("x")))
        val cut = otherBackup().copyOf(120)
        val whole = runCatching { Backup.unpack(ByteArrayInputStream(cut), tmp.newFolder("short"), appCode = 11403599) }.getOrElse(Backup::failure)
        assertEquals(Backup.Staged.NotValid, whole)
    }

    @Test
    fun aBackupTooBigToRestoreFailsWhenSaving() {
        val files = tmp.newFolder("big")
        File(files, "images").mkdirs()
        repeat(3) { File(files, "images/$it.png").writeText("x".repeat(100)) }
        val prefs = mapOf("settings" to mapOf("theme" to "dark"))
        fun saves(entries: Int = 99, file: Long = 999, total: Long = 999, json: Long = 999) =
            runCatching { Backup.writeZip(ByteArrayOutputStream(), info, prefs, files, Backup.Limits(entries, file, total, json)) }.isSuccess
        assertTrue(saves())
        assertTrue(saves(entries = 6))
        assertFalse(saves(entries = 5))
        assertFalse(saves(file = 99))
        assertFalse(saves(total = 300))
        assertFalse(saves(json = 10))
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

/** Ajustes en memoria, con lo que usa el respaldo. */
internal class FakePrefs : SharedPreferences {
    val values = HashMap<String, Any?>()
    /** Cuántos de los siguientes `commit()` no llegan al disco (en memoria sí cambian, como en Android). */
    var failedCommits = 0
    override fun getAll(): Map<String, *> = HashMap(values)
    override fun getBoolean(key: String, defValue: Boolean) = values[key] as? Boolean ?: defValue
    override fun getString(key: String, defValue: String?) = values[key] as? String ?: defValue
    override fun getStringSet(key: String, defValues: Set<String>?) = throw UnsupportedOperationException()
    override fun getInt(key: String, defValue: Int) = values[key] as? Int ?: defValue
    override fun getLong(key: String, defValue: Long) = values[key] as? Long ?: defValue
    override fun getFloat(key: String, defValue: Float) = values[key] as? Float ?: defValue
    override fun contains(key: String) = key in values
    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        private val changes = ArrayList<() -> Unit>()
        private var clear = false
        private fun set(key: String, value: Any?) = apply { changes += { values[key] = value } }
        override fun putString(key: String, value: String?) = set(key, value)
        override fun putStringSet(key: String, values: Set<String>?) = set(key, values)
        override fun putInt(key: String, value: Int) = set(key, value)
        override fun putLong(key: String, value: Long) = set(key, value)
        override fun putFloat(key: String, value: Float) = set(key, value)
        override fun putBoolean(key: String, value: Boolean) = set(key, value)
        override fun remove(key: String) = apply { changes += { values.remove(key) } }
        override fun clear() = apply { clear = true }
        override fun commit(): Boolean {
            if (clear) values.clear()
            changes.forEach { it() }
            return failedCommits-- <= 0
        }
        override fun apply() { commit() }
    }
}
