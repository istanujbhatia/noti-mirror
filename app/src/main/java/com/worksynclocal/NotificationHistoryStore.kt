package com.worksynclocal

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Stores only the user's opted-in notification snapshot, encrypted with an Android Keystore key. */
class NotificationHistoryStore(
    context: Context,
    private val limit: Int = 200,
    preferencesName: String = "notification_history",
    private val keyAlias: String = "worksync_notification_history"
) {
    private val preferences = context.applicationContext.getSharedPreferences(preferencesName, Context.MODE_PRIVATE)

    @Synchronized fun add(payload: String, deduplicate: Boolean = false): Boolean {
        val entries = read().toMutableList()
        if (deduplicate && entries.contains(payload)) return false
        entries.add(payload)
        while (entries.size > limit) entries.removeAt(0)
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key()) }
        val encrypted = cipher.iv + cipher.doFinal(JSONArray(entries).toString().toByteArray(StandardCharsets.UTF_8))
        preferences.edit().putString(DATA, Base64.encodeToString(encrypted, Base64.NO_WRAP)).apply()
        return true
    }

    @Synchronized fun recent(): List<String> = read()

    @Synchronized fun clear() {
        preferences.edit().remove(DATA).apply()
    }

    private fun read(): List<String> {
        val encoded = preferences.getString(DATA, null) ?: return emptyList()
        return runCatching {
            val encrypted = Base64.decode(encoded, Base64.NO_WRAP)
            require(encrypted.size > IV_BYTES)
            val iv = encrypted.copyOfRange(0, IV_BYTES)
            val ciphertext = encrypted.copyOfRange(IV_BYTES, encrypted.size)
            val plaintext = Cipher.getInstance(TRANSFORMATION).run {
                init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, iv))
                doFinal(ciphertext)
            }
            val array = JSONArray(String(plaintext, StandardCharsets.UTF_8))
            (0 until array.length()).map { array.getString(it) }.takeLast(limit)
        }.getOrDefault(emptyList())
    }

    private fun key(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getKey(keyAlias, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE).run {
            init(KeyGenParameterSpec.Builder(
                keyAlias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build())
            generateKey()
        }
    }

    private companion object {
        const val DATA = "encrypted_history"
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val TAG_BITS = 128
    }
}
