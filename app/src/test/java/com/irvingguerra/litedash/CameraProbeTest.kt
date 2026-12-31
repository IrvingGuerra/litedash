package com.irvingguerra.litedash

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.concurrent.CountDownLatch

class CameraProbeTest {
    private val dvr = listOf("dvr", "dashcam")
    private val around = listOf("avm", "360")

    @Test
    fun theSummarySaysWhatAndroidDidNotLetRead() {
        assertEquals("c2=2,usb=0", CameraProbe.code(2, 0))
        assertEquals("c2=?,usb=1", CameraProbe.code(null, 1))
    }

    @Test
    fun picksTheFactoryAppByItsTechnicalName() {
        val system = setOf("com.hcn.autoradio", "com.syu.dvr", "com.car.avm", "com.android.settings")
        assertEquals("com.syu.dvr", CameraProbe.pick(system, dvr))
        assertEquals("com.car.avm", CameraProbe.pick(system, around))
        assertEquals(CameraProbe.NONE, CameraProbe.pick(setOf("com.android.settings"), dvr))
    }

    /** ACEA7B: la DVR USB del Lancer no salía en el reporte (no es de video estándar); ahora cada aparato se describe. */
    @Test
    fun reportACEA7B_everyUsbDeviceIsDescribed() {
        val faces = listOf(
            CameraProbe.UsbFace(255, 0, 0, listOf(CameraProbe.UsbEnd(2, true, 512), CameraProbe.UsbEnd(2, false, 512))),
            CameraProbe.UsbFace(8, 6, 80, emptyList()),
        )
        assertEquals("1b3f:2002 «GP DVR» clase 0: 255/0/0 [bulk‑e 512, bulk‑s 512]; 8/6/80", CameraProbe.usbLine(0x1b3f, 0x2002, "GP DVR", 0, faces))
        assertEquals("0001:0002 «» clase 9: sin interfaces", CameraProbe.usbLine(1, 2, "", 9, emptyList()))
    }

    @Test
    fun reportACEA7B_theDvrAppTheOwnerInstalledIsNamed() {
        assertEquals(true, CameraProbe.looksLikeDvr("com.rsk.app", "HD DVR"))
        assertEquals(true, CameraProbe.looksLikeDvr("com.x.cardvr", "Recorder"))
        assertEquals(false, CameraProbe.looksLikeDvr("com.waze", "Waze"))
    }

    /** El reporte no culpa al sistema cuando solo había otra lectura en curso. */
    @Test
    fun saysWhyThereIsNoAnswer() {
        val release = CountDownLatch(1)
        try {
            assertEquals("el sistema no contestó en 0 s", CameraProbe.within(50) { release.await(); 1 }.problem)
            assertEquals("sin leer, hay otra lectura en curso", CameraProbe.within { 2 }.problem)
        } finally {
            release.countDown()
        }
        // La colgada ya terminó: se puede volver a leer.
        val until = System.nanoTime() + 5_000_000_000
        while (CameraProbe.within { 3 }.value != 3 && System.nanoTime() < until) Thread.sleep(5)
        assertEquals(4, CameraProbe.within { 4 }.value)
    }

    /** El prefijo del paquete no cuenta y un antivirus «360» no es una vista 360. */
    @Test
    fun aPrefixOrAnAntivirusIsNotACamera() {
        assertEquals(CameraProbe.NONE, CameraProbe.pick(setOf("avm.settings", "com.qihoo360.mobilesafe"), around))
        assertEquals(listOf("com.android.camera2", "com.car.avm"), CameraProbe.candidates(setOf("com.car.avm", "com.android.camera2", "com.hcn.autoradio")))
    }

    /** La palabra cuenta al principio o al final de una parte del nombre, no en medio de otra palabra. */
    @Test
    fun aWordInsideAnotherWordIsNotACamera() {
        val others = setOf("com.syu.navmanager", "com.navinfo.map", "com.dts.surroundsound", "com.android.batterysaving")
        assertEquals(CameraProbe.NONE, CameraProbe.pick(others, around))
        assertEquals(emptyList<String>(), CameraProbe.candidates(others))
        assertEquals("com.ts.cardvr", CameraProbe.pick(setOf("com.ts.cardvr"), dvr))
        assertEquals("com.xy.avm_view", CameraProbe.pick(setOf("com.xy.avm_view"), around))
    }
}
