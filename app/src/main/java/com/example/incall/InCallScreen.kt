package com.example.incall

import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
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
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.BluetoothAudio
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Dialpad
import androidx.compose.material.icons.filled.Headset
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PhoneInTalk
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.WifiCalling3
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.app.UniversalSoftphoneApp
import com.example.core.model.ActiveCallPhase
import com.example.core.model.AudioRoute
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
) {
    val call by viewModel.activeCall.collectAsStateWithLifecycle()
    val rtp by viewModel.rtpStats.collectAsStateWithLifecycle()
    val elapsed by viewModel.elapsedSeconds.collectAsStateWithLifecycle()
    val ext = LocalSoftphoneColors.current

    var showDtmfSheet by remember { mutableStateOf(false) }
    var showAudioSheet by remember { mutableStateOf(false) }

    BackHandler {
        if (!call.isActive) onClose()
    }

    LaunchedEffect(call.phase) {
        if (call.phase == ActiveCallPhase.IDLE) {
            onClose()
        }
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
                .padding(horizontal = 24.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            // Top Status Header
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                RouteBadgePill(
                    label = call.routeLabel.ifBlank { "SIP VoIP" },
                    accentColor = ext.sipAccent,
                    selected = true,
                    pulsingDot = call.isActive,
                    icon = Icons.Default.WifiCalling3,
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
                    )
                }
            }

            // Center Caller Identity + Real RTP Telemetry Chip
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ContactAvatar(
                    name = call.remoteName?.ifBlank { call.remoteNumber } ?: call.remoteNumber,
                    size = 96.dp,
                    accentColor = ext.sipAccent,
                )
                Text(
                    text = call.remoteName?.ifBlank { call.remoteNumber } ?: call.remoteNumber,
                    style = MaterialTheme.typography.headlineMedium,
                    color = Color.White,
                    textAlign = TextAlign.Center,
                )
                if (!call.remoteName.isNullOrBlank()) {
                    Text(
                        text = call.remoteNumber,
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 14.sp,
                        color = Color(0xFF94A3B8),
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

                // Real measurable RTP telemetry (only shown when media session is active)
                if (rtp.isMediaActive) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = Color(0x22FFFFFF),
                        border = BorderStroke(1.dp, Color(0x33FFFFFF)),
                    ) {
                        val jitterText = rtp.jitterMs?.let { String.format(Locale.US, "%.1f ms", it) } ?: "—"
                        Text(
                            text = "${rtp.codec ?: "G.711"}  •  TX ${rtp.packetsSent} / RX ${rtp.packetsReceived}  •  Jitter $jitterText",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color(0xFFCBD5E1),
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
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
                Column(
                    verticalArrangement = Arrangement.spacedBy(20.dp),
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
                            active = call.audioRoute == AudioRoute.BLUETOOTH,
                            onClick = { showAudioSheet = true },
                            testTag = "incall_audio_route_button",
                        )
                    }

                    // End Call CTA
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
                }
            }
        }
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
                Text("In-Call DTMF Keypad", style = MaterialTheme.typography.titleMedium)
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
                Text("Select Audio Route", style = MaterialTheme.typography.titleMedium)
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
                                Text("Active", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

@Composable
private fun InCallControlButton(
    icon: ImageVector,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    testTag: String,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Surface(
            onClick = onClick,
            shape = CircleShape,
            color = if (active) Color.White else Color(0x26FFFFFF),
            border = BorderStroke(1.dp, Color(0x3DFFFFFF)),
            modifier = Modifier
                .size(62.dp)
                .testTag(testTag),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = if (active) Color.Black else Color.White,
                    modifier = Modifier.size(26.dp),
                )
            }
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = Color(0xFFCBD5E1),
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
        val vm = InCallViewModel(app.container.sipEngine)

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
