package com.example.core.security

import com.example.core.data.ContactEntity
import com.example.core.data.SoftphoneRepository
import com.example.core.model.AccentPalette
import com.example.core.model.RoutingMode
import com.example.core.model.SipAccountConfig
import com.example.core.model.SipTransport
import com.example.core.model.SoftphonePreferences
import com.example.core.model.ThemeMode
import com.example.core.preferences.SettingsPreferencesStore
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

data class BackupPayload(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val exportedAtMillis: Long = System.currentTimeMillis(),
    val preferences: SoftphonePreferences,
    val sipAccounts: List<BackupSipProfile>,
    val contacts: List<ContactEntity>,
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
    }
}

data class BackupSipProfile(
    val config: SipAccountConfig,
    val encryptedOnlyPassword: String? = null,
)

data class BackupRestoreSummary(
    val sipProfilesRestored: Int,
    val contactsRestored: Int,
    val favoritesRestored: Int,
    val preferencesRestored: Boolean,
    val passwordsIncluded: Boolean,
)

/**
 * Authenticated, password-derived AES-256-GCM configuration backup & restoration engine.
 *
 * Security guarantees:
 * - Derives a unique 256-bit AES key from the user's passphrase via PBKDF2WithHmacSHA256
 *   (120,000 iterations, 16-byte cryptographic random salt).
 * - Encrypts the full JSON payload with AES/GCM/NoPadding (12-byte random IV, 128-bit AEAD tag).
 * - SIP passwords are excluded by default; even if explicitly opted in by the user, they exist
 *   ONLY inside the authenticated AES-256-GCM ciphertext and are re-encrypted into Android
 *   Keystore upon restore — never written in plaintext.
 * - Tampered files or wrong passphrases fail cleanly via GCM tag authentication.
 */
object EncryptedBackupCrypto {
    private const val MAGIC = "UNIPHONE_ENC_BACKUP"
    private const val FORMAT_VERSION = 1
    private const val KDF_ITERATIONS = 120_000
    private const val KEY_LENGTH_BITS = 256
    private const val GCM_TAG_BITS = 128
    private const val MIN_PASSPHRASE_LENGTH = 8

    fun encrypt(payload: BackupPayload, passphrase: String): String {
        require(passphrase.length >= MIN_PASSPHRASE_LENGTH) {
            "Backup passphrase must be at least $MIN_PASSPHRASE_LENGTH characters."
        }
        val plaintextBytes = serializePayload(payload).toByteArray(Charsets.UTF_8)
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val key = deriveAesKey(passphrase, salt, KDF_ITERATIONS)

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        val aad = "$MAGIC:$FORMAT_VERSION".toByteArray(Charsets.UTF_8)
        cipher.updateAAD(aad)
        val ciphertext = cipher.doFinal(plaintextBytes)

        val encoder = Base64.getEncoder()
        return JSONObject().apply {
            put("magic", MAGIC)
            put("formatVersion", FORMAT_VERSION)
            put("kdf", "PBKDF2WithHmacSHA256")
            put("iterations", KDF_ITERATIONS)
            put("cipher", "AES/GCM/NoPadding")
            put("salt", encoder.encodeToString(salt))
            put("iv", encoder.encodeToString(iv))
            put("ciphertext", encoder.encodeToString(ciphertext))
        }.toString(2)
    }

    fun decrypt(encryptedEnvelopeJson: String, passphrase: String): BackupPayload {
        require(passphrase.isNotEmpty()) { "Passphrase is required to decrypt backup." }
        val envelope = JSONObject(encryptedEnvelopeJson)
        val magic = envelope.optString("magic")
        require(magic == MAGIC) { "Unrecognized backup format header." }
        val version = envelope.optInt("formatVersion", -1)
        require(version == FORMAT_VERSION) { "Unsupported backup format version: $version" }

        val iterations = envelope.optInt("iterations", KDF_ITERATIONS).coerceIn(50_000, 600_000)
        val decoder = Base64.getDecoder()
        val salt = decoder.decode(envelope.getString("salt"))
        val iv = decoder.decode(envelope.getString("iv"))
        val ciphertext = decoder.decode(envelope.getString("ciphertext"))

        val key = deriveAesKey(passphrase, salt, iterations)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD("$MAGIC:$version".toByteArray(Charsets.UTF_8))

        val plaintext = try {
            String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        } catch (_: Exception) {
            throw IllegalArgumentException("Incorrect passphrase or corrupted/tampered backup file.")
        }
        return deserializePayload(plaintext)
    }

    private fun deriveAesKey(passphrase: String, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, iterations, KEY_LENGTH_BITS)
        return try {
            val encoded = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(spec).encoded
            SecretKeySpec(encoded, "AES")
        } finally {
            spec.clearPassword()
        }
    }

    fun serializePayload(payload: BackupPayload): String {
        val prefsObj = JSONObject().apply {
            put("themeMode", payload.preferences.themeMode.name)
            put("accentPalette", payload.preferences.accentPalette.name)
            put("routingMode", payload.preferences.routingMode.name)
            if (payload.preferences.defaultSimSubscriptionId != null) {
                put("defaultSimSubscriptionId", payload.preferences.defaultSimSubscriptionId)
            }
            put("backgroundSipEnabled", payload.preferences.backgroundSipEnabled)
            put("vibrationEnabled", payload.preferences.vibrationEnabled)
            put("ringtoneUri", payload.preferences.ringtoneUri ?: JSONObject.NULL)
            put("preferBluetoothAudio", payload.preferences.preferBluetoothAudio)
            put("dialPadHapticsEnabled", payload.preferences.dialPadHapticsEnabled)
            put("sessionTimeoutSeconds", payload.preferences.sessionTimeoutSeconds)
            put("maskSensitiveInfo", payload.preferences.maskSensitiveInfo)
        }

        val sipArr = JSONArray()
        payload.sipAccounts.forEach { item ->
            val cfg = item.config
            sipArr.put(
                JSONObject().apply {
                    put("profileLabel", cfg.profileLabel)
                    put("displayName", cfg.displayName)
                    put("username", cfg.username)
                    put("authUsername", cfg.authUsername)
                    put("domain", cfg.domain)
                    put("port", cfg.port)
                    put("transport", cfg.transport.name)
                    put("stunServer", cfg.stunServer)
                    put("turnServer", cfg.turnServer)
                    put("iceEnabled", cfg.iceEnabled)
                    put("srtpEnabled", cfg.srtpEnabled)
                    put("expiresSeconds", cfg.expiresSeconds)
                    put("autoRegister", cfg.autoRegister)
                    put("enabled", cfg.enabled)
                    put("isActive", cfg.isActive)
                    if (!item.encryptedOnlyPassword.isNullOrEmpty()) {
                        put("password", item.encryptedOnlyPassword)
                    }
                }
            )
        }

        val contactsArr = JSONArray()
        payload.contacts.forEach { c ->
            contactsArr.put(
                JSONObject().apply {
                    put("name", c.name)
                    put("phoneNumber", c.phoneNumber)
                    put("sipUri", c.sipUri)
                    put("groupName", c.groupName)
                    put("isFavorite", c.isFavorite)
                    if (c.speedDialSlot != null) put("speedDialSlot", c.speedDialSlot)
                    put("preferredRouteType", c.preferredRouteType ?: JSONObject.NULL)
                    if (c.preferredSimSubscriptionId != null) put("preferredSimSubscriptionId", c.preferredSimSubscriptionId)
                    if (c.preferredSipAccountId != null) put("preferredSipAccountId", c.preferredSipAccountId)
                    put("notes", c.notes)
                }
            )
        }

        return JSONObject().apply {
            put("schemaVersion", payload.schemaVersion)
            put("exportedAtMillis", payload.exportedAtMillis)
            put("preferences", prefsObj)
            put("sipAccounts", sipArr)
            put("contacts", contactsArr)
        }.toString()
    }

    fun deserializePayload(rawJson: String): BackupPayload {
        val root = JSONObject(rawJson)
        val pObj = root.getJSONObject("preferences")
        val prefs = SoftphonePreferences(
            themeMode = ThemeMode.entries.firstOrNull { it.name == pObj.optString("themeMode") } ?: ThemeMode.AMOLED,
            accentPalette = AccentPalette.entries.firstOrNull { it.name == pObj.optString("accentPalette") } ?: AccentPalette.SIGNAL_TEAL,
            routingMode = RoutingMode.entries.firstOrNull { it.name == pObj.optString("routingMode") } ?: RoutingMode.ASK_EVERY_TIME,
            defaultSimSubscriptionId = if (pObj.has("defaultSimSubscriptionId") && !pObj.isNull("defaultSimSubscriptionId")) {
                pObj.optInt("defaultSimSubscriptionId")
            } else null,
            backgroundSipEnabled = pObj.optBoolean("backgroundSipEnabled", false),
            vibrationEnabled = pObj.optBoolean("vibrationEnabled", true),
            ringtoneUri = pObj.optString("ringtoneUri").takeIf { it.isNotBlank() && it != "null" },
            preferBluetoothAudio = pObj.optBoolean("preferBluetoothAudio", true),
            dialPadHapticsEnabled = pObj.optBoolean("dialPadHapticsEnabled", true),
            sessionTimeoutSeconds = pObj.optInt("sessionTimeoutSeconds", 300),
            maskSensitiveInfo = pObj.optBoolean("maskSensitiveInfo", false),
        )

        val sipArr = root.optJSONArray("sipAccounts") ?: JSONArray()
        val sipAccounts = buildList {
            for (i in 0 until sipArr.length()) {
                val obj = sipArr.optJSONObject(i) ?: continue
                val transport = SipTransport.entries.firstOrNull { it.name == obj.optString("transport") } ?: SipTransport.TLS
                val pwd = obj.optString("password").takeIf { it.isNotEmpty() }
                add(
                    BackupSipProfile(
                        config = SipAccountConfig(
                            id = 0,
                            profileLabel = obj.optString("profileLabel", ""),
                            displayName = obj.optString("displayName", ""),
                            username = obj.optString("username", ""),
                            authUsername = obj.optString("authUsername", ""),
                            domain = obj.optString("domain", ""),
                            port = obj.optInt("port", transport.defaultPort).coerceIn(1, 65535),
                            transport = transport,
                            stunServer = obj.optString("stunServer", "stun.l.google.com:19302"),
                            turnServer = obj.optString("turnServer", ""),
                            iceEnabled = obj.optBoolean("iceEnabled", false),
                            srtpEnabled = obj.optBoolean("srtpEnabled", false),
                            expiresSeconds = obj.optInt("expiresSeconds", 300).coerceIn(60, 3600),
                            autoRegister = obj.optBoolean("autoRegister", true),
                            enabled = obj.optBoolean("enabled", false),
                            isActive = obj.optBoolean("isActive", i == 0),
                            hasStoredPassword = pwd != null,
                        ),
                        encryptedOnlyPassword = pwd,
                    )
                )
            }
        }

        val contactsArr = root.optJSONArray("contacts") ?: JSONArray()
        val contacts = buildList {
            for (i in 0 until contactsArr.length()) {
                val obj = contactsArr.optJSONObject(i) ?: continue
                add(
                    ContactEntity(
                        id = 0,
                        name = obj.optString("name", ""),
                        phoneNumber = obj.optString("phoneNumber", ""),
                        sipUri = obj.optString("sipUri", ""),
                        groupName = obj.optString("groupName", "General"),
                        isFavorite = obj.optBoolean("isFavorite", false),
                        speedDialSlot = if (obj.has("speedDialSlot") && !obj.isNull("speedDialSlot")) obj.optInt("speedDialSlot") else null,
                        preferredRouteType = obj.optString("preferredRouteType").takeIf { it.isNotBlank() && it != "null" },
                        preferredSimSubscriptionId = if (obj.has("preferredSimSubscriptionId") && !obj.isNull("preferredSimSubscriptionId")) {
                            obj.optInt("preferredSimSubscriptionId")
                        } else null,
                        preferredSipAccountId = if (obj.has("preferredSipAccountId") && !obj.isNull("preferredSipAccountId")) {
                            obj.optInt("preferredSipAccountId")
                        } else null,
                        notes = obj.optString("notes", ""),
                    )
                )
            }
        }

        return BackupPayload(
            schemaVersion = root.optInt("schemaVersion", BackupPayload.CURRENT_SCHEMA_VERSION),
            exportedAtMillis = root.optLong("exportedAtMillis", System.currentTimeMillis()),
            preferences = prefs,
            sipAccounts = sipAccounts,
            contacts = contacts,
        )
    }
}

class EncryptedBackupManager(
    private val repository: SoftphoneRepository,
    private val preferencesStore: SettingsPreferencesStore,
) {
    suspend fun createEncryptedBackup(
        passphrase: String,
        includeSipPasswords: Boolean = false,
    ): String {
        val prefs = preferencesStore.getSnapshot()
        val contacts = repository.getAllContactsSnapshot()
        val sipProfiles = repository.getAllSipAccountsWithPasswords(includePasswords = includeSipPasswords)
            .map { (cfg, pwd) -> BackupSipProfile(config = cfg, encryptedOnlyPassword = pwd) }

        val payload = BackupPayload(
            preferences = prefs,
            sipAccounts = sipProfiles,
            contacts = contacts,
        )
        return EncryptedBackupCrypto.encrypt(payload, passphrase)
    }

    /**
     * Restores an encrypted backup non-destructively: merges/preserves existing contacts without
     * duplicates, restores preferences, and re-encrypts any included SIP passwords directly into
     * Android Keystore.
     */
    suspend fun restoreEncryptedBackup(
        encryptedContent: String,
        passphrase: String,
    ): BackupRestoreSummary {
        val payload = EncryptedBackupCrypto.decrypt(encryptedContent, passphrase)
        preferencesStore.restorePreferences(payload.preferences)

        var sipRestored = 0
        var hadPasswords = false
        payload.sipAccounts.forEach { profile ->
            if (profile.config.isConfigured) {
                if (!profile.encryptedOnlyPassword.isNullOrEmpty()) hadPasswords = true
                repository.saveSipAccount(
                    config = profile.config,
                    newPassword = profile.encryptedOnlyPassword,
                    makeActive = profile.config.isActive,
                )
                sipRestored++
            }
        }

        val addedContacts = repository.importContacts(payload.contacts)
        val favoritesCount = payload.contacts.count { it.isFavorite }

        return BackupRestoreSummary(
            sipProfilesRestored = sipRestored,
            contactsRestored = addedContacts,
            favoritesRestored = favoritesCount,
            preferencesRestored = true,
            passwordsIncluded = hadPasswords,
        )
    }
}
