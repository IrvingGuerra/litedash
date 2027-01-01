package com.irvingguerra.litedash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Avisos de encendido y apagado por marca (docs/REVISION_2026-12-29.md §3.5; sin confirmar en una pantalla nuestra). */
class AccSignalsTest {
    @Test
    fun theNewOnSignalsOpenLikeTheOthers() {
        for (action in listOf("com.unisound.intent.action.ACC_ON", "xy.android.acc.on", "android.intent.action.ACTION_MT_COMMAND_SLEEP_OUT", HCN_ACC)) {
            assertTrue(action, action in BootLaunch.ACTIONS)
        }
    }

    /** Un aviso de apagado nunca debe abrir LiteDash ni dar play (el de las HCN pasa por [HcnAccOn]; el de las NWD, por su número). */
    @Test
    fun offSignalsNeverOpen() {
        assertEquals(setOf(HCN_ACC, BootLaunch.NWD_MCU_STATE), ACC_OFF_ACTIONS intersect BootLaunch.ACTIONS)
        assertFalse(BootLaunch.nwdAccOn(3.toByte()))
    }

    @Test
    fun offSignalsWithOneMeaningCountAlone() {
        assertEquals(true, accTurnedOff("com.fyt.boot.ACCOFF", null))
        assertEquals(true, accTurnedOff("com.qf.action.ACC_OFF", null))
        for (action in listOf(
            "com.glsx.boot.ACCOFF", "com.cayboy.action.ACC_OFF", "com.carboy.action.ACC_OFF",
            "com.unisound.intent.action.ACC_OFF", "xy.android.acc.off",
        )) assertEquals(action, true, accTurnedOff(action, null))
        assertNull(accTurnedOff("com.fyt.boot.ACCON", null))
        assertNull(accTurnedOff(null, null))
    }

    @Test
    fun hcnOffOnlyWithItsBoolean() {
        assertEquals(true, accTurnedOff(HCN_ACC, false))
        assertEquals(false, accTurnedOff(HCN_ACC, true))
        for (value in listOf(null, 0, 1, "false")) assertNull(accTurnedOff(HCN_ACC, value))
    }

    /** NWD: la misma acción avisa prendido (1), apagado (3) y otros estados. */
    @Test
    fun nwdOffOnlyWithThree() {
        assertEquals(true, accTurnedOff(BootLaunch.NWD_MCU_STATE, 3.toByte()))
        assertEquals(true, accTurnedOff(BootLaunch.NWD_MCU_STATE, 3))
        for (value in listOf(0, 1.toByte(), 2)) assertEquals(false, accTurnedOff(BootLaunch.NWD_MCU_STATE, value))
        for (value in listOf(null, "3")) assertNull(accTurnedOff(BootLaunch.NWD_MCU_STATE, value))
    }

    @Test
    fun microntekOffOnlyWhenItSaysSo() {
        assertEquals(true, accTurnedOff(MTC_BOOTCHECK, "poweroff"))
        assertEquals(false, accTurnedOff(MTC_BOOTCHECK, "poweron"))
        assertNull(accTurnedOff(MTC_BOOTCHECK, null))
    }

    @Test
    fun hcnOnOnlyWhenItComesFromOff() {
        val hcn = HcnAccOn()
        assertFalse(hcn.turnedOn(true))
        assertFalse(hcn.turnedOn(false))
        assertFalse(hcn.turnedOn(0))
        assertTrue(hcn.turnedOn(true))
        // Repetido con el auto andando: no se pone encima de otra app.
        assertFalse(hcn.turnedOn(true))
        assertFalse(hcn.turnedOn(null))
    }

    @Test
    fun theReportShowsWhatHcnSent() {
        assertEquals("AccStatus=true (Boolean)", hcnAccLabel(true))
        assertEquals("AccStatus=1 (Integer)", hcnAccLabel(1))
        assertEquals("AccStatus=no viene", hcnAccLabel(null))
    }
}
