package com.example.settings

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.BatteryAlert
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SignalCellularAlt
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.WifiCalling3
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.core.model.CallQualityTier
import com.example.core.model.SipRegistrationState
import com.example.core.security.SensitiveDataMasker
import com.example.core.ui.RouteBadgePill
import com.example.core.ui.SectionHeader
import com.example.core.ui.SoftphoneSurfaceCard
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalSoftphoneColors
import kotlinx.coroutines.delay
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
    val quality = state.callQuality

    var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(state.sipRegState) {
        if (state.sipRegState is SipRegistrationState.Registered) {
            while (true) {
                nowMillis = System.currentTimeMillis()
                delay(1000L)
            }
        }
    }

    BackHandler(onBack = onNavigateBack)

    LaunchedEffect(Unit) {
        viewModel.refreshDiagnostics()
    }

    val qualityColor = when (quality.tier) {
        CallQualityTier.EXCELLENT -> ext.callActive
        CallQualityTier.GOOD -> ext.sipAccent
        CallQualityTier.FAIR -> ext.callHold
        CallQualityTier.POOR -> ext.callEnd
        CallQualityTier.UNAVAILABLE -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Call Quality & Diagnostics") },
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
                // Network Change Warning Banner
                item {
                    AnimatedVisibility(visible = !state.networkChangeWarning.isNullOrBlank()) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = ext.callHold.copy(alpha = 0.16f),
                            border = BorderStroke(1.dp, ext.callHold.copy(alpha = 0.55f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("diagnostics_network_warning"),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Warning,
                                    contentDescription = "Network change warning",
                                    tint = ext.callHold,
                                )
                                Text(
                                    text = state.networkChangeWarning.orEmpty(),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f),
                                )
                                IconButton(onClick = viewModel::clearNetworkChangeWarning) {
                                    Icon(Icons.Default.Close, contentDescription = "Dismiss warning")
                                }
                            }
                        }
                    }
                }

                // 1. Live Call Quality Indicator Hero Card
                item {
                    SoftphoneSurfaceCard(
                        borderColor = qualityColor.copy(alpha = 0.6f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("call_quality_monitor_card"),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            SectionHeader(
                                title = "Call Quality Monitor",
                                subtitle = "Real-time measured telemetry only",
                                icon = Icons.Default.SignalCellularAlt,
                            )
                            RouteBadgePill(
                                label = quality.tier.label,
                                accentColor = qualityColor,
                                selected = quality.tier != CallQualityTier.UNAVAILABLE,
                                pulsingDot = rtp.isMediaActive,
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = quality.explanation,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(10.dp))
                        HorizontalDivider(color = ext.cardBorder)
                        Spacer(Modifier.height(8.dp))
                        DiagRow("Connection Status", quality.connectionStatus)
                        DiagRow("Network Type", quality.networkType)
                        DiagRow("Selected SIM / SIP Route", quality.activeRouteLabel)
                        DiagRow("SIP Registration Status", quality.sipRegistrationStatus)
                        DiagRow("Active Codec", quality.activeCodec ?: "Unavailable")
                        DiagRow("Round-Trip Latency (RTT)", quality.rttMs?.let { "$it ms" } ?: "Unavailable")
                        DiagRow(
                            "RFC 3550 Jitter",
                            quality.jitterMs?.let { String.format(Locale.US, "%.2f ms", it) } ?: "Unavailable",
                        )
                        DiagRow(
                            "Packet Loss",
                            quality.packetLossPercent?.let { String.format(Locale.US, "%.2f%%", it) } ?: "Unavailable",
                        )
                        DiagRow("Signal Strength", quality.signalSummary)
                    }
                }

                // 2. SIP Signaling & Expiry Diagnostics
                item {
                    SoftphoneSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                        SectionHeader(title = "SIP Engine & NAT Traversal", icon = Icons.Default.WifiCalling3)
                        Spacer(Modifier.height(10.dp))
                        val reg = state.sipRegState
                        val expiryText = if (reg is SipRegistrationState.Registered) {
                            "${((reg.expiresAtMillis - nowMillis) / 1000L).coerceAtLeast(0L)}s remaining"
                        } else {
                            "Unavailable"
                        }
                        val lastCode = when (reg) {
                            is SipRegistrationState.Registered -> reg.lastResponseCode.toString()
                            is SipRegistrationState.Failed -> reg.responseCode?.toString() ?: "Transport Error"
                            else -> "Unavailable"
                        }
                        val mask = state.preferences.maskSensitiveInfo
                        val localIpShown = if (mask) SensitiveDataMasker.maskIpAddress(diag.localIpAddress) else (diag.localIpAddress ?: "Unavailable")
                        val stunShown = if (mask) SensitiveDataMasker.maskIpAddress(diag.stunMappedAddress) else (diag.stunMappedAddress ?: "Unavailable")
                        val natDiagnosis = when {
                            diag.localIpAddress.isNullOrBlank() || diag.stunMappedAddress.isNullOrBlank() -> "Unavailable (Run STUN / Register)"
                            diag.stunMappedAddress.startsWith(diag.localIpAddress) -> "Direct Public IP (No NAT)"
                            else -> "NAT Detected ($localIpShown -> $stunShown)"
                        }
                        DiagRow("Active Engine", state.sipEngineName)
                        DiagRow("Active SIP Profile", if (state.sipConfig.isConfigured) state.sipConfig.effectiveProfileName else "Unavailable")
                        DiagRow("Registration Expiry", expiryText)
                        DiagRow("Last SIP Code", lastCode)
                        DiagRow("Transport", if (state.sipConfig.isConfigured) state.sipConfig.transport.label else "Unavailable")
                        DiagRow("Local IPv4", localIpShown)
                        DiagRow("STUN Public Endpoint", stunShown)
                        DiagRow("NAT Diagnostics", natDiagnosis)
                    }
                }

                // 3. RTP Media, Network & Hardware Audio Telemetry
                item {
                    SoftphoneSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                        SectionHeader(
                            title = "RTP Media & Audio Hardware",
                            subtitle = "Populated only during active SIP calls; unavailable metrics never fabricated",
                            icon = Icons.Default.GraphicEq,
                        )
                        Spacer(Modifier.height(10.dp))
                        DiagRow("Media Session", if (rtp.isMediaActive) "Active" else "Idle")
                        DiagRow("Sample Rate", rtp.sampleRateHz?.let { "$it Hz" } ?: "Unavailable")
                        DiagRow("Local RTP Port", rtp.localRtpPort?.toString() ?: "Unavailable")
                        DiagRow("Remote RTP Endpoint", rtp.remoteEndpoint ?: "Unavailable")
                        DiagRow("Packets Sent / Received", if (rtp.isMediaActive) "${rtp.packetsSent} / ${rtp.packetsReceived}" else "Unavailable")
                        DiagRow("SRTP Media Encryption", if (rtp.srtpActive) "Active" else "Unavailable (Requires PJSIP NDK)")
                        HorizontalDivider(color = ext.cardBorder, modifier = Modifier.padding(vertical = 6.dp))
                        DiagRow("Network Connectivity", if (diag.isConnected) "Online" else "Offline")
                        DiagRow("Metered / VPN", "${if (diag.isMetered) "Metered" else "Unmetered"} • VPN ${if (diag.isVpnActive) "Active" else "Off"}")
                        DiagRow("Android Audio Mode", diag.audioModeLabel)
                        DiagRow("Active Audio Output", diag.activeAudioDevice)
                        DiagRow(
                            "Permissions",
                            listOf(
                                if (diag.microphonePermissionGranted) "MIC✓" else "MIC✗",
                                if (diag.phoneStatePermissionGranted) "SIM✓" else "SIM✗",
                                if (diag.callPhonePermissionGranted) "CALL✓" else "CALL✗",
                                if (diag.bluetoothPermissionGranted) "BT✓" else "BT✗",
                                if (diag.contactsPermissionGranted) "CONT✓" else "CONT✗",
                                if (diag.notificationsPermissionGranted) "NOTIF✓" else "NOTIF✗",
                            ).joinToString(" "),
                        )
                    }
                }

                // 4. Call Quality History (Persisted in Room)
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SectionHeader(
                            title = "Call Quality History (${state.callQualityHistory.size})",
                            subtitle = "Recorded after completed SIP calls",
                            icon = Icons.Default.History,
                        )
                        if (state.callQualityHistory.isNotEmpty()) {
                            TextButton(
                                onClick = viewModel::clearCallQualityHistory,
                                modifier = Modifier.testTag("clear_quality_history_button"),
                            ) {
                                Icon(Icons.Default.DeleteSweep, contentDescription = null, modifier = Modifier.size(16.dp))
                                Text("Clear")
                            }
                        }
                    }
                }

                if (state.callQualityHistory.isEmpty()) {
                    item {
                        SoftphoneSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                            Text(
                                text = "No SIP call quality records yet. Real latency, jitter, packet loss, codec, and network summaries are saved automatically after SIP calls.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                } else {
                    items(state.callQualityHistory, key = { it.id }) { record ->
                        val tier = runCatching { CallQualityTier.valueOf(record.qualityTier) }
                            .getOrDefault(CallQualityTier.UNAVAILABLE)
                        val tierColor = when (tier) {
                            CallQualityTier.EXCELLENT -> ext.callActive
                            CallQualityTier.GOOD -> ext.sipAccent
                            CallQualityTier.FAIR -> ext.callHold
                            CallQualityTier.POOR -> ext.callEnd
                            CallQualityTier.UNAVAILABLE -> MaterialTheme.colorScheme.onSurfaceVariant
                        }
                        val time = SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(Date(record.timestampMillis))
                        SoftphoneSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(record.remoteDisplay, style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        text = "$time • ${record.routeLabel} • ${record.durationSeconds}s",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                RouteBadgePill(
                                    label = tier.label,
                                    accentColor = tierColor,
                                    selected = tier != CallQualityTier.UNAVAILABLE,
                                )
                            }
                            Spacer(Modifier.height(6.dp))
                            val rttText = record.rttMs?.let { "${it}ms" } ?: "Unavailable"
                            val jitterText = record.jitterMs?.let { String.format(Locale.US, "%.1fms", it) } ?: "Unavailable"
                            val lossText = record.packetLossPercent?.let { String.format(Locale.US, "%.2f%%", it) } ?: "Unavailable"
                            Text(
                                text = "Codec: ${record.codec ?: "Unavailable"} • RTT: $rttText • Jitter: $jitterText • Loss: $lossText",
                                fontFamily = JetBrainsMonoFamily,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "Network: ${record.networkType} • Signal: ${record.signalSummary}" +
                                    if (record.hadNetworkChangeWarning) " • Network Changed" else "",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (record.hadNetworkChangeWarning) ext.callHold else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                // 5. Redacted SIP Signaling Trace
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
                // 6. Battery Optimization & Android Background Reliability
                item {
                    val bat = state.batteryStatus
                    SoftphoneSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                        SectionHeader(
                            title = "Battery & Background Reliability",
                            subtitle = "Android ${android.os.Build.VERSION.RELEASE} (API ${bat.androidApiLevel})",
                            icon = Icons.Default.BatteryAlert,
                        )
                        Spacer(Modifier.height(8.dp))
                        DiagRow("Battery Mode", bat.statusLabel)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = bat.guidance,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(
                            onClick = viewModel::openBatteryOptimizationSettings,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Open Android Battery Settings")
                        }
                    }
                }

                // 7. Local Redacted Crash & Error Reports
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SectionHeader(
                            title = "Redacted Local Error Logs (${state.crashLogs.size})",
                            subtitle = "Credentials & tokens stripped • Stored on-device only",
                            icon = Icons.Default.BugReport,
                        )
                        if (state.crashLogs.isNotEmpty()) {
                            TextButton(
                                onClick = viewModel::clearCrashLogs,
                                modifier = Modifier.testTag("clear_crash_logs_button"),
                            ) {
                                Text("Clear")
                            }
                        }
                    }
                }

                if (state.crashLogs.isEmpty()) {
                    item {
                        SoftphoneSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                            Text(
                                text = "No unhandled crashes or handled error reports recorded. Reports stay strictly on-device and redact SIP Authorization headers, passwords, and API tokens.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                } else {
                    items(state.crashLogs) { entry ->
                        val ts = SimpleDateFormat("MMM d, HH:mm:ss", Locale.US).format(Date(entry.timestampMillis))
                        SoftphoneSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                            Text(
                                text = "[$ts] ${entry.exceptionType} (${entry.threadName})",
                                style = MaterialTheme.typography.titleSmall,
                                color = ext.callEnd,
                            )
                            Text(
                                text = entry.redactedMessage,
                                fontFamily = JetBrainsMonoFamily,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            if (entry.redactedStackPreview.isNotBlank()) {
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = entry.redactedStackPreview,
                                    fontFamily = JetBrainsMonoFamily,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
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
