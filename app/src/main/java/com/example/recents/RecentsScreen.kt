package com.example.recents

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CallMade
import androidx.compose.material.icons.automirrored.filled.CallMissed
import androidx.compose.material.icons.automirrored.filled.CallReceived
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SimCard
import androidx.compose.material.icons.filled.WifiCalling3
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.data.CallRecordEntity
import com.example.core.model.CallDirection
import com.example.core.model.RouteType
import com.example.core.ui.ContactAvatar
import com.example.core.ui.EmptyStatePanel
import com.example.core.ui.RouteBadgePill
import com.example.core.ui.SectionHeader
import com.example.core.ui.SoftphoneSurfaceCard
import com.example.ui.theme.LocalSoftphoneColors
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecentsScreen(
    viewModel: RecentsViewModel,
    onRedialRecord: (CallRecordEntity) -> Unit,
    onShowSnackbar: (String) -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val ext = LocalSoftphoneColors.current

    var selectedRecord by remember { mutableStateOf<CallRecordEntity?>(null) }
    var showClearConfirm by remember { mutableStateOf(false) }

    val csvExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv")
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val csv = viewModel.buildCsvExport()
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(csv.toByteArray(Charsets.UTF_8))
                    }
                }.onSuccess {
                    onShowSnackbar("Call history exported to CSV.")
                }.onFailure {
                    onShowSnackbar("Failed to write CSV export.")
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        viewModel.messages.collect { onShowSnackbar(it) }
    }

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Spacer(Modifier.height(4.dp))
            SectionHeader(
                title = "Call History",
                subtitle = "${state.totalCount} recorded session(s)",
                icon = Icons.Default.History,
                trailing = {
                    Row {
                        IconButton(
                            onClick = { csvExportLauncher.launch("softphone_call_history.csv") },
                            enabled = state.totalCount > 0,
                            modifier = Modifier.testTag("export_history_button"),
                        ) {
                            Icon(Icons.Default.Download, contentDescription = "Export call history CSV")
                        }
                        IconButton(
                            onClick = { showClearConfirm = true },
                            enabled = state.totalCount > 0,
                            modifier = Modifier.testTag("clear_history_button"),
                        ) {
                            Icon(Icons.Default.DeleteSweep, contentDescription = "Clear call history")
                        }
                    }
                },
            )

            OutlinedTextField(
                value = state.searchQuery,
                onValueChange = viewModel::setSearchQuery,
                placeholder = { Text("Search number, name, route, or note") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("recents_search_input"),
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CallHistoryFilter.entries.forEach { filter ->
                    FilterChip(
                        selected = state.filter == filter,
                        onClick = { viewModel.setFilter(filter) },
                        label = { Text(filter.label) },
                        modifier = Modifier.testTag("recents_filter_${filter.name.lowercase()}"),
                    )
                }
            }

            if (state.records.isEmpty()) {
                EmptyStatePanel(
                    icon = Icons.Default.History,
                    title = "No Call Records Yet",
                    description = "Outgoing SIM calls and incoming/outgoing SIP sessions placed through Universal Softphone are logged here with route metadata, notes, and follow-up reminders.",
                )
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 24.dp),
                ) {
                    items(state.records, key = { it.id }) { record ->
                        val dirIcon = when (record.directionEnum) {
                            CallDirection.INCOMING -> Icons.AutoMirrored.Filled.CallReceived
                            CallDirection.OUTGOING -> Icons.AutoMirrored.Filled.CallMade
                            CallDirection.MISSED -> Icons.AutoMirrored.Filled.CallMissed
                        }
                        val dirTint = when (record.directionEnum) {
                            CallDirection.MISSED -> ext.callMissed
                            CallDirection.INCOMING -> ext.callActive
                            CallDirection.OUTGOING -> MaterialTheme.colorScheme.primary
                        }
                        val routeAccent = if (record.routeTypeEnum == RouteType.SIP) ext.sipAccent else ext.sim1Accent

                        SoftphoneSurfaceCard(
                            onClick = { selectedRecord = record },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("call_record_${record.id}"),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                ContactAvatar(
                                    name = record.displayName ?: record.number,
                                    accentColor = routeAccent,
                                )
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(
                                        text = record.displayName?.ifBlank { record.number } ?: record.number,
                                        style = MaterialTheme.typography.titleMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Icon(
                                            imageVector = dirIcon,
                                            contentDescription = record.direction,
                                            tint = dirTint,
                                            modifier = Modifier.size(14.dp),
                                        )
                                        Text(
                                            text = "${formatTimestamp(record.timestampMillis)} • ${formatDuration(record.durationSeconds)}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        RouteBadgePill(
                                            label = record.routeLabel.ifBlank { record.routeType },
                                            accentColor = routeAccent,
                                            icon = if (record.routeTypeEnum == RouteType.SIP) Icons.Default.WifiCalling3 else Icons.Default.SimCard,
                                        )
                                        if (record.note.isNotBlank()) {
                                            Icon(
                                                imageVector = Icons.Default.EditNote,
                                                contentDescription = "Has call note",
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(16.dp),
                                            )
                                        }
                                        if (record.reminderAtMillis != null) {
                                            Icon(
                                                imageVector = Icons.Default.Alarm,
                                                contentDescription = "Has follow-up reminder",
                                                tint = ext.callHold,
                                                modifier = Modifier.size(15.dp),
                                            )
                                        }
                                    }
                                }
                                IconButton(
                                    onClick = { onRedialRecord(record) },
                                    modifier = Modifier.testTag("redial_${record.id}"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Call,
                                        contentDescription = "Call back ${record.number}",
                                        tint = ext.callActive,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Call Detail / Notes / Reminder Sheet
    selectedRecord?.let { record ->
        var noteText by remember(record.id) { mutableStateOf(record.note) }
        ModalBottomSheet(
            onDismissRequest = { selectedRecord = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surface,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = record.displayName ?: record.number,
                    style = MaterialTheme.typography.titleLarge,
                )
                Text(
                    text = "${record.number} • ${record.direction} • ${record.routeLabel.ifBlank { record.routeType }}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "${formatTimestamp(record.timestampMillis)} • Duration: ${formatDuration(record.durationSeconds)} • Status: ${record.status}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (record.sipResponseCode != null) {
                    Text(
                        text = "SIP Response Code: ${record.sipResponseCode}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }

                OutlinedTextField(
                    value = noteText,
                    onValueChange = { noteText = it },
                    label = { Text("Call Note") },
                    placeholder = { Text("Add follow-up summary or reference...") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            val inFifteen = System.currentTimeMillis() + 15 * 60_000L
                            viewModel.saveCallReminder(record, inFifteen, "Call back in 15 min")
                            selectedRecord = null
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Default.Alarm, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("+15m")
                    }
                    OutlinedButton(
                        onClick = {
                            val inOneHour = System.currentTimeMillis() + 3_600_000L
                            viewModel.saveCallReminder(record, inOneHour, "Call back in 1 hour")
                            selectedRecord = null
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Default.Alarm, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("+1h")
                    }
                    Button(
                        onClick = {
                            viewModel.saveCallNote(record.id, noteText)
                            selectedRecord = null
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Save Note")
                    }
                }
                if (record.reminderAtMillis != null) {
                    TextButton(
                        onClick = {
                            viewModel.saveCallReminder(record, null, null)
                            selectedRecord = null
                        },
                    ) {
                        Text("Cancel Active Reminder")
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    TextButton(
                        onClick = {
                            viewModel.deleteRecord(record.id)
                            selectedRecord = null
                        },
                    ) {
                        Icon(Icons.Default.Delete, contentDescription = null, tint = ext.callEnd)
                        Spacer(Modifier.width(6.dp))
                        Text("Delete Entry", color = ext.callEnd)
                    }
                    Button(
                        onClick = {
                            selectedRecord = null
                            onRedialRecord(record)
                        },
                        modifier = Modifier.testTag("recents_detail_redial_button"),
                    ) {
                        Icon(Icons.Default.Call, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Call Back")
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = { Text("Clear All Call History?") },
            text = { Text("This permanently deletes all locally stored call logs, notes, and reminders.") },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.clearAllHistory()
                        showClearConfirm = false
                    },
                ) { Text("Clear All") }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) { Text("Cancel") }
            },
        )
    }
}

private fun formatTimestamp(millis: Long): String {
    val sdf = SimpleDateFormat("MMM d, HH:mm", Locale.getDefault())
    return sdf.format(Date(millis))
}

private fun formatDuration(seconds: Long): String {
    if (seconds <= 0L) return "Handed off / 0s"
    val mins = seconds / 60
    val secs = seconds % 60
    return if (mins > 0) "${mins}m ${secs}s" else "${secs}s"
}
