package com.irvingguerra.litedash.feature.obd

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TorqueListTest {
    private val head = "Name,ShortName,ModeAndPID,Equation,Min Value,Max Value,Units,Header"

    private fun ready(text: String) = parseTorqueList(text.toByteArray()) as TorqueList.Ready

    @Test fun readsAPlainList() {
        val list = ready("$head\nGear oil,Gear,22F40D,A-40,0,150,°C,7E0\nLoad,Load,0104,A*100/255,0,100,%,\n")
        assertEquals(listOf(OwnPid("Gear oil", "22F40D", "A-40", "°C"), OwnPid("Load", "0104", "A*100/255", "%")), list.usable)
        assertEquals(0, list.skipped)
    }

    @Test fun quotesBomCaseOrderAndWindowsLineEndings() {
        val list = ready("\uFEFF\"HEADER\",units,EQUATION,modeandpid,name\r\n\r\n7df,\"bar, abs\",\"(A*256+B)/100\",\"22 12 34\",\"Turbo \"\"K\"\"\"\r\n")
        assertEquals(listOf(OwnPid("Turbo \"K\"", "22 12 34", "(A*256+B)/100", "bar, abs")), list.usable)
    }

    @Test fun onlyReadsForTheEngineGetIn() {
        val rows = listOf(
            "Clear,C,04,A,0,1,,", "Write,W,2E0101,A,0,1,,7E0", "Session,S,1003,A,0,1,,", // No son lecturas.
            "Gearbox,G,221940,A,0,1,,7E1", "Body,B,2240B1,A,0,1,,18DAC7F1", // Otro módulo.
            "Odd,O,221941,LOOKUP(A),0,1,,7E0", "Empty,E,221942,,0,1,,", // Fórmulas que no se entienden.
            ",,221943,A,0,1,,", "Cut,K,221944,A", "\"Open,O,221945,A,0,1,,7E0", // Sin nombre o cortados.
            "Good,G,221946,A,0,1,,7E0",
        )
        val list = ready(head + "\n" + rows.joinToString("\n"))
        assertEquals(listOf("Good"), list.usable.map { it.name })
        assertEquals(10, list.skipped)
        assertTrue(list.usable.all { ownReady(it) != null })
    }

    @Test fun repeatedNamesAreTellable() {
        val list = ready("$head\nTurbo,T,221234,A,,,bar,\nTurbo,T,221235,A,,,bar,\nTurbo,T,221234,A,,,bar,\n,Short,221236,A,,,,")
        assertEquals(listOf("Turbo", "Turbo 2", "Short"), list.usable.map { it.name })
        val long = "x".repeat(60)
        val cut = ready("$head\n$long,T,221234,A,,,,\n$long,T,221235,A,,,,").usable
        assertEquals(listOf("x".repeat(40), "x".repeat(38) + " 2"), cut.map { it.name })
    }

    @Test fun windowsEncodingIsRead() {
        assertEquals("°C", (parseTorqueList("$head\nOil,O,015C,A-40,,,°C,".toByteArray(Charsets.ISO_8859_1)) as TorqueList.Ready).usable.single().unit)
    }

    @Test fun otherFilesAndHugeOnesAreRefused() {
        for (bad in listOf("", "\n\n", "hola", "Name,Equation\nx,A", "PK\u0003\u0004")) assertEquals(bad, TorqueList.NotAList, parseTorqueList(bad.toByteArray()))
        assertEquals(TorqueList.TooBig, parseTorqueList(ByteArray(TORQUE_BYTES_MAX + 1)))
        val row = "\nA,A,015C,A,,,,"
        assertEquals(1, ready(head + row.repeat(TORQUE_ROWS_MAX)).usable.size)
        assertEquals(TorqueList.TooBig, parseTorqueList((head + row.repeat(TORQUE_ROWS_MAX + 1)).toByteArray()))
    }

    @Test fun savingNeverReplacesASavedOne() {
        val saved = listOf(OwnPid("Turbo", "221234", "A", "bar"))
        val other = OwnPid("Turbo", "221235", "B", "psi")
        assertEquals(saved + other.copy(name = "Turbo 2"), addOwnPids(saved, listOf(other, saved[0])))
        val many = List(30) { OwnPid("P$it", "221234", "A", "") }
        assertEquals(OWN_PIDS_MAX, addOwnPids(saved, many).size)
        assertEquals(saved[0], addOwnPids(saved, many)[0])
    }
}
