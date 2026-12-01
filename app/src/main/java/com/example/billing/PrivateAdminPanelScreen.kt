package com.example.billing

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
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
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.ui.RouteBadgePill
import com.example.core.ui.SectionHeader
import com.example.core.ui.SoftphoneSurfaceCard
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalSoftphoneColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class AdminTab(val label: String) {
    DASHBOARD("Dashboard"),
    PAYMENTS("Payments"),
    CODES("Codes"),
    USERS("Users"),
    LOGS("Logs"),
}

/**
 * Private Administrator Console accessible ONLY via hidden developer gesture in Settings.
 * Never exposes hardcoded passwords; authenticates strictly against the HTTPS backend server.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PrivateAdminPanelScreen(
    viewModel: SubscriptionViewModel,
    onNavigateBack: () -> Unit,
    onShowSnackbar: (String) -> Unit,
) {
    val subState by viewModel.uiState.collectAsStateWithLifecycle()
    val adminState by viewModel.adminState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val ext = LocalSoftphoneColors.current

    var selectedTab by remember { mutableIntStateOf(0) }

    BackHandler(onBack = onNavigateBack)

    LaunchedEffect(Unit) {
        if (!adminState.isAuthenticated) {
            viewModel.checkAdminBootstrapStatus()
        }
        viewModel.messages.collect { onShowSnackbar(it) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("UniPhone Admin Console") },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack, modifier = Modifier.testTag("admin_back_button")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    if (adminState.isAuthenticated) {
                        IconButton(
                            onClick = { viewModel.refreshAdminAll() },
                            enabled = !adminState.isLoading,
                            modifier = Modifier.testTag("admin_refresh_button"),
                        ) {
                            if (adminState.isLoading) {
                                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(Icons.Default.Refresh, contentDescription = "Refresh admin data")
                            }
                        }
                        IconButton(
                            onClick = { viewModel.adminLogout() },
                            modifier = Modifier.testTag("admin_logout_button"),
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = "Sign out admin")
                        }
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
            if (!adminState.isAuthenticated) {
                AdminLoginGate(
                    backendBaseUrl = subState.backendBaseUrl,
                    adminState = adminState,
                    onSaveBackendUrl = { url ->
                        viewModel.saveBackendBaseUrl(url)
                        viewModel.checkAdminBootstrapStatus()
                    },
                    onBootstrapPassword = viewModel::adminBootstrapInitialPassword,
                    onLogin = viewModel::adminLogin,
                )
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .widthIn(max = 720.dp),
                ) {
                    ScrollableTabRow(selectedTabIndex = selectedTab, edgePadding = 12.dp) {
                        AdminTab.entries.forEachIndexed { idx, tab ->
                            val badgeSuffix = if (tab == AdminTab.PAYMENTS && adminState.dashboard.pendingPaymentRequests > 0) {
                                " (${adminState.dashboard.pendingPaymentRequests})"
                            } else ""
                            Tab(
                                selected = selectedTab == idx,
                                onClick = { selectedTab = idx },
                                text = { Text("${tab.label}$badgeSuffix") },
                                modifier = Modifier.testTag("admin_tab_${tab.name.lowercase()}"),
                            )
                        }
                    }

                    when (AdminTab.entries[selectedTab]) {
                        AdminTab.DASHBOARD -> AdminDashboardTab(
                            dashboard = adminState.dashboard,
                            plans = adminState.plans,
                            isLoading = adminState.isLoading,
                            onSavePlans = viewModel::adminSavePlans,
                        )
                        AdminTab.PAYMENTS -> AdminPaymentsTab(
                            payments = adminState.payments,
                            onApprove = { order -> viewModel.adminApprovePayment(order.orderId) },
                            onReject = { order -> viewModel.adminRejectPayment(order.orderId, "bKash payment could not be verified") },
                            onGenerateForOrder = { order ->
                                viewModel.adminGenerateActivationCode(
                                    planId = order.planId,
                                    orderId = order.orderId,
                                    validityHours = 168,
                                    customerName = order.customerName,
                                    customerPhone = order.customerPhone,
                                )
                                selectedTab = AdminTab.CODES.ordinal
                            },
                        )
                        AdminTab.CODES -> AdminCodesTab(
                            plans = adminState.plans,
                            codes = adminState.codes,
                            lastGeneratedCode = adminState.lastGeneratedCode,
                            onGenerateCode = { planId, orderId, hours ->
                                viewModel.adminGenerateActivationCode(
                                    planId = planId,
                                    orderId = orderId,
                                    validityHours = hours,
                                )
                            },
                            onCopyCode = { code ->
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                cm?.setPrimaryClip(ClipData.newPlainText("Activation Code", code))
                                onShowSnackbar("Activation code $code copied to clipboard.")
                            },
                            onRevokeCode = viewModel::adminRevokeActivationCode,
                        )
                        AdminTab.USERS -> AdminUsersTab(
                            subscriptions = adminState.subscriptions,
                            onExtendDays = { subId, days -> viewModel.adminExtendSubscription(subId, days, false) },
                            onMakeLifetime = { subId -> viewModel.adminExtendSubscription(subId, 0, true) },
                            onRevoke = { subId -> viewModel.adminRevokeSubscription(subId) },
                        )
                        AdminTab.LOGS -> AdminAuditLogsTab(logs = adminState.auditLogs)
                    }
                }
            }
        }
    }
}

@Composable
private fun AdminLoginGate(
    backendBaseUrl: String,
    adminState: AdminPanelUiState,
    onSaveBackendUrl: (String) -> Unit,
    onBootstrapPassword: (String) -> Unit,
    onLogin: (String) -> Unit,
) {
    val ext = LocalSoftphoneColors.current
    var urlInput by remember(backendBaseUrl) { mutableStateOf(backendBaseUrl) }
    var password by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    val needsBootstrap = adminState.bootstrapStatus?.configured == false

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .widthIn(max = 520.dp)
            .padding(horizontal = 20.dp),
        contentPadding = PaddingValues(vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            SoftphoneSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                SectionHeader(
                    title = "Private Administrator Sign-In",
                    subtitle = "Server-side scrypt authentication • Rate-limited • No hardcoded passwords",
                    icon = Icons.Default.AdminPanelSettings,
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = urlInput,
                    onValueChange = { urlInput = it },
                    label = { Text("Subscription Backend URL (https://...)") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("admin_backend_url_input"),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = { onSaveBackendUrl(urlInput) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Connect & Check Server Status")
                }

                HorizontalDivider(color = ext.cardBorder, modifier = Modifier.padding(vertical = 12.dp))

                if (needsBootstrap) {
                    Text(
                        text = "First-Run Server Setup: No admin password hash is set on this backend yet. Choose a strong password (min 8 chars) to initialize server authentication.",
                        style = MaterialTheme.typography.bodySmall,
                        color = ext.callHold,
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text("New Admin Password (min 8 chars)") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = confirmPassword,
                        onValueChange = { confirmPassword = it },
                        label = { Text("Confirm Admin Password") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(10.dp))
                    Button(
                        onClick = {
                            onBootstrapPassword(password)
                            password = ""
                            confirmPassword = ""
                        },
                        enabled = !adminState.isLoading && password.length >= 8 && password == confirmPassword,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Initialize Server Admin Password")
                    }
                } else {
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text("Administrator Password") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("admin_password_input"),
                    )
                    Spacer(Modifier.height(10.dp))
                    Button(
                        onClick = {
                            onLogin(password)
                            password = ""
                        },
                        enabled = !adminState.isLoading && password.isNotEmpty() && backendBaseUrl.isNotBlank(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("admin_login_button"),
                    ) {
                        Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Sign In to Admin Panel")
                    }
                }

                adminState.authError?.let { err ->
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = ext.callEnd,
                    )
                }
            }
        }
    }
}

@Composable
private fun AdminDashboardTab(
    dashboard: AdminDashboardSummary,
    plans: List<SubscriptionPlanDto>,
    isLoading: Boolean,
    onSavePlans: (List<SubscriptionPlanDto>) -> Unit,
) {
    val ext = LocalSoftphoneColors.current
    var editablePrices by remember(plans) {
        mutableStateOf(plans.associate { it.id to it.priceBdt.toString() })
    }

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            SoftphoneSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                Text("Live Subscription Metrics", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(10.dp))
                MetricRow("Total Premium Users", dashboard.totalPremiumUsers.toString())
                MetricRow("Active Subscriptions", dashboard.activeSubscriptions.toString())
                MetricRow("Pending bKash Requests", dashboard.pendingPaymentRequests.toString())
                MetricRow("Expired Subscriptions", dashboard.expiredSubscriptions.toString())
                MetricRow("Lifetime Users", dashboard.lifetimeUsers.toString())
            }
        }

        item {
            SoftphoneSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                Text("Admin-Configurable Plan Pricing (BDT)", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                plans.forEach { plan ->
                    val currentText = editablePrices[plan.id] ?: plan.priceBdt.toString()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(plan.name, style = MaterialTheme.typography.titleSmall)
                            Text(
                                plan.durationLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        OutlinedTextField(
                            value = currentText,
                            onValueChange = { v ->
                                if (v.all(Char::isDigit) && v.length <= 6) {
                                    editablePrices = editablePrices + (plan.id to v)
                                }
                            },
                            label = { Text("BDT") },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.width(120.dp),
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = {
                        val updated = plans.map { p ->
                            val parsed = editablePrices[p.id]?.toIntOrNull()?.coerceAtLeast(1) ?: p.priceBdt
                            p.copy(priceBdt = parsed)
                        }
                        onSavePlans(updated)
                    },
                    enabled = !isLoading,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("admin_save_prices_button"),
                ) {
                    Text("Save Pricing to Server")
                }
            }
        }
    }
}

@Composable
private fun AdminPaymentsTab(
    payments: List<PaymentOrderDto>,
    onApprove: (PaymentOrderDto) -> Unit,
    onReject: (PaymentOrderDto) -> Unit,
    onGenerateForOrder: (PaymentOrderDto) -> Unit,
) {
    val ext = LocalSoftphoneColors.current
    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (payments.isEmpty()) {
            item {
                SoftphoneSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                    Text("No bKash payment requests submitted yet.", style = MaterialTheme.typography.bodyMedium)
                }
            }
        } else {
            items(payments, key = { it.orderId }) { order ->
                val accent = when (order.status.uppercase()) {
                    "APPROVED" -> ext.callActive
                    "REJECTED" -> ext.callEnd
                    else -> ext.callHold
                }
                SoftphoneSurfaceCard(
                    borderColor = accent.copy(alpha = 0.45f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(order.orderId, style = MaterialTheme.typography.titleSmall, fontFamily = JetBrainsMonoFamily)
                        RouteBadgePill(label = order.status, accentColor = accent)
                    }
                    Spacer(Modifier.height(4.dp))
                    Text("${order.planName} • ৳${order.amountBdt}", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        text = "TrxID: ${order.bkashTrxId} • Sender: ${order.senderBkashNumber}",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = JetBrainsMonoFamily,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (order.customerName.isNotBlank() || order.customerPhone.isNotBlank()) {
                        Text(
                            text = "Customer: ${order.customerName.ifBlank { "—" }} • ${order.customerPhone.ifBlank { "—" }}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    order.issuedCodeMasked?.let { masked ->
                        Text(
                            text = "Issued Code: $masked",
                            style = MaterialTheme.typography.labelSmall,
                            color = ext.callActive,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (order.status.equals("PENDING", ignoreCase = true)) {
                            Button(
                                onClick = { onApprove(order) },
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Approve")
                            }
                            OutlinedButton(
                                onClick = { onReject(order) },
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = ext.callEnd),
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.Default.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Reject")
                            }
                        }
                        if (order.status.equals("APPROVED", ignoreCase = true)) {
                            FilledTonalButton(
                                onClick = { onGenerateForOrder(order) },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(Icons.Default.Key, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Generate One-Time Activation Code")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AdminCodesTab(
    plans: List<SubscriptionPlanDto>,
    codes: List<ActivationCodeDto>,
    lastGeneratedCode: ActivationCodeDto?,
    onGenerateCode: (planId: String, orderId: String, validityHours: Int) -> Unit,
    onCopyCode: (String) -> Unit,
    onRevokeCode: (String) -> Unit,
) {
    val ext = LocalSoftphoneColors.current
    var selectedPlanId by remember(plans) { mutableStateOf(plans.firstOrNull()?.id ?: "monthly") }
    var linkedOrderId by remember { mutableStateOf("") }
    var validityHoursInput by remember { mutableStateOf("168") }

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            SoftphoneSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                Text("Generate One-Time Activation Code", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    plans.forEach { plan ->
                        FilterChip(
                            selected = selectedPlanId == plan.id,
                            onClick = { selectedPlanId = plan.id },
                            label = { Text("${plan.name} (${plan.formattedPrice})") },
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = linkedOrderId,
                        onValueChange = { linkedOrderId = it.uppercase() },
                        label = { Text("Order ID (Optional)") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = validityHoursInput,
                        onValueChange = { if (it.all(Char::isDigit) && it.length <= 4) validityHoursInput = it },
                        label = { Text("Valid (hrs)") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.width(110.dp),
                    )
                }
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = {
                        val hrs = validityHoursInput.toIntOrNull()?.coerceIn(1, 8760) ?: 168
                        onGenerateCode(selectedPlanId, linkedOrderId.trim(), hrs)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("admin_generate_code_button"),
                ) {
                    Icon(Icons.Default.Key, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Generate Cryptographic Code")
                }

                lastGeneratedCode?.let { latest ->
                    Spacer(Modifier.height(10.dp))
                    SoftphoneSurfaceCard(
                        borderColor = ext.callActive.copy(alpha = 0.6f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Latest Generated Code (${latest.planName})", style = MaterialTheme.typography.labelMedium, color = ext.callActive)
                        Spacer(Modifier.height(4.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = latest.code,
                                style = MaterialTheme.typography.titleMedium,
                                fontFamily = JetBrainsMonoFamily,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            FilledTonalButton(onClick = { onCopyCode(latest.code) }) {
                                Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Copy")
                            }
                        }
                    }
                }
            }
        }

        items(codes, key = { it.code }) { rec ->
            val accent = when (rec.status.uppercase()) {
                "ACTIVE" -> ext.callActive
                "USED" -> MaterialTheme.colorScheme.primary
                else -> ext.callEnd
            }
            SoftphoneSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = rec.code,
                        style = MaterialTheme.typography.titleSmall,
                        fontFamily = JetBrainsMonoFamily,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    RouteBadgePill(label = rec.status, accentColor = accent)
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "${rec.planName} • Order: ${rec.orderId.ifBlank { "Direct" }}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { onCopyCode(rec.code) },
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Copy")
                    }
                    if (rec.status.equals("ACTIVE", ignoreCase = true)) {
                        OutlinedButton(
                            onClick = { onRevokeCode(rec.code) },
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = ext.callEnd),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Default.Block, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Revoke")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AdminUsersTab(
    subscriptions: List<ServerSubscriptionDto>,
    onExtendDays: (String, Int) -> Unit,
    onMakeLifetime: (String) -> Unit,
    onRevoke: (String) -> Unit,
) {
    val ext = LocalSoftphoneColors.current
    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (subscriptions.isEmpty()) {
            item {
                SoftphoneSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                    Text("No active or historical Premium users yet.", style = MaterialTheme.typography.bodyMedium)
                }
            }
        } else {
            items(subscriptions, key = { it.id }) { sub ->
                val accent = when (sub.effectiveStatus.uppercase()) {
                    "ACTIVE" -> ext.callActive
                    "REVOKED" -> ext.callEnd
                    else -> ext.callHold
                }
                SoftphoneSurfaceCard(
                    borderColor = accent.copy(alpha = 0.45f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(sub.customerName.ifBlank { sub.id }, style = MaterialTheme.typography.titleSmall)
                        RouteBadgePill(label = sub.effectiveStatus, accentColor = accent)
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "${sub.planName} • Device: ${sub.deviceId.take(12)} • ${if (sub.isLifetime) "Lifetime" else sub.expiresAtMillis?.let { "Expires ${formatAdminTime(it)}" } ?: "—"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        FilledTonalButton(onClick = { onExtendDays(sub.id, 30) }) { Text("+30d") }
                        FilledTonalButton(onClick = { onExtendDays(sub.id, 180) }) { Text("+180d") }
                        FilledTonalButton(onClick = { onMakeLifetime(sub.id) }) { Text("Lifetime") }
                        if (!sub.effectiveStatus.equals("REVOKED", ignoreCase = true)) {
                            OutlinedButton(
                                onClick = { onRevoke(sub.id) },
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = ext.callEnd),
                            ) { Text("Revoke") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AdminAuditLogsTab(logs: List<AuditLogDto>) {
    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (logs.isEmpty()) {
            item {
                SoftphoneSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                    Text("No security or audit logs recorded yet.", style = MaterialTheme.typography.bodyMedium)
                }
            }
        } else {
            items(logs, key = { it.id }) { log ->
                SoftphoneSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = log.action,
                            style = MaterialTheme.typography.labelLarge,
                            fontFamily = JetBrainsMonoFamily,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = formatAdminTime(log.timestampMillis),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(log.summary, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun MetricRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleMedium, fontFamily = JetBrainsMonoFamily)
    }
}

private fun formatAdminTime(millis: Long): String {
    if (millis <= 0L) return "—"
    return SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(Date(millis))
}
