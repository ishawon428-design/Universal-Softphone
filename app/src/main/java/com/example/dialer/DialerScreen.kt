package com.example.dialer

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.filled.AlternateEmail
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Dialpad
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.SimCard
import androidx.compose.material.icons.filled.Voicemail
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.WifiCalling3
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.core.model.CallRoute
import com.example.core.model.SipRegistrationState
import com.example.core.ui.ContactAvatar
import com.example.core.ui.DialPadKey
import com.example.core.ui.RouteBadgePill
import com.example.core.ui.SoftphoneSurfaceCard
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalSoftphoneColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DialerScreen(
    viewModel: DialerViewModel,
    onShowSnackbar: (String) -> Unit,
    onNavigateToSipConfig: () -> Unit,
    onOpenInCallScreen: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val ext = LocalSoftphoneColors.current

    val phoneStatePermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        viewModel.refreshSims()
    }

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 560.dp)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            // Top Active Route Strip (Real SIMs/eSIMs + Live SIP Status)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (state.simPermissionRequired) {
                        RouteBadgePill(
                            label = "Enable SIM Discovery",
                            accentColor = ext.sim1Accent,
                            icon = Icons.Default.SimCard,
                            onClick = {
                                phoneStatePermLauncher.launch(
                                    arrayOf(
                                        Manifest.permission.READ_PHONE_STATE,
                                        Manifest.permission.READ_PHONE_NUMBERS,
                                    )
                                )
                            },
                            modifier = Modifier.testTag("grant_sim_permission_pill"),
                        )
                    } else if (state.activeSims.isEmpty()) {
                        RouteBadgePill(
                            label = "No Active SIM",
                            accentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            icon = Icons.Default.SimCard,
                        )
                    } else {
                        state.activeSims.forEach { sim ->
                            val simRoute = CallRoute.SimRoute(sim)
                            val accent = when {
                                sim.isEmbedded -> ext.esimAccent
                                sim.slotIndex == 0 -> ext.sim1Accent
                                else -> ext.sim2Accent
                            }
                            RouteBadgePill(
                                label = "${sim.shortBadge} • ${sim.carrierName}",
                                accentColor = accent,
                                selected = state.selectedOverrideRoute == simRoute,
                                icon = Icons.Default.SimCard,
                                onClick = { viewModel.selectQuickRoute(simRoute) },
                                modifier = Modifier.testTag("sim_route_pill_${sim.subscriptionId}"),
                            )
                        }
                    }

                    // Live SIP Registration Pill
                    val sipColor = when (state.sipRegState) {
                        is SipRegistrationState.Registered -> ext.sipAccent
                        is SipRegistrationState.Registering -> ext.callHold
                        is SipRegistrationState.Failed -> ext.callEnd
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    val sipLabel = when (val reg = state.sipRegState) {
                        is SipRegistrationState.Registered -> "SIP ${reg.transport.protocolToken} • Live"
                        is SipRegistrationState.Registering -> "SIP Connecting..."
                        is SipRegistrationState.Failed -> "SIP Offline (${reg.responseCode ?: "Err"})"
                        is SipRegistrationState.Unregistered -> "SIP Idle"
                        is SipRegistrationState.Unconfigured -> "Setup SIP"
                    }
                    val sipRoute = if (state.sipConfig.isConfigured) {
                        CallRoute.SipRoute(
                            sipUri = state.sipConfig.sipUri,
                            domain = state.sipConfig.domain,
                            transport = state.sipConfig.transport,
                            isRegistered = state.sipRegState is SipRegistrationState.Registered,
                        )
                    } else null

                    RouteBadgePill(
                        label = sipLabel,
                        accentColor = sipColor,
                        selected = sipRoute != null && state.selectedOverrideRoute == sipRoute,
                        pulsingDot = state.sipRegState is SipRegistrationState.Registered ||
                            state.sipRegState is SipRegistrationState.Registering,
                        icon = Icons.Default.WifiCalling3,
                        onClick = {
                            if (sipRoute != null) {
                                viewModel.selectQuickRoute(sipRoute)
                            } else {
                                onNavigateToSipConfig()
                            }
                        },
                        modifier = Modifier.testTag("sip_route_pill"),
                    )
                }

                // T9 Predictive Matches or Search History
                AnimatedVisibility(visible = state.t9Matches.isNotEmpty()) {
                    SoftphoneSurfaceCard(
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = "T9 MATCHES",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            LazyColumn(
                                modifier = Modifier.height((state.t9Matches.size.coerceAtMost(3) * 56).dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                items(state.t9Matches, key = { it.id }) { contact ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(12.dp))
                                            .padding(vertical = 4.dp, horizontal = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        ContactAvatar(
                                            name = contact.name,
                                            photoUri = contact.photoUri,
                                            size = 38.dp,
                                        )
                                        Spacer(Modifier.width(10.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = contact.name,
                                                style = MaterialTheme.typography.titleSmall,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Text(
                                                text = contact.phoneNumber.ifBlank { contact.sipUri },
                                                style = MaterialTheme.typography.labelMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        IconButton(
                                            onClick = { viewModel.initiateCallForContact(contact) },
                                            modifier = Modifier.testTag("t9_call_${contact.id}"),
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

                if (state.input.isEmpty() && state.recentContacts.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        state.recentContacts.take(5).forEach { recent ->
                            Surface(
                                onClick = { viewModel.initiateCallForContact(recent) },
                                shape = RoundedCornerShape(999.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                border = BorderStroke(1.dp, ext.cardBorder),
                                modifier = Modifier.testTag("dialer_recent_contact_${recent.id}"),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    ContactAvatar(name = recent.name, photoUri = recent.photoUri, size = 22.dp)
                                    Text(
                                        text = recent.name,
                                        style = MaterialTheme.typography.labelMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }

                if (state.input.isEmpty() && state.searchHistory.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Default.History,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(15.dp),
                        )
                        state.searchHistory.take(5).forEach { term ->
                            Surface(
                                onClick = { viewModel.setInput(term) },
                                shape = RoundedCornerShape(999.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                border = BorderStroke(1.dp, ext.cardBorder),
                            ) {
                                Text(
                                    text = term,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                )
                            }
                        }
                    }
                }
            }

            // Center Number / SIP URI Readout + Keypad
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (state.isSipUriMode) {
                    OutlinedTextField(
                        value = state.input,
                        onValueChange = viewModel::setInput,
                        placeholder = { Text("sip:alice@pbx.example.com") },
                        singleLine = true,
                        leadingIcon = {
                            Icon(Icons.Default.AlternateEmail, contentDescription = null)
                        },
                        trailingIcon = {
                            if (state.input.isNotEmpty()) {
                                IconButton(onClick = viewModel::clearInput) {
                                    Icon(Icons.Default.Clear, contentDescription = "Clear input")
                                }
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("sip_uri_input"),
                        shape = RoundedCornerShape(16.dp),
                    )
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = state.formattedPreview.ifBlank { "Enter number or SIP URI" },
                            fontFamily = if (state.input.isNotEmpty()) JetBrainsMonoFamily else MaterialTheme.typography.titleMedium.fontFamily,
                            fontSize = when {
                                state.input.isEmpty() -> 18.sp
                                state.input.length > 15 -> 22.sp
                                state.input.length > 11 -> 28.sp
                                else -> 34.sp
                            },
                            fontWeight = if (state.input.isNotEmpty()) FontWeight.Medium else FontWeight.Normal,
                            color = if (state.input.isNotEmpty()) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("dialer_number_display"),
                        )
                        Spacer(Modifier.height(4.dp))
                        val routeHint = state.selectedOverrideRoute?.label
                            ?: "Routing: ${state.preferences.routingMode.label}"
                        Text(
                            text = routeHint,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }

                // 3x4 Precision Dial Pad
                if (!state.isSipUriMode) {
                    val rows = listOf(
                        listOf("1" to "∞", "2" to "ABC", "3" to "DEF"),
                        listOf("4" to "GHI", "5" to "JKL", "6" to "MNO"),
                        listOf("7" to "PQRS", "8" to "TUV", "9" to "WXYZ"),
                        listOf("*" to "", "0" to "+", "#" to ""),
                    )
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        rows.forEach { row ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                row.forEach { (digit, letters) ->
                                    val speedSlot = digit.toIntOrNull()?.takeIf { it in 1..9 }
                                    DialPadKey(
                                        digit = digit,
                                        letters = letters,
                                        hasSpeedDial = speedSlot != null && state.speedDialMap.containsKey(speedSlot),
                                        hapticsEnabled = state.preferences.dialPadHapticsEnabled,
                                        onClick = { viewModel.appendDigit(digit) },
                                        onLongClick = when {
                                            digit == "0" -> ({ viewModel.appendDigit("+") })
                                            speedSlot != null -> ({ viewModel.triggerSpeedDial(speedSlot) })
                                            else -> null
                                        },
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }
                        }
                    }
                }

                // Bottom Action Row: SIP URI Mode Toggle | Primary Call Button | Backspace
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp, bottom = 4.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FilledIconButton(
                        onClick = viewModel::toggleSipUriMode,
                        modifier = Modifier
                            .size(54.dp)
                            .testTag("toggle_sip_uri_button"),
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = if (state.isSipUriMode) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                            contentColor = if (state.isSipUriMode) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        ),
                    ) {
                        Icon(
                            imageVector = if (state.isSipUriMode) Icons.Default.Dialpad else Icons.Default.AlternateEmail,
                            contentDescription = stringResource(R.string.cd_toggle_sip_uri),
                        )
                    }

                    // Primary Call Action CTA with subtle luminous gradient
                    Surface(
                        onClick = { viewModel.initiateCall() },
                        modifier = Modifier
                            .size(width = 132.dp, height = 62.dp)
                            .testTag("dial_call_button"),
                        shape = RoundedCornerShape(31.dp),
                        color = Color.Transparent,
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.horizontalGradient(
                                        colors = listOf(ext.callActive, MaterialTheme.colorScheme.primary)
                                    )
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Call,
                                    contentDescription = stringResource(R.string.cd_call_button),
                                    tint = Color.Black,
                                    modifier = Modifier.size(24.dp),
                                )
                                Text(
                                    text = "Call",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.Black,
                                )
                            }
                        }
                    }

                    FilledIconButton(
                        onClick = viewModel::backspace,
                        enabled = state.input.isNotEmpty(),
                        modifier = Modifier
                            .size(54.dp)
                            .testTag("dial_backspace_button"),
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant,
                            contentColor = MaterialTheme.colorScheme.onSurface,
                        ),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Backspace,
                            contentDescription = stringResource(R.string.cd_backspace),
                        )
                    }
                }
            }
        }
    }
}
