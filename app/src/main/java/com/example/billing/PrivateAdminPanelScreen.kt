package com.example.billing

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Login
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.model.ThemeMode
import com.example.core.ui.RouteBadgePill
import com.example.core.ui.SectionHeader
import com.example.core.ui.SoftphoneSurfaceCard
import com.example.ui.theme.LocalSoftphoneColors
import com.example.ui.theme.UniversalSoftphoneTheme

private enum class ControlRoomTab(val label: String) {
    DASHBOARD("Dashboard"),
    GENERATOR("Credits"),
    USERS("Users"),
    ORDERS("Orders"),
    LOGS("Audit Logs"),
}

/**
 * Hidden Firebase Automated Premium Control Room.
 *
 * Accessible ONLY via 5 consecutive taps on the Settings version card AND server-verified
 * Firebase Administrator authentication. Always renders in a dedicated professional Dark Theme.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PrivateAdminPanelScreen(
    viewModel: SubscriptionViewModel,
    onNavigateBack: () -> Unit,
    onShowSnackbar: (String) -> Unit,
) {
    UniversalSoftphoneTheme(themeMode = ThemeMode.DARK) {
        val subState by viewModel.uiState.collectAsStateWithLifecycle()
        val crState by viewModel.controlRoomState.collectAsStateWithLifecycle()
        val context = LocalContext.current
        var selectedTab by remember { mutableIntStateOf(0) }

        BackHandler(onBack = onNavigateBack)

        LaunchedEffect(subState.signedInUid) {
            if (subState.isSignedIn && !crState.isAdminVerified) {
                viewModel.verifyControlRoomAdmin()
            }
        }

        LaunchedEffect(Unit) {
            viewModel.messages.collect { onShowSnackbar(it) }
        }

        val copyText: (String, String) -> Unit = { label, value ->
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText(label, value))
            onShowSnackbar("$label copied to clipboard.")
        }

        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            Text("Premium Control Room", style = MaterialTheme.typography.titleMedium)
                            if (crState.isAdminVerified) {
                                Text(
                                    text = "${crState.adminRole} • ${crState.adminEmail}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = onNavigateBack, modifier = Modifier.testTag("admin_back_button")) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    },
                    actions = {
                        if (crState.isAdminVerified) {
                            IconButton(
                                onClick = { viewModel.refreshControlRoom() },
                                enabled = !crState.isLoading,
                                modifier = Modifier.testTag("admin_refresh_button"),
                            ) {
                                if (crState.isLoading) {
                                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                                } else {
                                    Icon(Icons.Default.Refresh, contentDescription = "Refresh Control Room")
                                }
                            }
                            IconButton(
                                onClick = { viewModel.signOut(context) },
                                modifier = Modifier.testTag("admin_logout_button"),
                            ) {
                                Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = "Sign out administrator")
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
                if (!crState.isAdminVerified) {
                    ControlRoomAuthGate(
                        signedInEmail = subState.signedInEmail,
                        isSignedIn = subState.isSignedIn,
                        crState = crState,
                        onSignInWithGoogle = {
                            viewModel.signInWithGoogle(context) {
                                viewModel.verifyControlRoomAdmin()
                            }
                        },
                        onRetryVerify = viewModel::verifyControlRoomAdmin,
                        onSwitchAccount = {
                            viewModel.signOut(context)
                        },
                    )
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .widthIn(max = 760.dp),
                    ) {
                        ScrollableTabRow(selectedTabIndex = selectedTab, edgePadding = 12.dp) {
                            ControlRoomTab.entries.forEachIndexed { idx, tab ->
                                val suffix = when (tab) {
                                    ControlRoomTab.ORDERS ->
                                        crState.metrics.pendingPaymentOrders.takeIf { it > 0 }?.let { " ($it)" } ?: ""
                                    ControlRoomTab.GENERATOR ->
                                        crState.metrics.unusedActiveCodes.takeIf { it > 0 }?.let { " ($it)" } ?: ""
                                    else -> ""
                                }
                                Tab(
                                    selected = selectedTab == idx,
                                    onClick = { selectedTab = idx },
                                    text = { Text("${tab.label}$suffix") },
                                    modifier = Modifier.testTag("control_room_tab_${tab.name.lowercase()}"),
                                )
                            }
                        }

                        when (ControlRoomTab.entries[selectedTab]) {
                            ControlRoomTab.DASHBOARD -> ControlRoomDashboardTab(
                                metrics = crState.metrics,
                                plans = crState.plans,
                                isLoading = crState.isLoading,
                                onSavePlans = viewModel::adminSavePlans,
                            )
                            ControlRoomTab.GENERATOR -> ControlRoomCreditsTab(
                                plans = crState.plans,
                                codes = crState.codes,
                                lastGeneratedBatch = crState.lastGeneratedBatch,
                                isLoading = crState.isLoading,
                                onGenerateCodes = { plan, qty, hours, customDays, customLifetime, orderId, custName, custPhone ->
                                    viewModel.adminGenerateCodes(
                                        plan = plan,
                                        quantity = qty,
                                        validityHours = hours,
                                        customDurationDays = customDays,
                                        customLifetime = customLifetime,
                                        orderId = orderId,
                                        customerName = custName,
                                        customerPhone = custPhone,
                                    )
                                },
                                onCopyCode = { code -> copyText("Activation Code", code) },
                                onCopyAllBatch = { batch ->
                                    val text = batch.joinToString("\n") { it.codePlaintext }
                                    copyText("All ${batch.size} Activation Codes", text)
                                },
                                onRevokeCode = viewModel::adminRevokeCode,
                            )
                            ControlRoomTab.USERS -> ControlRoomUsersTab(
                                subscriptions = crState.subscriptions,
                                redemptions = crState.redemptions,
                                plans = crState.plans,
                                onExtendDays = { uid, days -> viewModel.adminExtendSubscription(uid, days, false) },
                                onMakeLifetime = { uid -> viewModel.adminExtendSubscription(uid, 0, true) },
                                onRevoke = { uid -> viewModel.adminRevokeSubscription(uid) },
                                onGenerateReplacement = { sub ->
                                    val plan = crState.plans.firstOrNull { it.id == sub.planId }
                                        ?: crState.plans.firstOrNull()
                                        ?: DefaultSubscriptionCatalog.plans.first()
                                    viewModel.adminGenerateCodes(
                                        plan = plan,
                                        quantity = 1,
                                        validityHours = 168,
                                        customerName = sub.customerName,
                                        customerPhone = sub.customerPhone,
                                    )
                                    selectedTab = ControlRoomTab.GENERATOR.ordinal
                                },
                            )
                            ControlRoomTab.ORDERS -> ControlRoomOrdersTab(
                                orders = crState.orders,
                                plans = crState.plans,
                                onApprove = { order -> viewModel.adminApproveOrder(order.orderId) },
                                onReject = { order -> viewModel.adminRejectOrder(order.orderId) },
                                onGenerateForOrder = { order ->
                                    val plan = crState.plans.firstOrNull { it.id == order.planId }
                                        ?: crState.plans.firstOrNull()
                                        ?: DefaultSubscriptionCatalog.plans.first()
                                    viewModel.adminGenerateCodes(
                                        plan = plan,
                                        quantity = 1,
                                        validityHours = 168,
                                        orderId = order.orderId,
                                        customerName = order.customerName,
                                        customerPhone = order.customerPhone,
                                    )
                                    selectedTab = ControlRoomTab.GENERATOR.ordinal
                                },
                            )
                            ControlRoomTab.LOGS -> ControlRoomAuditLogsTab(logs = crState.auditLogs)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ControlRoomAuthGate(
    signedInEmail: String?,
    isSignedIn: Boolean,
    crState: ControlRoomUiState,
    onSignInWithGoogle: () -> Unit,
    onRetryVerify: () -> Unit,
    onSwitchAccount: () -> Unit,
) {
    val ext = LocalSoftphoneColors.current
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .widthIn(max = 520.dp)
            .padding(horizontal = 20.dp),
        contentPadding = PaddingValues(vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            SoftphoneSurfaceCard(
                borderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.55f),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("control_room_auth_gate"),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.AdminPanelSettings,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(32.dp),
                    )
                    Column {
                        Text("Control Room Authentication", style = MaterialTheme.typography.titleLarge)
                        Text(
                            text = "Restricted to authorized Universal Softphone administrators",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                SectionHeader(
                    title = "Zero-Trust Firebase Role Verification",
                    subtitle = "Access is enforced server-side by Firebase Authentication and Cloud Firestore Security Rules. No password or secret is embedded in the APK.",
                    icon = Icons.Default.Security,
                )

                if (isSignedIn && !signedInEmail.isNullOrBlank()) {
                    Spacer(Modifier.height(10.dp))
                    RouteBadgePill(
                        label = "Signed in: $signedInEmail",
                        accentColor = MaterialTheme.colorScheme.primary,
                    )
                }

                crState.authError?.let { err ->
                    Spacer(Modifier.height(12.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Default.Warning, contentDescription = null, tint = ext.callEnd)
                        Text(err, style = MaterialTheme.typography.bodySmall, color = ext.callEnd)
                    }
                }

                Spacer(Modifier.height(16.dp))

                if (!isSignedIn) {
                    Button(
                        onClick = onSignInWithGoogle,
                        enabled = !crState.isCheckingAuth,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("control_room_google_sign_in_button"),
                    ) {
                        if (crState.isCheckingAuth) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.AutoMirrored.Filled.Login, contentDescription = null, modifier = Modifier.size(18.dp))
                        }
                        Spacer(Modifier.width(8.dp))
                        Text("Sign in with Authorized Google Account")
                    }
                } else {
                    Button(
                        onClick = onRetryVerify,
                        enabled = !crState.isCheckingAuth,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("control_room_verify_button"),
                    ) {
                        if (crState.isCheckingAuth) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Default.VerifiedUser, contentDescription = null, modifier = Modifier.size(18.dp))
                        }
                        Spacer(Modifier.width(8.dp))
                        Text("Verify Administrator Access")
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = onSwitchAccount,
                        enabled = !crState.isCheckingAuth,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("control_room_switch_account_button"),
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Sign Out & Switch Account")
                    }
                }
            }
        }
    }
}
