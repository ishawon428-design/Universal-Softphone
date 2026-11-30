package com.example.contacts

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Contacts
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarOutline
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import com.example.core.data.ContactEntity
import com.example.core.model.RouteType
import com.example.core.model.SimSubscriptionInfo
import com.example.core.ui.ContactAvatar
import com.example.core.ui.EmptyStatePanel
import com.example.core.ui.RouteBadgePill
import com.example.core.ui.SectionHeader
import com.example.core.ui.SoftphoneSurfaceCard
import com.example.ui.theme.LocalSoftphoneColors
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ContactsScreen(
    viewModel: ContactsViewModel,
    onCallContact: (ContactEntity) -> Unit,
    onShowSnackbar: (String) -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val ext = LocalSoftphoneColors.current

    var editingContact by remember { mutableStateOf<ContactEntity?>(null) }
    var showEditor by remember { mutableStateOf(false) }

    val readContactsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            viewModel.importFromDevice(context)
        } else {
            onShowSnackbar("Contacts permission declined. You can still manage app-local contacts freely.")
        }
    }

    val vcardExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/vcard")
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val vcf = viewModel.buildVCardExport()
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(vcf.toByteArray(Charsets.UTF_8))
                    }
                }.onSuccess {
                    onShowSnackbar("Contacts exported as vCard (.vcf).")
                }.onFailure {
                    onShowSnackbar("Failed to export contacts.")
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
                title = "Contacts",
                subtitle = "${state.filteredContacts.size} contact(s) • Speed dial & per-contact routing",
                icon = Icons.Default.Contacts,
                trailing = {
                    Row {
                        IconButton(
                            onClick = { readContactsLauncher.launch(Manifest.permission.READ_CONTACTS) },
                            modifier = Modifier.testTag("import_contacts_button"),
                        ) {
                            Icon(Icons.Default.Upload, contentDescription = "Import device contacts")
                        }
                        IconButton(
                            onClick = { vcardExportLauncher.launch("softphone_contacts.vcf") },
                            enabled = state.filteredContacts.isNotEmpty(),
                            modifier = Modifier.testTag("export_contacts_button"),
                        ) {
                            Icon(Icons.Default.Download, contentDescription = "Export contacts vCard")
                        }
                    }
                },
            )

            OutlinedTextField(
                value = state.query,
                onValueChange = viewModel::setQuery,
                placeholder = { Text("Search name, T9 digits, phone, or SIP URI") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("contacts_search_input"),
            )

            // Contact Groups Filter
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                state.groups.forEach { group ->
                    FilterChip(
                        selected = state.selectedGroup == group,
                        onClick = { viewModel.selectGroup(group) },
                        label = { Text(group) },
                    )
                }
            }

            // Favorites Rail
            if (state.favorites.isNotEmpty() && state.query.isBlank()) {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(state.favorites, key = { "fav_${it.id}" }) { fav ->
                        SoftphoneSurfaceCard(
                            onClick = { onCallContact(fav) },
                            modifier = Modifier.width(104.dp),
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                ContactAvatar(
                                    name = fav.name,
                                    photoUri = fav.photoUri,
                                    size = 44.dp,
                                    accentColor = MaterialTheme.colorScheme.primary,
                                )
                                Text(
                                    text = fav.name,
                                    style = MaterialTheme.typography.labelLarge,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }

            if (state.filteredContacts.isEmpty()) {
                EmptyStatePanel(
                    icon = Icons.Default.Contacts,
                    title = "No Contacts Added",
                    description = "Create contacts with phone numbers, SIP URIs, speed dial slots (#1–#9), and per-contact SIM/SIP routing—or optionally import from your device.",
                    action = {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedButton(
                                onClick = { readContactsLauncher.launch(Manifest.permission.READ_CONTACTS) }
                            ) {
                                Text("Import Device")
                            }
                            Button(
                                onClick = {
                                    editingContact = ContactEntity(name = "")
                                    showEditor = true
                                }
                            ) {
                                Text("Add Contact")
                            }
                        }
                    },
                )
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 88.dp),
                ) {
                    items(state.filteredContacts, key = { it.id }) { contact ->
                        SoftphoneSurfaceCard(
                            onClick = {
                                editingContact = contact
                                showEditor = true
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("contact_card_${contact.id}"),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                ContactAvatar(
                                    name = contact.name,
                                    photoUri = contact.photoUri,
                                    size = 46.dp,
                                )
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(3.dp),
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Text(
                                            text = contact.name,
                                            style = MaterialTheme.typography.titleMedium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        if (contact.speedDialSlot != null) {
                                            RouteBadgePill(
                                                label = "#${contact.speedDialSlot}",
                                                accentColor = MaterialTheme.colorScheme.primary,
                                            )
                                        }
                                    }
                                    if (contact.phoneNumber.isNotBlank()) {
                                        Text(
                                            text = contact.phoneNumber,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    if (contact.sipUri.isNotBlank()) {
                                        Text(
                                            text = contact.sipUri,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = ext.sipAccent,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    if (contact.preferredRouteType != null) {
                                        val prefLabel = if (contact.preferredRouteType == RouteType.SIP.name) {
                                            "Prefers SIP"
                                        } else {
                                            "Prefers SIM"
                                        }
                                        Text(
                                            text = prefLabel,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                }
                                IconButton(onClick = { viewModel.toggleFavorite(contact) }) {
                                    Icon(
                                        imageVector = if (contact.isFavorite) Icons.Default.Star else Icons.Default.StarOutline,
                                        contentDescription = "Toggle favorite",
                                        tint = if (contact.isFavorite) ext.sim2Accent else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                IconButton(
                                    onClick = { onCallContact(contact) },
                                    modifier = Modifier.testTag("contact_call_${contact.id}"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Call,
                                        contentDescription = "Call ${contact.name}",
                                        tint = ext.callActive,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        FloatingActionButton(
            onClick = {
                editingContact = ContactEntity(name = "")
                showEditor = true
            },
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(20.dp)
                .testTag("add_contact_fab"),
        ) {
            Icon(Icons.Default.Add, contentDescription = "Add contact")
        }
    }

    if (showEditor && editingContact != null) {
        ContactEditorSheet(
            initial = editingContact!!,
            activeSims = state.activeSims,
            onDismiss = { showEditor = false },
            onSave = { updated ->
                viewModel.saveContact(updated)
                showEditor = false
            },
            onDelete = if (editingContact!!.id != 0L) {
                {
                    viewModel.deleteContact(editingContact!!)
                    showEditor = false
                }
            } else null,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ContactEditorSheet(
    initial: ContactEntity,
    activeSims: List<SimSubscriptionInfo>,
    onDismiss: () -> Unit,
    onSave: (ContactEntity) -> Unit,
    onDelete: (() -> Unit)?,
) {
    var name by remember { mutableStateOf(initial.name) }
    var phone by remember { mutableStateOf(initial.phoneNumber) }
    var sipUri by remember { mutableStateOf(initial.sipUri) }
    var group by remember { mutableStateOf(initial.groupName.ifBlank { "General" }) }
    var isFavorite by remember { mutableStateOf(initial.isFavorite) }
    var speedDialSlot by remember { mutableStateOf(initial.speedDialSlot) }
    var photoUri by remember { mutableStateOf(initial.photoUri) }
    var preferredRouteType by remember { mutableStateOf(initial.preferredRouteType) }
    var preferredSimSubId by remember { mutableStateOf(initial.preferredSimSubscriptionId) }
    var notes by remember { mutableStateOf(initial.notes) }

    // Zero-permission Android Photo Picker per Google Play policy
    val photoPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) photoUri = uri.toString()
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                ContactAvatar(name = name.ifBlank { "?" }, photoUri = photoUri, size = 58.dp)
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (initial.id == 0L) "New Contact" else "Edit Contact",
                        style = MaterialTheme.typography.titleLarge,
                    )
                    TextButton(
                        onClick = {
                            photoPickerLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        },
                        contentPadding = PaddingValues(0.dp),
                    ) {
                        Icon(Icons.Default.PhotoCamera, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Pick Photo")
                    }
                }
            }

            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Full Name *") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("contact_name_input"),
                shape = RoundedCornerShape(14.dp),
            )
            OutlinedTextField(
                value = phone,
                onValueChange = { phone = it },
                label = { Text("Phone Number (International supported)") },
                placeholder = { Text("+1 555 010 9900") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("contact_phone_input"),
                shape = RoundedCornerShape(14.dp),
            )
            OutlinedTextField(
                value = sipUri,
                onValueChange = { sipUri = it },
                label = { Text("SIP URI (Optional)") },
                placeholder = { Text("sip:colleague@company.sip") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("contact_sip_input"),
                shape = RoundedCornerShape(14.dp),
            )
            OutlinedTextField(
                value = group,
                onValueChange = { group = it },
                label = { Text("Contact Group") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Favorite Contact", style = MaterialTheme.typography.bodyLarge)
                Switch(checked = isFavorite, onCheckedChange = { isFavorite = it })
            }

            // Speed dial slot 1..9
            Text("Speed Dial Slot (Long-press keypad)", style = MaterialTheme.typography.titleSmall)
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                FilterChip(
                    selected = speedDialSlot == null,
                    onClick = { speedDialSlot = null },
                    label = { Text("None") },
                )
                (1..9).forEach { slot ->
                    FilterChip(
                        selected = speedDialSlot == slot,
                        onClick = { speedDialSlot = slot },
                        label = { Text("#$slot") },
                    )
                }
            }

            // Contact-specific routing preference
            Text("Preferred Call Route", style = MaterialTheme.typography.titleSmall)
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                FilterChip(
                    selected = preferredRouteType == null,
                    onClick = {
                        preferredRouteType = null
                        preferredSimSubId = null
                    },
                    label = { Text("Follow Global") },
                )
                FilterChip(
                    selected = preferredRouteType == RouteType.SIP.name,
                    onClick = {
                        preferredRouteType = RouteType.SIP.name
                        preferredSimSubId = null
                    },
                    label = { Text("Always SIP") },
                )
                if (activeSims.isEmpty()) {
                    FilterChip(
                        selected = preferredRouteType == RouteType.SIM.name,
                        onClick = {
                            preferredRouteType = RouteType.SIM.name
                            preferredSimSubId = null
                        },
                        label = { Text("Cellular SIM") },
                    )
                } else {
                    activeSims.forEach { sim ->
                        FilterChip(
                            selected = preferredRouteType == RouteType.SIM.name && preferredSimSubId == sim.subscriptionId,
                            onClick = {
                                preferredRouteType = RouteType.SIM.name
                                preferredSimSubId = sim.subscriptionId
                            },
                            label = { Text("${sim.shortBadge} (${sim.carrierName})") },
                        )
                    }
                }
            }

            OutlinedTextField(
                value = notes,
                onValueChange = { notes = it },
                label = { Text("Notes") },
                maxLines = 3,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onDelete != null) {
                    TextButton(onClick = onDelete) {
                        Icon(Icons.Default.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                        Spacer(Modifier.width(4.dp))
                        Text("Delete", color = MaterialTheme.colorScheme.error)
                    }
                } else {
                    Spacer(Modifier.width(1.dp))
                }
                Button(
                    onClick = {
                        if (name.isNotBlank() && (phone.isNotBlank() || sipUri.isNotBlank())) {
                            onSave(
                                initial.copy(
                                    name = name.trim(),
                                    phoneNumber = phone.trim(),
                                    sipUri = sipUri.trim(),
                                    groupName = group.trim().ifBlank { "General" },
                                    isFavorite = isFavorite,
                                    speedDialSlot = speedDialSlot,
                                    photoUri = photoUri,
                                    preferredRouteType = preferredRouteType,
                                    preferredSimSubscriptionId = preferredSimSubId,
                                    notes = notes.trim(),
                                )
                            )
                        }
                    },
                    enabled = name.isNotBlank() && (phone.isNotBlank() || sipUri.isNotBlank()),
                    modifier = Modifier.testTag("save_contact_button"),
                ) {
                    Text("Save Contact")
                }
            }
            Spacer(Modifier.height(20.dp))
        }
    }
}
