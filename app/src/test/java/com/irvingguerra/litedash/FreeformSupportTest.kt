package com.irvingguerra.litedash

import org.junit.Assert.assertEquals
import org.junit.Test

class FreeformSupportTest {
    @Test
    fun beforeAndroid9ItIsOldWhateverTheScreenSays() {
        assertEquals(FreeformSupport.OLD, FreeformSupport.state(27, feature = true, setting = 1))
        assertEquals(FreeformSupport.OLD, FreeformSupport.state(23, feature = false, setting = null))
    }

    @Test
    fun theFeatureWinsOverTheDeveloperSetting() {
        assertEquals(FreeformSupport.FEATURE_ON, FreeformSupport.state(28, feature = true, setting = 0))
        assertEquals(FreeformSupport.FEATURE_ON, FreeformSupport.state(35, feature = true, setting = null))
    }

    @Test
    fun withoutTheFeatureTheSettingDecides() {
        assertEquals(FreeformSupport.SETTING_ON, FreeformSupport.state(29, feature = false, setting = 1))
        assertEquals(FreeformSupport.OFF, FreeformSupport.state(29, feature = false, setting = 0))
    }

    @Test
    fun aSettingAndroidDidNotLetUsReadIsUnknownNotOff() {
        assertEquals(FreeformSupport.UNKNOWN, FreeformSupport.state(33, feature = false, setting = null))
    }
}
