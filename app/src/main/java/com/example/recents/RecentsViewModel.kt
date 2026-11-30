package com.example.recents

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.contacts.ContactPortability
import com.example.core.data.CallRecordEntity
import com.example.core.data.SoftphoneRepository
import com.example.core.model.CallDirection
import com.example.core.model.RouteType
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class CallHistoryFilter(val label: String) {
    ALL("All"),
    INCOMING("Incoming"),
    OUTGOING("Outgoing"),
    MISSED("Missed"),
    SIM("SIM"),
    SIP("SIP"),
}

data class RecentsUiState(
    val filter: CallHistoryFilter = CallHistoryFilter.ALL,
    val searchQuery: String = "",
    val records: List<CallRecordEntity> = emptyList(),
    val totalCount: Int = 0,
)

class RecentsViewModel(
    private val repository: SoftphoneRepository,
) : ViewModel() {

    private val _filter = MutableStateFlow(CallHistoryFilter.ALL)
    private val _searchQuery = MutableStateFlow("")
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    val uiState: StateFlow<RecentsUiState> = combine(
        repository.callRecordsFlow,
        _filter,
        _searchQuery,
    ) { all, filter, query ->
        val byCategory = when (filter) {
            CallHistoryFilter.ALL -> all
            CallHistoryFilter.INCOMING -> all.filter { it.directionEnum == CallDirection.INCOMING }
            CallHistoryFilter.OUTGOING -> all.filter { it.directionEnum == CallDirection.OUTGOING }
            CallHistoryFilter.MISSED -> all.filter { it.directionEnum == CallDirection.MISSED }
            CallHistoryFilter.SIM -> all.filter { it.routeTypeEnum == RouteType.SIM }
            CallHistoryFilter.SIP -> all.filter { it.routeTypeEnum == RouteType.SIP }
        }
        val trimmed = query.trim().lowercase()
        val finalRecords = if (trimmed.isEmpty()) {
            byCategory
        } else {
            byCategory.filter { rec ->
                rec.number.lowercase().contains(trimmed) ||
                    rec.displayName.orEmpty().lowercase().contains(trimmed) ||
                    rec.note.lowercase().contains(trimmed) ||
                    rec.routeLabel.lowercase().contains(trimmed)
            }
        }
        RecentsUiState(
            filter = filter,
            searchQuery = query,
            records = finalRecords,
            totalCount = all.size,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = RecentsUiState(),
    )

    fun setFilter(filter: CallHistoryFilter) {
        _filter.value = filter
    }

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun saveCallNote(recordId: Long, note: String) {
        viewModelScope.launch {
            repository.updateCallNote(recordId, note.trim())
            _messages.emit("Call note saved")
        }
    }

    fun saveCallReminder(recordId: Long, reminderAtMillis: Long?, label: String?) {
        viewModelScope.launch {
            repository.updateCallReminder(recordId, reminderAtMillis, label?.trim())
            _messages.emit(if (reminderAtMillis != null) "Follow-up reminder saved" else "Reminder cleared")
        }
    }

    fun deleteRecord(recordId: Long) {
        viewModelScope.launch {
            repository.deleteCallRecord(recordId)
            _messages.emit("Call entry deleted")
        }
    }

    fun clearAllHistory() {
        viewModelScope.launch {
            repository.clearAllCallRecords()
            _messages.emit("Call history cleared")
        }
    }

    suspend fun buildCsvExport(): String {
        return ContactPortability.exportCallHistoryToCsv(repository.getAllCallRecordsSnapshot())
    }
}
