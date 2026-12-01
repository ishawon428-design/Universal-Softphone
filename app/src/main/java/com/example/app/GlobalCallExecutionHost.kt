package com.example.app

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.SimCard
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.WifiCalling3
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.model.CallRoute
import com.example.core.ui.SoftphoneSurfaceCard
import com.example.dialer.DialerEvent
import com.example.dialer.DialerViewModel
import com.example.dialer.PendingDialRequest
import com.example.ui.theme.LocalSoftphoneColors

/**
 * Single shared app-wide Call Execution Host mounted in SoftphoneAppShell.
 *
 * Guarantees that EVERY calling entry point (Dialer, T9 Matches, Speed Dial, Contacts,
 * Favorites, Contact Details, and Recents) shares the exact same:
 *  - CALL_PHONE & RECORD_AUDIO runtime permission handling
 *  - Multi-number Contact Selection dialog
 *  - Smart Call Routing bottom sheet ("Choose Call Route")
 *  - Strict user-confirmed SIP fallback dialog (never silently switching failed SIP to paid SIM)
 *  - Error Snackbars & In-Call screen navigation
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GlobalCallExecutionHost(
    dialerViewModel: DialerViewModel,
    onShowSnackbar: (String) -> Unit,
    onOpenInCallScreen: () -> Unit,
) {
    val state by dialerViewModel.uiState.collectAsStateWithLifecycle()
    val ext = LocalSoftphoneColors.current

    var pendingCallPerm by remember { mutableStateOf<PendingDialRequest?>(null) }
    var pendingSipMic by remember { mutableStateOf<Pair<String, String?>?>(null) }

    val callPhonePermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val req = pendingCallPerm
        pendingCallPerm = null
        if (granted && req != null) {
            dialerViewModel.onCallPhonePermissionGranted(req)
        } else if (req != null) {
            onShowSnackbar("CALL_PHONE permission denied. Unable to place direct SIM call.")
        }
    }

    val micPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val req = pendingSipMic
        pendingSipMic = null
        if (req != null) {
            if (!granted) {
                onShowSnackbar("Microphone permission denied — remote party will not hear you.")
            }
            dialerViewModel.onMicPermissionResultForSip(req.first, req.second)
        }
    }

    LaunchedEffect(dialerViewModel) {
        dialerViewModel.events.collect { event ->
            when (event) {
                is DialerEvent.ShowMessage -> onShowSnackbar(event.message)
                is DialerEvent.RequestCallPhonePermission -> {
                    pendingCallPerm = event.pending
                    callPhonePermLauncher.launch(Manifest.permission.CALL_PHONE)
                }
                is DialerEvent.RequestMicPermissionForSip -> {
                    pendingSipMic = event.destinationSipUri to event.displayName
                    micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                }
                is DialerEvent.OpenInCallScreen -> onOpenInCallScreen()
            }
        }
    }

    // 1. Multi-Number Contact Selection Dialog
    state.numberSelectionPrompt?.let { prompt ->
        AlertDialog(
            onDismissRequest = dialerViewModel::dismissPrompts,
            icon = {
                Icon(
                    imageVector = Icons.Default.Phone,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
            },
            title = { Text("Select Number to Call") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Choose which number or SIP address to dial for ${prompt.contact.name}:",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    prompt.endpoints.forEachIndexed { idx, endpoint ->
                        val accent = if (endpoint.isSip) ext.sipAccent else ext.callActive
                        SoftphoneSurfaceCard(
                            onClick = { dialerViewModel.selectContactEndpointToCall(prompt.contact, endpoint) },
                            borderColor = accent.copy(alpha = 0.45f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("number_choice_$idx"),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(
                                    imageVector = if (endpoint.isSip) Icons.Default.WifiCalling3 else Icons.Default.Call,
                                    contentDescription = null,
                                    tint = accent,
                                    modifier = Modifier.size(20.dp),
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = endpoint.address,
                                        style = MaterialTheme.typography.titleSmall,
                                    )
                                    Text(
                                        text = endpoint.label,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = dialerViewModel::dismissPrompts) {
                    Text("Cancel")
                }
            },
        )
    }

    // 2. Smart Route Selection Bottom Sheet ("Ask Every Time" / Ambiguous Route)
    state.routePrompt?.let { prompt ->
        ModalBottomSheet(
            onDismissRequest = dialerViewModel::dismissPrompts,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surface,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "Choose Call Route",
                    style = MaterialTheme.typography.titleLarge,
                )
                Text(
                    text = "Dialing ${prompt.destination}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                prompt.availableRoutes.forEach { route ->
                    val accent = when (route) {
                        is CallRoute.SipRoute -> ext.sipAccent
                        is CallRoute.SimRoute -> when {
                            route.sim.isEmbedded -> ext.esimAccent
                            route.sim.slotIndex == 0 -> ext.sim1Accent
                            else -> ext.sim2Accent
                        }
                    }
                    val subtitle = when (route) {
                        is CallRoute.SipRoute -> if (route.isRegistered) {
                            "Registered • ${route.transport.label}"
                        } else {
                            "Not Registered • Requires active SIP connection"
                        }
                        is CallRoute.SimRoute -> buildString {
                            append(route.sim.networkTypeLabel)
                            route.sim.phoneNumber?.let { append(" • $it") }
                        }
                    }

                    SoftphoneSurfaceCard(
                        onClick = { dialerViewModel.confirmPromptRoute(route) },
                        borderColor = accent.copy(alpha = 0.45f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("route_choice_${route.shortLabel}"),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(CircleShape)
                                    .background(accent.copy(alpha = 0.16f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = if (route is CallRoute.SipRoute) Icons.Default.WifiCalling3 else Icons.Default.SimCard,
                                    contentDescription = null,
                                    tint = accent,
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(route.label, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    // 3. Strict User-Confirmed SIP Fallback Dialog (Never silently switch to paid cellular SIM)
    state.sipFallbackPrompt?.let { fallback ->
        AlertDialog(
            onDismissRequest = dialerViewModel::dismissPrompts,
            icon = {
                Icon(
                    imageVector = Icons.Default.Warning,
                    contentDescription = null,
                    tint = ext.callHold,
                )
            },
            title = { Text("SIP Route Unavailable") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "${fallback.sipErrorReason}. Universal Softphone will never silently switch to a paid cellular call.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (fallback.availableSimRoutes.isNotEmpty()) {
                        Text(
                            text = "Switch to a cellular SIM instead?",
                            style = MaterialTheme.typography.titleSmall,
                        )
                        fallback.availableSimRoutes.forEach { simRoute ->
                            FilledTonalButton(
                                onClick = { dialerViewModel.confirmFallbackToSim(simRoute) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("fallback_sim_${simRoute.sim.subscriptionId}"),
                            ) {
                                Icon(Icons.Default.SimCard, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Call via ${simRoute.label}")
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = dialerViewModel::retrySipRegistrationFromFallback,
                    modifier = Modifier.testTag("retry_sip_button"),
                ) {
                    Text("Retry SIP")
                }
            },
            dismissButton = {
                TextButton(onClick = dialerViewModel::dismissPrompts) {
                    Text("Cancel")
                }
            },
        )
    }
}
