package com.irvingguerra.litedash

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** El respaldo automático de Android: lo que se vuelve a bajar no viaja (pasado su cupo no respalda nada). */
class BackupRulesTest {
    @Test
    fun audit16A14_downloadedCarFilesStayOutOfAndroidsBackup() {
        for (path in listOf("cars/", "pro-car/")) {
            assertEquals(path, 1, excluded("backup_rules.xml", path))
            // En la nube y al pasar a otro equipo.
            assertEquals(path, 2, excluded("data_extraction_rules.xml", path))
        }
        // Dónde quedó el auto no sale de la pantalla.
        assertEquals(1, excluded("backup_rules.xml", "spot.xml", "sharedpref"))
        assertEquals(2, excluded("data_extraction_rules.xml", "spot.xml", "sharedpref"))
        assertFalse("spot" in Backup.STORES)
        // Ni a dónde ibas.
        assertEquals(1, excluded("backup_rules.xml", "route.xml", "sharedpref"))
        assertEquals(2, excluded("data_extraction_rules.xml", "route.xml", "sharedpref"))
        assertFalse("route" in Backup.STORES)
    }

    /** «Ya se vieron prendidos» es del cable de esta pantalla: en otra sin cable sería de día toda la noche. */
    @Test
    fun audit02B4_whatIsKnownOfTheLightsCableStaysInThisScreen() {
        assertEquals(1, excluded("backup_rules.xml", "car_bus.xml", "sharedpref"))
        assertEquals(2, excluded("data_extraction_rules.xml", "car_bus.xml", "sharedpref"))
        assertFalse("car_bus" in Backup.STORES)
    }

    private fun excluded(file: String, path: String, domain: String = "file"): Int {
        val xml = listOf("src/main/res/xml/$file", "app/src/main/res/xml/$file").map(::File).first { it.isFile }.readText()
        return Regex("""<exclude domain="$domain" path="$path" />""").findAll(xml).count()
    }
}
