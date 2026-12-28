package com.irvingguerra.litedash.feature.link

import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** El pase de la cuenta: solo vale firmado por el servidor y en su pantalla. */
class AccountPassTest {
    private val screen = "0123456789abcdef"
    private val keys = newKeys()
    private val public = Base64.encode(keys.public.encoded)

    private fun newKeys(): KeyPair =
        KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()

    private fun pass(body: String, by: KeyPair = keys): String {
        val signature = Signature.getInstance("SHA256withECDSA").apply { initSign(by.private); update(body.toByteArray()) }.sign()
        return Base64.url(body.toByteArray()) + "." + Base64.url(signature)
    }

    private fun body(v: Int = 1, screen: String = this.screen, until: Long = 1_800_000_000) =
        """{"v":$v,"screen":"$screen","until":$until}"""

    @Test
    fun goodPassSaysUntilWhen() =
        assertEquals(1_800_000_000_000L, AccountPass.until(pass(body()), screen, public))

    @Test
    fun otherScreenOtherKeyOrOtherVersionIsNotGood() {
        assertNull(AccountPass.until(pass(body()), "fedcba9876543210", public))
        assertNull(AccountPass.until(pass(body(), newKeys()), screen, public))
        assertNull(AccountPass.until(pass(body(v = 2)), screen, public))
    }

    @Test
    fun changingTheDateBreaksTheSignature() {
        val signature = pass(body()).substringAfter('.')
        assertNull(AccountPass.until(Base64.url(body(until = 9_999_999_999).toByteArray()) + "." + signature, screen, public))
    }

    @Test
    fun garbageIsNotGoodAndNeverThrows() {
        val good = pass(body())
        for (text in listOf("", ".", "a.b", "ñ.ñ", "$good.x", good.dropLast(4), good.substringBefore('.') + ".", "A".repeat(5000)))
            assertNull(text, AccountPass.until(text, screen, public))
        assertNull(AccountPass.until(good, screen, ""))
        assertNull(AccountPass.until(good, screen, "no es una llave"))
        assertNull(AccountPass.until(pass("[]"), screen, public))
        assertNull(AccountPass.until(pass("""{"v":1,"screen":"$screen"}"""), screen, public))
    }

    @Test
    fun audit13A4_aProMessageWithoutItsPassIsIgnored() {
        fun of(text: String) = AccountPass.of(JSONObject(text))
        for (bad in listOf("""{"t":"pro"}""", """{"t":"pro","acct":"$screen"}""", """{"t":"pro","pass":null}""", """{"t":"pro","pass":5}""", """{"t":"pro","pass":{}}"""))
            assertNull(bad, of(bad))
        assertNull(of("""{"t":"pro","pass":"${"A".repeat(1025)}"}"""))
        // Presente y vacío sigue siendo «sin Pro».
        assertEquals("", of("""{"t":"pro","pass":""}"""))
        assertEquals("a.b", of("""{"t":"pro","pass":"a.b","acct":"$screen"}"""))
    }

    /** Un pase hecho con el código del servidor (`signPass`) y una llave de prueba: si un lado cambia de formato, falla. */
    @Test
    fun passSignedByTheServerIsGood() {
        val key = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAE4YZcPx0kKo4Y8X8FX9FCYIwsw3Ja5O9fbebTCScYbjoR0E6fNjkbNrbFvyy9th+6qJw2zYcIrqeNQiCcP9rfqA=="
        val pass = "eyJ2IjoxLCJzY3JlZW4iOiIwMTIzNDU2Nzg5YWJjZGVmIiwidW50aWwiOjE4MDAwMDAwMDB9." +
            "MEQCICWqz51ib8pAS9q-nvq_qkmP-W-RZeWaLsTERMBtQQCRAiAXSTcWUt_cs4zIpmHI9i9UyoJmzbsYEWf2O8ZVziLVrw"
        assertEquals(1_800_000_000_000L, AccountPass.until(pass, screen, key))
    }
}
