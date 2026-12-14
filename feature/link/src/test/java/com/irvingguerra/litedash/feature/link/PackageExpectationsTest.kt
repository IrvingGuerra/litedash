package com.irvingguerra.litedash.feature.link

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/**
 * Lo que la pantalla espera del celular (§5f y §5k). Auditoría 1.10.2 (bloques 06-A2 y 13-A6): al conectar con un auto y
 * una foto de fondo pendientes, la espera de uno borraba la del otro y la foto se perdía con `wall ok:false`.
 */
class PackageExpectationsTest {
    @Test
    fun theCarAndTheWallpaperAreAwaitedApart() {
        val e = PackageExpectations()
        e.expect("w1", PhoneLink.KIND_WALL, 300)
        e.expect("toyota/corolla", "car", 2_000)
        assertEquals(300L, e.of("w1", PhoneLink.KIND_WALL)?.bytes)
        assertEquals(2_000L, e.of("toyota/corolla", "car")?.bytes)
        // Dejar de esperar el auto no toca la foto, y al revés.
        e.forget("car")
        assertNull(e.of("toyota/corolla", "car"))
        assertEquals(300L, e.of("w1", PhoneLink.KIND_WALL)?.bytes)
    }

    @Test
    fun onlyTheIdAndKindThatWereAskedFor() {
        val e = PackageExpectations()
        e.expect("w1", PhoneLink.KIND_WALL, 300)
        assertNull(e.of("w2", PhoneLink.KIND_WALL))
        assertNull(e.of("w1", "car"))
        // Otra foto del mismo tipo reemplaza a la anterior.
        e.expect("w2", PhoneLink.KIND_WALL, 10)
        assertNull(e.of("w1", PhoneLink.KIND_WALL))
        assertEquals(10L, e.of("w2", PhoneLink.KIND_WALL)?.bytes)
    }

    @Test
    fun forgettingTheFirstWallpaperKeepsTheSecond() {
        // La foto w1 terminó (o se rechazó) en el hilo principal cuando el enlace ya esperaba w2: olvidar w1 no toca w2.
        val e = PackageExpectations()
        e.expect("w1", PhoneLink.KIND_WALL, 300)
        e.expect("w2", PhoneLink.KIND_WALL, 10)
        e.forget(PhoneLink.KIND_WALL, "w1")
        assertEquals(10L, e.of("w2", PhoneLink.KIND_WALL)?.bytes)
        // La suya sí se olvida.
        e.forget(PhoneLink.KIND_WALL, "w2")
        assertNull(e.of("w2", PhoneLink.KIND_WALL))
    }

    // Connect manda la foto y el paquete del auto por hilos distintos: sus partes se pueden mezclar. PhoneLink elige el
    // orden de cada parte por su tipo ([ofKind]); aquí se elige igual, así que ninguno echa a perder al otro.
    @Test
    fun interleavedCarAndWallpaperPartsBothArrive() {
        val car = PackageParts()
        val wall = PackageParts()
        fun take(id: String, kind: String, n: Int, of: Int) = ofKind(kind, car, wall).take(id, kind, n, of, 10)
        assertEquals(PackageParts.Step.FIRST, take("toyota/corolla", "car", 0, 3))
        assertEquals(PackageParts.Step.FIRST, take("w1", PhoneLink.KIND_WALL, 0, 2))
        assertEquals(PackageParts.Step.MORE, take("toyota/corolla", "car", 1, 3))
        assertEquals(PackageParts.Step.LAST, take("w1", PhoneLink.KIND_WALL, 1, 2))
        assertEquals(PackageParts.Step.LAST, take("toyota/corolla", "car", 2, 3))
    }

    @Test
    fun theFinishSharesTheCarOrder() {
        // Solo la foto va aparte: el auto y su acabado («finish») llegan uno tras otro por el mismo orden.
        val car = PackageParts()
        val wall = PackageParts()
        assertSame(car, ofKind("car", car, wall))
        assertSame(car, ofKind("finish", car, wall))
        assertSame(wall, ofKind(PhoneLink.KIND_WALL, car, wall))
    }
}
