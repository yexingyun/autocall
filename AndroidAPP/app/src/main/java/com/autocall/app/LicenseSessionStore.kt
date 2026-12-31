package com.autocall.app

import android.content.Context
import android.os.SystemClock
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.nio.ByteBuffer
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal class LicenseSessionStore(context: Context) {
    private val appContext = context.applicationContext
    private val preferences = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    fun token(): String? {
        val decrypted = decrypt(KEY_TOKEN, KEY_TOKEN_IV) ?: return null
        return String(decrypted, Charsets.UTF_8)
    }

    fun saveToken(value: String) {
        encrypt(
            KEY_TOKEN,
            KEY_TOKEN_IV,
            value.toByteArray(Charsets.UTF_8),
        )
    }

    fun cacheLicense(active: Boolean, licenseType: String?, expiresAt: Long?, serverTime: Long) {
        val typeBytes = licenseType?.toByteArray(Charsets.UTF_8)?.take(MAX_LICENSE_TYPE_BYTES)?.toByteArray()
            ?: ByteArray(0)
        val licenseCache = ByteBuffer.allocate(LICENSE_CACHE_BYTES)
            .put(if (active) 1.toByte() else 0.toByte())
            .put(typeBytes.size.toByte())
            .put(typeBytes)
            .put(ByteArray(MAX_LICENSE_TYPE_BYTES - typeBytes.size))
            .putLong(expiresAt ?: 0L)
            .putLong(serverTime)
            .putLong(SystemClock.elapsedRealtime())
            .array()
        encrypt(KEY_LICENSE_CACHE, KEY_LICENSE_CACHE_IV, licenseCache)
    }

    fun hasUsableOfflineLicense(): Boolean {
        val cached = cachedLicense() ?: return false
        if (!cached.active) return false
        val currentElapsed = SystemClock.elapsedRealtime()
        if (cached.checkedAt < 0 || currentElapsed < cached.checkedAt) return false
        val elapsedSinceCheck = currentElapsed - cached.checkedAt
        if (elapsedSinceCheck > OFFLINE_GRACE_MILLIS) return false
        return cached.serverTime > 0L && cached.expiresAt > cached.serverTime &&
            cached.serverTime + elapsedSinceCheck < cached.expiresAt
    }

    fun cachedLicense(): CachedLicense? {
        val cached = decrypt(KEY_LICENSE_CACHE, KEY_LICENSE_CACHE_IV) ?: return null
        if (cached.size != LICENSE_CACHE_BYTES) return null
        val data = ByteBuffer.wrap(cached)
        val active = data.get().toInt() == 1
        val typeLength = data.get().toInt() and 0xFF
        if (typeLength > MAX_LICENSE_TYPE_BYTES) return null
        val typeBytes = ByteArray(MAX_LICENSE_TYPE_BYTES)
        data.get(typeBytes)
        return CachedLicense(
            active = active,
            licenseType = String(typeBytes.copyOf(typeLength), Charsets.UTF_8).takeIf(String::isNotEmpty),
            expiresAt = data.long,
            serverTime = data.long,
            checkedAt = data.long,
        )
    }

    fun clear() {
        preferences.edit()
            .remove(KEY_TOKEN)
            .remove(KEY_TOKEN_IV)
            .remove(KEY_LICENSE_CACHE)
            .remove(KEY_LICENSE_CACHE_IV)
            .apply()
    }

    internal data class CachedLicense(
        val active: Boolean,
        val licenseType: String?,
        val expiresAt: Long,
        val serverTime: Long,
        val checkedAt: Long,
    )

    private fun encrypt(valueKey: String, ivKey: String, plaintext: ByteArray) {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val ciphertext = cipher.doFinal(plaintext)
        preferences.edit()
            .putString(valueKey, Base64.encodeToString(ciphertext, Base64.NO_WRAP))
            .putString(ivKey, Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .apply()
    }

    private fun decrypt(valueKey: String, ivKey: String): ByteArray? {
        val encrypted = preferences.getString(valueKey, null) ?: return null
        val iv = preferences.getString(ivKey, null) ?: return null
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                getOrCreateKey(),
                GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)),
            )
            cipher.doFinal(Base64.decode(encrypted, Base64.NO_WRAP))
        } catch (failure: Exception) {
            AppLog.write(appContext, "授权本地凭证无法解密，已清除本地会话。")
            deleteEncryptionKey()
            clear()
            null
        }
    }

    private fun deleteEncryptionKey() {
        val keyStore = KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }
        if (keyStore.containsAlias(ENCRYPTION_KEY_ALIAS)) {
            keyStore.deleteEntry(ENCRYPTION_KEY_ALIAS)
        }
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }
        (keyStore.getKey(ENCRYPTION_KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEY_STORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                ENCRYPTION_KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val PREFERENCES_NAME = "license_session"
        const val KEY_TOKEN = "encrypted_access_token"
        const val KEY_TOKEN_IV = "access_token_iv"
        const val KEY_LICENSE_CACHE = "encrypted_license_cache"
        const val KEY_LICENSE_CACHE_IV = "license_cache_iv"
        const val ENCRYPTION_KEY_ALIAS = "autocall.license.session"
        const val ANDROID_KEY_STORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val MAX_LICENSE_TYPE_BYTES = 16
        const val LICENSE_CACHE_BYTES = 2 + MAX_LICENSE_TYPE_BYTES + 24
        const val OFFLINE_GRACE_MILLIS = 24 * 60 * 60 * 1000L
    }
}
