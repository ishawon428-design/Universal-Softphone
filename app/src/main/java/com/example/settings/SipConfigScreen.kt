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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import com.example.core.ui.SoftphoneSurfaceCard
import com.example.ui.theme.LocalSoftphoneColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SipConfigScreen(
    viewModel: SettingsViewModel,
    onNavigateBack: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val ext = LocalSoftphoneColors.current
    val initial = state.sipConfig

    var displayName by remember(initial.id, initial.domain) { mutableStateOf(initial.displayName) }
    var username by remember(initial.id, initial.username) { mutableStateOf(initial.username) }
    var authUsername by remember(initial.id, initial.authUsername) { mutableStateOf(initial.authUsername) }
    var password by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }
    var domain by remember(initial.id, initial.domain) { mutableStateOf(initial.domain) }
    var port by remember(initial.id, initial.port) { mutableStateOf(initial.port.toString()) }
    var transport by remember(initial.id, initial.transport) { mutableStateOf(initial.transport) }
    var stunServer by remember(initial.id, initial.stunServer) { mutableStateOf(initial.stunServer) }
    var turnServer by remember(initial.id, initial.turnServer) { mutableStateOf(initial.turnServer) }
    var expiresText by remember(initial.id, initial.expiresSeconds) { mutableStateOf(initial.expiresSeconds.toString()) }
    var iceEnabled by remember(initial.id, initial.iceEnabled) { mutableStateOf(initial.iceEnabled) }
    var srtpEnabled by remember(initial.id, initial.srtpEnabled) { mutableStateOf(initial.srtpEnabled) }
    var autoRegister by remember(initial.id, initial.autoRegister) { mutableStateOf(initial.autoRegister) }
    var enabled by remember(initial.id, initial.enabled) { mutableStateOf(initial.enabled || !initial.isConfigured) }

    BackHandler(onBack = onNavigateBack)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("SIP Account Configuration") },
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
                // Live Registration Banner
                SoftphoneSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                    val (label, color) = when (val reg = state.sipRegState) {
                        is SipRegistrationState.Registered -> "Registered • ${reg.uri} (Expires ${reg.expiresSeconds}s)" to ext.sipAccent
                        is SipRegistrationState.Registering -> "Registering with ${reg.server} via ${reg.transport.protocolToken}..." to ext.callHold
                        is SipRegistrationState.Failed -> "Failed (${reg.responseCode ?: "Transport"}): ${reg.reason}" to ext.callEnd
                        is SipRegistrationState.Unregistered -> "Unregistered" to MaterialTheme.colorScheme.onSurfaceVariant
                        is SipRegistrationState.Unconfigured -> "Not Configured" to MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    RouteBadgePill(
                        label = label,
                        accentColor = color,
                        selected = true,
                        pulsingDot = state.sipRegState is SipRegistrationState.Registered ||
                            state.sipRegState is SipRegistrationState.Registering,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "Engine: ${state.sipEngineName}. TLS enforces strict Android X.509 certificate & hostname validation.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                // Credentials Card
                SoftphoneSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                    Text("Account Credentials", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(10.dp))

                    OutlinedTextField(
                        value = displayName,
                        onValueChange = { displayName = it },
                        label = { Text("Caller Display Name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("sip_display_name_input"),
                        shape = RoundedCornerShape(14.dp),
                    )
                    Spacer(Modifier.height(8.dp))

                    OutlinedTextField(
                        value = username,
                        onValueChange = { username = it },
                        label = { Text("SIP Username / Extension *") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("sip_username_input"),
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
                                if (initial.hasStoredPassword) "SIP Password (Encrypted in Keystore — leave blank to keep)"
                                else "SIP Password *"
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
                        modifier = Modifier.fillMaxWidth().testTag("sip_password_input"),
                        shape = RoundedCornerShape(14.dp),
                    )
                }

                // Server & Transport Card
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
                            modifier = Modifier.weight(2f).testTag("sip_domain_input"),
                            shape = RoundedCornerShape(14.dp),
                        )
                        OutlinedTextField(
                            value = port,
                            onValueChange = { if (it.all(Char::isDigit) && it.length <= 5) port = it },
                            label = { Text("Port *") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.weight(1f).testTag("sip_port_input"),
                            shape = RoundedCornerShape(14.dp),
                        )
                    }

                    Spacer(Modifier.height(10.dp))
                    Text("Transport Protocol", style = MaterialTheme.typography.titleSmall)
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

                // NAT Traversal & Media Encryption Card
                SoftphoneSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                    Text("NAT Traversal & Media", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))

                    OutlinedTextField(
                        value = stunServer,
                        onValueChange = { stunServer = it },
                        label = { Text("STUN Server (RFC 5389 Active)") },
                        placeholder = { Text("stun.l.google.com:19302") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = turnServer,
                        onValueChange = { turnServer = it },
                        label = { Text("TURN Relay Server (Requires PJSIP NDK)") },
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
                            Text("Enable Account & Auto-Register", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "Automatically re-register on network recovery",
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
                            Text("Request SRTP Media Encryption", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "Requires native PJSIP NDK library (see Audit & PJSIP Guide)",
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
                            Text("Request ICE Candidate Negotiation", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "STUN active natively; full ICE/TURN requires PJSIP NDK",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = iceEnabled, onCheckedChange = { iceEnabled = it })
                    }
                }

                // Action Buttons
                val parsedPort = port.toIntOrNull()?.coerceIn(1, 65535) ?: transport.defaultPort
                val parsedExpires = expiresText.toIntOrNull()?.coerceIn(60, 3600) ?: 300
                val draftConfig = SipAccountConfig(
                    id = 1,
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
                    hasStoredPassword = initial.hasStoredPassword || password.isNotEmpty(),
                )

                Button(
                    onClick = {
                        viewModel.saveSipAccount(
                            config = draftConfig.copy(enabled = true),
                            newPassword = password.ifEmpty { null },
                            registerNow = true,
                        )
                    },
                    enabled = draftConfig.isConfigured && (password.isNotEmpty() || initial.hasStoredPassword),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .testTag("sip_save_register_button"),
                ) {
                    Text("Save Encrypted & Register")
                }

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = {
                            viewModel.saveSipAccount(
                                config = draftConfig,
                                newPassword = password.ifEmpty { null },
                                registerNow = false,
                            )
                        },
                        enabled = draftConfig.isConfigured,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Save Only")
                    }
                    if (initial.isConfigured) {
                        OutlinedButton(
                            onClick = {
                                viewModel.deleteSipAccount()
                                onNavigateBack()
                            },
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = ext.callEnd),
                            modifier = Modifier.weight(1f),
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
