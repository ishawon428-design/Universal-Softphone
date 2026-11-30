package com.example.contacts

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.data.ContactEntity
import com.example.core.data.SoftphoneRepository
import com.example.core.model.SimSubscriptionInfo
import com.example.dialer.T9Matcher
import com.example.telephony.SimDiscoveryManager
import com.example.telephony.SimDiscoveryState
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
    val filteredContacts: List<ContactEntity> = emptyList(),
    val activeSims: List<SimSubscriptionInfo> = emptyList(),
    val isImporting: Boolean = false,
)

class ContactsViewModel(
    private val repository: SoftphoneRepository,
    private val simDiscoveryManager: SimDiscoveryManager,
) : ViewModel() {

    private val _query = MutableStateFlow("")
    private val _selectedGroup = MutableStateFlow("All")
    private val _isImporting = MutableStateFlow(false)

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    val uiState: StateFlow<ContactsUiState> = combine(
        repository.contactsFlow,
        _query,
        _selectedGroup,
        simDiscoveryManager.state,
        _isImporting,
    ) { allContacts, query, group, simState, importing ->
        val groups = listOf("All") + allContacts.map { it.groupName.ifBlank { "General" } }.distinct().sorted()
        val groupFiltered = if (group == "All") allContacts else allContacts.filter { it.groupName == group }
        val finalFiltered = if (query.isBlank()) groupFiltered else T9Matcher.filterContacts(groupFiltered, query)
        val favs = allContacts.filter { it.isFavorite }
        val sims = (simState as? SimDiscoveryState.Ready)?.subscriptions.orEmpty()

        ContactsUiState(
            query = query,
            selectedGroup = if (group in groups) group else "All",
            groups = groups,
            favorites = favs,
            filteredContacts = finalFiltered,
            activeSims = sims,
            isImporting = importing,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = ContactsUiState(),
    )

    fun setQuery(value: String) {
        _query.value = value
    }

    fun selectGroup(group: String) {
        _selectedGroup.value = group
    }

    fun saveContact(contact: ContactEntity) {
        viewModelScope.launch {
            repository.upsertContact(contact)
            _messages.emit("Saved ${contact.name}")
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
            repository.importContacts(imported)
            _isImporting.value = false
            _messages.emit(
                if (imported.isEmpty()) "No phone contacts found on device."
                else "Imported ${imported.size} device contact(s)."
            )
        }
    }

    suspend fun buildVCardExport(): String {
        val all = repository.getAllContactsSnapshot()
        return ContactPortability.exportContactsToVCard(all)
    }
}
