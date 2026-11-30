package com.example.settings

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.WifiCalling3
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.core.model.SipRegistrationState
import com.example.core.ui.SectionHeader
import com.example.core.ui.SoftphoneSurfaceCard
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalSoftphoneColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiagnosticsScreen(
    viewModel: SettingsViewModel,
    onNavigateBack: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val ext = LocalSoftphoneColors.current
    val diag = state.diagnostics
    val rtp = state.rtpStats

    BackHandler(onBack = onNavigateBack)

    LaunchedEffect(Unit) {
        viewModel.refreshDiagnostics()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Network & RTP Diagnostics") },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.cd_back))
                    }
                },
                actions = {
                    IconButton(
                        onClick = viewModel::refreshDiagnostics,
                        modifier = Modifier.testTag("diagnostics_refresh_button"),
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = "Refresh diagnostics")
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
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 680.dp)
                    .padding(horizontal = 16.dp),
                contentPadding = PaddingValues(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // 1. SIP Signaling Telemetry
                item {
                    SoftphoneSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                        SectionHeader(title = "SIP Engine & Registration", icon = Icons.Default.WifiCalling3)
                        Spacer(Modifier.height(10.dp))
                        val regStatus = when (val reg = state.sipRegState) {
                            is SipRegistrationState.Registered -> "Registered (200 OK)"
                            is SipRegistrationState.Registering -> "Registering..."
                            is SipRegistrationState.Failed -> "Failed (${reg.responseCode ?: "No Response"})"
                            is SipRegistrationState.Unregistered -> "Unregistered"
                            is SipRegistrationState.Unconfigured -> "Not Configured"
                        }
                        val lastCode = when (val reg = state.sipRegState) {
                            is SipRegistrationState.Registered -> reg.lastResponseCode.toString()
                            is SipRegistrationState.Failed -> reg.responseCode?.toString() ?: "—"
                            else -> "—"
                        }
                        DiagRow("Active Engine", state.sipEngineName)
                        DiagRow("Registration State", regStatus)
                        DiagRow("Last SIP Code", lastCode)
                        DiagRow("Transport", if (state.sipConfig.isConfigured) state.sipConfig.transport.label else "—")
                        DiagRow("STUN Mapped Endpoint", diag.stunMappedAddress ?: "— (Not resolved)")
                    }
                }

                // 2. Network & Interface Telemetry
                item {
                    SoftphoneSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                        SectionHeader(title = "Network Status", icon = Icons.Default.NetworkCheck)
                        Spacer(Modifier.height(10.dp))
                        DiagRow("Connection", if (diag.isConnected) "Online" else "Offline")
                        DiagRow("Network Type", diag.networkType)
                        DiagRow("Metered Network", if (diag.isMetered) "Yes" else "No")
                        DiagRow("VPN Active", if (diag.isVpnActive) "Yes" else "No")
                        DiagRow("Local IPv4", diag.localIpAddress ?: "—")
                    }
                }

                // 3. Real Measurable RTP Media Statistics
                item {
                    SoftphoneSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                        SectionHeader(
                            title = "RTP Media & Audio Device",
                            subtitle = "Measured live during active SIP calls; never fabricated",
                            icon = Icons.Default.GraphicEq,
                        )
                        Spacer(Modifier.height(10.dp))
                        DiagRow("Media Session", if (rtp.isMediaActive) "Active" else "Idle")
                        DiagRow("Negotiated Codec", rtp.codec ?: "—")
                        DiagRow("Sample Rate", rtp.sampleRateHz?.let { "$it Hz" } ?: "—")
                        DiagRow("Local RTP Port", rtp.localRtpPort?.toString() ?: "—")
                        DiagRow("Remote RTP Endpoint", rtp.remoteEndpoint ?: "—")
                        DiagRow("Packets Sent / Received", if (rtp.isMediaActive) "${rtp.packetsSent} / ${rtp.packetsReceived}" else "—")
                        DiagRow(
                            "Packet Loss",
                            rtp.packetLossPercent?.let { String.format(Locale.US, "%.2f%% (%d lost)", it, rtp.packetsLost) } ?: "—",
                        )
                        DiagRow(
                            "RFC 3550 Jitter",
                            rtp.jitterMs?.let { String.format(Locale.US, "%.2f ms", it) } ?: "—",
                        )
                        DiagRow("SRTP Media Encryption", if (rtp.srtpActive) "Active" else "Not Active (Requires PJSIP NDK)")
                        HorizontalDivider(color = ext.cardBorder, modifier = Modifier.padding(vertical = 6.dp))
                        DiagRow("Android Audio Mode", diag.audioModeLabel)
                        DiagRow("Active Audio Output", diag.activeAudioDevice)
                        DiagRow("Permissions (Mic / Phone / Call / Notif)", listOf(
                            if (diag.microphonePermissionGranted) "MIC✓" else "MIC✗",
                            if (diag.phoneStatePermissionGranted) "SIM✓" else "SIM✗",
                            if (diag.callPhonePermissionGranted) "CALL✓" else "CALL✗",
                            if (diag.notificationsPermissionGranted) "NOTIF✓" else "NOTIF✗",
                        ).joinToString("  "))
                    }
                }

                // 4. Redacted SIP Signaling Trace
                item {
                    SectionHeader(
                        title = "Sanitized SIP Signaling Trace",
                        subtitle = "Credentials and Authorization headers are strictly redacted",
                        icon = Icons.Default.Terminal,
                    )
                }

                if (state.sipLogs.isEmpty()) {
                    item {
                        SoftphoneSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                            Text(
                                text = "No SIP packets transmitted yet. Configure and register a real SIP account to inspect live signaling responses.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                } else {
                    items(state.sipLogs) { entry ->
                        SoftphoneSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                            val time = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(entry.timestampMillis))
                            Text(
                                text = "[$time] ${entry.direction} • ${entry.summary}",
                                fontFamily = JetBrainsMonoFamily,
                                style = MaterialTheme.typography.bodySmall,
                                color = when (entry.direction) {
                                    "ERR" -> ext.callEnd
                                    "TLS", "STUN" -> ext.sipAccent
                                    else -> MaterialTheme.colorScheme.onSurface
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DiagRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            fontFamily = JetBrainsMonoFamily,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}
