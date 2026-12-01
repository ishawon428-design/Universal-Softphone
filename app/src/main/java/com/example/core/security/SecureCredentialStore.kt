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
        pattern = "(?im)^(Authorization|Proxy-Authorization|X-Api-Key|X-License-Key)\\s*:.*$"
    )
    private val passwordParamRegex = Regex(
        pattern = "(?i)(password|passwd|pwd|secret|token|apikey|api_key|license_key|response|passphrase)\\s*[:=]\\s*(\"[^\"]*\"|'[^']*'|[^\\s,;]+)"
    )
    private val bearerRegex = Regex(
        pattern = "(?i)Bearer\\s+[A-Za-z0-9._\\-+/=]+"
    )
    private val sipCredUriRegex = Regex(
        pattern = "(?i)(sips?:[^\\s:@]+):([^\\s@]+)@"
    )

    fun redactSipText(raw: String): String {
        return raw
            .replace(sensitiveHeaderRegex, "$1: [REDACTED]")
            .replace(bearerRegex, "Bearer [REDACTED]")
            .replace(sipCredUriRegex, "$1:[REDACTED]@")
            .replace(passwordParamRegex, "$1=[REDACTED]")
    }

    /**
     * Redacts SIP credentials, API/license tokens, and embedded passphrases from crash stacktraces
     * or diagnostic error messages before storing locally.
     */
    fun redactErrorReport(raw: String): String = redactSipText(raw)
}

object SensitiveDataMasker {
    fun maskPhoneOrSip(raw: String, enabled: Boolean = true): String {
        if (!enabled || raw.isBlank()) return raw
        val trimmed = raw.trim()
        if (trimmed.contains("@")) {
            val noScheme = trimmed.removePrefix("sip:").removePrefix("sips:")
            val scheme = when {
                trimmed.startsWith("sips:", ignoreCase = true) -> "sips:"
                trimmed.startsWith("sip:", ignoreCase = true) -> "sip:"
                else -> ""
            }
            val user = noScheme.substringBefore("@")
            val host = noScheme.substringAfter("@")
            val maskedUser = if (user.length <= 2) "••" else "${user.take(2)}•••"
            return "$scheme$maskedUser@$host"
        }
        val digits = trimmed.filter(Char::isDigit)
        if (digits.length <= 4) return "••••"
        val prefix = if (trimmed.startsWith("+")) "+" else ""
        return "$prefix••••${digits.takeLast(4)}"
    }

    fun maskIpAddress(ip: String?, enabled: Boolean = true): String {
        if (ip.isNullOrBlank()) return "Unavailable"
        if (!enabled) return ip
        val parts = ip.substringBefore(":").split(".")
        return if (parts.size == 4) {
            val portPart = if (ip.contains(":")) ":${ip.substringAfter(":")}" else ""
            "${parts[0]}.${parts[1]}.•••.•••$portPart"
        } else {
            "••••:••••"
        }
    }
}

/**
 * Hardware-backed Android Keystore AES-256-GCM store for SIP account passwords (multi-profile)
 * and PBKDF2-HMAC-SHA256 hashed App Lock PIN.
 *
 * Preserves backward compatibility with legacy single-account keys (profileId = 1).
 */
class SecureCredentialStore(private val context: Context) {

    companion object {
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val KEY_ALIAS = "universal_softphone_sip_aes_key_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_LENGTH_BITS = 128
        private const val PBKDF2_ITERATIONS = 120_000
        private const val PBKDF2_KEY_LENGTH = 256

        private val LEGACY_SIP_PASSWORD_CIPHER = stringPreferencesKey("sip_pwd_cipher_b64")
        private val LEGACY_SIP_PASSWORD_IV = stringPreferencesKey("sip_pwd_iv_b64")
        private val KEY_APP_LOCK_HASH = stringPreferencesKey("app_lock_pin_hash_b64")
        private val KEY_APP_LOCK_SALT = stringPreferencesKey("app_lock_pin_salt_b64")
        private val KEY_INSTALL_DEVICE_ID = stringPreferencesKey("install_device_id")

        private fun cipherKeyFor(accountId: Int) = stringPreferencesKey("sip_pwd_cipher_b64_$accountId")
        private fun ivKeyFor(accountId: Int) = stringPreferencesKey("sip_pwd_iv_b64_$accountId")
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

    suspend fun saveSipPassword(password: String, accountId: Int = 1) {
        if (password.isEmpty()) {
            clearSipPassword(accountId)
            return
        }
        val secretKey = getOrCreateAesKey()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey)
        val encrypted = cipher.doFinal(password.toByteArray(Charsets.UTF_8))
        val iv = cipher.iv
        val cipherB64 = Base64.encodeToString(encrypted, Base64.NO_WRAP)
        val ivB64 = Base64.encodeToString(iv, Base64.NO_WRAP)

        context.secureCredentialsDataStore.edit { prefs ->
            prefs[cipherKeyFor(accountId)] = cipherB64
            prefs[ivKeyFor(accountId)] = ivB64
            if (accountId == 1) {
                prefs.remove(LEGACY_SIP_PASSWORD_CIPHER)
                prefs.remove(LEGACY_SIP_PASSWORD_IV)
            }
        }
    }

    suspend fun getSipPassword(accountId: Int = 1): String? {
        val prefs = context.secureCredentialsDataStore.data.first()
        val cipherB64 = prefs[cipherKeyFor(accountId)]
            ?: if (accountId == 1) prefs[LEGACY_SIP_PASSWORD_CIPHER] else null
        val ivB64 = prefs[ivKeyFor(accountId)]
            ?: if (accountId == 1) prefs[LEGACY_SIP_PASSWORD_IV] else null
        if (cipherB64 == null || ivB64 == null) return null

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

    suspend fun hasSipPassword(accountId: Int = 1): Boolean {
        val prefs = context.secureCredentialsDataStore.data.first()
        val scoped = prefs[cipherKeyFor(accountId)]
        if (!scoped.isNullOrBlank()) return true
        return accountId == 1 && !prefs[LEGACY_SIP_PASSWORD_CIPHER].isNullOrBlank()
    }

    suspend fun clearSipPassword(accountId: Int = 1) {
        context.secureCredentialsDataStore.edit { prefs ->
            prefs.remove(cipherKeyFor(accountId))
            prefs.remove(ivKeyFor(accountId))
            if (accountId == 1) {
                prefs.remove(LEGACY_SIP_PASSWORD_CIPHER)
                prefs.remove(LEGACY_SIP_PASSWORD_IV)
            }
        }
    }

    suspend fun clearAllSipPasswords() {
        context.secureCredentialsDataStore.edit { prefs ->
            val keysToRemove = prefs.asMap().keys.filter {
                it.name.startsWith("sip_pwd_")
            }
            keysToRemove.forEach { prefs.remove(it) }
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

    suspend fun getOrCreateInstallDeviceId(): String {
        val prefs = context.secureCredentialsDataStore.data.first()
        val existing = prefs[KEY_INSTALL_DEVICE_ID]
        if (!existing.isNullOrBlank()) return existing
        val generated = "UPDEV-${java.util.UUID.randomUUID().toString().replace("-", "").take(20).uppercase()}"
        context.secureCredentialsDataStore.edit { p ->
            p[KEY_INSTALL_DEVICE_ID] = generated
        }
        return generated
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
