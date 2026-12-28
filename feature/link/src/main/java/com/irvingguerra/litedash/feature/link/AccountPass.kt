package com.irvingguerra.litedash.feature.link

import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import org.json.JSONException
import org.json.JSONObject

/**
 * El pase que trae LiteDash Connect de la cuenta (`pro`, PROTOCOLO_LINK.md §5o): `base64url(JSON {v, screen, until})` +
 * "." + `base64url(firma ECDSA P-256 / SHA-256)`. Se comprueba sin internet con la llave pública. JVM puro.
 */
object AccountPass {
    /** Lo más que mide un pase (los de hoy: ~170). */
    internal const val MAX = 1024

    /** La marca de la cuenta que manda el celular junto al pase (`acct`): 16 hex, una huella que no dice quién es. */
    internal val ACCOUNT = Regex("[0-9a-f]{16}")

    /**
     * El pase que trae un mensaje `pro` (vacío = esa cuenta ya no da Pro). null si no lo trae como texto o es demasiado
     * largo: ese mensaje se ignora, no quita nada.
     */
    internal fun of(message: JSONObject): String? = (message.opt("pass") as? String)?.takeIf { it.length <= MAX }

    /** Hasta cuándo vale [pass] en [screen] (hora de pared, ms); null si no es de esta pantalla o la firma no es buena. */
    fun until(pass: String, screen: String, publicKey: String): Long? {
        val parts = pass.split('.')
        if (parts.size != 2 || pass.length > MAX) return null
        return try {
            val body = decode(parts[0])
            val key = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(Base64.decode(publicKey)))
            val signature = Signature.getInstance("SHA256withECDSA").apply { initVerify(key); update(body) }
            if (!signature.verify(decode(parts[1]))) return null
            val json = JSONObject(body.decodeToString())
            if (json.getInt("v") != 1 || json.getString("screen") != screen) null else json.getLong("until") * 1000
        } catch (_: GeneralSecurityException) {
            null
        } catch (_: JSONException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun decode(text: String) = Base64.decode(text.replace('-', '+').replace('_', '/'))
}
