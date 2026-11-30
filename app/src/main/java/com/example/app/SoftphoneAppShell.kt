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
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PhoneInTalk
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Contacts
import androidx.compose.material.icons.outlined.Dialpad
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.contacts.ContactsScreen
import com.example.contacts.ContactsViewModel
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
import com.example.ui.theme.LocalSoftphoneColors
import com.example.ui.theme.UniversalSoftphoneTheme
import kotlinx.coroutines.launch

object SoftphoneRoutes {
    const val DIALER = "dialer"
    const val RECENTS = "recents"
    const val CONTACTS = "contacts"
    const val SETTINGS = "settings"
    const val SIP_CONFIG = "sip_config"
    const val DIAGNOSTICS = "diagnostics"
    const val AUDIT_REPORT = "audit_report"
    const val IN_CALL = "in_call"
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
) {
    val settingsState by settingsViewModel.uiState.collectAsStateWithLifecycle()
    val activeCall by inCallViewModel.activeCall.collectAsStateWithLifecycle()
    val prefs = settingsState.preferences

    var unlockedThisSession by rememberSaveable { mutableStateOf(false) }
    val showAppLock = prefs.appLockEnabled && prefs.hasAppLockPin && !unlockedThisSession

    UniversalSoftphoneTheme(themeMode = prefs.themeMode) {
        if (showAppLock) {
            AppLockGateScreen(
                onVerifyPin = { settingsViewModel.verifyPin(it) },
                onUnlocked = { unlockedThisSession = true },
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
                                    onRedial = { number ->
                                        dialerViewModel.setInput(number)
                                        dialerViewModel.initiateCall(number)
                                    },
                                    onShowSnackbar = showSnackbar,
                                )
                            }

                            composable(SoftphoneRoutes.CONTACTS) {
                                ContactsScreen(
                                    viewModel = contactsViewModel,
                                    onCallContact = { contact ->
                                        val dest = contact.phoneNumber.ifBlank { contact.sipUri }
                                        if (dest.isNotBlank()) {
                                            dialerViewModel.initiateCall(dest, contact)
                                        }
                                    },
                                    onShowSnackbar = showSnackbar,
                                )
                            }

                            composable(SoftphoneRoutes.SETTINGS) {
                                SettingsScreen(
                                    viewModel = settingsViewModel,
                                    onOpenSipConfig = { navController.navigate(SoftphoneRoutes.SIP_CONFIG) },
                                    onOpenDiagnostics = { navController.navigate(SoftphoneRoutes.DIAGNOSTICS) },
                                    onOpenAuditReport = { navController.navigate(SoftphoneRoutes.AUDIT_REPORT) },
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

                            composable(SoftphoneRoutes.IN_CALL) {
                                InCallScreen(
                                    viewModel = inCallViewModel,
                                    onClose = { navController.popBackStack() },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AppLockGateScreen(
    onVerifyPin: suspend (String) -> Boolean,
    onUnlocked: () -> Unit,
) {
    var pin by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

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
            Text("Universal Softphone (UniPhone)", style = MaterialTheme.typography.headlineMedium)
            Text(
                text = "One App. Every Call. • Enter your PIN to unlock",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedTextField(
                value = pin,
                onValueChange = {
                    if (it.length <= 8 && it.all(Char::isDigit)) {
                        pin = it
                        errorMsg = null
                    }
                },
                label = { Text("PIN") },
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
                Text("Unlock")
            }
        }
    }
}
