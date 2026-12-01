package com.example.contacts

import androidx.activity.compose.BackHandler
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
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.CallMade
import androidx.compose.material.icons.automirrored.filled.CallMissed
import androidx.compose.material.icons.automirrored.filled.CallReceived
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarOutline
import androidx.compose.material.icons.filled.WifiCalling3
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.core.data.ContactEntity
import com.example.core.model.CallDirection
import com.example.core.model.RouteType
import com.example.core.ui.ContactAvatar
import com.example.core.ui.EmptyStatePanel
import com.example.core.ui.RouteBadgePill
import com.example.core.ui.SectionHeader
import com.example.core.ui.SoftphoneSurfaceCard
import com.example.ui.theme.LocalSoftphoneColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ContactDetailScreen(
    contactId: Long,
    viewModel: ContactsViewModel,
    onNavigateBack: () -> Unit,
    onCallContact: (ContactEntity) -> Unit,
    onCallAddress: (destination: String, contact: ContactEntity) -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val contact by viewModel.observeContact(contactId).collectAsStateWithLifecycle(initialValue = null)
    val ext = LocalSoftphoneColors.current

    var showEditor by remember { mutableStateOf(false) }
    var showReminderDialog by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    BackHandler(onBack = onNavigateBack)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Contact Details") },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.cd_back))
                    }
                },
                actions = {
                    contact?.let { current ->
                        IconButton(
                            onClick = { viewModel.toggleFavorite(current) },
                            modifier = Modifier.testTag("detail_favorite_button"),
                        ) {
                            Icon(
                                imageVector = if (current.isFavorite) Icons.Default.Star else Icons.Default.StarOutline,
                                contentDescription = "Toggle favorite",
                                tint = if (current.isFavorite) ext.sim2Accent else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        IconButton(
                            onClick = { showEditor = true },
                            modifier = Modifier.testTag("detail_edit_button"),
                        ) {
                            Icon(Icons.Default.Edit, contentDescription = "Edit contact")
                        }
                    }
                },
            )
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter,
        ) {
            val current = contact
            if (current == null) {
                EmptyStatePanel(
                    icon = Icons.Default.Phone,
                    title = "Contact Not Found",
                    description = "This contact may have been merged or deleted.",
                    action = {
                        OutlinedButton(onClick = onNavigateBack) { Text("Back to Contacts") }
                    },
                )
            } else {
                val contactPhoneDigits = current.allPhoneNumbers().map { it.filter(Char::isDigit) }.filter { it.length >= 4 }
                val history = remember(state.callRecords, current.phoneNumber, current.additionalPhoneNumbers, current.sipUri) {
                    state.callRecords.filter { rec ->
                        val recDigits = rec.number.filter(Char::isDigit)
                        (current.sipUri.isNotBlank() && rec.number.equals(current.sipUri, ignoreCase = true)) ||
                            (recDigits.length >= 4 && contactPhoneDigits.any { cd ->
                                recDigits.endsWith(cd) || cd.endsWith(recDigits)
                            })
                    }.take(15)
                }

                val preferredSimName = state.activeSims
                    .firstOrNull { it.subscriptionId == current.preferredSimSubscriptionId }
                    ?.let { "${it.shortBadge} (${it.carrierName})" }
                val preferredSipName = state.sipAccounts
                    .firstOrNull { it.id == current.preferredSipAccountId }
                    ?.effectiveProfileName

                val routeSummary = when (current.preferredRouteType) {
                    RouteType.SIM.name -> "Preferred SIM: ${preferredSimName ?: "Default Active SIM"}"
                    RouteType.SIP.name -> "Preferred SIP: ${preferredSipName ?: "Active SIP Account"}"
                    else -> "Follows Global Smart Routing Policy"
                }

                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .widthIn(max = 680.dp)
                        .padding(horizontal = 16.dp),
                    contentPadding = PaddingValues(vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    // Header Identity Card
                    item {
                        SoftphoneSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                ContactAvatar(
                                    name = current.name,
                                    photoUri = current.photoUri,
                                    size = 76.dp,
                                    accentColor = MaterialTheme.colorScheme.primary,
                                )
                                Text(
                                    text = current.name,
                                    style = MaterialTheme.typography.headlineSmall,
                                    modifier = Modifier.testTag("contact_detail_name"),
                                )
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                                ) {
                                    RouteBadgePill(
                                        label = current.groupName.ifBlank { "General" },
                                        accentColor = MaterialTheme.colorScheme.primary,
                                        icon = Icons.Default.Group,
                                    )
                                    if (current.speedDialSlot != null) {
                                        RouteBadgePill(
                                            label = "Speed Dial #${current.speedDialSlot}",
                                            accentColor = ext.sim2Accent,
                                        )
                                    }
                                    if (current.isFavorite) {
                                        RouteBadgePill(
                                            label = "Favorite",
                                            accentColor = ext.sim2Accent,
                                            icon = Icons.Default.Star,
                                        )
                                    }
                                }

                                // Primary Call Actions
                                val endpoints = current.allCallableEndpoints()
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Button(
                                        onClick = { onCallContact(current) },
                                        enabled = endpoints.isNotEmpty(),
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("detail_smart_call_button"),
                                    ) {
                                        Icon(Icons.Default.Call, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Smart Call")
                                    }
                                    FilledTonalButton(
                                        onClick = { showReminderDialog = true },
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("detail_reminder_button"),
                                    ) {
                                        Icon(Icons.Default.Alarm, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Remind Me")
                                    }
                                }
                            }
                        }
                    }

                    // Phone & SIP Endpoints Card
                    item {
                        val allPhones = current.allPhoneNumbers()
                        SoftphoneSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                            SectionHeader(title = "Contact Endpoints", icon = Icons.Default.Phone)
                            Spacer(Modifier.height(10.dp))

                            if (allPhones.isNotEmpty()) {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    allPhones.forEachIndexed { idx, phoneNum ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = if (allPhones.size == 1) "Phone Number" else if (idx == 0) "Primary Phone" else "Phone ${idx + 1}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                                Text(phoneNum, style = MaterialTheme.typography.titleMedium)
                                            }
                                            FilledTonalButton(
                                                onClick = { onCallAddress(phoneNum, current) },
                                                modifier = Modifier.testTag("detail_dial_phone_$idx"),
                                            ) {
                                                Icon(Icons.Default.Call, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(Modifier.width(6.dp))
                                                Text("Dial")
                                            }
                                        }
                                    }
                                }
                            } else {
                                Text(
                                    text = "No phone number stored.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }

                            Spacer(Modifier.height(10.dp))

                            if (current.sipUri.isNotBlank()) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("SIP URI", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        Text(current.sipUri, style = MaterialTheme.typography.titleMedium, color = ext.sipAccent)
                                    }
                                    FilledTonalButton(onClick = { onCallAddress(current.sipUri, current) }) {
                                        Icon(Icons.Default.WifiCalling3, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("SIP Call")
                                    }
                                }
                            } else {
                                Text(
                                    text = "No SIP URI stored.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }

                    // Smart Routing & Notes Card
                    item {
                        SoftphoneSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                            SectionHeader(title = "Smart Calling Preference", icon = Icons.Default.Route)
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = routeSummary,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Spacer(Modifier.height(12.dp))
                            SectionHeader(title = "Contact Notes", icon = Icons.Default.EditNote)
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = current.notes.ifBlank { "No notes added yet. Tap Edit to add notes." },
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (current.notes.isBlank()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }

                    // Contact Call History
                    item {
                        SectionHeader(
                            title = "Recent Calls With ${current.name}",
                            subtitle = "${history.size} recorded session(s)",
                            icon = Icons.Default.History,
                        )
                    }

                    if (history.isEmpty()) {
                        item {
                            SoftphoneSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                                Text(
                                    text = "No calls logged with this contact yet.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    } else {
                        items(history, key = { it.id }) { rec ->
                            SoftphoneSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    val dirIcon = when (rec.directionEnum) {
                                        CallDirection.INCOMING -> Icons.AutoMirrored.Filled.CallReceived
                                        CallDirection.OUTGOING -> Icons.AutoMirrored.Filled.CallMade
                                        CallDirection.MISSED -> Icons.AutoMirrored.Filled.CallMissed
                                    }
                                    Icon(
                                        imageVector = dirIcon,
                                        contentDescription = rec.direction,
                                        tint = if (rec.directionEnum == CallDirection.MISSED) ext.callMissed else ext.callActive,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "${rec.routeLabel.ifBlank { rec.routeType }} • ${rec.status}",
                                            style = MaterialTheme.typography.titleSmall,
                                        )
                                        val time = SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(Date(rec.timestampMillis))
                                        Text(
                                            text = "$time • ${if (rec.durationSeconds > 0) "${rec.durationSeconds}s" else "Handed off / 0s"}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        if (rec.note.isNotBlank()) {
                                            Text(
                                                text = "Note: ${rec.note}",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.primary,
                                            )
                                        }
                                    }
                                    IconButton(
                                        onClick = { onCallAddress(rec.number, current) },
                                        modifier = Modifier.testTag("detail_history_call_${rec.id}"),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Call,
                                            contentDescription = "Call back ${rec.number}",
                                            tint = ext.callActive,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Delete Contact CTA
                    item {
                        TextButton(
                            onClick = { showDeleteConfirm = true },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Default.Delete, contentDescription = null, tint = ext.callEnd)
                            Spacer(Modifier.width(6.dp))
                            Text("Delete Contact", color = ext.callEnd)
                        }
                    }
                }

                if (showEditor) {
                    ContactEditorSheet(
                        initial = current,
                        activeSims = state.activeSims,
                        sipAccounts = state.sipAccounts,
                        onDismiss = { showEditor = false },
                        onSave = { updated ->
                            viewModel.saveContact(updated)
                            showEditor = false
                        },
                        onDelete = {
                            viewModel.deleteContact(current)
                            showEditor = false
                            onNavigateBack()
                        },
                    )
                }

                if (showReminderDialog) {
                    var note by remember { mutableStateOf("") }
                    AlertDialog(
                        onDismissRequest = { showReminderDialog = false },
                        title = { Text("Schedule Call-Back Reminder") },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text(
                                    text = "Receive a local Android notification reminding you to call ${current.name}.",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                OutlinedTextField(
                                    value = note,
                                    onValueChange = { note = it },
                                    label = { Text("Reminder Note (Optional)") },
                                    singleLine = true,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(
                                        onClick = {
                                            viewModel.scheduleContactReminder(
                                                current,
                                                System.currentTimeMillis() + 15 * 60_000L,
                                                note.ifBlank { "Call back in 15 min" },
                                            )
                                            showReminderDialog = false
                                        },
                                        modifier = Modifier.weight(1f),
                                    ) { Text("+15m") }
                                    OutlinedButton(
                                        onClick = {
                                            viewModel.scheduleContactReminder(
                                                current,
                                                System.currentTimeMillis() + 60 * 60_000L,
                                                note.ifBlank { "Call back in 1 hour" },
                                            )
                                            showReminderDialog = false
                                        },
                                        modifier = Modifier.weight(1f),
                                    ) { Text("+1h") }
                                    OutlinedButton(
                                        onClick = {
                                            viewModel.scheduleContactReminder(
                                                current,
                                                System.currentTimeMillis() + 3 * 60 * 60_000L,
                                                note.ifBlank { "Call back in 3 hours" },
                                            )
                                            showReminderDialog = false
                                        },
                                        modifier = Modifier.weight(1f),
                                    ) { Text("+3h") }
                                }
                            }
                        },
                        confirmButton = {
                            TextButton(onClick = { showReminderDialog = false }) { Text("Close") }
                        },
                    )
                }

                if (showDeleteConfirm) {
                    AlertDialog(
                        onDismissRequest = { showDeleteConfirm = false },
                        title = { Text("Delete ${current.name}?") },
                        text = { Text("This removes the contact from Universal Softphone without modifying Android system contacts.") },
                        confirmButton = {
                            Button(
                                onClick = {
                                    viewModel.deleteContact(current)
                                    showDeleteConfirm = false
                                    onNavigateBack()
                                },
                            ) { Text("Delete") }
                        },
                        dismissButton = {
                            TextButton(onClick = { showDeleteConfirm = false }) { Text("Cancel") }
                        },
                    )
                }
            }
        }
    }
}
