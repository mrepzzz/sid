package com.sidcon.sid.parent

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class Computer(val id: String, val name: String, val secret: ByteArray)

/**
 * The computers' keys, encrypted with a key that Android keeps in its
 * hardware-backed store. It never leaves this phone and isn't backed up.
 */
class Vault(context: Context) {
    private val prefs = context.getSharedPreferences("vault", Context.MODE_PRIVATE)

    fun load(): List<Computer> {
        val stored = prefs.getString("data", null) ?: return emptyList()
        val bytes = Base64.decode(stored, Base64.NO_WRAP)
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
        val json = JSONArray(String(cipher.doFinal(bytes, 12, bytes.size - 12), Charsets.UTF_8))
        return (0 until json.length()).map {
            val o = json.getJSONObject(it)
            Computer(o.getString("id"), o.getString("name"), Base64.decode(o.getString("secret"), Base64.NO_WRAP))
        }
    }

    fun save(computers: List<Computer>) {
        val json = JSONArray()
        computers.forEach {
            json.put(JSONObject().put("id", it.id).put("name", it.name).put("secret", Base64.encodeToString(it.secret, Base64.NO_WRAP)))
        }
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val out = cipher.iv + cipher.doFinal(json.toString().toByteArray(Charsets.UTF_8))
        prefs.edit().putString("data", Base64.encodeToString(out, Base64.NO_WRAP)).apply()
    }

    fun add(name: String, secret: ByteArray): List<Computer> =
        (load() + Computer(UUID.randomUUID().toString(), name, secret)).also(::save)

    fun remove(id: String): List<Computer> = load().filterNot { it.id == id }.also(::save)

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    private companion object {
        const val ALIAS = "sid-vault"
        const val TRANSFORM = "AES/GCM/NoPadding"
    }
}
