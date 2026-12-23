package com.irvingguerra.litedash

import org.junit.Assert.assertEquals
import org.junit.Test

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
