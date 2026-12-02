package com.example.app

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Contacts
import androidx.compose.material.icons.filled.Dialpad
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.PhoneInTalk
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.Contacts
import androidx.compose.material.icons.outlined.Dialpad
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.billing.CommercialScreen
import com.example.billing.PremiumFeature
import com.example.billing.PremiumSubscriptionScreen
import com.example.billing.PrivateAdminPanelScreen
import com.example.billing.SubscriptionViewModel
import com.example.contacts.ContactDetailScreen
import com.example.contacts.ContactsScreen
import com.example.contacts.ContactsViewModel
import com.example.core.model.CallQualityTier
import com.example.core.model.PostCallQualitySummary
import com.example.core.security.BiometricAuthHelper
import com.example.core.ui.RouteBadgePill
import com.example.core.ui.StatusIndicatorDot
import com.example.dialer.DialerScreen
import com.example.dialer.DialerViewModel
import com.example.incall.InCallScreen
import com.example.incall.InCallViewModel
import com.example.recents.RecentsScreen
import com.example.recents.RecentsViewModel
import com.example.settings.AuditReportScreen
import com.example.settings.DiagnosticsScreen
import com.example.settings.SettingsScreen
import com.example.settings.SettingsViewModel
import com.example.settings.SipConfigScreen
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalSoftphoneColors
import com.example.ui.theme.UniversalSoftphoneTheme
import kotlinx.coroutines.launch
import java.util.Locale

object SoftphoneRoutes {
    const val DIALER = "dialer"
    const val RECENTS = "recents"
    const val CONTACTS = "contacts"
    const val CONTACT_DETAIL = "contact_detail/{contactId}"
    const val SETTINGS = "settings"
    const val SIP_CONFIG = "sip_config"
    const val DIAGNOSTICS = "diagnostics"
    const val AUDIT_REPORT = "audit_report"
    const val COMMERCIAL = "commercial"
    const val PREMIUM_SUBSCRIPTION = "premium_subscription"
    const val ADMIN_PANEL = "private_admin_panel"
    const val IN_CALL = "in_call"

    fun contactDetail(contactId: Long): String = "contact_detail/$contactId"
}

private data class TopNavItem(
    val route: String,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
)

private val topNavItems = listOf(
    TopNavItem(SoftphoneRoutes.DIALER, "Dialer", Icons.Filled.Dialpad, Icons.Outlined.Dialpad),
    TopNavItem(SoftphoneRoutes.RECENTS, "Recents", Icons.Filled.History, Icons.Outlined.History),
    TopNavItem(SoftphoneRoutes.CONTACTS, "Contacts", Icons.Filled.Contacts, Icons.Outlined.Contacts),
    TopNavItem(SoftphoneRoutes.SETTINGS, "Settings", Icons.Filled.Settings, Icons.Outlined.Settings),
)

@Composable
fun SoftphoneAppShell(
    dialerViewModel: DialerViewModel,
    recentsViewModel: RecentsViewModel,
    contactsViewModel: ContactsViewModel,
    inCallViewModel: InCallViewModel,
    settingsViewModel: SettingsViewModel,
    subscriptionViewModel: SubscriptionViewModel,
    requestedRoute: String? = null,
    onRequestedRouteConsumed: () -> Unit = {},
) {
    val settingsState by settingsViewModel.uiState.collectAsStateWithLifecycle()
    val activeCall by inCallViewModel.activeCall.collectAsStateWithLifecycle()
    val postCallSummary by inCallViewModel.postCallSummary.collectAsStateWithLifecycle()
    val prefs = settingsState.preferences
    val entitlement = settingsState.entitlement

    val effectiveAccent = if (
        entitlement.hasFeatureAccess(PremiumFeature.COMPANY_BRANDING) &&
        entitlement.brandingConfig.enabled
    ) {
        entitlement.brandingConfig.brandAccent
    } else {
        prefs.accentPalette
    }

    var unlockedThisSession by rememberSaveable { mutableStateOf(false) }
    var lastBackgroundedAtMillis by rememberSaveable { mutableLongStateOf(0L) }

    // Automatic session timeout (NEVER locks during an active call)
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, prefs.appLockEnabled, prefs.hasAppLockPin, prefs.sessionTimeoutSeconds, activeCall.isActive) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    if (unlockedThisSession) {
                        lastBackgroundedAtMillis = System.currentTimeMillis()
                    }
                }
                Lifecycle.Event.ON_RESUME -> {
                    subscriptionViewModel.syncSubscriptionStatus(silent = true)
                    val timeoutMs = prefs.sessionTimeoutSeconds * 1000L
                    if (
                        prefs.appLockEnabled &&
                        prefs.hasAppLockPin &&
                        unlockedThisSession &&
                        !activeCall.isActive &&
                        timeoutMs > 0L &&
                        lastBackgroundedAtMillis > 0L &&
                        (System.currentTimeMillis() - lastBackgroundedAtMillis) >= timeoutMs
                    ) {
                        unlockedThisSession = false
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val showAppLock = prefs.appLockEnabled && prefs.hasAppLockPin && !unlockedThisSession && !activeCall.isActive

    UniversalSoftphoneTheme(
        themeMode = prefs.themeMode,
        accentPalette = effectiveAccent,
    ) {
        if (showAppLock) {
            AppLockGateScreen(
                biometricEnabled = prefs.biometricLockEnabled &&
                    settingsState.biometricStatus == BiometricAuthHelper.BiometricStatus.AVAILABLE,
                onVerifyPin = { settingsViewModel.verifyPin(it) },
                onUnlocked = {
                    lastBackgroundedAtMillis = 0L
                    unlockedThisSession = true
                },
            )
            return@UniversalSoftphoneTheme
        }

        val navController = rememberNavController()
        val backStackEntry by navController.currentBackStackEntryAsState()
        val currentRoute = backStackEntry?.destination?.route ?: SoftphoneRoutes.DIALER
        val snackbarHostState = remember { SnackbarHostState() }
        val scope = rememberCoroutineScope()
        val ext = LocalSoftphoneColors.current

        val showSnackbar: (String) -> Unit = { message ->
            scope.launch {
                snackbarHostState.currentSnackbarData?.dismiss()
                snackbarHostState.showSnackbar(message)
            }
        }

        // Handle optional Home Screen Widget deep-link route
        LaunchedEffect(requestedRoute) {
            val target = requestedRoute
            if (!target.isNullOrBlank() && topNavItems.any { it.route == target }) {
                navController.navigate(target) {
                    popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                    launchSingleTop = true
                    restoreState = true
                }
                onRequestedRouteConsumed()
            }
        }

        // Automatically open InCall screen on incoming SIP ring
        LaunchedEffect(activeCall.phase) {
            if (activeCall.phase == com.example.core.model.ActiveCallPhase.RINGING_INCOMING &&
                currentRoute != SoftphoneRoutes.IN_CALL
            ) {
                navController.navigate(SoftphoneRoutes.IN_CALL) { launchSingleTop = true }
            }
        }

        val isTopLevelRoute = topNavItems.any { it.route == currentRoute }

        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val useNavigationRail = maxWidth >= 600.dp

            val navigateTopLevel: (String) -> Unit = { route ->
                navController.navigate(route) {
                    popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                    launchSingleTop = true
                    restoreState = true
                }
            }

            Row(modifier = Modifier.fillMaxSize()) {
                if (useNavigationRail && isTopLevelRoute) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surface,
                        modifier = Modifier
                            .fillMaxHeight()
                            .statusBarsPadding()
                            .windowInsetsPadding(WindowInsets.navigationBars),
                    ) {
                        Spacer(Modifier.height(12.dp))
                        topNavItems.forEach { item ->
                            val selected = currentRoute == item.route
                            NavigationRailItem(
                                selected = selected,
                                onClick = { navigateTopLevel(item.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) item.selectedIcon else item.unselectedIcon,
                                        contentDescription = item.label,
                                    )
                                },
                                label = { Text(item.label) },
                                modifier = Modifier.testTag("nav_${item.route}"),
                            )
                        }
                    }
                }

                Scaffold(
                    modifier = Modifier.weight(1f),
                    containerColor = MaterialTheme.colorScheme.background,
                    snackbarHost = { SnackbarHost(snackbarHostState) },
                    bottomBar = {
                        if (!useNavigationRail && isTopLevelRoute) {
                            NavigationBar(
                                containerColor = MaterialTheme.colorScheme.surface,
                                windowInsets = WindowInsets.navigationBars,
                            ) {
                                topNavItems.forEach { item ->
                                    val selected = currentRoute == item.route
                                    NavigationBarItem(
                                        selected = selected,
                                        onClick = { navigateTopLevel(item.route) },
                                        icon = {
                                            Icon(
                                                imageVector = if (selected) item.selectedIcon else item.unselectedIcon,
                                                contentDescription = item.label,
                                            )
                                        },
                                        label = { Text(item.label) },
                                        modifier = Modifier.testTag("nav_${item.route}"),
                                    )
                                }
                            }
                        }
                    },
                ) { innerPadding ->
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                    ) {
                        // Return-to-active-call banner
                        AnimatedVisibility(visible = activeCall.isActive && currentRoute != SoftphoneRoutes.IN_CALL) {
                            Surface(
                                onClick = {
                                    navController.navigate(SoftphoneRoutes.IN_CALL) { launchSingleTop = true }
                                },
                                color = ext.callActive.copy(alpha = 0.18f),
                                border = BorderStroke(1.dp, ext.callActive.copy(alpha = 0.55f)),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 6.dp)
                                    .testTag("active_call_banner"),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    StatusIndicatorDot(color = ext.callActive, pulsing = true)
                                    Icon(
                                        imageVector = Icons.Default.PhoneInTalk,
                                        contentDescription = null,
                                        tint = ext.callActive,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Text(
                                        text = "Active Call • ${activeCall.remoteName ?: activeCall.remoteNumber} — Tap to return",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onBackground,
                                    )
                                }
                            }
                        }

                        NavHost(
                            navController = navController,
                            startDestination = SoftphoneRoutes.DIALER,
                            modifier = Modifier.weight(1f),
                        ) {
                            composable(SoftphoneRoutes.DIALER) {
                                DialerScreen(
                                    viewModel = dialerViewModel,
                                    onShowSnackbar = showSnackbar,
                                    onNavigateToSipConfig = {
                                        navController.navigate(SoftphoneRoutes.SIP_CONFIG)
                                    },
                                    onOpenInCallScreen = {
                                        navController.navigate(SoftphoneRoutes.IN_CALL) { launchSingleTop = true }
                                    },
                                )
                            }

                            composable(SoftphoneRoutes.RECENTS) {
                                RecentsScreen(
                                    viewModel = recentsViewModel,
                                    onRedialRecord = { record ->
                                        dialerViewModel.initiateCallbackForRecord(record)
                                    },
                                    onShowSnackbar = showSnackbar,
                                )
                            }

                            composable(SoftphoneRoutes.CONTACTS) {
                                ContactsScreen(
                                    viewModel = contactsViewModel,
                                    onCallContact = { contact ->
                                        dialerViewModel.initiateCallForContact(contact)
                                    },
                                    onOpenContactDetail = { contactId ->
                                        navController.navigate(SoftphoneRoutes.contactDetail(contactId))
                                    },
                                    onShowSnackbar = showSnackbar,
                                )
                            }

                            composable(
                                route = SoftphoneRoutes.CONTACT_DETAIL,
                                arguments = listOf(navArgument("contactId") { type = NavType.LongType }),
                            ) { entry ->
                                val contactId = entry.arguments?.getLong("contactId") ?: -1L
                                ContactDetailScreen(
                                    contactId = contactId,
                                    viewModel = contactsViewModel,
                                    onNavigateBack = { navController.popBackStack() },
                                    onCallContact = { contact ->
                                        dialerViewModel.initiateCallForContact(contact)
                                    },
                                    onCallAddress = { destination, contact ->
                                        dialerViewModel.initiateCall(destination, contact)
                                    },
                                )
                            }

                            composable(SoftphoneRoutes.SETTINGS) {
                                SettingsScreen(
                                    viewModel = settingsViewModel,
                                    onOpenSipConfig = { navController.navigate(SoftphoneRoutes.SIP_CONFIG) },
                                    onOpenDiagnostics = { navController.navigate(SoftphoneRoutes.DIAGNOSTICS) },
                                    onOpenAuditReport = { navController.navigate(SoftphoneRoutes.AUDIT_REPORT) },
                                    onOpenCommercial = { navController.navigate(SoftphoneRoutes.COMMERCIAL) },
                                    onOpenPremiumSubscription = { navController.navigate(SoftphoneRoutes.PREMIUM_SUBSCRIPTION) },
                                    onOpenHiddenAdminPanel = { navController.navigate(SoftphoneRoutes.ADMIN_PANEL) },
                                    onShowSnackbar = showSnackbar,
                                )
                            }

                            composable(SoftphoneRoutes.SIP_CONFIG) {
                                SipConfigScreen(
                                    viewModel = settingsViewModel,
                                    onNavigateBack = { navController.popBackStack() },
                                )
                            }

                            composable(SoftphoneRoutes.DIAGNOSTICS) {
                                DiagnosticsScreen(
                                    viewModel = settingsViewModel,
                                    onNavigateBack = { navController.popBackStack() },
                                )
                            }

                            composable(SoftphoneRoutes.AUDIT_REPORT) {
                                AuditReportScreen(
                                    onNavigateBack = { navController.popBackStack() },
                                )
                            }

                            composable(SoftphoneRoutes.COMMERCIAL) {
                                CommercialScreen(
                                    viewModel = settingsViewModel,
                                    onNavigateBack = { navController.popBackStack() },
                                    onShowSnackbar = showSnackbar,
                                )
                            }

                            composable(SoftphoneRoutes.PREMIUM_SUBSCRIPTION) {
                                PremiumSubscriptionScreen(
                                    viewModel = subscriptionViewModel,
                                    onNavigateBack = { navController.popBackStack() },
                                    onShowSnackbar = showSnackbar,
                                )
                            }

                            composable(SoftphoneRoutes.ADMIN_PANEL) {
                                PrivateAdminPanelScreen(
                                    viewModel = subscriptionViewModel,
                                    onNavigateBack = { navController.popBackStack() },
                                    onShowSnackbar = showSnackbar,
                                )
                            }

                            composable(SoftphoneRoutes.IN_CALL) {
                                InCallScreen(
                                    viewModel = inCallViewModel,
                                    onClose = { navController.popBackStack() },
                                    onOpenPremiumUpgrade = {
                                        navController.navigate(SoftphoneRoutes.PREMIUM_SUBSCRIPTION) {
                                            launchSingleTop = true
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }

        // Shared App-Wide Call Execution Host: handles permissions, multi-number dialog,
        // Smart Call Routing sheet, SIP fallback confirmation, error Snackbars & In-Call navigation
        // from Dialer, Contacts, Contact Details, Favorites, Speed Dial, AND Recents.
        GlobalCallExecutionHost(
            dialerViewModel = dialerViewModel,
            onShowSnackbar = showSnackbar,
            onOpenInCallScreen = {
                navController.navigate(SoftphoneRoutes.IN_CALL) { launchSingleTop = true }
            },
        )

        // Post-Call Quality Summary Dialog after completed SIP calls
        val summary = postCallSummary
        if (summary != null && currentRoute != SoftphoneRoutes.IN_CALL) {
            PostCallQualitySummaryDialog(
                summary = summary,
                onDismiss = inCallViewModel::dismissPostCallSummary,
                onOpenDiagnostics = {
                    inCallViewModel.dismissPostCallSummary()
                    navController.navigate(SoftphoneRoutes.DIAGNOSTICS) { launchSingleTop = true }
                },
            )
        }
    }
}

@Composable
private fun PostCallQualitySummaryDialog(
    summary: PostCallQualitySummary,
    onDismiss: () -> Unit,
    onOpenDiagnostics: () -> Unit,
) {
    val ext = LocalSoftphoneColors.current
    val tierColor = when (summary.tier) {
        CallQualityTier.EXCELLENT -> ext.callActive
        CallQualityTier.GOOD -> ext.sipAccent
        CallQualityTier.FAIR -> ext.callHold
        CallQualityTier.POOR -> ext.callEnd
        CallQualityTier.UNAVAILABLE -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Default.NetworkCheck,
                contentDescription = "Post-call quality summary",
                tint = tierColor,
            )
        },
        title = { Text("Post-Call Quality Summary") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                RouteBadgePill(
                    label = "Quality: ${summary.tier.label}",
                    accentColor = tierColor,
                    selected = true,
                )
                Text(
                    text = "${summary.remoteDisplay} • ${summary.routeLabel}",
                    style = MaterialTheme.typography.titleSmall,
                )
                HorizontalDivider(color = ext.cardBorder)
                SummaryMetricRow("Duration", formatDurationSummary(summary.durationSeconds))
                SummaryMetricRow("Codec", summary.codec ?: "Unavailable")
                SummaryMetricRow("Round-Trip Latency", summary.rttMs?.let { "$it ms" } ?: "Unavailable")
                SummaryMetricRow(
                    "RFC 3550 Jitter",
                    summary.jitterMs?.let { String.format(Locale.US, "%.1f ms", it) } ?: "Unavailable",
                )
                SummaryMetricRow(
                    "Packet Loss",
                    summary.packetLossPercent?.let { String.format(Locale.US, "%.2f%%", it) } ?: "Unavailable",
                )
                SummaryMetricRow("Network", summary.networkType)
                SummaryMetricRow("Signal Strength", summary.signalSummary)
                if (summary.hadNetworkChangeWarning) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Warning,
                            contentDescription = null,
                            tint = ext.callHold,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = "Network transition occurred during this call.",
                            style = MaterialTheme.typography.bodySmall,
                            color = ext.callHold,
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                modifier = Modifier.testTag("post_call_summary_done_button"),
            ) {
                Text("Done")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onOpenDiagnostics,
                modifier = Modifier.testTag("post_call_summary_diagnostics_button"),
            ) {
                Text("Quality History")
            }
        },
    )
}

@Composable
private fun SummaryMetricRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            fontFamily = JetBrainsMonoFamily,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

private fun formatDurationSummary(seconds: Long): String {
    val mins = seconds / 60
    val secs = seconds % 60
    return if (mins > 0) "${mins}m ${secs}s" else "${secs}s"
}

@Composable
private fun AppLockGateScreen(
    biometricEnabled: Boolean,
    onVerifyPin: suspend (String) -> Boolean,
    onUnlocked: () -> Unit,
) {
    val context = LocalContext.current
    var pin by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    val launchBiometric: () -> Unit = {
        BiometricAuthHelper.authenticate(
            context = context,
            title = "Unlock Universal Softphone",
            subtitle = "Use biometrics or fall back to your UniPhone PIN",
            negativeButtonText = "Use PIN",
            onSuccess = onUnlocked,
            onFallbackToPin = { /* Stay on PIN form */ },
            onError = { msg -> errorMsg = msg },
        )
    }

    LaunchedEffect(biometricEnabled) {
        if (biometricEnabled) {
            launchBiometric()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(
                imageVector = Icons.Default.Lock,
                contentDescription = "App locked",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(48.dp),
            )
            Text(
                text = "Universal Softphone (UniPhone)",
                style = MaterialTheme.typography.headlineMedium,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = if (biometricEnabled) {
                    "One App. Every Call. • Unlock with Biometrics or PIN fallback"
                } else {
                    "One App. Every Call. • Enter your PIN to unlock"
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            if (biometricEnabled) {
                OutlinedButton(
                    onClick = launchBiometric,
                    modifier = Modifier.testTag("app_lock_biometric_button"),
                ) {
                    Icon(Icons.Default.Fingerprint, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Unlock with Biometrics")
                }
            }
            OutlinedTextField(
                value = pin,
                onValueChange = {
                    if (it.length <= 8 && it.all(Char::isDigit)) {
                        pin = it
                        errorMsg = null
                    }
                },
                label = { Text("PIN Fallback") },
                visualTransformation = PasswordVisualTransformation(),
                isError = errorMsg != null,
                supportingText = errorMsg?.let { msg -> { Text(msg) } },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.testTag("app_lock_pin_input"),
            )
            Button(
                onClick = {
                    scope.launch {
                        if (onVerifyPin(pin)) {
                            onUnlocked()
                        } else {
                            errorMsg = "Incorrect PIN. Try again."
                            pin = ""
                        }
                    }
                },
                enabled = pin.length >= 4,
                modifier = Modifier.testTag("app_lock_unlock_button"),
            ) {
                Text("Unlock with PIN")
            }
        }
    }
}
