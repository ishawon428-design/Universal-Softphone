package com.example.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.WifiCalling3
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.core.model.SipAccountConfig
import com.example.core.model.SipRegistrationState
import com.example.core.model.SipTransport
import com.example.core.ui.RouteBadgePill
import com.example.core.ui.SectionHeader
import com.example.core.ui.SoftphoneSurfaceCard
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalSoftphoneColors
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SipConfigScreen(
    viewModel: SettingsViewModel,
    onNavigateBack: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val ext = LocalSoftphoneColors.current
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(Unit) {
        viewModel.messages.collect { msg ->
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(msg)
        }
    }

    // Track which profile is currently loaded into the editor (0 = creating new profile)
    var editingProfileId by remember { mutableStateOf<Int?>(null) }
    val selectedProfile: SipAccountConfig = remember(editingProfileId, state.sipAccounts, state.sipConfig) {
        when (val id = editingProfileId) {
            0 -> SipAccountConfig(id = 0, isActive = state.sipAccounts.isEmpty(), enabled = true)
            null -> state.sipConfig
            else -> state.sipAccounts.firstOrNull { it.id == id } ?: state.sipConfig
        }
    }

    var profileLabel by remember(selectedProfile.id, selectedProfile.profileLabel) { mutableStateOf(selectedProfile.profileLabel) }
    var displayName by remember(selectedProfile.id, selectedProfile.displayName) { mutableStateOf(selectedProfile.displayName) }
    var username by remember(selectedProfile.id, selectedProfile.username) { mutableStateOf(selectedProfile.username) }
    var authUsername by remember(selectedProfile.id, selectedProfile.authUsername) { mutableStateOf(selectedProfile.authUsername) }
    var password by remember(selectedProfile.id) { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }
    var domain by remember(selectedProfile.id, selectedProfile.domain) { mutableStateOf(selectedProfile.domain) }
    var port by remember(selectedProfile.id, selectedProfile.port) { mutableStateOf(selectedProfile.port.toString()) }
    var transport by remember(selectedProfile.id, selectedProfile.transport) { mutableStateOf(selectedProfile.transport) }
    var stunServer by remember(selectedProfile.id, selectedProfile.stunServer) { mutableStateOf(selectedProfile.stunServer) }
    var turnServer by remember(selectedProfile.id, selectedProfile.turnServer) { mutableStateOf(selectedProfile.turnServer) }
    var expiresText by remember(selectedProfile.id, selectedProfile.expiresSeconds) { mutableStateOf(selectedProfile.expiresSeconds.toString()) }
    var iceEnabled by remember(selectedProfile.id, selectedProfile.iceEnabled) { mutableStateOf(selectedProfile.iceEnabled) }
    var srtpEnabled by remember(selectedProfile.id, selectedProfile.srtpEnabled) { mutableStateOf(selectedProfile.srtpEnabled) }
    var autoRegister by remember(selectedProfile.id, selectedProfile.autoRegister) { mutableStateOf(selectedProfile.autoRegister) }
    var enabled by remember(selectedProfile.id, selectedProfile.enabled) { mutableStateOf(selectedProfile.enabled || !selectedProfile.isConfigured) }

    // Live registration expiry countdown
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

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text("SIP Account Management") },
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
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 640.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                // 1. Live Registration Status & Expiry Countdown Card
                SoftphoneSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                    val reg = state.sipRegState
                    val (label, color) = when (reg) {
                        is SipRegistrationState.Registered -> {
                            val remainingSec = ((reg.expiresAtMillis - nowMillis) / 1000L).coerceAtLeast(0L)
                            val rttPart = reg.measuredRttMs?.let { " • ${it}ms RTT" } ?: ""
                            "Registered • ${reg.uri} (Expires in ${remainingSec}s$rttPart)" to ext.sipAccent
                        }
                        is SipRegistrationState.Registering -> "Registering with ${reg.server} via ${reg.transport.protocolToken}..." to ext.callHold
                        is SipRegistrationState.Failed -> "Failed (${reg.responseCode ?: "Transport"}): ${reg.reason}" to ext.callEnd
                        is SipRegistrationState.Unregistered -> "Unregistered" to MaterialTheme.colorScheme.onSurfaceVariant
                        is SipRegistrationState.Unconfigured -> "Not Configured" to MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    RouteBadgePill(
                        label = label,
                        accentColor = color,
                        selected = true,
                        pulsingDot = reg is SipRegistrationState.Registered || reg is SipRegistrationState.Registering,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "Engine: ${state.sipEngineName}. One active SIP profile registers at a time with automatic network-change recovery.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    if (reg is SipRegistrationState.Failed && (!reg.explanation.isNullOrBlank() || !reg.recoveryHint.isNullOrBlank())) {
                        Spacer(Modifier.height(10.dp))
                        HorizontalDivider(color = ext.cardBorder)
                        Spacer(Modifier.height(8.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Icon(
                                imageVector = Icons.Default.ErrorOutline,
                                contentDescription = "SIP error explanation",
                                tint = ext.callEnd,
                                modifier = Modifier.size(18.dp),
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                if (!reg.explanation.isNullOrBlank()) {
                                    Text(
                                        text = reg.explanation,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                }
                                if (!reg.recoveryHint.isNullOrBlank()) {
                                    Text(
                                        text = "Suggested action: ${reg.recoveryHint}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                        }
                    }
                }

                // 2. Saved SIP Profiles Switcher (Multiple Profiles, One Active)
                SoftphoneSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SectionHeader(
                            title = "Saved SIP Profiles (${state.sipAccounts.size})",
                            subtitle = "One active SIP account at a time",
                            icon = Icons.Default.WifiCalling3,
                        )
                        FilledTonalButton(
                            onClick = {
                                editingProfileId = 0
                                password = ""
                            },
                            modifier = Modifier.testTag("sip_add_profile_button"),
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("New")
                        }
                    }
                    Spacer(Modifier.height(10.dp))

                    if (state.sipAccounts.isEmpty()) {
                        Text(
                            text = "No saved SIP profiles yet. Fill in your SIP server credentials below and tap Save Encrypted & Register.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            state.sipAccounts.forEach { profile ->
                                val isSelectedInEditor = selectedProfile.id == profile.id && editingProfileId != 0
                                SoftphoneSurfaceCard(
                                    onClick = {
                                        editingProfileId = profile.id
                                        password = ""
                                    },
                                    borderColor = when {
                                        profile.isActive -> ext.sipAccent
                                        isSelectedInEditor -> MaterialTheme.colorScheme.primary
                                        else -> ext.cardBorder
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("sip_profile_card_${profile.id}"),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            ) {
                                                Text(
                                                    text = profile.effectiveProfileName,
                                                    style = MaterialTheme.typography.titleSmall,
                                                )
                                                if (profile.isActive) {
                                                    Icon(
                                                        imageVector = Icons.Default.CheckCircle,
                                                        contentDescription = "Active profile",
                                                        tint = ext.sipAccent,
                                                        modifier = Modifier.size(16.dp),
                                                    )
                                                }
                                            }
                                            Text(
                                                text = "${profile.sipUri.ifBlank { profile.domain }} • ${profile.transport.protocolToken}:${profile.port}",
                                                fontFamily = JetBrainsMonoFamily,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                        if (!profile.isActive) {
                                            OutlinedButton(
                                                onClick = {
                                                    viewModel.switchActiveSipAccount(profile.id)
                                                    editingProfileId = profile.id
                                                },
                                                modifier = Modifier.testTag("sip_activate_profile_${profile.id}"),
                                            ) {
                                                Icon(Icons.Default.SwapHoriz, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(Modifier.width(4.dp))
                                                Text("Activate")
                                            }
                                        } else {
                                            RouteBadgePill(
                                                label = "Active",
                                                accentColor = ext.sipAccent,
                                                selected = true,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // 3. Credentials Card
                SoftphoneSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = if (editingProfileId == 0) "New SIP Profile Credentials" else "Edit Profile: ${selectedProfile.effectiveProfileName}",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Spacer(Modifier.height(10.dp))

                    OutlinedTextField(
                        value = profileLabel,
                        onValueChange = { profileLabel = it },
                        label = { Text("Profile Label (e.g. Office PBX, Travel SIP)") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("sip_profile_label_input"),
                        shape = RoundedCornerShape(14.dp),
                    )
                    Spacer(Modifier.height(8.dp))

                    OutlinedTextField(
                        value = displayName,
                        onValueChange = { displayName = it },
                        label = { Text("Caller Display Name") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("sip_display_name_input"),
                        shape = RoundedCornerShape(14.dp),
                    )
                    Spacer(Modifier.height(8.dp))

                    OutlinedTextField(
                        value = username,
                        onValueChange = { username = it },
                        label = { Text("SIP Username / Extension *") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("sip_username_input"),
                        shape = RoundedCornerShape(14.dp),
                    )
                    Spacer(Modifier.height(8.dp))

                    OutlinedTextField(
                        value = authUsername,
                        onValueChange = { authUsername = it },
                        label = { Text("Authentication Username (Optional)") },
                        placeholder = { Text("Defaults to SIP Username") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                    )
                    Spacer(Modifier.height(8.dp))

                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = {
                            Text(
                                if (selectedProfile.hasStoredPassword && editingProfileId != 0)
                                    "SIP Password (Encrypted in Keystore — leave blank to keep)"
                                else
                                    "SIP Password *"
                            )
                        },
                        singleLine = true,
                        leadingIcon = { Icon(Icons.Default.Lock, contentDescription = null) },
                        trailingIcon = {
                            IconButton(onClick = { passwordVisible = !passwordVisible }) {
                                Icon(
                                    imageVector = if (passwordVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = "Toggle password visibility",
                                )
                            }
                        },
                        visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("sip_password_input"),
                        shape = RoundedCornerShape(14.dp),
                    )
                }

                // 4. Server & Transport Card
                SoftphoneSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                    Text("Server & Transport", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(10.dp))

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = domain,
                            onValueChange = { domain = it },
                            label = { Text("SIP Domain / Host *") },
                            placeholder = { Text("sip.provider.com") },
                            singleLine = true,
                            modifier = Modifier
                                .weight(2f)
                                .testTag("sip_domain_input"),
                            shape = RoundedCornerShape(14.dp),
                        )
                        OutlinedTextField(
                            value = port,
                            onValueChange = { if (it.all(Char::isDigit) && it.length <= 5) port = it },
                            label = { Text("Port *") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("sip_port_input"),
                            shape = RoundedCornerShape(14.dp),
                        )
                    }

                    Spacer(Modifier.height(10.dp))
                    Text("Transport Protocol (UDP, TCP, TLS, WSS Supported)", style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        SipTransport.entries.forEach { t ->
                            FilterChip(
                                selected = transport == t,
                                onClick = {
                                    transport = t
                                    port = t.defaultPort.toString()
                                },
                                label = { Text(t.label) },
                                modifier = Modifier.testTag("sip_transport_${t.protocolToken.lowercase()}"),
                            )
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = expiresText,
                        onValueChange = { if (it.all(Char::isDigit) && it.length <= 4) expiresText = it },
                        label = { Text("Registration Refresh Interval (seconds)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                    )
                }

                // 5. NAT Traversal & Media Protocol Matrix Card
                SoftphoneSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                    Text("NAT Traversal & Media Capabilities", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))

                    OutlinedTextField(
                        value = stunServer,
                        onValueChange = { stunServer = it },
                        label = { Text("STUN Server (RFC 5389 Active Natively)") },
                        placeholder = { Text("stun.l.google.com:19302") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = turnServer,
                        onValueChange = { turnServer = it },
                        label = { Text("TURN Relay Server (Stored — Requires PJSIP NDK)") },
                        placeholder = { Text("turn.provider.com:3478") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                    )
                    Spacer(Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Enable Account & Auto-Recovery", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "Auto re-registers on Wi-Fi/cellular switches and expiry",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = enabled && autoRegister,
                            onCheckedChange = {
                                enabled = it
                                autoRegister = it
                            },
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("SRTP Media Encryption (PJSIP NDK Required)", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "Saved in profile; pure-Kotlin engine uses unencrypted RTP until PJSIP NDK is linked",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = srtpEnabled, onCheckedChange = { srtpEnabled = it })
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("ICE Candidate Negotiation (PJSIP NDK Required)", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "STUN reflexive address discovery is active natively; full ICE/TURN needs PJSIP NDK",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = iceEnabled, onCheckedChange = { iceEnabled = it })
                    }
                }

                // Draft config for Save & Connectivity Test
                val parsedPort = port.toIntOrNull()?.coerceIn(1, 65535) ?: transport.defaultPort
                val parsedExpires = expiresText.toIntOrNull()?.coerceIn(60, 3600) ?: 300
                val draftConfig = SipAccountConfig(
                    id = if (editingProfileId == 0) 0 else selectedProfile.id,
                    profileLabel = profileLabel.trim(),
                    displayName = displayName.trim(),
                    username = username.trim(),
                    authUsername = authUsername.trim(),
                    domain = domain.trim(),
                    port = parsedPort,
                    transport = transport,
                    stunServer = stunServer.trim(),
                    turnServer = turnServer.trim(),
                    iceEnabled = iceEnabled,
                    srtpEnabled = srtpEnabled,
                    expiresSeconds = parsedExpires,
                    autoRegister = autoRegister,
                    enabled = enabled,
                    isActive = selectedProfile.isActive || editingProfileId == 0,
                    hasStoredPassword = (selectedProfile.hasStoredPassword && editingProfileId != 0) || password.isNotEmpty(),
                )

                // 6. Real SIP Server Connectivity & NAT Diagnostics Tester
                SoftphoneSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SectionHeader(
                            title = "Server Connectivity & NAT Test",
                            subtitle = "Live DNS, socket/TLS, SIP OPTIONS & STUN probe",
                            icon = Icons.Default.NetworkCheck,
                        )
                        FilledTonalButton(
                            onClick = { viewModel.runSipConnectivityTest(draftConfig) },
                            enabled = draftConfig.domain.isNotBlank() && !state.isTestingConnectivity,
                            modifier = Modifier.testTag("sip_test_connectivity_button"),
                        ) {
                            if (state.isTestingConnectivity) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            } else {
                                Text("Run Test")
                            }
                        }
                    }

                    state.connectivityTestResult?.let { res ->
                        Spacer(Modifier.height(10.dp))
                        HorizontalDivider(color = ext.cardBorder)
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = res.summary,
                            style = MaterialTheme.typography.titleSmall,
                            color = if (res.transportReachable) ext.callActive else ext.callEnd,
                        )
                        Spacer(Modifier.height(6.dp))
                        ConnectivityRow("DNS Resolved IP", res.dnsResolvedIp ?: "Failed")
                        ConnectivityRow("Transport (${res.transport.protocolToken}:${res.port})", if (res.transportReachable) "Reachable" else "Unreachable")
                        if (res.tlsCertificateValid != null) {
                            ConnectivityRow("TLS X.509 Verification", if (res.tlsCertificateValid) "Valid" else "Failed / Untrusted")
                        }
                        ConnectivityRow("SIP OPTIONS Code", res.sipOptionsStatusCode?.toString() ?: "Unavailable")
                        ConnectivityRow("Measured RTT", res.roundTripLatencyMs?.let { "$it ms" } ?: "Unavailable")
                        ConnectivityRow("STUN Public Endpoint", res.stunMappedAddress ?: "Unavailable")
                        ConnectivityRow("NAT Diagnostics", res.natStatusLabel)
                    }
                }

                // 7. Save / Register / Delete Actions
                Button(
                    onClick = {
                        viewModel.saveSipAccount(
                            config = draftConfig.copy(enabled = true),
                            newPassword = password.ifEmpty { null },
                            registerNow = true,
                            makeActive = true,
                        )
                        editingProfileId = null
                        password = ""
                    },
                    enabled = draftConfig.isConfigured && (password.isNotEmpty() || (selectedProfile.hasStoredPassword && editingProfileId != 0)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .testTag("sip_save_register_button"),
                ) {
                    Text("Save Encrypted, Activate & Register")
                }

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = {
                            viewModel.saveSipAccount(
                                config = draftConfig,
                                newPassword = password.ifEmpty { null },
                                registerNow = false,
                                makeActive = state.sipAccounts.isEmpty() || selectedProfile.isActive,
                            )
                            editingProfileId = null
                            password = ""
                        },
                        enabled = draftConfig.isConfigured,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("sip_save_only_button"),
                    ) {
                        Text("Save Profile")
                    }
                    if (selectedProfile.id > 0 && selectedProfile.isConfigured && editingProfileId != 0) {
                        OutlinedButton(
                            onClick = {
                                viewModel.deleteSipAccount(selectedProfile.id)
                                editingProfileId = null
                                password = ""
                            },
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = ext.callEnd),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("sip_delete_profile_button"),
                        ) {
                            Icon(Icons.Default.Delete, contentDescription = null)
                            Spacer(Modifier.width(4.dp))
                            Text("Remove")
                        }
                    }
                }

                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun ConnectivityRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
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
