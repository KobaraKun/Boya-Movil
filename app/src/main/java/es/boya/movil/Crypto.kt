package es.boya.movil

import android.util.Base64
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Protocolo v1 con Boya: AES-256-GCM, cuerpo = base64( nonce[12] | cifrado | etiqueta[16] ).
 * Idéntico al de link.js en Boya (comprobado con un cliente Java equivalente).
 */
object Crypto {
    const val AAD_REQ = "boya-v1"
    const val AAD_RES = "boya-v1-r"
    private val rnd = SecureRandom()
    private val KEY_RE = Regex("^[A-Za-z0-9_-]{43}$")

    fun validKey(k: String): Boolean = KEY_RE.matches(k)

    fun keyBytes(k: String): ByteArray =
        Base64.decode(k, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)

    fun seal(key: ByteArray, json: String, aad: String): String {
        val iv = ByteArray(12)
        rnd.nextBytes(iv)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        c.updateAAD(aad.toByteArray(Charsets.UTF_8))
        val ct = c.doFinal(json.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(iv + ct, Base64.NO_WRAP)
    }

    fun open(key: ByteArray, b64: String, aad: String): String {
        val raw = Base64.decode(b64.trim(), Base64.DEFAULT)
        require(raw.size > 12 + 16) { "respuesta demasiado corta" }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, raw, 0, 12))
        c.updateAAD(aad.toByteArray(Charsets.UTF_8))
        return String(c.doFinal(raw, 12, raw.size - 12), Charsets.UTF_8)
    }
}
