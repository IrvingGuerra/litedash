package com.irvingguerra.litedash.feature.tpms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Reporte 3A24D4: el receptor USB «a veces no conecta y hay que hacerlo manual»; ahora se vuelve a intentar solo. */
class UsbRetryTest {
    private val ch340 = 0x1A86 to 0x7523
    private val receiver = UsbCable("/dev/bus/usb/001/004", 0x1A86, 0x7523)

    @Test
    fun report3A24D4_lostReceiverIsReopenedAlone() {
        val retry = UsbRetry()
        retry.lost(heldMs = 3_600_000)
        assertEquals(2_000L, retry.next())
        // Con el mismo nombre, o con otro si Android lo volvió a numerar.
        assertTrue(canReopenAlone(receiver, receiver, obdIds = null, permitted = true))
        assertTrue(canReopenAlone(receiver.copy(name = "/dev/bus/usb/001/005"), receiver, obdIds = null, permitted = true))
        retry.opening()

        // Tras recuperarse, el reporte todavía dice que se abrió solo y qué había fallado.
        assertEquals("intentos solos=1 (turno 1/4)", describeRetries(retry))
        assertEquals("usb lost: IOException: x (hace 90 s)", TpmsFailure("usb lost: IOException: x", 10_000).describe(100_000))

        // Quedó bien un buen rato y se volvió a caer: empieza de nuevo.
        retry.lost(heldMs = 60_000)
        assertEquals(2_000L, retry.next())
    }

    @Test
    fun report3A24D4_retriesStopAfterFour() {
        val retry = UsbRetry()
        assertEquals(listOf(2_000L, 5_000L, 15_000L, 60_000L), List(4) { retry.next() })
        assertNull(retry.next())
        // Un cable flojo que abre y se cae enseguida no gana más intentos.
        retry.lost(heldMs = 800)
        assertNull(retry.next())
        // Enchufarlo o tocar «Reintentar», sí.
        retry.reset()
        assertEquals(2_000L, retry.next())
    }

    @Test
    fun report3A24D4_noRetryWithoutPermission() {
        assertFalse(canReopenAlone(receiver, receiver, obdIds = null, permitted = false))
    }

    @Test
    fun report3A24D4_retryNeverTakesTheObdCable() {
        val other = UsbCable("/dev/bus/usb/001/007", 0x1A86, 0x7523)
        // Mismo chip que el cable del OBD y con otro nombre: podría ser el suyo.
        assertFalse(canReopenAlone(other, receiver, obdIds = ch340, permitted = true))
        assertTrue(canReopenAlone(receiver, receiver, obdIds = ch340, permitted = true))
        // Otro modelo que el receptor que se cayó.
        assertFalse(canReopenAlone(UsbCable("/dev/bus/usb/001/004", 0x0403, 0x6001), receiver, obdIds = null, permitted = true))
    }

    @Test
    fun report3A24D4_unansweredPermissionDoesNotBlock() {
        val permission = PendingPermission()
        var cancelled = 0
        permission.ask(receiver.name) { cancelled++ }
        assertTrue(permission.waiting)

        // Otro cable no tiene que ver.
        assertFalse(permission.detached("/dev/bus/usb/001/009"))
        assertTrue(permission.waiting)

        assertTrue(permission.detached(receiver.name))
        assertFalse(permission.waiting)
        assertEquals(1, cancelled)

        // Android cierra el diálogo al desenchufar y contesta «no»: eso no es la persona negándolo.
        assertFalse(permissionDenied(granted = false, stillPlugged = false))
        assertTrue(permissionDenied(granted = false, stillPlugged = true))
        assertFalse(permissionDenied(granted = true, stillPlugged = true))
    }
}
