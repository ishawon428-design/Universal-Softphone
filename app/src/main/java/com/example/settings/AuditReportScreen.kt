package com.example.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.PrivacyTip
import androidx.compose.material.icons.filled.Science
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.ui.SectionHeader
import com.example.core.ui.SoftphoneSurfaceCard

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AuditReportScreen(
    onNavigateBack: () -> Unit,
) {
    BackHandler(onBack = onNavigateBack)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Audit, Privacy & PJSIP Guide") },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.cd_back))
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
                item {
                    SoftphoneSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                        SectionHeader(
                            title = "${com.example.BuildConfig.APP_DISPLAY_NAME} (${com.example.BuildConfig.APP_SHORT_NAME})",
                            subtitle = com.example.BuildConfig.APP_TAGLINE,
                            icon = Icons.Default.PrivacyTip,
                        )
                        Spacer(Modifier.height(8.dp))
                        AuditBullets(
                            listOf(
                                "Developer: ${com.example.BuildConfig.DEVELOPER_NAME}",
                                "Package Name (Application ID): ${com.example.BuildConfig.APPLICATION_ID}",
                                "Version: ${com.example.BuildConfig.VERSION_NAME} (Code ${com.example.BuildConfig.VERSION_CODE})",
                            )
                        )
                    }
                }

                item {
                    SoftphoneSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                        SectionHeader(
                            title = "1. Implemented & Unit/JVM Verified",
                            icon = Icons.Default.CheckCircle,
                        )
                        Spacer(Modifier.height(8.dp))
                        AuditBullets(
                            listOf(
                                "Modular Kotlin + Compose MVVM architecture (app, core, telephony, sip, routing, dialer, contacts, recents, incall, settings, notifications, billing, widget).",
                                "Smart Call Routing Engine: SIP URI detection, contact-specific SIM/SIP profile routes, default SIM/SIP preferences, and strict user-confirmed fallback (never silently switches failed SIP to paid SIM).",
                                "RFC 3261 SIP signaling (REGISTER, INVITE, ACK, BYE, CANCEL, Hold re-INVITE, DTMF INFO + RFC 4733, Blind Transfer REFER), MD5/SHA-256 Digest Auth, SDP offer/answer, and G.711 PCMU/PCMA codec math.",
                                "Room v3 non-destructive persistence (MIGRATION_1_2, MIGRATION_2_3) for contacts, favorites, speed dials, duplicate merging, call logs, quality history, notes, reminders, multi-SIP profiles, and commercial licensing.",
                                "Android Keystore AES-256-GCM SIP password storage, BiometricPrompt + PBKDF2-HMAC-SHA256 PIN App Lock with auto-timeout, sensitive info masking, CrashGuard redaction, and AES-256-GCM encrypted backup & restore.",
                                "T9 predictive search, AMOLED / Dark / Light / System themes, 4 custom accent palettes, Home Screen Quick Widget, Call Quality Monitor, and reliability guards (registration deduplication, network switch debouncer, long-call RTP tracker).",
                            )
                        )
                    }
                }

                item {
                    SoftphoneSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                        SectionHeader(
                            title = "2. Implemented — Requires Physical Device Validation",
                            icon = Icons.Default.Science,
                        )
                        Spacer(Modifier.height(8.dp))
                        AuditBullets(
                            listOf(
                                "Native multi-SIM & eSIM discovery via SubscriptionManager and outgoing cellular calling via TelecomManager.placeCall (requires physical dual-SIM/eSIM handset).",
                                "Real SIP REGISTER / INVITE / ACK / BYE / CANCEL / Hold re-INVITE / DTMF over UDP, TCP, TLS (strict X.509 validation), and WSS against a live SIP PBX (Asterisk, FreeSWITCH, Kamailio, Linphone, VoIP.ms).",
                                "Bidirectional RFC 3550 RTP voice capture/playback (AudioRecord/AudioTrack), AudioFocus, Bluetooth SCO/LE routing, and real-time packet loss & jitter measurement.",
                                "Background SipForegroundService (phoneCall|microphone), lock-screen IncomingCallActivity full-screen intent, Wi-Fi-to-cellular network recovery, and Android 10–16 runtime behavior.",
                            )
                        )
                    }
                }

                item {
                    SoftphoneSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                        SectionHeader(
                            title = "3. External Infrastructure & Optional PJSIP NDK",
                            icon = Icons.Default.CloudOff,
                        )
                        Spacer(Modifier.height(8.dp))
                        AuditBullets(
                            listOf(
                                "Push Wakeup After Force-Stop / Deep Doze: Android OS stops all services on force-stop. Waking the app reliably for incoming SIP calls requires a provider-side SIP Push Proxy (e.g., Kamailio/OpenSIPS + Flexisip) sending high-priority FCM push messages.",
                                "SRTP (DTLS/SDES), Full ICE/TURN Relay & Wideband Codecs (Opus, G.722): The built-in pure-Kotlin NativeSipEngine handles RFC 3261 + STUN + G.711 RTP natively. For SRTP/ICE/TURN/Opus, compile PJSIP (pjproject / pjsua2 SWIG JNI .so libraries for arm64-v8a & armeabi-v7a) in Android Studio with NDK and implement the existing SipEngine interface.",
                                "Call Recording: Intentionally omitted by default because Android 10+ restricts voice-call capture on non-system apps and recording laws require explicit multi-party consent per jurisdiction.",
                            )
                        )
                    }
                }

                item {
                    SoftphoneSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                        SectionHeader(
                            title = "Permissions & Privacy Disclosure",
                            icon = Icons.Default.PrivacyTip,
                        )
                        Spacer(Modifier.height(8.dp))
                        AuditBullets(
                            listOf(
                                "Standalone App: Never requests RoleManager.ROLE_DIALER; incoming cellular calls remain handled by your system Phone app.",
                                "READ_PHONE_STATE / READ_PHONE_NUMBERS: Used solely to display real active SIM/eSIM lines.",
                                "CALL_PHONE: Requested only when placing an outgoing cellular SIM call.",
                                "RECORD_AUDIO / MODIFY_AUDIO_SETTINGS / BLUETOOTH_CONNECT: Used solely for live SIP voice calls and audio routing.",
                                "READ_CONTACTS: Optional; requested only if you tap Import Device Contacts. Contact photos use the zero-permission Android Photo Picker.",
                                "POST_NOTIFICATIONS / FOREGROUND_SERVICE_PHONE_CALL: Used for background SIP registration status and incoming call alerts.",
                            )
                        )
                    }
                }

                item {
                    SoftphoneSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                        SectionHeader(
                            title = "Android Studio PJSIP (pjsua2) Integration Steps",
                            icon = Icons.Default.Build,
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "1. Build pjproject with Android NDK (OpenSSL + Opus + SWIG) for arm64-v8a & armeabi-v7a.\n" +
                                "2. Copy libpjsua2.so into app/src/main/jniLibs/<abi>/ and generated org.pjsip.pjsua2 Java wrappers into app/src/main/java/.\n" +
                                "3. Implement PjsipSipEngine : SipEngine using Endpoint, Account, and Call callbacks.\n" +
                                "4. Swap NativeSipEngine for PjsipSipEngine in AppContainer.kt — zero UI, routing, or Room changes required.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AuditBullets(items: List<String>) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items.forEach { text ->
            Text(
                text = "• $text",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
