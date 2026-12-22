package com.sidcon.sid.child

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.sidcon.sid.common.Gate
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * SID's settings on this phone. Only SID can read them; the parent key is
 * also encrypted with a key Android keeps in its hardware-backed store.
 */
class Store(context: Context) {
    private val prefs = context.getSharedPreferences("sid", Context.MODE_PRIVATE)

    var config: Config
        get() = Config.fromJson(prefs.getString("config", null))
        set(value) = prefs.edit().putString("config", value.toJson()).apply()

    var secret: ByteArray?
        get() = prefs.getString("secret", null)?.let(::open)
        set(value) = prefs.edit().putString("secret", value?.let(::seal)).apply()

    fun gate() = Gate(prefs.getLong("lastStep", -1), prefs.getInt("fails", 0), prefs.getLong("lockedUntil", 0))

    fun save(g: Gate) = prefs.edit().putLong("lastStep", g.lastStep).putInt("fails", g.fails).putLong("lockedUntil", g.lockedUntil).apply()

    /** The apps SID closed last time, so it can open them again. */
    var suspended: Set<String>
        get() = prefs.getStringSet("suspended", emptySet())!!.toSet()
        set(value) = prefs.edit().putStringSet("suspended", value).apply()

    /** Warnings already shown today, such as "2026-12-22 com.game 5". */
    fun warned(key: String): Boolean = prefs.getStringSet("warned", emptySet())!!.contains(key)

    fun markWarned(key: String, today: String) {
        val kept = prefs.getStringSet("warned", emptySet())!!.filter { it.startsWith(today) }.toSet()
        prefs.edit().putStringSet("warned", kept + key).apply()
    }

    /** The remote link's key, sealed like the parent key. Null when remote control is off. */
    var remote: String?
        get() = prefs.getString("remote", null)?.let(::open)?.let { String(it) }
        set(value) = prefs.edit().putString("remote", value?.toByteArray()?.let(::seal)).apply()

    /** The last relay address used, so a new link can reuse it. */
    var relay: String
        get() = prefs.getString("relay", "") ?: ""
        set(value) = prefs.edit().putString("relay", value).apply()

    /** Number of the last rules taken from the computer; older ones are refused. */
    var remoteSeq: Long
        get() = prefs.getLong("remoteSeq", 0)
        set(value) = prefs.edit().putLong("remoteSeq", value).apply()

    var remoteLastSent: Long
        get() = prefs.getLong("remoteSent", 0)
        set(value) = prefs.edit().putLong("remoteSent", value).apply()

    var remoteLastStatus: String
        get() = prefs.getString("remoteStatus", "") ?: ""
        set(value) = prefs.edit().putString("remoteStatus", value).apply()

    var remoteProblem: String?
        get() = prefs.getString("remoteProblem", null)
        set(value) = prefs.edit().putString("remoteProblem", value).apply()

    fun clear() = prefs.edit().clear().commit()

    private fun seal(plain: ByteArray): String {
        val c = Cipher.getInstance(TRANSFORM)
        c.init(Cipher.ENCRYPT_MODE, key())
        return Base64.encodeToString(c.iv + c.doFinal(plain), Base64.NO_WRAP)
    }

    private fun open(sealed: String): ByteArray? = try {
        val b = Base64.decode(sealed, Base64.NO_WRAP)
        val c = Cipher.getInstance(TRANSFORM)
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, b, 0, 12))
        c.doFinal(b, 12, b.size - 12)
    } catch (e: Exception) {
        null
    }

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        g.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return g.generateKey()
    }

    private companion object {
        const val ALIAS = "sid-key"
        const val TRANSFORM = "AES/GCM/NoPadding"
    }
}
