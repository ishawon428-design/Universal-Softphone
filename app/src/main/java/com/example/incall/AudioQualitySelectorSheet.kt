package com.example.incall

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.WorkspacePremium
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.audio.AudioQualityMode
import com.example.audio.AudioQualityState
import com.example.core.model.RtpStatsSnapshot
import com.example.core.ui.RouteBadgePill
import com.example.ui.theme.LocalSoftphoneColors

/**
 * Active SIP Call Audio Quality Selector Bottom Sheet.
 *
 * Allows switching between NORMAL QUALITY (Free) and ULTRA QUALITY (Premium Only) live during an
 * active SIP call without disconnecting. Strictly enforces verified Premium entitlement and reports
 * only genuinely supported & active DSP/codec capabilities.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AudioQualitySelectorSheet(
    audioState: AudioQualityState,
    rtpStats: RtpStatsSnapshot,
    feedbackMessage: String?,
    onSelectMode: (AudioQualityMode) -> Unit,
    onUpgradeToPremium: () -> Unit,
    onDismiss: () -> Unit,
) {
    val ext = LocalSoftphoneColors.current
    val isUltraActive = audioState.activeMode == AudioQualityMode.ULTRA
    val isPremium = audioState.isPremiumEntitled
    val runtime = audioState.runtimeStatus
    val caps = audioState.capabilities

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
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.GraphicEq,
                        contentDescription = "SIP Audio Quality",
                        tint = if (isUltraActive) ext.callActive else ext.sipAccent,
                    )
                    Text(
                        text = "SIP Audio Quality",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                RouteBadgePill(
                    label = if (isUltraActive) "Ultra Active" else "Normal",
                    accentColor = if (isUltraActive) ext.callActive else ext.sipAccent,
                    selected = true,
                    modifier = Modifier.testTag("audio_sheet_active_badge"),
                )
            }

            Text(
                text = "Switch live during your active SIP call without disconnecting. Audio routing (Bluetooth, Speaker, Earpiece) stays intact.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (!feedbackMessage.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = feedbackMessage,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }

            // 1. NORMAL QUALITY — FREE
            val normalSelected = audioState.activeMode == AudioQualityMode.NORMAL
            Surface(
                onClick = { onSelectMode(AudioQualityMode.NORMAL) },
                shape = RoundedCornerShape(16.dp),
                color = if (normalSelected) {
                    ext.sipAccent.copy(alpha = 0.12f)
                } else {
                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                },
                border = BorderStroke(
                    width = if (normalSelected) 1.5.dp else 1.dp,
                    color = if (normalSelected) ext.sipAccent else ext.cardBorder,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("audio_mode_normal_card"),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "NORMAL QUALITY — FREE",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        if (normalSelected) {
                            Icon(
                                imageVector = Icons.Default.CheckCircle,
                                contentDescription = "Normal Quality active",
                                tint = ext.sipAccent,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                    Text(
                        text = "Standard SIP audio (G.711 μ-law / A-law), hardware echo cancellation where supported, low CPU and battery usage. Available to all users.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // 2. ULTRA QUALITY — PREMIUM ONLY
            Surface(
                onClick = {
                    if (isPremium) {
                        onSelectMode(AudioQualityMode.ULTRA)
                    }
                },
                shape = RoundedCornerShape(16.dp),
                color = when {
                    isUltraActive -> ext.callActive.copy(alpha = 0.14f)
                    !isPremium -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                    else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                },
                border = BorderStroke(
                    width = if (isUltraActive) 1.5.dp else 1.dp,
                    color = if (isUltraActive) ext.callActive else ext.cardBorder,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("audio_mode_ultra_card"),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = if (isPremium) Icons.Default.HighQuality else Icons.Default.Lock,
                                contentDescription = if (isPremium) "Ultra Quality" else "Premium Locked",
                                tint = if (isUltraActive) ext.callActive else MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp),
                            )
                            Text(
                                text = "ULTRA QUALITY — PREMIUM",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        if (isUltraActive) {
                            Icon(
                                imageVector = Icons.Default.CheckCircle,
                                contentDescription = "Ultra Quality active",
                                tint = ext.callActive,
                                modifier = Modifier.size(20.dp),
                            )
                        } else if (!isPremium) {
                            RouteBadgePill(
                                label = "Locked",
                                accentColor = MaterialTheme.colorScheme.tertiary,
                                selected = false,
                                modifier = Modifier.testTag("audio_mode_ultra_locked_pill"),
                            )
                        }
                    }

                    Text(
                        text = "• Noise & Wind Suppression: ${if (caps.hardwareNsSupported) "Android HAL Noise Suppressor" else "Adaptive Kotlin Noise-Floor Gate"} + 110 Hz Wind/Rumble HPF\n" +
                            "• Voice Clarity & Natural Tone: Presence EQ (2.2–2.6 kHz) + Soft-Knee Anti-Clipping Limiter\n" +
                            "• Low Delay & Loss Protection: Adaptive Jitter Buffer (20–100 ms) + Pitch-Lag PLC\n" +
                            "• Wideband Codecs: G.722 (16 kHz HD), PCMA, PCMU (auto-negotiated with remote endpoint)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    if (!isPremium) {
                        Button(
                            onClick = {
                                onDismiss()
                                onUpgradeToPremium()
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("audio_quality_upgrade_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Default.WorkspacePremium,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text("Upgrade to Premium")
                        }
                    }
                }
            }

            // Live Verified Audio Telemetry & Hardware Capability Summary
            HorizontalDivider(color = ext.cardBorder)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "Active Pipeline Telemetry",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                val codecDisplay = rtpStats.codec ?: runtime.activeCodec ?: "Pending negotiation"
                val srDisplay = (rtpStats.sampleRateHz ?: runtime.pcmSampleRateHz)?.let { "${it / 1000} kHz" } ?: "—"
                val jbDisplay = rtpStats.jitterBufferTargetMs?.let { "${it} ms" } ?: if (isUltraActive) "Adaptive (20–100 ms)" else "20 ms"
                val dspLatency = rtpStats.dspProcessingMicros?.let { "${it} µs/frame" } ?: "Idle"
                Text(
                    text = "Codec: $codecDisplay ($srDisplay) • Buffer Target: $jbDisplay • PLC Concealed: ${rtpStats.plcConcealedFrames} frames • DSP: $dspLatency",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "Active Modules: ${runtime.buildActiveModulesSummary()}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = caps.opusStatusNote,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "Note: Applies to SIP VoIP calls only. Native SIM/eSIM cellular audio is managed by Android Telecom and the device modem.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("audio_quality_sheet_close_button"),
                ) {
                    Text("Done")
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}
