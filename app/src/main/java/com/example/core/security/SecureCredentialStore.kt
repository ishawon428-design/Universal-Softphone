package com.example.core.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec

private val Context.secureCredentialsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "secure_sip_credentials"
)

object LogRedactor {
    private val sensitiveHeaderRegex = Regex(
        pattern = "(?im)^(Authorization|Proxy-Authorization)\\s*:.*$"
    )
    private val passwordParamRegex = Regex(
        pattern = "(?i)(password|passwd|secret|response)=(\"[^\"]*\"|[^\\s,;]+)"
    )

    fun redactSipText(raw: String): String {
        return raw
            .replace(sensitiveHeaderRegex, "$1: [REDACTED]")
            .replace(passwordParamRegex, "$1=[REDACTED]")
    }
}

class SecureCredentialStore(private val context: Context) {

    companion object {
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val KEY_ALIAS = "universal_softphone_sip_aes_key_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_LENGTH_BITS = 128
        private const val PBKDF2_ITERATIONS = 120_000
        private const val PBKDF2_KEY_LENGTH = 256

        private val KEY_SIP_PASSWORD_CIPHER = stringPreferencesKey("sip_pwd_cipher_b64")
        private val KEY_SIP_PASSWORD_IV = stringPreferencesKey("sip_pwd_iv_b64")
        private val KEY_APP_LOCK_HASH = stringPreferencesKey("app_lock_pin_hash_b64")
        private val KEY_APP_LOCK_SALT = stringPreferencesKey("app_lock_pin_salt_b64")
    }

    private fun getOrCreateAesKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val keyGenerator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES,
            KEYSTORE_PROVIDER
        )
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    suspend fun saveSipPassword(password: String) {
        if (password.isEmpty()) {
            clearSipPassword()
            return
        }
        val secretKey = getOrCreateAesKey()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey)
        val encrypted = cipher.doFinal(password.toByteArray(Charsets.UTF_8))
        val iv = cipher.iv

        context.secureCredentialsDataStore.edit { prefs ->
            prefs[KEY_SIP_PASSWORD_CIPHER] = Base64.encodeToString(encrypted, Base64.NO_WRAP)
            prefs[KEY_SIP_PASSWORD_IV] = Base64.encodeToString(iv, Base64.NO_WRAP)
        }
    }

    suspend fun getSipPassword(): String? {
        val prefs = context.secureCredentialsDataStore.data.first()
        val cipherB64 = prefs[KEY_SIP_PASSWORD_CIPHER] ?: return null
        val ivB64 = prefs[KEY_SIP_PASSWORD_IV] ?: return null
        return runCatching {
            val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
            val secretKey = keyStore.getKey(KEY_ALIAS, null) as? SecretKey ?: return null
            val cipherBytes = Base64.decode(cipherB64, Base64.NO_WRAP)
            val ivBytes = Base64.decode(ivB64, Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_LENGTH_BITS, ivBytes))
            String(cipher.doFinal(cipherBytes), Charsets.UTF_8)
        }.getOrNull()
    }

    suspend fun hasSipPassword(): Boolean {
        val prefs = context.secureCredentialsDataStore.data.first()
        return !prefs[KEY_SIP_PASSWORD_CIPHER].isNullOrBlank()
    }

    suspend fun clearSipPassword() {
        context.secureCredentialsDataStore.edit { prefs ->
            prefs.remove(KEY_SIP_PASSWORD_CIPHER)
            prefs.remove(KEY_SIP_PASSWORD_IV)
        }
    }

    suspend fun setAppLockPin(pin: String) {
        require(pin.length in 4..8) { "PIN must be 4 to 8 digits" }
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val hash = pbkdf2(pin, salt)
        context.secureCredentialsDataStore.edit { prefs ->
            prefs[KEY_APP_LOCK_SALT] = Base64.encodeToString(salt, Base64.NO_WRAP)
            prefs[KEY_APP_LOCK_HASH] = Base64.encodeToString(hash, Base64.NO_WRAP)
        }
    }

    suspend fun verifyAppLockPin(pin: String): Boolean {
        val prefs = context.secureCredentialsDataStore.data.first()
        val saltB64 = prefs[KEY_APP_LOCK_SALT] ?: return false
        val hashB64 = prefs[KEY_APP_LOCK_HASH] ?: return false
        val salt = Base64.decode(saltB64, Base64.NO_WRAP)
        val expectedHash = Base64.decode(hashB64, Base64.NO_WRAP)
        val candidateHash = pbkdf2(pin, salt)
        return MessageDigest.isEqual(expectedHash, candidateHash)
    }

    suspend fun hasAppLockPin(): Boolean {
        val prefs = context.secureCredentialsDataStore.data.first()
        return !prefs[KEY_APP_LOCK_HASH].isNullOrBlank()
    }

    suspend fun clearAppLockPin() {
        context.secureCredentialsDataStore.edit { prefs ->
            prefs.remove(KEY_APP_LOCK_HASH)
            prefs.remove(KEY_APP_LOCK_SALT)
        }
    }

    suspend fun secureWipeAll() {
        context.secureCredentialsDataStore.edit { it.clear() }
        runCatching {
            val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
            if (keyStore.containsAlias(KEY_ALIAS)) {
                keyStore.deleteEntry(KEY_ALIAS)
            }
        }
    }

    private fun pbkdf2(pin: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), salt, PBKDF2_ITERATIONS, PBKDF2_KEY_LENGTH)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }
}
