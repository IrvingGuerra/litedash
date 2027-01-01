package com.irvingguerra.litedash.feature.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/** Perfiles de Bluetooth: mover a perfiles no cambia la lista, su orden, sus familias ni las recetas. */
class FactoryBluetoothTest {

    /** La lista `BRAND_BLUETOOTH` tal como estaba en la 1.5.26 (paquete, familia, toca la música). */
    private val before = listOf(
        Triple("com.syu.bt", HeadUnit.FYT, true),
        Triple("com.syu.ms", HeadUnit.FYT, false),
        Triple("com.fyt.bt", HeadUnit.FYT, false),
        Triple("com.tw.bt", HeadUnit.TOPWAY, true),
        Triple("com.tw.service", HeadUnit.TOPWAY, false),
        Triple("com.ts.bt", HeadUnit.TOPWAY, false),
        Triple("com.microntek.bt", HeadUnit.MICRONTEK, true),
        // Reportes 394FA2 y D55102 (2026-12-30): las otras apps de Microntek, detrás de la suya de siempre.
        Triple("com.microntek.btmusic", HeadUnit.MICRONTEK, true),
        Triple("com.microntek.bluetooth", HeadUnit.MICRONTEK, true),
        Triple("android.microntek.mtcser", HeadUnit.MICRONTEK, false),
        Triple("com.clw.btmusic", HeadUnit.CLINKWAY, true),
        Triple("com.goodocom.gocsdk", HeadUnit.GENERIC, false),
        Triple("com.autochips.bluetooth", HeadUnit.AUTOCHIPS, true),
        Triple("com.yftech.service.bluetooth", HeadUnit.GENERIC, false),
        Triple("com.nwd.bt.music", HeadUnit.NWD, true),
        Triple("com.jancar.bluetooth", HeadUnit.JANCAR, true),
        Triple("com.reglink.apps.bluetooth", HeadUnit.REGLINK, true),
        // QF se suma en la 1.9.2, al final: ninguna marca de antes cambia de lugar.
        Triple("com.qf.bluetooth", HeadUnit.QF, true),
    )

    @Test
    fun theFlattenedProfilesAreTheOldListInTheSameOrder() {
        assertEquals(before, BRAND_BLUETOOTH.map { Triple(it.pkg, it.family, it.music) })
        assertEquals(before.map { it.first }, HeadUnit.bluetoothApps)
        assertEquals(before.filter { it.third }.map { it.first }, HeadUnit.bluetoothMusicApps)
    }

    @Test
    fun eachFamilyKeepsItsRecipes() {
        // El motor pedía headUnit.bluetoothRecipes; ahora pide el perfil de su familia: debe dar lo mismo en todas.
        for (family in HeadUnit.entries) assertEquals(family.name, family.bluetoothRecipes, FactoryBluetoothKind.forFamily(family).recipes)
    }

    @Test
    fun appsBelongToTheirProfile() {
        for (app in BRAND_BLUETOOTH) assertEquals(app.pkg, app.family, FactoryBluetoothKind.ofPackage(app.pkg)?.family)
        assertSame(AutochipsBluetooth, FactoryBluetoothKind.ofPackage("com.autochips.bluetooth"))
        assertSame(GenericBluetooth, FactoryBluetoothKind.forFamily(HeadUnit.HCN))
        assertNull(FactoryBluetoothKind.ofPackage("com.android.bluetooth"))
    }

    @Test
    fun androidAvrcpWinsThenTheLinkedAppThenTheBrandOne() {
        // Fijado antes de mover marcas (inventario P0, Q20): no cambiar sin OK de Irving.
        assertEquals("com.android.bluetooth", bluetoothAppOf("com.android.bluetooth", "com.spd.bt", "com.tw.bt"))
        assertEquals("com.spd.bt", bluetoothAppOf(null, "com.spd.bt", "com.tw.bt"))
        assertEquals("com.tw.bt", bluetoothAppOf(null, null, "com.tw.bt"))
        assertNull(bluetoothAppOf(null, null, null))
    }

    @Test
    fun recipesOfEveryFamilyAreTheOnesOfTheEnumBeforeProfiles() {
        // Fijado antes de pasar las recetas propias de TopWay y FYT del enum HeadUnit al perfil: ids y orden de la
        // 1.5.26 (van en estadísticas y en el catálogo; FactoryAudio.countedRecipe los usa).
        val base = listOf(Recipes.PLAIN, Recipes.OPEN_FACTORY)
        // NWD suma la suya en la 1.8.5 (APP_IN_OUT 15/1/0 + A2DP_UNMUTE); las demás igual.
        val own = mapOf(
            HeadUnit.TOPWAY to listOf(Recipes.TW_SOURCE8), HeadUnit.FYT to listOf(Recipes.FYT_TOGGLE),
            HeadUnit.NWD to listOf(Recipes.NWD_APP_BT),
        )
        for (family in HeadUnit.entries) assertEquals(family.name, own[family].orEmpty() + base, family.bluetoothRecipes)
        for (kind in FactoryBluetoothKind.all + GenericBluetooth) assertEquals(kind.id, own[kind.family].orEmpty() + base, kind.recipes)
    }

    @Test
    fun everyBroadcastAProfileReadsIsListenedTo() {
        // Lo que lee un perfil con sus claves debe estar en los avisos que escucha el receptor (y no repetirse entre perfiles).
        val read = FactoryBluetoothKind.withBroadcasts.flatMap { it.broadcasts }
        assertEquals(read.distinct(), read)
        for (action in read) assertEquals(action, true, action in BroadcastMeta.ACTIONS)
    }

    /** El renglón del reporte por perfil (#68 TopWay/`com.tw.bt` en Allwinner, #13 Autochips/Essgoo). */
    @Test fun reportLineFormat() {
        // TopWay en uso, con su app de música del sistema y un servicio instalado a mano; la fuente 8 no se puede ahora.
        val topway = mapOf("com.tw.bt" to true, "com.ts.bt" to false)
        assertEquals(
            listOf(
                "Perfil Bluetooth topway (en uso): familia=topway apps=com.tw.bt,com.ts.bt (instalada) (servicio) lee avisos=sí (1) " +
                    "recetas=tw.source8(no),plain,open.factory aplicada=-",
            ),
            FactoryBluetoothKind.reportLines(TopWayBluetooth, topway, setOf(Recipes.PLAIN, Recipes.OPEN_FACTORY), null),
        )
        // Autochips en uso con Goodocom al lado: el que no está en uso también sale, sin «aplicada».
        val essgoo = mapOf("com.autochips.bluetooth" to true, "com.goodocom.gocsdk" to true)
        assertEquals(
            listOf(
                "Perfil Bluetooth autochips (en uso): familia=autochips apps=com.autochips.bluetooth lee avisos=sí (2) " +
                    "recetas=plain,open.factory pide sonido al sonar el celular aplicada=plain",
                "Perfil Bluetooth goodocom: familia=generic apps=com.goodocom.gocsdk (servicio) lee avisos=no recetas=plain,open.factory",
            ),
            FactoryBluetoothKind.reportLines(AutochipsBluetooth, essgoo, setOf(Recipes.PLAIN, Recipes.OPEN_FACTORY), Recipes.PLAIN),
        )
        // Sin apps de marca: solo el genérico, sin app que abrir.
        assertEquals(
            listOf("Perfil Bluetooth generic (en uso): familia=generic apps=ninguna lee avisos=no recetas=plain,open.factory(no) aplicada=-"),
            FactoryBluetoothKind.reportLines(GenericBluetooth, emptyMap(), setOf(Recipes.PLAIN), null),
        )
    }
}
