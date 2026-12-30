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

    /** Un aviso de apagado nunca debe abrir LiteDash ni dar play (el de las HCN pasa por [HcnAccOn]). */
    @Test
    fun offSignalsNeverOpen() = assertEquals(setOf(HCN_ACC), ACC_OFF_ACTIONS intersect BootLaunch.ACTIONS)

    @Test
    fun offSignalsWithOneMeaningCountAlone() {
        assertEquals(true, accTurnedOff("com.fyt.boot.ACCOFF", null))
        assertEquals(true, accTurnedOff("com.qf.action.ACC_OFF", null))
        assertNull(accTurnedOff("com.fyt.boot.ACCON", null))
        assertNull(accTurnedOff(null, null))
    }

    @Test
    fun hcnOffOnlyWithItsBoolean() {
        assertEquals(true, accTurnedOff(HCN_ACC, false))
        assertEquals(false, accTurnedOff(HCN_ACC, true))
        for (value in listOf(null, 0, 1, "false")) assertNull(accTurnedOff(HCN_ACC, value))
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
