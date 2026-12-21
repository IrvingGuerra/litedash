package com.irvingguerra.litedash.feature.car

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class SpinFrameNameTest {
    // Los archivos del giro se llaman "03" y "m03" sin importar el idioma del sistema.
    @Test fun latinDigitsInAnyLanguage() {
        val saved = Locale.getDefault()
        try {
            for (tag in listOf("ar-EG", "fa-IR", "en-US")) {
                Locale.setDefault(Locale.forLanguageTag(tag))
                assertEquals("${CarFiles.SPIN}/03", baseFrame(3))
                assertEquals("${CarFiles.SPIN}/m03", midFrame(3))
                assertEquals("${CarFiles.SPIN}/12", baseFrame(12))
            }
        } finally {
            Locale.setDefault(saved)
        }
    }
}
