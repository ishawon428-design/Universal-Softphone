package com.example.contacts

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.data.CallRecordEntity
import com.example.core.data.ContactEntity
import com.example.core.data.SoftphoneRepository
import com.example.core.model.CallDirection
import com.example.core.model.CallStatus
import com.example.core.model.RouteType
import com.example.core.model.SimSubscriptionInfo
import com.example.core.model.SipAccountConfig
import com.example.dialer.T9Matcher
import com.example.notifications.CallReminderScheduler
import com.example.telephony.SimDiscoveryManager
import com.example.telephony.SimDiscoveryState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class ContactsUiState(
    val query: String = "",
    val selectedGroup: String = "All",
    val groups: List<String> = listOf("All"),
    val favorites: List<ContactEntity> = emptyList(),
    val recentContacts: List<ContactEntity> = emptyList(),
    val filteredContacts: List<ContactEntity> = emptyList(),
    val allContacts: List<ContactEntity> = emptyList(),
    val callRecords: List<CallRecordEntity> = emptyList(),
    val duplicateClusters: List<DuplicateContactCluster> = emptyList(),
    val activeSims: List<SimSubscriptionInfo> = emptyList(),
    val sipAccounts: List<SipAccountConfig> = emptyList(),
    val isImporting: Boolean = false,
)

class ContactsViewModel(
    private val repository: SoftphoneRepository,
    private val simDiscoveryManager: SimDiscoveryManager,
    private val callReminderScheduler: CallReminderScheduler,
) : ViewModel() {

    private val _query = MutableStateFlow("")
    private val _selectedGroup = MutableStateFlow("All")
    private val _isImporting = MutableStateFlow(false)

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    private val filterSliceFlow = combine(
        repository.contactsFlow,
        repository.callRecordsFlow,
        _query,
        _selectedGroup,
        _isImporting,
    ) { allContacts, callRecords, query, group, importing ->
        val groups = listOf("All") + allContacts.map { it.groupName.ifBlank { "General" } }.distinct().sorted()
        val groupFiltered = if (group == "All") allContacts else allContacts.filter { it.groupName == group }
        val finalFiltered = if (query.isBlank()) {
            groupFiltered
        } else {
            val t9Matches = T9Matcher.filterContacts(groupFiltered, query)
            val noteMatches = groupFiltered.filter {
                it.notes.contains(query, ignoreCase = true) || it.groupName.contains(query, ignoreCase = true)
            }
            (t9Matches + noteMatches).distinctBy { it.id }
        }
        val favs = allContacts.filter { it.isFavorite }
        val recents = resolveRecentContacts(allContacts, callRecords)
        val duplicates = ContactDuplicateDetector.findDuplicateClusters(allContacts)

        ContactsFilterSlice(
            query = query,
            selectedGroup = if (group in groups) group else "All",
            groups = groups,
            favorites = favs,
            recentContacts = recents,
            filteredContacts = finalFiltered,
            allContacts = allContacts,
            callRecords = callRecords,
            duplicateClusters = duplicates,
            isImporting = importing,
        )
    }

    val uiState: StateFlow<ContactsUiState> = combine(
        filterSliceFlow,
        simDiscoveryManager.state,
        repository.sipAccountsFlow,
    ) { slice, simState, sipAccounts ->
        val sims = (simState as? SimDiscoveryState.Ready)?.subscriptions.orEmpty()
        ContactsUiState(
            query = slice.query,
            selectedGroup = slice.selectedGroup,
            groups = slice.groups,
            favorites = slice.favorites,
            recentContacts = slice.recentContacts,
            filteredContacts = slice.filteredContacts,
            allContacts = slice.allContacts,
            callRecords = slice.callRecords,
            duplicateClusters = slice.duplicateClusters,
            activeSims = sims,
            sipAccounts = sipAccounts,
            isImporting = slice.isImporting,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = ContactsUiState(),
    )

    fun observeContact(contactId: Long): Flow<ContactEntity?> = repository.observeContactById(contactId)

    fun setQuery(value: String) {
        _query.value = value
    }

    fun selectGroup(group: String) {
        _selectedGroup.value = group
    }

    fun saveContact(contact: ContactEntity) {
        viewModelScope.launch {
            if (contact.id == 0L) {
                val existing = repository.getAllContactsSnapshot()
                val phoneKey = ContactDuplicateDetector.normalizePhoneKey(contact.phoneNumber)
                val sipKey = contact.sipUri.trim().lowercase()
                val duplicate = existing.firstOrNull { c ->
                    (phoneKey != null && ContactDuplicateDetector.normalizePhoneKey(c.phoneNumber) == phoneKey) ||
                        (sipKey.isNotBlank() && c.sipUri.trim().lowercase() == sipKey)
                }
                if (duplicate != null) {
                    repository.mergeContacts(duplicate, contact)
                    _messages.emit("Merged into existing contact '${duplicate.name}' to avoid duplicate.")
                    return@launch
                }
            }
            repository.upsertContact(contact)
            _messages.emit("Saved ${contact.name}")
        }
    }

    fun mergeDuplicateCluster(cluster: DuplicateContactCluster) {
        viewModelScope.launch {
            var currentPrimary = cluster.primary
            for (dup in cluster.duplicates) {
                currentPrimary = repository.mergeContacts(currentPrimary, dup)
            }
            _messages.emit("Merged ${cluster.duplicates.size + 1} duplicate entries into ${currentPrimary.name}.")
        }
    }

    fun scheduleContactReminder(contact: ContactEntity, triggerAtMillis: Long, note: String) {
        viewModelScope.launch {
            val number = contact.phoneNumber.ifBlank { contact.sipUri }
            val recordId = repository.recordCall(
                CallRecordEntity(
                    number = number,
                    displayName = contact.name,
                    timestampMillis = System.currentTimeMillis(),
                    durationSeconds = 0L,
                    direction = CallDirection.OUTGOING.name,
                    status = CallStatus.INITIATED_HANDED_OFF.name,
                    routeType = if (contact.phoneNumber.isBlank() && contact.sipUri.isNotBlank()) RouteType.SIP.name else RouteType.SIM.name,
                    routeLabel = "Reminder",
                    note = note.trim(),
                    reminderAtMillis = triggerAtMillis,
                    reminderLabel = note.trim().ifBlank { "Call back ${contact.name}" },
                )
            )
            val scheduled = callReminderScheduler.scheduleReminder(
                reminderId = recordId.toInt(),
                triggerAtMillis = triggerAtMillis,
                displayName = contact.name,
                number = number,
                note = note.trim(),
            )
            _messages.emit(
                if (scheduled) "Call-back reminder scheduled for ${contact.name}."
                else "Reminder saved locally (device alarm service unavailable)."
            )
        }
    }

    fun toggleFavorite(contact: ContactEntity) {
        viewModelScope.launch {
            repository.upsertContact(contact.copy(isFavorite = !contact.isFavorite))
        }
    }

    fun deleteContact(contact: ContactEntity) {
        viewModelScope.launch {
            repository.deleteContact(contact.id)
            _messages.emit("Removed ${contact.name}")
        }
    }

    fun importFromDevice(context: Context) {
        viewModelScope.launch {
            _isImporting.value = true
            val imported = ContactPortability.importDeviceContacts(context)
            val addedCount = repository.importContacts(imported)
            _isImporting.value = false
            _messages.emit(
                when {
                    imported.isEmpty() -> "No phone contacts found on device."
                    addedCount == 0 -> "All ${imported.size} device contacts are already saved (duplicates skipped)."
                    else -> "Imported $addedCount new contact(s) (${imported.size - addedCount} duplicate(s) skipped)."
                }
            )
        }
    }

    suspend fun buildVCardExport(): String {
        val all = repository.getAllContactsSnapshot()
        return ContactPortability.exportContactsToVCard(all)
    }

    private fun resolveRecentContacts(
        contacts: List<ContactEntity>,
        records: List<CallRecordEntity>,
    ): List<ContactEntity> {
        if (contacts.isEmpty() || records.isEmpty()) return emptyList()
        val result = mutableListOf<ContactEntity>()
        val seenIds = mutableSetOf<Long>()
        for (rec in records) {
            val recDigits = rec.number.filter(Char::isDigit)
            val match = contacts.firstOrNull { c ->
                c.id !in seenIds && (
                    (c.sipUri.isNotBlank() && c.sipUri.equals(rec.number, ignoreCase = true)) ||
                        (recDigits.length >= 4 && c.phoneNumber.filter(Char::isDigit).let { cd ->
                            cd.length >= 4 && (cd.endsWith(recDigits) || recDigits.endsWith(cd))
                        })
                    )
            }
            if (match != null) {
                result.add(match)
                seenIds.add(match.id)
                if (result.size >= 8) break
            }
        }
        return result
    }

    private data class ContactsFilterSlice(
        val query: String,
        val selectedGroup: String,
        val groups: List<String>,
        val favorites: List<ContactEntity>,
        val recentContacts: List<ContactEntity>,
        val filteredContacts: List<ContactEntity>,
        val allContacts: List<ContactEntity>,
        val callRecords: List<CallRecordEntity>,
        val duplicateClusters: List<DuplicateContactCluster>,
        val isImporting: Boolean,
    )
}
