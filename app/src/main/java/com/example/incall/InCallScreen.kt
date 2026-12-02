package com.example.incall

import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PhoneForwarded
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.BluetoothAudio
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Dialpad
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Headset
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PhoneInTalk
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.WifiCalling3
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.app.UniversalSoftphoneApp
import com.example.audio.AudioQualityMode
import com.example.core.model.ActiveCallPhase
import com.example.core.model.AudioRoute
import com.example.core.model.CallQualityTier
import com.example.core.model.TransferState
import com.example.core.ui.ContactAvatar
import com.example.core.ui.DialPadKey
import com.example.core.ui.RouteBadgePill
import com.example.core.ui.SoftphoneSurfaceCard
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalSoftphoneColors
import com.example.ui.theme.UniversalSoftphoneTheme
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InCallScreen(
    viewModel: InCallViewModel,
    onClose: () -> Unit,
    onOpenPremiumUpgrade: () -> Unit = {},
) {
    val call by viewModel.activeCall.collectAsStateWithLifecycle()
    val rtp by viewModel.rtpStats.collectAsStateWithLifecycle()
    val elapsed by viewModel.elapsedSeconds.collectAsStateWithLifecycle()
    val quality by viewModel.liveQuality.collectAsStateWithLifecycle()
    val networkWarning by viewModel.networkChangeWarning.collectAsStateWithLifecycle()
    val audioQualityState by viewModel.audioQualityState.collectAsStateWithLifecycle()
    val audioModeFeedback by viewModel.audioModeFeedback.collectAsStateWithLifecycle()
    val ext = LocalSoftphoneColors.current

    var showDtmfSheet by remember { mutableStateOf(false) }
    var showAudioSheet by remember { mutableStateOf(false) }
    var showAudioQualitySheet by remember { mutableStateOf(false) }
    var showTransferDialog by remember { mutableStateOf(false) }
    var showConferenceDialog by remember { mutableStateOf(false) }

    BackHandler {
        if (!call.isActive) onClose()
    }

    LaunchedEffect(call.phase) {
        if (call.phase == ActiveCallPhase.IDLE) {
            onClose()
        }
    }

    val qualityColor = when (quality.tier) {
        CallQualityTier.EXCELLENT -> ext.callActive
        CallQualityTier.GOOD -> ext.sipAccent
        CallQualityTier.FAIR -> ext.callHold
        CallQualityTier.POOR -> ext.callEnd
        CallQualityTier.UNAVAILABLE -> Color(0xFF94A3B8)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color(0xFF040912),
                        Color(0xFF091524),
                        Color(0xFF000000),
                    )
                )
            )
            .statusBarsPadding()
            .navigationBarsPadding(),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 520.dp)
                .padding(horizontal = 24.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            // Top Status Header + Live Quality Indicator + Network Change Warning
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RouteBadgePill(
                        label = call.routeLabel.ifBlank { "SIP VoIP" },
                        accentColor = ext.sipAccent,
                        selected = true,
                        // Avoid unnecessary animations during active/held calls; pulse only on incoming ring
                        pulsingDot = call.phase == ActiveCallPhase.RINGING_INCOMING,
                        icon = Icons.Default.WifiCalling3,
                    )
                    RouteBadgePill(
                        label = quality.tier.label,
                        accentColor = qualityColor,
                        selected = quality.tier != CallQualityTier.UNAVAILABLE,
                        icon = Icons.Default.NetworkCheck,
                        modifier = Modifier.testTag("incall_quality_badge"),
                    )
                }
                val isUltraActive = audioQualityState.activeMode == AudioQualityMode.ULTRA
                RouteBadgePill(
                    label = if (isUltraActive) "Ultra Audio Active" else "Normal Audio",
                    accentColor = if (isUltraActive) ext.callActive else Color(0xFF94A3B8),
                    selected = isUltraActive,
                    icon = if (isUltraActive) Icons.Default.HighQuality else Icons.Default.GraphicEq,
                    modifier = Modifier.testTag("incall_audio_mode_pill"),
                )
                Text(
                    text = when (call.phase) {
                        ActiveCallPhase.DIALING -> "DIALING"
                        ActiveCallPhase.RINGING_OUTGOING -> "RINGING"
                        ActiveCallPhase.RINGING_INCOMING -> "INCOMING SIP CALL"
                        ActiveCallPhase.CONNECTING -> "CONNECTING"
                        ActiveCallPhase.CONNECTED -> formatCallTimer(elapsed)
                        ActiveCallPhase.HOLD -> "ON HOLD • ${formatCallTimer(elapsed)}"
                        ActiveCallPhase.ENDED -> "CALL ENDED"
                        ActiveCallPhase.FAILED -> "CALL FAILED"
                        ActiveCallPhase.IDLE -> "IDLE"
                    },
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (call.phase == ActiveCallPhase.HOLD) ext.callHold else ext.sipAccent,
                    modifier = Modifier.testTag("incall_status_timer"),
                )
                if (!call.statusDetail.isNullOrBlank()) {
                    Text(
                        text = call.statusDetail!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF94A3B8),
                        textAlign = TextAlign.Center,
                    )
                }

                // Transfer status banner when REFER is active/completed/failed
                AnimatedVisibility(visible = call.transferState != TransferState.IDLE && !call.transferStatusDetail.isNullOrBlank()) {
                    val tColor = when (call.transferState) {
                        TransferState.ACCEPTED -> ext.callActive
                        TransferState.FAILED -> ext.callEnd
                        else -> ext.callHold
                    }
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = tColor.copy(alpha = 0.16f),
                        border = BorderStroke(1.dp, tColor.copy(alpha = 0.5f)),
                    ) {
                        Text(
                            text = call.transferStatusDetail.orEmpty(),
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }

                // Network Change Warning banner
                AnimatedVisibility(visible = !networkWarning.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = ext.callHold.copy(alpha = 0.2f),
                        border = BorderStroke(1.dp, ext.callHold.copy(alpha = 0.6f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.Warning,
                                contentDescription = "Network warning",
                                tint = ext.callHold,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = networkWarning.orEmpty(),
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(
                                onClick = viewModel::clearNetworkWarning,
                                modifier = Modifier.size(28.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Dismiss network warning",
                                    tint = Color.White,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                }

                // Non-disruptive notice if Premium expired mid-call and safely downgraded to Normal
                val downgradeNotice = audioQualityState.downgradeNotice
                AnimatedVisibility(visible = !downgradeNotice.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = ext.sipAccent.copy(alpha = 0.22f),
                        border = BorderStroke(1.dp, ext.sipAccent.copy(alpha = 0.6f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("incall_audio_downgrade_banner"),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.GraphicEq,
                                contentDescription = "Audio mode changed",
                                tint = ext.sipAccent,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = downgradeNotice.orEmpty(),
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(
                                onClick = viewModel::dismissAudioDowngradeNotice,
                                modifier = Modifier.size(28.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Dismiss audio notice",
                                    tint = Color.White,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                }
            }

            // Center Caller Identity + Real RTP & Quality Telemetry Chip
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                ContactAvatar(
                    name = call.remoteName?.ifBlank { call.remoteNumber } ?: call.remoteNumber,
                    size = 90.dp,
                    accentColor = ext.sipAccent,
                )
                Text(
                    text = call.remoteName?.ifBlank { call.remoteNumber } ?: call.remoteNumber,
                    style = MaterialTheme.typography.headlineMedium,
                    color = Color.White,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!call.remoteName.isNullOrBlank()) {
                    Text(
                        text = call.remoteNumber,
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 14.sp,
                        color = Color(0xFF94A3B8),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (call.dtmfSent.isNotEmpty()) {
                    Text(
                        text = "DTMF: ${call.dtmfSent}",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 13.sp,
                        color = ext.sipAccent,
                    )
                }

                // Real measurable RTP & signaling telemetry (never fabricated)
                if (rtp.isMediaActive || call.signalingRttMs != null) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = Color(0x22FFFFFF),
                        border = BorderStroke(1.dp, Color(0x33FFFFFF)),
                    ) {
                        val codecText = rtp.codec ?: "Unavailable"
                        val rttText = quality.rttMs?.let { "${it}ms" } ?: "Unavailable"
                        val jitterText = rtp.jitterMs?.let { String.format(Locale.US, "%.1fms", it) } ?: "Unavailable"
                        val lossText = rtp.packetLossPercent?.let { String.format(Locale.US, "%.1f%%", it) } ?: "Unavailable"
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Text(
                                text = "$codecText • ${quality.networkType} • RTT $rttText",
                                style = MaterialTheme.typography.labelMedium,
                                color = Color(0xFFE2E8F0),
                            )
                            if (rtp.isMediaActive) {
                                val jbText = rtp.jitterBufferTargetMs?.let { " • JB ${it}ms" }.orEmpty()
                                val plcText = if (rtp.plcConcealedFrames > 0) " • PLC ${rtp.plcConcealedFrames}" else ""
                                Text(
                                    text = "TX ${rtp.packetsSent} / RX ${rtp.packetsReceived} • Jitter $jitterText • Loss $lossText$jbText$plcText",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color(0xFF94A3B8),
                                )
                            }
                        }
                    }
                }
            }

            // Bottom Call Controls
            if (call.phase == ActiveCallPhase.RINGING_INCOMING) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 16.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Surface(
                            onClick = viewModel::reject,
                            shape = CircleShape,
                            color = ext.callEnd,
                            modifier = Modifier
                                .size(74.dp)
                                .testTag("incoming_decline_button"),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.CallEnd,
                                    contentDescription = "Decline incoming call",
                                    tint = Color.White,
                                    modifier = Modifier.size(32.dp),
                                )
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Text("Decline", color = Color.White, style = MaterialTheme.typography.labelLarge)
                    }

                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Surface(
                            onClick = viewModel::answer,
                            shape = CircleShape,
                            color = ext.callActive,
                            modifier = Modifier
                                .size(74.dp)
                                .testTag("incoming_answer_button"),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.Call,
                                    contentDescription = "Answer incoming call",
                                    tint = Color.White,
                                    modifier = Modifier.size(32.dp),
                                )
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Text("Answer", color = Color.White, style = MaterialTheme.typography.labelLarge)
                    }
                }
            } else {
                val canMidCallSipControl = call.phase == ActiveCallPhase.CONNECTED || call.phase == ActiveCallPhase.HOLD
                Column(
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                    ) {
                        InCallControlButton(
                            icon = if (call.isMuted) Icons.Default.MicOff else Icons.Default.Mic,
                            label = if (call.isMuted) "Unmute" else "Mute",
                            active = call.isMuted,
                            onClick = viewModel::toggleMute,
                            testTag = "incall_mute_button",
                        )
                        InCallControlButton(
                            icon = Icons.Default.Dialpad,
                            label = "Keypad",
                            active = showDtmfSheet,
                            onClick = { showDtmfSheet = true },
                            testTag = "incall_dtmf_button",
                        )
                        InCallControlButton(
                            icon = Icons.AutoMirrored.Filled.VolumeUp,
                            label = "Speaker",
                            active = call.audioRoute == AudioRoute.SPEAKER,
                            onClick = {
                                val next = if (call.audioRoute == AudioRoute.SPEAKER) AudioRoute.EARPIECE else AudioRoute.SPEAKER
                                viewModel.setAudioRoute(next)
                            },
                            testTag = "incall_speaker_button",
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                    ) {
                        InCallControlButton(
                            icon = if (call.isOnHold) Icons.Default.PlayArrow else Icons.Default.Pause,
                            label = if (call.isOnHold) "Resume" else "Hold",
                            active = call.isOnHold,
                            enabled = canMidCallSipControl,
                            onClick = viewModel::toggleHold,
                            testTag = "incall_hold_button",
                        )
                        InCallControlButton(
                            icon = when (call.audioRoute) {
                                AudioRoute.BLUETOOTH -> Icons.Default.BluetoothAudio
                                AudioRoute.WIRED_HEADSET -> Icons.Default.Headset
                                else -> Icons.Default.PhoneInTalk
                            },
                            label = call.audioRoute.label,
                            active = call.audioRoute == AudioRoute.BLUETOOTH || call.audioRoute == AudioRoute.WIRED_HEADSET,
                            onClick = { showAudioSheet = true },
                            testTag = "incall_audio_route_button",
                        )
                        InCallControlButton(
                            icon = Icons.AutoMirrored.Filled.PhoneForwarded,
                            label = "Transfer",
                            active = call.transferState == TransferState.IN_PROGRESS,
                            enabled = canMidCallSipControl,
                            onClick = { showTransferDialog = true },
                            testTag = "incall_transfer_button",
                        )
                    }

                    // Audio Quality Selector + End Call CTA + Conference Bridge
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val isUltra = audioQualityState.activeMode == AudioQualityMode.ULTRA
                        InCallControlButton(
                            icon = if (isUltra) Icons.Default.HighQuality else Icons.Default.GraphicEq,
                            label = if (isUltra) "Ultra Audio" else "Audio Quality",
                            active = isUltra,
                            onClick = {
                                viewModel.clearAudioModeFeedback()
                                showAudioQualitySheet = true
                            },
                            testTag = "incall_audio_quality_button",
                        )

                        Surface(
                            onClick = {
                                viewModel.endCall()
                                onClose()
                            },
                            shape = CircleShape,
                            color = ext.callEnd,
                            modifier = Modifier
                                .size(72.dp)
                                .testTag("incall_end_button"),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.CallEnd,
                                    contentDescription = "End call",
                                    tint = Color.White,
                                    modifier = Modifier.size(32.dp),
                                )
                            }
                        }

                        InCallControlButton(
                            icon = Icons.Default.Groups,
                            label = "Conference",
                            active = false,
                            enabled = canMidCallSipControl,
                            onClick = { showConferenceDialog = true },
                            testTag = "incall_conference_button",
                        )
                    }

                    Text(
                        text = "SIP VoIP controls active in-app • Native SIM calls use Android Telecom UI",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFF64748B),
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }

    if (showAudioQualitySheet) {
        AudioQualitySelectorSheet(
            audioState = audioQualityState,
            rtpStats = rtp,
            feedbackMessage = audioModeFeedback,
            onSelectMode = { mode ->
                viewModel.selectAudioQualityMode(mode)
            },
            onUpgradeToPremium = onOpenPremiumUpgrade,
            onDismiss = {
                showAudioQualitySheet = false
                viewModel.clearAudioModeFeedback()
            },
        )
    }

    if (showDtmfSheet) {
        ModalBottomSheet(
            onDismissRequest = { showDtmfSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surface,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("In-Call DTMF Keypad (RFC 4733 + SIP INFO)", style = MaterialTheme.typography.titleMedium)
                val rows = listOf(
                    listOf("1", "2", "3"),
                    listOf("4", "5", "6"),
                    listOf("7", "8", "9"),
                    listOf("*", "0", "#"),
                )
                rows.forEach { row ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        row.forEach { digit ->
                            DialPadKey(
                                digit = digit,
                                letters = "",
                                onClick = { viewModel.sendDtmf(digit.first()) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    if (showAudioSheet) {
        ModalBottomSheet(
            onDismissRequest = { showAudioSheet = false },
            containerColor = MaterialTheme.colorScheme.surface,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("Select Audio Output Device", style = MaterialTheme.typography.titleMedium)
                if (call.availableAudioDevices.isNotEmpty()) {
                    call.availableAudioDevices.forEach { device ->
                        SoftphoneSurfaceCard(
                            onClick = {
                                viewModel.setAudioRoute(device.route)
                                showAudioSheet = false
                            },
                            borderColor = if (call.audioRoute == device.route) MaterialTheme.colorScheme.primary else ext.cardBorder,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("audio_device_${device.route.name.lowercase()}"),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(device.displayName, style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        text = device.detail,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                if (call.audioRoute == device.route) {
                                    Text(
                                        "Active",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                        }
                    }
                } else {
                    call.availableAudioRoutes.forEach { route ->
                        SoftphoneSurfaceCard(
                            onClick = {
                                viewModel.setAudioRoute(route)
                                showAudioSheet = false
                            },
                            borderColor = if (call.audioRoute == route) MaterialTheme.colorScheme.primary else ext.cardBorder,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(route.label, style = MaterialTheme.typography.titleSmall)
                                if (call.audioRoute == route) {
                                    Text(
                                        "Active",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    if (showTransferDialog) {
        var target by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showTransferDialog = false },
            title = { Text("SIP Blind Transfer (RFC 3515 REFER)") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Send an RFC 3515 SIP REFER request asking your SIP server/PBX to transfer this active call to another extension or SIP URI.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    OutlinedTextField(
                        value = target,
                        onValueChange = { target = it },
                        label = { Text("Extension or SIP URI") },
                        placeholder = { Text("e.g. 1002 or sip:alice@pbx.example.com") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("transfer_target_input"),
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.transferCall(target.trim())
                        showTransferDialog = false
                    },
                    enabled = target.trim().isNotEmpty(),
                    modifier = Modifier.testTag("confirm_transfer_button"),
                ) {
                    Text("Send REFER")
                }
            },
            dismissButton = {
                TextButton(onClick = { showTransferDialog = false }) { Text("Cancel") }
            },
        )
    }

    if (showConferenceDialog) {
        var bridgeRoom by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showConferenceDialog = false },
            title = { Text("SIP Conference Calling") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Local on-device multi-party SIP audio mixing is not supported by the pure-Kotlin single-dialog engine (requires native PJSIP NDK conference bridge).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "If your SIP PBX provides a server-side conference room (e.g., Asterisk ConfBridge / FreeSWITCH), you can transfer this call to the conference extension via RFC 3515 REFER:",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    OutlinedTextField(
                        value = bridgeRoom,
                        onValueChange = { bridgeRoom = it },
                        label = { Text("PBX Conference Room / URI (Optional)") },
                        placeholder = { Text("e.g. 8000 or sip:conf@pbx.example.com") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                if (bridgeRoom.trim().isNotEmpty()) {
                    Button(
                        onClick = {
                            viewModel.transferCall(bridgeRoom.trim())
                            showConferenceDialog = false
                        },
                    ) {
                        Text("Transfer to Bridge")
                    }
                } else {
                    OutlinedButton(onClick = { showConferenceDialog = false }) {
                        Text("Understood")
                    }
                }
            },
            dismissButton = {
                if (bridgeRoom.trim().isNotEmpty()) {
                    TextButton(onClick = { showConferenceDialog = false }) { Text("Cancel") }
                }
            },
        )
    }
}

@Composable
private fun InCallControlButton(
    icon: ImageVector,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    testTag: String,
    enabled: Boolean = true,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Surface(
            onClick = onClick,
            enabled = enabled,
            shape = CircleShape,
            color = when {
                !enabled -> Color(0x14FFFFFF)
                active -> Color.White
                else -> Color(0x26FFFFFF)
            },
            border = BorderStroke(1.dp, if (enabled) Color(0x3DFFFFFF) else Color(0x1AFFFFFF)),
            modifier = Modifier
                .size(62.dp)
                .testTag(testTag),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = when {
                        !enabled -> Color(0xFF64748B)
                        active -> Color.Black
                        else -> Color.White
                    },
                    modifier = Modifier.size(26.dp),
                )
            }
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (enabled) Color(0xFFCBD5E1) else Color(0xFF64748B),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun formatCallTimer(seconds: Long): String {
    val hrs = seconds / 3600
    val mins = (seconds % 3600) / 60
    val secs = seconds % 60
    return if (hrs > 0) {
        String.format(Locale.US, "%02d:%02d:%02d", hrs, mins, secs)
    } else {
        String.format(Locale.US, "%02d:%02d", mins, secs)
    }
}

/**
 * Lock-screen compatible Incoming SIP Call Activity triggered by NotificationCompat fullScreenIntent.
 */
class IncomingCallActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }

        val app = application as UniversalSoftphoneApp
        val vm = InCallViewModel(
            sipEngine = app.container.sipEngine,
            audioQualityManager = app.container.audioQualityManager,
            diagnosticsCollector = app.container.diagnosticsCollector,
            postCallSummary = app.container.lastPostCallSummary,
            onDismissPostCallSummary = app.container::dismissPostCallSummary,
        )

        setContent {
            UniversalSoftphoneTheme {
                InCallScreen(
                    viewModel = vm,
                    onClose = { finish() },
                )
            }
        }
    }
}
