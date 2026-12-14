package com.irvingguerra.litedash

import org.junit.Assert.assertEquals
import org.junit.Test

/** D#117: puertas de la caja CAN HCN (`persist.vendor.cem.cardoor1..5`, 1 = cerrada, 2 = abierta). */
class CarDoorsTest {
    private fun values(vararg v: String?) = Door.entries.zip(v.toList()).toMap()

    @Test
    fun d117_report386CEA_driverAndTrunkOpen() {
        assertEquals(setOf(Door.FRONT_LEFT, Door.TRUNK), CarDoors.open(values("2", "1", "1", "1", "2"), swapFront = false))
    }

    @Test
    fun d117_report6E80D8_allClosed() {
        assertEquals(emptySet<Door>(), CarDoors.open(values("1", "1", "1", "1", "1"), swapFront = false))
    }

    @Test
    fun d117_report28CA22_rightHandDriveSwapsOnlyTheFrontDoors() {
        assertEquals(setOf(Door.FRONT_LEFT), CarDoors.open(values("1", "2", "1", "1", "1"), swapFront = true))
        assertEquals(setOf(Door.REAR_RIGHT), CarDoors.open(values("1", "1", "1", "2", "1"), swapFront = true))
    }

    @Test
    fun unreadableOrUnknownValuesAreNotOpen() {
        assertEquals(emptySet<Door>(), CarDoors.open(values(null, "0", "", "3", null), swapFront = false))
    }
}
