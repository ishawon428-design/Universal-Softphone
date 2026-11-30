package com.example.core.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface ContactDao {
    @Query("SELECT * FROM contacts ORDER BY isFavorite DESC, name COLLATE NOCASE ASC")
    fun observeAllContacts(): Flow<List<ContactEntity>>

    @Query("SELECT * FROM contacts WHERE isFavorite = 1 ORDER BY name COLLATE NOCASE ASC")
    fun observeFavorites(): Flow<List<ContactEntity>>

    @Query("SELECT * FROM contacts WHERE speedDialSlot = :slot LIMIT 1")
    suspend fun getBySpeedDialSlot(slot: Int): ContactEntity?

    @Query("SELECT * FROM contacts WHERE phoneNumber = :number OR sipUri = :number LIMIT 1")
    suspend fun findByNumberOrSip(number: String): ContactEntity?

    @Query("SELECT * FROM contacts WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): ContactEntity?

    @Query("SELECT * FROM contacts ORDER BY name COLLATE NOCASE ASC")
    suspend fun getAllSnapshot(): List<ContactEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(contact: ContactEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(contacts: List<ContactEntity>)

    @Update
    suspend fun update(contact: ContactEntity)

    @Query("UPDATE contacts SET speedDialSlot = NULL WHERE speedDialSlot = :slot")
    suspend fun clearSpeedDialSlot(slot: Int)

    @Query("DELETE FROM contacts WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM contacts")
    suspend fun deleteAll()
}

@Dao
interface CallRecordDao {
    @Query("SELECT * FROM call_records ORDER BY timestampMillis DESC")
    fun observeAllRecords(): Flow<List<CallRecordEntity>>

    @Query("SELECT * FROM call_records ORDER BY timestampMillis DESC")
    suspend fun getAllSnapshot(): List<CallRecordEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(record: CallRecordEntity): Long

    @Query("UPDATE call_records SET note = :note WHERE id = :id")
    suspend fun updateNote(id: Long, note: String)

    @Query("UPDATE call_records SET reminderAtMillis = :reminderAtMillis, reminderLabel = :label WHERE id = :id")
    suspend fun updateReminder(id: Long, reminderAtMillis: Long?, label: String?)

    @Query("DELETE FROM call_records WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM call_records")
    suspend fun deleteAll()
}

@Dao
interface SipAccountDao {
    @Query("SELECT * FROM sip_accounts WHERE id = 1 LIMIT 1")
    fun observePrimaryAccount(): Flow<SipAccountEntity?>

    @Query("SELECT * FROM sip_accounts WHERE id = 1 LIMIT 1")
    suspend fun getPrimaryAccount(): SipAccountEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(account: SipAccountEntity)

    @Query("DELETE FROM sip_accounts")
    suspend fun deleteAll()
}
