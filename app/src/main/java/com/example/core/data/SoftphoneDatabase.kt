package com.example.core.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.core.model.SipAccountConfig
import com.example.core.preferences.SettingsPreferencesStore
import com.example.core.security.SecureCredentialStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

@Database(
    entities = [
        ContactEntity::class,
        CallRecordEntity::class,
        SipAccountEntity::class,
        CallQualityRecordEntity::class,
        CommercialAccountEntity::class,
        PurchaseHistoryEntity::class,
    ],
    version = 4,
    exportSchema = false,
)
abstract class SoftphoneDatabase : RoomDatabase() {
    abstract fun contactDao(): ContactDao
    abstract fun callRecordDao(): CallRecordDao
    abstract fun sipAccountDao(): SipAccountDao
    abstract fun callQualityDao(): CallQualityDao
    abstract fun commercialAccountDao(): CommercialAccountDao
    abstract fun purchaseHistoryDao(): PurchaseHistoryDao

    companion object {
        /**
         * Non-destructive migration from v1 to v2 that preserves all existing user contacts,
         * call history records, and SIP accounts.
         */
        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE contacts ADD COLUMN preferredSipAccountId INTEGER")
                db.execSQL("ALTER TABLE sip_accounts ADD COLUMN profileLabel TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE sip_accounts ADD COLUMN isActive INTEGER NOT NULL DEFAULT 1")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `call_quality_history` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `callId` TEXT NOT NULL,
                        `remoteDisplay` TEXT NOT NULL,
                        `routeLabel` TEXT NOT NULL,
                        `timestampMillis` INTEGER NOT NULL,
                        `durationSeconds` INTEGER NOT NULL,
                        `qualityTier` TEXT NOT NULL,
                        `codec` TEXT,
                        `rttMs` INTEGER,
                        `jitterMs` REAL,
                        `packetLossPercent` REAL,
                        `networkType` TEXT NOT NULL,
                        `signalSummary` TEXT NOT NULL,
                        `hadNetworkChangeWarning` INTEGER NOT NULL,
                        `sipResponseCode` INTEGER
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_call_quality_history_timestampMillis` ON `call_quality_history` (`timestampMillis`)"
                )
            }
        }

        /**
         * Non-destructive migration from v2 to v3 adding commercial licensing, business customer
         * profiles, company branding configuration, and verified purchase history without altering
         * any existing contacts, call logs, quality history, or SIP profiles.
         */
        val MIGRATION_2_3: Migration = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `commercial_account` (
                        `id` INTEGER NOT NULL,
                        `edition` TEXT NOT NULL,
                        `planType` TEXT NOT NULL,
                        `status` TEXT NOT NULL,
                        `distributionChannel` TEXT NOT NULL,
                        `maskedLicenseKey` TEXT,
                        `verificationEndpoint` TEXT NOT NULL,
                        `activatedAtMillis` INTEGER,
                        `expiresAtMillis` INTEGER,
                        `lastVerifiedAtMillis` INTEGER,
                        `lastErrorMessage` TEXT,
                        `organizationName` TEXT NOT NULL,
                        `accountEmail` TEXT NOT NULL,
                        `adminContactName` TEXT NOT NULL,
                        `seatCount` INTEGER NOT NULL,
                        `enforceAppLockPolicy` INTEGER NOT NULL,
                        `enforceTlsWarningPolicy` INTEGER NOT NULL,
                        `defaultMaskSensitiveInfo` INTEGER NOT NULL,
                        `brandingEnabled` INTEGER NOT NULL,
                        `companyDisplayTitle` TEXT NOT NULL,
                        `customTagline` TEXT NOT NULL,
                        `brandAccent` TEXT NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `purchase_history` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `orderId` TEXT NOT NULL,
                        `planType` TEXT NOT NULL,
                        `channel` TEXT NOT NULL,
                        `status` TEXT NOT NULL,
                        `timestampMillis` INTEGER NOT NULL,
                        `expiresAtMillis` INTEGER,
                        `detail` TEXT NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_purchase_history_timestampMillis` ON `purchase_history` (`timestampMillis`)"
                )
            }
        }

        /**
         * Non-destructive migration from v3 to v4 adding support for multiple phone numbers per contact
         * while preserving all existing contacts, call logs, quality history, SIP profiles, and licenses.
         */
        val MIGRATION_3_4: Migration = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE contacts ADD COLUMN additionalPhoneNumbers TEXT NOT NULL DEFAULT ''")
            }
        }

        fun build(context: Context): SoftphoneDatabase = Room.databaseBuilder(
            context.applicationContext,
            SoftphoneDatabase::class.java,
            "universal_softphone.db"
        ).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4).build()
    }
}

class SoftphoneRepository(
    private val database: SoftphoneDatabase,
    private val credentialStore: SecureCredentialStore,
    private val preferencesStore: SettingsPreferencesStore,
) {
    private val contactDao = database.contactDao()
    private val callRecordDao = database.callRecordDao()
    private val sipAccountDao = database.sipAccountDao()
    private val callQualityDao = database.callQualityDao()
    private val commercialAccountDao = database.commercialAccountDao()
    private val purchaseHistoryDao = database.purchaseHistoryDao()

    val contactsFlow: Flow<List<ContactEntity>> = contactDao.observeAllContacts()
    val favoritesFlow: Flow<List<ContactEntity>> = contactDao.observeFavorites()
    val callRecordsFlow: Flow<List<CallRecordEntity>> = callRecordDao.observeAllRecords()
    val callQualityHistoryFlow: Flow<List<CallQualityRecordEntity>> = callQualityDao.observeRecentQualityRecords()

    val sipAccountsFlow: Flow<List<SipAccountConfig>> = sipAccountDao.observeAllAccounts().map { list ->
        list.map { entity ->
            entity.toDomain(hasStoredPassword = credentialStore.hasSipPassword(entity.id))
        }
    }

    val sipAccountFlow: Flow<SipAccountConfig> = sipAccountDao.observePrimaryAccount().map { entity ->
        if (entity != null) {
            entity.toDomain(hasStoredPassword = credentialStore.hasSipPassword(entity.id))
        } else {
            val hasPwd = credentialStore.hasSipPassword(1)
            SipAccountConfig(id = 0, hasStoredPassword = hasPwd)
        }
    }

    fun observeContactById(id: Long): Flow<ContactEntity?> = contactDao.observeById(id)

    suspend fun getAllSipAccountsWithPasswords(includePasswords: Boolean): List<Pair<SipAccountConfig, String?>> {
        return sipAccountDao.getAllAccounts().map { entity ->
            val hasPwd = credentialStore.hasSipPassword(entity.id)
            val pwd = if (includePasswords && hasPwd) credentialStore.getSipPassword(entity.id) else null
            entity.toDomain(hasStoredPassword = hasPwd) to pwd
        }
    }

    suspend fun getSipAccountWithPassword(accountId: Int? = null): Pair<SipAccountConfig, String?> {
        val entity = if (accountId != null) {
            sipAccountDao.getById(accountId)
        } else {
            sipAccountDao.getActiveAccount() ?: sipAccountDao.getPrimaryAccount()
        }
        if (entity == null) {
            val hasPwd = credentialStore.hasSipPassword(1)
            return SipAccountConfig(id = 0, hasStoredPassword = hasPwd) to credentialStore.getSipPassword(1)
        }
        val hasPwd = credentialStore.hasSipPassword(entity.id)
        val pwd = credentialStore.getSipPassword(entity.id)
        return entity.toDomain(hasStoredPassword = hasPwd) to pwd
    }

    suspend fun saveSipAccount(
        config: SipAccountConfig,
        newPassword: String?,
        makeActive: Boolean = config.isActive,
    ): SipAccountConfig {
        val existingCount = sipAccountDao.getAllAccounts().size
        val shouldActivate = makeActive || existingCount == 0
        val savedId = sipAccountDao.upsertAndOptionallyActivate(
            account = SipAccountEntity.fromDomain(config.copy(isActive = shouldActivate)),
            makeActive = shouldActivate,
        )
        if (newPassword != null) {
            if (newPassword.isEmpty()) {
                credentialStore.clearSipPassword(savedId)
            } else {
                credentialStore.saveSipPassword(newPassword, savedId)
            }
        }
        val hasPwd = credentialStore.hasSipPassword(savedId)
        return config.copy(id = savedId, isActive = shouldActivate, hasStoredPassword = hasPwd)
    }

    suspend fun setActiveSipAccount(accountId: Int): Pair<SipAccountConfig, String?>? {
        val target = sipAccountDao.getById(accountId) ?: return null
        sipAccountDao.markOnlyActive(accountId)
        val hasPwd = credentialStore.hasSipPassword(accountId)
        val pwd = credentialStore.getSipPassword(accountId)
        return target.copy(isActive = true).toDomain(hasStoredPassword = hasPwd) to pwd
    }

    suspend fun deleteSipAccount(accountId: Int? = null) {
        if (accountId == null) {
            sipAccountDao.deleteAll()
            credentialStore.clearAllSipPasswords()
        } else {
            sipAccountDao.deleteById(accountId)
            credentialStore.clearSipPassword(accountId)
            val remaining = sipAccountDao.getAllAccounts()
            if (remaining.isNotEmpty() && remaining.none { it.isActive }) {
                sipAccountDao.markOnlyActive(remaining.first().id)
            }
        }
    }

    suspend fun upsertContact(contact: ContactEntity): Long {
        if (contact.speedDialSlot != null) {
            contactDao.clearSpeedDialSlot(contact.speedDialSlot)
        }
        return contactDao.upsert(contact.copy(updatedAtMillis = System.currentTimeMillis()))
    }

    suspend fun importContacts(contacts: List<ContactEntity>): Int {
        if (contacts.isEmpty()) return 0
        val existing = contactDao.getAllSnapshot()
        val existingPhoneDigits = existing
            .map { it.phoneNumber.filter(Char::isDigit) }
            .filter { it.length >= 6 }
            .toMutableSet()
        val existingSipUris = existing
            .map { it.sipUri.trim().lowercase() }
            .filter { it.isNotBlank() }
            .toMutableSet()
        val existingNameKeys = existing
            .map { "${it.name.trim().lowercase()}|${it.phoneNumber.filter(Char::isDigit)}" }
            .toMutableSet()

        val fresh = mutableListOf<ContactEntity>()
        for (c in contacts) {
            val digits = c.phoneNumber.filter(Char::isDigit)
            val sip = c.sipUri.trim().lowercase()
            val key = "${c.name.trim().lowercase()}|$digits"
            val isDuplicate = key in existingNameKeys ||
                (digits.length >= 6 && digits in existingPhoneDigits) ||
                (sip.isNotBlank() && sip in existingSipUris)
            if (!isDuplicate) {
                fresh.add(c)
                existingNameKeys.add(key)
                if (digits.length >= 6) existingPhoneDigits.add(digits)
                if (sip.isNotBlank()) existingSipUris.add(sip)
            }
        }
        if (fresh.isNotEmpty()) {
            contactDao.insertAll(fresh)
        }
        return fresh.size
    }

    suspend fun mergeContacts(primary: ContactEntity, duplicate: ContactEntity): ContactEntity {
        val allNums = (primary.allPhoneNumbers() + duplicate.allPhoneNumbers())
            .distinctBy { it.filter(Char::isDigit).ifBlank { it } }
        val primaryPhone = allNums.firstOrNull().orEmpty()
        val extraPhones = allNums.drop(1).joinToString(", ")

        val merged = primary.copy(
            phoneNumber = primaryPhone,
            additionalPhoneNumbers = extraPhones,
            sipUri = primary.sipUri.ifBlank { duplicate.sipUri },
            groupName = primary.groupName.ifBlank { duplicate.groupName },
            isFavorite = primary.isFavorite || duplicate.isFavorite,
            speedDialSlot = primary.speedDialSlot ?: duplicate.speedDialSlot,
            photoUri = primary.photoUri ?: duplicate.photoUri,
            preferredRouteType = primary.preferredRouteType ?: duplicate.preferredRouteType,
            preferredSimSubscriptionId = primary.preferredSimSubscriptionId ?: duplicate.preferredSimSubscriptionId,
            preferredSipAccountId = primary.preferredSipAccountId ?: duplicate.preferredSipAccountId,
            notes = listOf(primary.notes.trim(), duplicate.notes.trim())
                .filter { it.isNotBlank() }
                .distinct()
                .joinToString("\n"),
            updatedAtMillis = System.currentTimeMillis(),
        )
        contactDao.upsert(merged)
        contactDao.deleteById(duplicate.id)
        return merged
    }

    suspend fun getContactBySpeedDial(slot: Int): ContactEntity? = contactDao.getBySpeedDialSlot(slot)

    suspend fun findContactForAddress(address: String): ContactEntity? {
        val exact = contactDao.findByNumberOrSip(address)
        if (exact != null) return exact
        val digits = address.filter { it.isDigit() }
        if (digits.length < 4) return null
        return contactDao.getAllSnapshot().firstOrNull { contact ->
            contact.allPhoneNumbers().any { num ->
                val cDigits = num.filter { it.isDigit() }
                cDigits.length >= 4 && (cDigits.endsWith(digits) || digits.endsWith(cDigits))
            }
        }
    }

    suspend fun deleteContact(id: Long) = contactDao.deleteById(id)

    suspend fun getAllContactsSnapshot(): List<ContactEntity> = contactDao.getAllSnapshot()

    suspend fun recordCall(record: CallRecordEntity): Long = callRecordDao.insert(record)

    suspend fun updateCallNote(id: Long, note: String) = callRecordDao.updateNote(id, note)

    suspend fun updateCallReminder(id: Long, reminderAtMillis: Long?, label: String?) =
        callRecordDao.updateReminder(id, reminderAtMillis, label)

    suspend fun deleteCallRecord(id: Long) = callRecordDao.deleteById(id)

    suspend fun clearAllCallRecords() = callRecordDao.deleteAll()

    suspend fun getAllCallRecordsSnapshot(): List<CallRecordEntity> = callRecordDao.getAllSnapshot()

    suspend fun recordCallQuality(record: CallQualityRecordEntity): Long = callQualityDao.insert(record)

    suspend fun clearCallQualityHistory() = callQualityDao.deleteAll()

    suspend fun secureWipeAllLocalData() {
        contactDao.deleteAll()
        callRecordDao.deleteAll()
        callQualityDao.deleteAll()
        sipAccountDao.deleteAll()
        commercialAccountDao.deleteAll()
        purchaseHistoryDao.deleteAll()
        credentialStore.secureWipeAll()
        preferencesStore.clearAll()
    }
}
