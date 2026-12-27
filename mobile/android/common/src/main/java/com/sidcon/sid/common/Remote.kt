package com.sidcon.sid.common

import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Remote control from a parent's computer, through a relay that only sees
 * sealed messages. The same format as SID on the computer (src/remote.rs):
 *   link    = "<relay>#<key in base32>", the key 32 random bytes
 *   mailbox = first 32 hex digits of HMAC-SHA256(key, "sid box")
 *   seal    = AES-256-GCM with HMAC-SHA256(key, "sid seal"), "sid/<mailbox>/<kind>" as associated data
 *   message = base64(nonce[12] + ciphertext + tag)
 */
class RemoteLink(val relay: String, val key: ByteArray) {
    val text: String get() = "$relay#${Base32.encode(key)}"
    val mailbox: String get() = hmac("sid box").take(16).joinToString("") { "%02x".format(it) }
    fun url(kind: String) = "$relay/v1/$mailbox/$kind"

    fun seal(kind: String, message: ByteArray, nonce: ByteArray = ByteArray(12).also { SecureRandom().nextBytes(it) }): String {
        val c = cipher(Cipher.ENCRYPT_MODE, kind, nonce)
        return Base64.getEncoder().encodeToString(nonce + c.doFinal(message))
    }

    /** Null if the message wasn't sealed with this link's key for this kind. */
    fun open(kind: String, sealed: String): ByteArray? = try {
        val b = Base64.getDecoder().decode(sealed.trim())
        if (b.size < 28) null else cipher(Cipher.DECRYPT_MODE, kind, b.copyOfRange(0, 12)).doFinal(b, 12, b.size - 12)
    } catch (e: Exception) {
        null
    }

    private fun cipher(mode: Int, kind: String, nonce: ByteArray) = Cipher.getInstance("AES/GCM/NoPadding").apply {
        init(mode, SecretKeySpec(hmac("sid seal"), "AES"), GCMParameterSpec(128, nonce))
        updateAAD("sid/$mailbox/$kind".toByteArray())
    }

    private fun hmac(text: String): ByteArray = Mac.getInstance("HmacSHA256").run {
        init(SecretKeySpec(key, "HmacSHA256"))
        doFinal(text.toByteArray())
    }

    companion object {
        fun make(relay: String): RemoteLink = RemoteLink(cleanRelay(relay), ByteArray(32).also { SecureRandom().nextBytes(it) })

        /** [allowLocal] also takes a relay on this device, for tests. */
        fun parse(text: String, allowLocal: Boolean = false): RemoteLink? {
            val t = text.filterNot(Char::isWhitespace)
            val (relay, key) = t.split('#', limit = 2).takeIf { it.size == 2 } ?: return null
            val bytes = Base32.decode(key.uppercase().trimEnd('=')) ?: return null
            val local = allowLocal && relay.startsWith("http://localhost:")
            if (bytes.size != 32 || (!local && problem(relay) != null)) return null
            return RemoteLink(cleanRelay(relay), bytes)
        }

        fun cleanRelay(relay: String) = relay.trim().trimEnd('/')

        /** Why a relay address can't be used, or null if it's fine. */
        fun problem(relay: String): String? {
            val r = cleanRelay(relay)
            return when {
                r.isEmpty() -> "Enter the relay's address."
                !r.startsWith("https://") -> "The relay's address must start with https://"
                r.contains('#') || r.contains(' ') -> "That doesn't look like a web address."
                else -> null
            }
        }
    }
}
