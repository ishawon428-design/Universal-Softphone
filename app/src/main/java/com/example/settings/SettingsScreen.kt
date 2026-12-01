package com.example.settings

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AltRoute
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.BatteryAlert
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MonitorHeart
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.SimCard
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.WifiCalling3
import androidx.compose.material.icons.filled.WorkspacePremium
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.model.AccentPalette
import com.example.core.model.RoutingMode
import com.example.core.model.SipRegistrationState
import com.example.core.model.ThemeMode
import com.example.core.security.BiometricAuthHelper
import com.example.core.security.SensitiveDataMasker
import com.example.core.ui.RouteBadgePill
import com.example.core.ui.SectionHeader
import com.example.core.ui.SignalHeroBanner
import com.example.core.ui.SoftphoneSurfaceCard
import com.example.ui.theme.LocalSoftphoneColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onOpenSipConfig: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onOpenAuditReport: () -> Unit,
    onOpenCommercial: () -> Unit,
    onOpenPremiumSubscription: () -> Unit,
    onOpenHiddenAdminPanel: () -> Unit,
    onShowSnackbar: (String) -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val ext = LocalSoftphoneColors.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var showPinDialog by remember { mutableStateOf(false) }
    var showWipeDialog by remember { mutableStateOf(false) }
    var showBackupDialog by remember { mutableStateOf(false) }
    var pendingBackupJson by remember { mutableStateOf<String?>(null) }
    var pendingRestoreRaw by remember { mutableStateOf<String?>(null) }
    var hiddenAdminTapCount by remember { mutableStateOf(0) }
    var hiddenAdminLastTapMs by remember { mutableStateOf(0L) }

    val simPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { viewModel.refreshDiagnostics() }

    val notifPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            viewModel.setBackgroundSipEnabled(true)
        } else {
            onShowSnackbar("Notification permission required for background SIP foreground service.")
        }
    }

    val ringtonePickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val uri: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                result.data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                result.data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
            }
            viewModel.setRingtoneUri(uri?.toString())
            onShowSnackbar("Incoming SIP ringtone updated.")
        }
    }

    // Zero-permission SAF document writer for AES-256-GCM encrypted backup
    val backupSaveLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        val payload = pendingBackupJson
        pendingBackupJson = null
        if (uri != null && payload != null) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            out.write(payload.toByteArray(Charsets.UTF_8))
                        } != null
                    }.getOrDefault(false)
                }
                onShowSnackbar(
                    if (ok) "Encrypted AES-256-GCM configuration backup saved."
                    else "Unable to write encrypted backup file."
                )
            }
        }
    }

    // Zero-permission SAF document reader for encrypted backup restoration
    val backupOpenLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val content = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                    }.getOrNull()
                }
                if (content.isNullOrBlank()) {
                    onShowSnackbar("Could not read backup file.")
                } else {
                    pendingRestoreRaw = content
                }
            }
        }
    }

    // Zero-permission SAF document writer for Call History CSV export
    val csvExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv")
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val csv = viewModel.buildCallHistoryCsv()
                val ok = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            out.write(csv.toByteArray(Charsets.UTF_8))
                        } != null
                    }.getOrDefault(false)
                }
                onShowSnackbar(
                    if (ok) "Call history exported to CSV."
                    else "Unable to write CSV export file."
                )
            }
        }
    }

    LaunchedEffect(Unit) {
        viewModel.refreshDiagnostics()
        viewModel.messages.collect { onShowSnackbar(it) }
    }

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp)
                .padding(horizontal = 16.dp),
            contentPadding = PaddingValues(top = 8.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                val sipBadge = when (val reg = state.sipRegState) {
                    is SipRegistrationState.Registered -> "SIP LIVE • ${reg.transport.protocolToken}"
                    is SipRegistrationState.Registering -> "SIP CONNECTING"
                    is SipRegistrationState.Failed -> "SIP ERROR (${reg.responseCode ?: "NET"})"
                    is SipRegistrationState.Unregistered -> "SIP IDLE"
                    is SipRegistrationState.Unconfigured -> "STANDALONE SOFTPHONE"
                }
                SignalHeroBanner(
                    title = "${com.example.BuildConfig.APP_DISPLAY_NAME} (${com.example.BuildConfig.APP_SHORT_NAME})",
                    subtitle = "${com.example.BuildConfig.APP_TAGLINE} • ${state.activeSims.size} active SIM/eSIM line(s)",
                    badge = sipBadge,
                )
            }

            // 1. SIP Account Configuration Card
            item {
                SoftphoneSurfaceCard(
                    onClick = onOpenSipConfig,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("settings_sip_card"),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(
                                imageVector = Icons.Default.WifiCalling3,
                                contentDescription = null,
                                tint = ext.sipAccent,
                                modifier = Modifier.size(26.dp),
                            )
                            Column {
                                Text("SIP VoIP Account", style = MaterialTheme.typography.titleMedium)
                                val mask = state.preferences.maskSensitiveInfo
                                val sub = when (val reg = state.sipRegState) {
                                    is SipRegistrationState.Registered -> "Registered • ${if (mask) SensitiveDataMasker.maskPhoneOrSip(reg.uri) else reg.uri}"
                                    is SipRegistrationState.Registering -> "Registering ${reg.server}..."
                                    is SipRegistrationState.Failed -> "Failed: ${reg.reason}"
                                    is SipRegistrationState.Unregistered -> {
                                        val raw = state.sipConfig.sipUri.ifBlank { "Configured (Unregistered)" }
                                        if (mask && raw.contains("@")) SensitiveDataMasker.maskPhoneOrSip(raw) else raw
                                    }
                                    is SipRegistrationState.Unconfigured -> "Tap to configure SIP server, transport & STUN"
                                }
                                Text(
                                    text = sub,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                    }
                    if (state.sipConfig.isConfigured) {
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = viewModel::registerSipNow,
                                modifier = Modifier.weight(1f),
                            ) {
                                Text("Register")
                            }
                            OutlinedButton(
                                onClick = viewModel::unregisterSipNow,
                                modifier = Modifier.weight(1f),
                            ) {
                                Text("Unregister")
                            }
                        }
                    }
                }
            }

            // 2. Native SIM / eSIM Discovery Section
            item {
                SoftphoneSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                    SectionHeader(
                        title = "SIM & eSIM Lines",
                        subtitle = "Discovered natively via Android SubscriptionManager",
                        icon = Icons.Default.SimCard,
                        trailing = {
                            IconButton(onClick = viewModel::refreshDiagnostics) {
                                Icon(Icons.Default.Refresh, contentDescription = "Refresh SIM discovery")
                            }
                        },
                    )
                    Spacer(Modifier.height(10.dp))

                    when {
                        state.simPermissionRequired -> {
                            Text(
                                text = "Grant READ_PHONE_STATE to discover real active SIM and eSIM subscriptions on this device.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(8.dp))
                            Button(
                                onClick = {
                                    simPermLauncher.launch(
                                        arrayOf(
                                            Manifest.permission.READ_PHONE_STATE,
                                            Manifest.permission.READ_PHONE_NUMBERS,
                                        )
                                    )
                                },
                                modifier = Modifier.testTag("settings_grant_sim_perm"),
                            ) {
                                Text("Grant SIM Discovery Permission")
                            }
                        }

                        state.activeSims.isEmpty() -> {
                            Text(
                                text = if (state.telephonySupported) {
                                    "No active physical SIM or eSIM detected on this device. Cellular SIM routes are disabled until an active SIM is present."
                                } else {
                                    "Cellular telephony hardware is not available on this device. SIP VoIP calling remains available."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }

                        else -> {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                state.activeSims.forEach { sim ->
                                    val isPinned = state.preferences.defaultSimSubscriptionId == sim.subscriptionId
                                    val accent = when {
                                        sim.isEmbedded -> ext.esimAccent
                                        sim.slotIndex == 0 -> ext.sim1Accent
                                        else -> ext.sim2Accent
                                    }
                                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            RouteBadgePill(
                                                label = "${sim.slotLabel} • ${sim.carrierName}",
                                                accentColor = accent,
                                                selected = isPinned,
                                            )
                                            TextButton(
                                                onClick = {
                                                    viewModel.setDefaultSimSubscriptionId(
                                                        if (isPinned) null else sim.subscriptionId
                                                    )
                                                }
                                            ) {
                                                Text(if (isPinned) "Default SIM" else "Set Default")
                                            }
                                        }
                                        Text(
                                            text = buildString {
                                                append("Name: ${sim.displayName}  •  Sub ID: ${sim.subscriptionId}  •  State: ${sim.simStateLabel}")
                                                append("\nNetwork: ${sim.networkTypeLabel}")
                                                sim.mccMnc?.let { append(" ($it)") }
                                                sim.phoneNumber?.let { num ->
                                                    val shown = if (state.preferences.maskSensitiveInfo) {
                                                        SensitiveDataMasker.maskPhoneOrSip(num)
                                                    } else num
                                                    append("  •  Number: $shown")
                                                }
                                            },
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    HorizontalDivider(color = ext.cardBorder)
                                }
                            }
                        }
                    }
                }
            }

            // 3. Smart Call Routing Engine
            item {
                SoftphoneSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                    SectionHeader(
                        title = "Smart Call Routing",
                        subtitle = "Failed SIP calls never silently switch to paid cellular lines",
                        icon = Icons.Default.AltRoute,
                    )
                    Spacer(Modifier.height(8.dp))
                    RoutingMode.entries.forEach { mode ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected = state.preferences.routingMode == mode,
                                onClick = { viewModel.setRoutingMode(mode) },
                                modifier = Modifier.testTag("routing_mode_${mode.name.lowercase()}"),
                            )
                            Column(modifier = Modifier.weight(1f).padding(vertical = 4.dp)) {
                                Text(mode.label, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    mode.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }

            // 4. Audio, Ringtone & Background Calling
            item {
                SoftphoneSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                    SectionHeader(
                        title = "Audio & Background Calling",
                        subtitle = "Foreground SIP service, ringtone, vibration & Bluetooth",
                        icon = Icons.Default.NotificationsActive,
                    )
                    Spacer(Modifier.height(10.dp))

                    SettingSwitchRow(
                        title = "Background SIP Foreground Service",
                        subtitle = "Keeps SIP registered in background while permitted by Android. Force-stop still requires a provider SIP Push Proxy.",
                        checked = state.preferences.backgroundSipEnabled,
                        onCheckedChange = { enable ->
                            if (enable && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                !state.diagnostics.notificationsPermissionGranted
                            ) {
                                notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } else {
                                viewModel.setBackgroundSipEnabled(enable)
                            }
                        },
                        testTag = "switch_background_sip",
                    )
                    HorizontalDivider(color = ext.cardBorder, modifier = Modifier.padding(vertical = 6.dp))

                    SettingSwitchRow(
                        title = "Prefer Bluetooth Headset",
                        subtitle = "Automatically route VoIP audio to connected Bluetooth SCO/LE headsets",
                        checked = state.preferences.preferBluetoothAudio,
                        onCheckedChange = viewModel::setPreferBluetoothAudio,
                        testTag = "switch_prefer_bt",
                    )
                    HorizontalDivider(color = ext.cardBorder, modifier = Modifier.padding(vertical = 6.dp))

                    SettingSwitchRow(
                        title = "Incoming Call Vibration",
                        subtitle = "Vibrate alongside ringtone on incoming SIP calls",
                        checked = state.preferences.vibrationEnabled,
                        onCheckedChange = viewModel::setVibrationEnabled,
                        testTag = "switch_vibration",
                    )
                    HorizontalDivider(color = ext.cardBorder, modifier = Modifier.padding(vertical = 6.dp))

                    SettingSwitchRow(
                        title = "Dial Pad Haptic Feedback",
                        subtitle = "Tactile click feedback on numeric dial keys",
                        checked = state.preferences.dialPadHapticsEnabled,
                        onCheckedChange = viewModel::setDialPadHapticsEnabled,
                        testTag = "switch_haptics",
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = {
                            val intent = Intent(RingtoneManager.ACTION_RINGTONE_PICKER).apply {
                                putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_RINGTONE)
                                putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE, "Select SIP Incoming Ringtone")
                                putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, true)
                                state.preferences.ringtoneUri?.let {
                                    putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, Uri.parse(it))
                                }
                            }
                            ringtonePickerLauncher.launch(intent)
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Choose Incoming SIP Ringtone")
                    }
                }
            }

            // 5. Theme & Custom Accent Appearance
            item {
                SoftphoneSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                    SectionHeader(
                        title = "Theme & Accent Color",
                        subtitle = "AMOLED Black, Graphite Dark, Porcelain Light & System",
                        icon = Icons.Default.Palette,
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ThemeMode.entries.forEach { mode ->
                            FilterChip(
                                selected = state.preferences.themeMode == mode,
                                onClick = { viewModel.setThemeMode(mode) },
                                label = { Text(mode.label) },
                                modifier = Modifier.testTag("theme_chip_${mode.name.lowercase()}"),
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Text("Custom Accent Palette", style = MaterialTheme.typography.labelLarge)
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        AccentPalette.entries.forEach { palette ->
                            FilterChip(
                                selected = state.preferences.accentPalette == palette,
                                onClick = { viewModel.setAccentPalette(palette) },
                                leadingIcon = {
                                    Box(
                                        modifier = Modifier
                                            .size(12.dp)
                                            .clip(CircleShape)
                                            .background(Color(palette.darkPrimaryHex))
                                    )
                                },
                                label = { Text(palette.label) },
                                modifier = Modifier.testTag("accent_chip_${palette.name.lowercase()}"),
                            )
                        }
                    }
                }
            }

            // 6. Privacy, Security, Biometrics & Encrypted Backup
            item {
                SoftphoneSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                    SectionHeader(
                        title = "Security, Biometrics & Encrypted Backup",
                        subtitle = "Android Keystore AES-256-GCM • PBKDF2 Encrypted Backups",
                        icon = Icons.Default.Security,
                    )
                    Spacer(Modifier.height(10.dp))
                    SettingSwitchRow(
                        title = "App Lock PIN",
                        subtitle = if (state.preferences.appLockEnabled) {
                            "Enabled (salted PBKDF2-HMAC-SHA256 hash; serves as biometric fallback)"
                        } else {
                            "Require a 4–8 digit PIN on app launch"
                        },
                        checked = state.preferences.appLockEnabled,
                        onCheckedChange = { enable ->
                            if (enable) showPinDialog = true else viewModel.disableAppLock()
                        },
                        testTag = "switch_app_lock",
                    )
                    HorizontalDivider(color = ext.cardBorder, modifier = Modifier.padding(vertical = 6.dp))
                    SettingSwitchRow(
                        title = "Biometric App Lock",
                        subtitle = if (!state.preferences.appLockEnabled) {
                            "Enable App Lock PIN first so PIN fallback is ready (${state.biometricStatus.label})"
                        } else {
                            state.biometricStatus.label
                        },
                        checked = state.preferences.biometricLockEnabled && state.preferences.appLockEnabled,
                        onCheckedChange = { enable ->
                            if (!state.preferences.appLockEnabled) {
                                showPinDialog = true
                            } else {
                                viewModel.setBiometricLockEnabled(enable)
                            }
                        },
                        testTag = "switch_biometric_lock",
                    )
                    if (state.preferences.appLockEnabled) {
                        Spacer(Modifier.height(8.dp))
                        Text("Automatic Session Timeout (never locks active calls)", style = MaterialTheme.typography.labelLarge)
                        Spacer(Modifier.height(6.dp))
                        val timeoutOptions = listOf(0 to "Launch Only", 60 to "1 min", 300 to "5 min", 900 to "15 min")
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            timeoutOptions.forEach { (sec, label) ->
                                FilterChip(
                                    selected = state.preferences.sessionTimeoutSeconds == sec,
                                    onClick = { viewModel.setSessionTimeoutSeconds(sec) },
                                    label = { Text(label) },
                                    modifier = Modifier.testTag("timeout_chip_$sec"),
                                )
                            }
                        }
                    }
                    HorizontalDivider(color = ext.cardBorder, modifier = Modifier.padding(vertical = 6.dp))
                    SettingSwitchRow(
                        title = "Mask Sensitive Information",
                        subtitle = "Masks SIP URIs, phone numbers, and diagnostic IP addresses on screen",
                        checked = state.preferences.maskSensitiveInfo,
                        onCheckedChange = viewModel::setMaskSensitiveInfo,
                        testTag = "switch_mask_sensitive",
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = { showBackupDialog = true },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("encrypted_backup_button"),
                        ) {
                            Icon(Icons.Default.Backup, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Backup", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        OutlinedButton(
                            onClick = { backupOpenLauncher.launch(arrayOf("application/json", "*/*")) },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("restore_backup_button"),
                        ) {
                            Icon(Icons.Default.Restore, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Restore", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = { csvExportLauncher.launch("uniphone_call_history.csv") },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("export_call_history_csv_button"),
                    ) {
                        Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Export Call History (CSV)")
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = { showWipeDialog = true },
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = ext.callEnd),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("secure_wipe_button"),
                    ) {
                        Icon(Icons.Default.DeleteForever, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Securely Erase All Local Data & Keys")
                    }
                }
            }

            // 6b. Battery Optimization & Reliability Guidance
            item {
                val bat = state.batteryStatus
                SoftphoneSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                    SectionHeader(
                        title = "Battery Optimization & Reliability",
                        subtitle = bat.statusLabel,
                        icon = Icons.Default.BatteryAlert,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = bat.guidance,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = viewModel::openBatteryOptimizationSettings,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("battery_optimization_button"),
                    ) {
                        Text("Open Android Battery Optimization Settings")
                    }
                }
            }

            // 6c. Premium Subscription (bKash Manual Payment & Activation Code)
            item {
                val premiumActive = state.entitlement.isPremiumActive()
                SoftphoneSurfaceCard(
                    onClick = onOpenPremiumSubscription,
                    borderColor = if (premiumActive) ext.callActive.copy(alpha = 0.5f) else MaterialTheme.colorScheme.primary.copy(alpha = 0.45f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("settings_premium_subscription_card"),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(
                                imageVector = Icons.Default.WorkspacePremium,
                                contentDescription = null,
                                tint = if (premiumActive) ext.callActive else MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(26.dp),
                            )
                            Column {
                                Text("Premium Subscription", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    text = if (premiumActive) {
                                        "${state.entitlement.planType.label} • Active — Manage or sync status"
                                    } else {
                                        "Monthly ৳99 • 6 Months ৳399 • Yearly ৳699 • Lifetime ৳999 • bKash & Activation Code"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                    }
                }
            }

            // 6d. Enterprise Licensing & Company Branding
            item {
                SoftphoneSurfaceCard(
                    onClick = onOpenCommercial,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("settings_commercial_card"),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(
                                imageVector = Icons.Default.WorkspacePremium,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(26.dp),
                            )
                            Column {
                                Text("Commercial Licensing & Branding", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    text = "${state.entitlement.edition.label} • ${state.entitlement.effectiveStatus().label} • Branding & Enterprise policies",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                    }
                }
            }

            // 7. Network & RTP Diagnostics Center
            item {
                SoftphoneSurfaceCard(
                    onClick = onOpenDiagnostics,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("settings_diagnostics_card"),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(
                                imageVector = Icons.Default.MonitorHeart,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(26.dp),
                            )
                            Column {
                                Text("Network & RTP Diagnostics", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    text = "${state.diagnostics.networkType} • SIP trace, STUN, codecs & real RTP stats",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                    }
                }
            }

            // 8. Production Audit, Permissions & PJSIP NDK Documentation
            item {
                SoftphoneSurfaceCard(
                    onClick = onOpenAuditReport,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("settings_audit_card"),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(
                                imageVector = Icons.Default.VerifiedUser,
                                contentDescription = null,
                                tint = ext.esimAccent,
                                modifier = Modifier.size(26.dp),
                            )
                            Column {
                                Text("Audit Report, Privacy & PJSIP Guide", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    text = "Feature matrix, permissions rationale & NDK integration notes",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                    }
                }
            }

            // 9. Official App Identity Footer (supports silent hidden 7-tap gesture for private admin console)
            item {
                SoftphoneSurfaceCard(
                    onClick = {
                        val now = System.currentTimeMillis()
                        if (now - hiddenAdminLastTapMs > 3_000L) {
                            hiddenAdminTapCount = 1
                        } else {
                            hiddenAdminTapCount += 1
                        }
                        hiddenAdminLastTapMs = now
                        if (hiddenAdminTapCount >= 7) {
                            hiddenAdminTapCount = 0
                            onOpenHiddenAdminPanel()
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("app_identity_footer_card"),
                ) {
                    Text(
                        text = "${com.example.BuildConfig.APP_DISPLAY_NAME} • ${com.example.BuildConfig.APP_SHORT_NAME}",
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        text = com.example.BuildConfig.APP_TAGLINE,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Developer: ${com.example.BuildConfig.DEVELOPER_NAME}\nPackage: ${com.example.BuildConfig.APPLICATION_ID} • v${com.example.BuildConfig.VERSION_NAME}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }

    if (showPinDialog) {
        var pinInput by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showPinDialog = false },
            icon = { Icon(Icons.Default.Lock, contentDescription = null) },
            title = { Text("Set App Lock PIN") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Enter a 4 to 8 digit PIN. Stored as a salted PBKDF2-HMAC-SHA256 hash.")
                    OutlinedTextField(
                        value = pinInput,
                        onValueChange = { if (it.length <= 8 && it.all(Char::isDigit)) pinInput = it },
                        label = { Text("PIN (4–8 digits)") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.enableAppLockWithPin(pinInput)
                        showPinDialog = false
                    },
                    enabled = pinInput.length in 4..8,
                ) { Text("Enable Lock") }
            },
            dismissButton = {
                TextButton(onClick = { showPinDialog = false }) { Text("Cancel") }
            },
        )
    }

    if (showWipeDialog) {
        AlertDialog(
            onDismissRequest = { showWipeDialog = false },
            title = { Text("Securely Erase All Data?") },
            text = {
                Text("This permanently deletes all local contacts, call records, SIP account settings, commercial profiles, crash logs, Android Keystore encryption keys, and preferences.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.secureWipeAllData()
                        showWipeDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = ext.callEnd),
                ) { Text("Erase Everything") }
            },
            dismissButton = {
                TextButton(onClick = { showWipeDialog = false }) { Text("Cancel") }
            },
        )
    }

    if (showBackupDialog) {
        var passphrase by remember { mutableStateOf("") }
        var confirmPassphrase by remember { mutableStateOf("") }
        var includePasswords by remember { mutableStateOf(false) }
        val match = passphrase.length >= 8 && passphrase == confirmPassphrase
        AlertDialog(
            onDismissRequest = { showBackupDialog = false },
            icon = { Icon(Icons.Default.Backup, contentDescription = null) },
            title = { Text("Create Encrypted Backup") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Backs up SIP profiles, preferences, favorites, contact preferences & app settings using PBKDF2-HMAC-SHA256 + AES-256-GCM. Stays strictly local unless you export it.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    OutlinedTextField(
                        value = passphrase,
                        onValueChange = { passphrase = it },
                        label = { Text("Passphrase (min 8 chars)") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                    )
                    OutlinedTextField(
                        value = confirmPassphrase,
                        onValueChange = { confirmPassphrase = it },
                        label = { Text("Confirm Passphrase") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        isError = confirmPassphrase.isNotEmpty() && passphrase != confirmPassphrase,
                        shape = RoundedCornerShape(12.dp),
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = includePasswords, onCheckedChange = { includePasswords = it })
                        Text(
                            text = "Include SIP passwords inside encrypted ciphertext",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        scope.launch {
                            viewModel.createEncryptedBackupPayload(passphrase, includePasswords)
                                .onSuccess { encryptedJson ->
                                    pendingBackupJson = encryptedJson
                                    showBackupDialog = false
                                    backupSaveLauncher.launch("uniphone_backup.enc.json")
                                }
                                .onFailure { err ->
                                    onShowSnackbar(err.localizedMessage ?: "Failed to encrypt backup.")
                                }
                        }
                    },
                    enabled = match,
                ) { Text("Encrypt & Save") }
            },
            dismissButton = {
                TextButton(onClick = { showBackupDialog = false }) { Text("Cancel") }
            },
        )
    }

    val restoreRaw = pendingRestoreRaw
    if (restoreRaw != null) {
        var restorePassphrase by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { pendingRestoreRaw = null },
            icon = { Icon(Icons.Default.Restore, contentDescription = null) },
            title = { Text("Restore Encrypted Backup") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Enter the passphrase used when creating this encrypted backup. Existing contacts are preserved non-destructively.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    OutlinedTextField(
                        value = restorePassphrase,
                        onValueChange = { restorePassphrase = it },
                        label = { Text("Backup Passphrase") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        scope.launch {
                            viewModel.restoreEncryptedBackupPayload(restoreRaw, restorePassphrase)
                                .onSuccess { summary ->
                                    pendingRestoreRaw = null
                                    onShowSnackbar(
                                        "Restored ${summary.sipProfilesRestored} SIP profile(s), ${summary.contactsRestored} contact(s) (${summary.favoritesRestored} favorite(s)) & settings."
                                    )
                                }
                                .onFailure { err ->
                                    onShowSnackbar(err.localizedMessage ?: "Incorrect passphrase or corrupted backup.")
                                }
                        }
                    },
                    enabled = restorePassphrase.isNotEmpty(),
                ) { Text("Decrypt & Restore") }
            },
            dismissButton = {
                TextButton(onClick = { pendingRestoreRaw = null }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag),
        )
    }
}
