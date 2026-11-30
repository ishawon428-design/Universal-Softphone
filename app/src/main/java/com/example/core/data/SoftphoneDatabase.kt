package com.example.core.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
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
    ],
    version = 1,
    exportSchema = false,
)
abstract class SoftphoneDatabase : RoomDatabase() {
    abstract fun contactDao(): ContactDao
    abstract fun callRecordDao(): CallRecordDao
    abstract fun sipAccountDao(): SipAccountDao

    companion object {
        fun build(context: Context): SoftphoneDatabase = Room.databaseBuilder(
            context.applicationContext,
            SoftphoneDatabase::class.java,
            "universal_softphone.db"
        ).fallbackToDestructiveMigration(dropAllTables = true).build()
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

    val contactsFlow: Flow<List<ContactEntity>> = contactDao.observeAllContacts()
    val favoritesFlow: Flow<List<ContactEntity>> = contactDao.observeFavorites()
    val callRecordsFlow: Flow<List<CallRecordEntity>> = callRecordDao.observeAllRecords()

    val sipAccountFlow: Flow<SipAccountConfig> = sipAccountDao.observePrimaryAccount().map { entity ->
        val hasPwd = credentialStore.hasSipPassword()
        entity?.toDomain(hasStoredPassword = hasPwd) ?: SipAccountConfig(hasStoredPassword = hasPwd)
    }

    suspend fun getSipAccountWithPassword(): Pair<SipAccountConfig, String?> {
        val hasPwd = credentialStore.hasSipPassword()
        val config = sipAccountDao.getPrimaryAccount()?.toDomain(hasPwd)
            ?: SipAccountConfig(hasStoredPassword = hasPwd)
        val password = credentialStore.getSipPassword()
        return config to password
    }

    suspend fun saveSipAccount(config: SipAccountConfig, newPassword: String?) {
        sipAccountDao.upsert(SipAccountEntity.fromDomain(config))
        if (newPassword != null) {
            if (newPassword.isEmpty()) {
                credentialStore.clearSipPassword()
            } else {
                credentialStore.saveSipPassword(newPassword)
            }
        }
    }

    suspend fun deleteSipAccount() {
        sipAccountDao.deleteAll()
        credentialStore.clearSipPassword()
    }

    suspend fun upsertContact(contact: ContactEntity): Long {
        if (contact.speedDialSlot != null) {
            contactDao.clearSpeedDialSlot(contact.speedDialSlot)
        }
        return contactDao.upsert(contact.copy(updatedAtMillis = System.currentTimeMillis()))
    }

    suspend fun importContacts(contacts: List<ContactEntity>) {
        if (contacts.isEmpty()) return
        val existing = contactDao.getAllSnapshot()
        val existingKeys = existing.map {
            "${it.name.lowercase()}|${it.phoneNumber.filter { ch -> ch.isDigit() }}"
        }.toSet()
        val fresh = contacts.filter { c ->
            val key = "${c.name.lowercase()}|${c.phoneNumber.filter { ch -> ch.isDigit() }}"
            key !in existingKeys
        }
        if (fresh.isNotEmpty()) {
            contactDao.insertAll(fresh)
        }
    }

    suspend fun getContactBySpeedDial(slot: Int): ContactEntity? = contactDao.getBySpeedDialSlot(slot)

    suspend fun findContactForAddress(address: String): ContactEntity? {
        val exact = contactDao.findByNumberOrSip(address)
        if (exact != null) return exact
        val digits = address.filter { it.isDigit() }
        if (digits.length < 4) return null
        return contactDao.getAllSnapshot().firstOrNull { contact ->
            val cDigits = contact.phoneNumber.filter { it.isDigit() }
            cDigits.length >= 4 && (cDigits.endsWith(digits) || digits.endsWith(cDigits))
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

    suspend fun secureWipeAllLocalData() {
        contactDao.deleteAll()
        callRecordDao.deleteAll()
        sipAccountDao.deleteAll()
        credentialStore.secureWipeAll()
        preferencesStore.clearAll()
    }
}
