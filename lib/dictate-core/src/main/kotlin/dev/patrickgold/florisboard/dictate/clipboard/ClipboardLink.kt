package dev.patrickgold.florisboard.dictate.clipboard

import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * What joins the devices that share a clipboard: where the relay is (`tools/clipboard-relay`) and the key only
 * they hold. LLM-dict on the computer reads the same link, so both must keep to the same steps:
 *
 * `dictator://clipboard/<host>#<32 bytes, base64url>`; HKDF-SHA256 without a salt makes the token the relay asks
 * for and the key of the entries, which are sealed with AES-256-GCM: 12 bytes nonce, ciphertext, 16 bytes tag.
 */
class ClipboardLink private constructor(val host: String, private val key: ByteArray) {
    /** Lets a device in at the relay. Says nothing about the key. */
    val token: String = encoder.encodeToString(derived("dictator clipboard token"))
    private val secret = SecretKeySpec(derived("dictator clipboard key"), "AES")

    fun seal(entry: ByteArray): ByteArray {
        val nonce = ByteArray(NONCE).also(SecureRandom()::nextBytes)
        return nonce + cipher(Cipher.ENCRYPT_MODE, nonce).doFinal(entry)
    }

    /** Null for what was not sealed with this key, or not left as it was. */
    fun open(sealed: ByteArray): ByteArray? {
        if (sealed.size < NONCE + TAG) return null
        return try {
            cipher(Cipher.DECRYPT_MODE, sealed.copyOf(NONCE)).doFinal(sealed, NONCE, sealed.size - NONCE)
        } catch (_: GeneralSecurityException) {
            null
        }
    }

    private fun cipher(mode: Int, nonce: ByteArray) = Cipher.getInstance("AES/GCM/NoPadding").apply {
        init(mode, secret, GCMParameterSpec(TAG * 8, nonce))
        updateAAD(PURPOSE)
    }

    private fun derived(info: String): ByteArray {
        val extracted = hmac(ByteArray(32), key)
        return hmac(extracted, info.toByteArray() + 1)
    }

    private fun hmac(key: ByteArray, data: ByteArray) =
        Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }.doFinal(data)

    override fun toString() = "$PREFIX$host#${encoder.encodeToString(key)}"

    companion object {
        const val PREFIX = "dictator://clipboard/"
        private const val NONCE = 12
        private const val TAG = 16
        private val PURPOSE = "dictator clipboard 1".toByteArray()
        private val encoder = Base64.getUrlEncoder().withoutPadding()
        private val pattern = Regex(Regex.escape(PREFIX) + "([a-z0-9-]+(?:\\.[a-z0-9-]+)+)#([A-Za-z0-9_-]{43})")

        fun parse(text: String): ClipboardLink? {
            val (host, key) = pattern.matchEntire(text.trim())?.destructured ?: return null
            val bytes = runCatching { Base64.getUrlDecoder().decode(key) }.getOrNull() ?: return null
            return ClipboardLink(host, bytes)
        }
    }
}
