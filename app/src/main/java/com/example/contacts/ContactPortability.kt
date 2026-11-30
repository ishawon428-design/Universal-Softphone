package com.example.contacts

import android.content.Context
import android.provider.ContactsContract
import com.example.core.data.CallRecordEntity
import com.example.core.data.ContactEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object ContactPortability {

    /**
     * Imports real contacts from Android ContactsContract.
     * Caller MUST check/request Manifest.permission.READ_CONTACTS first.
     */
    suspend fun importDeviceContacts(context: Context): List<ContactEntity> = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val imported = linkedMapOf<String, ContactEntity>()

        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER,
            ContactsContract.CommonDataKinds.Phone.PHOTO_URI,
            ContactsContract.CommonDataKinds.Phone.STARRED,
        )

        runCatching {
            resolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                projection,
                null,
                null,
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC"
            )?.use { cursor ->
                val nameCol = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val numCol = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                val photoCol = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.PHOTO_URI)
                val starCol = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.STARRED)

                while (cursor.moveToNext()) {
                    val name = if (nameCol >= 0) cursor.getString(nameCol)?.trim().orEmpty() else ""
                    val num = if (numCol >= 0) cursor.getString(numCol)?.trim().orEmpty() else ""
                    val photo = if (photoCol >= 0) cursor.getString(photoCol) else null
                    val starred = if (starCol >= 0) cursor.getInt(starCol) == 1 else false

                    if (name.isNotBlank() && num.isNotBlank()) {
                        val key = "${name.lowercase()}|${num.filter { it.isDigit() }}"
                        if (!imported.containsKey(key)) {
                            imported[key] = ContactEntity(
                                name = name,
                                phoneNumber = num,
                                photoUri = photo,
                                isFavorite = starred,
                                groupName = "Imported",
                            )
                        }
                    }
                }
            }
        }
        imported.values.toList()
    }

    fun exportContactsToVCard(contacts: List<ContactEntity>): String = buildString {
        contacts.forEach { contact ->
            appendLine("BEGIN:VCARD")
            appendLine("VERSION:3.0")
            appendLine("FN:${escapeVCard(contact.name)}")
            if (contact.phoneNumber.isNotBlank()) {
                appendLine("TEL;TYPE=CELL:${contact.phoneNumber}")
            }
            if (contact.sipUri.isNotBlank()) {
                appendLine("IMPP;TYPE=SIP:${contact.sipUri}")
            }
            if (contact.groupName.isNotBlank()) {
                appendLine("CATEGORIES:${escapeVCard(contact.groupName)}")
            }
            if (contact.notes.isNotBlank()) {
                appendLine("NOTE:${escapeVCard(contact.notes)}")
            }
            appendLine("END:VCARD")
        }
    }

    fun exportCallHistoryToCsv(records: List<CallRecordEntity>): String {
        val formatter = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        return buildString {
            appendLine("Timestamp,Name,Number,Direction,Status,DurationSeconds,RouteType,RouteLabel,SipCode,Note")
            records.forEach { r ->
                val dateStr = formatter.format(Date(r.timestampMillis))
                appendLine(
                    listOf(
                        csvEscape(dateStr),
                        csvEscape(r.displayName.orEmpty()),
                        csvEscape(r.number),
                        csvEscape(r.direction),
                        csvEscape(r.status),
                        r.durationSeconds.toString(),
                        csvEscape(r.routeType),
                        csvEscape(r.routeLabel),
                        r.sipResponseCode?.toString().orEmpty(),
                        csvEscape(r.note),
                    ).joinToString(",")
                )
            }
        }
    }

    private fun escapeVCard(value: String): String =
        value.replace("\\", "\\\\").replace("\n", "\\n").replace(";", "\\;").replace(",", "\\,")

    private fun csvEscape(value: String): String {
        val safe = value.replace("\"", "\"\"")
        return "\"$safe\""
    }
}
