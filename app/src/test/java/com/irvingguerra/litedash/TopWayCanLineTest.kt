package com.irvingguerra.litedash

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class TopWayCanLineTest {
    // El reporte CAN TopWay se lee igual aunque el sistema esté en árabe o persa.
    @Test fun latinDigitsInAnyLanguage() {
        val saved = Locale.getDefault()
        try {
            for (tag in listOf("ar-EG", "fa-IR", "en-US")) {
                Locale.setDefault(Locale.forLanguageTag(tag))
                assertEquals("0x204 1 23 [0A FF]", TopWayCanProbe.line(0x204, 1, 23, byteArrayOf(0x0A, -1)))
            }
        } finally {
            Locale.setDefault(saved)
        }
    }
}
