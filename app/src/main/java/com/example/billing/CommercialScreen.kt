package com.example.billing

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Business
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.core.model.AccentPalette
import com.example.core.ui.RouteBadgePill
import com.example.core.ui.SectionHeader
import com.example.core.ui.SoftphoneSurfaceCard
import com.example.settings.SettingsViewModel
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalSoftphoneColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CommercialScreen(
    viewModel: SettingsViewModel,
    onNavigateBack: () -> Unit,
    onShowSnackbar: (String) -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val entitlement = state.entitlement
    val effectiveStatus = entitlement.effectiveStatus()
    val ext = LocalSoftphoneColors.current

    var selectedChannel by remember(entitlement.distributionChannel) {
        mutableStateOf(entitlement.distributionChannel)
    }
    var licenseKeyInput by remember { mutableStateOf("") }
    var endpointInput by remember(entitlement.verificationEndpoint) {
        mutableStateOf(entitlement.verificationEndpoint)
    }

    var orgName by remember(entitlement.businessProfile.organizationName) {
        mutableStateOf(entitlement.businessProfile.organizationName)
    }
    var accountEmail by remember(entitlement.businessProfile.accountEmail) {
        mutableStateOf(entitlement.businessProfile.accountEmail)
    }
    var adminName by remember(entitlement.businessProfile.adminContactName) {
        mutableStateOf(entitlement.businessProfile.adminContactName)
    }
    var seatCountText by remember(entitlement.businessProfile.seatCount) {
        mutableStateOf(entitlement.businessProfile.seatCount.toString())
    }
    var enforceAppLock by remember(entitlement.businessProfile.enforceAppLockPolicy) {
        mutableStateOf(entitlement.businessProfile.enforceAppLockPolicy)
    }
    var enforceTlsWarn by remember(entitlement.businessProfile.enforceTlsWarningPolicy) {
        mutableStateOf(entitlement.businessProfile.enforceTlsWarningPolicy)
    }
    var defaultMask by remember(entitlement.businessProfile.defaultMaskSensitiveInfo) {
        mutableStateOf(entitlement.businessProfile.defaultMaskSensitiveInfo)
    }

    var brandingEnabled by remember(entitlement.brandingConfig.enabled) {
        mutableStateOf(entitlement.brandingConfig.enabled)
    }
    var companyTitle by remember(entitlement.brandingConfig.companyDisplayTitle) {
        mutableStateOf(entitlement.brandingConfig.companyDisplayTitle)
    }
    var customTagline by remember(entitlement.brandingConfig.customTagline) {
        mutableStateOf(entitlement.brandingConfig.customTagline)
    }
    var brandAccent by remember(entitlement.brandingConfig.brandAccent) {
        mutableStateOf(entitlement.brandingConfig.brandAccent)
    }

    BackHandler(onBack = onNavigateBack)

    LaunchedEffect(Unit) {
        viewModel.messages.collect { onShowSnackbar(it) }
    }

    val statusColor = when (effectiveStatus) {
        SubscriptionStatus.ACTIVE -> ext.callActive
        SubscriptionStatus.GRACE_PERIOD -> ext.callHold
        SubscriptionStatus.EXPIRED, SubscriptionStatus.VERIFICATION_ERROR -> ext.callEnd
        SubscriptionStatus.FREE_TIER -> MaterialTheme.colorScheme.primary
        SubscriptionStatus.UNVERIFIED -> ext.sipAccent
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Plans, Licensing & Business", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.cd_back))
                    }
                },
            )
        }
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
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                // 1. Current Subscription & License Status Banner
                item {
                    SoftphoneSurfaceCard(
                        borderColor = statusColor.copy(alpha = 0.55f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("commercial_status_card"),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = entitlement.edition.label,
                                    style = MaterialTheme.typography.titleLarge,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = entitlement.planType.label,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            RouteBadgePill(
                                label = effectiveStatus.label,
                                accentColor = statusColor,
                                selected = true,
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = "Essential SIM/eSIM, SIP calling, and emergency dialing are ALWAYS free and active calls are never interrupted by billing or license checks.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (!entitlement.maskedLicenseKey.isNullOrBlank()) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "License Key: ${entitlement.maskedLicenseKey}",
                                fontFamily = JetBrainsMonoFamily,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        entitlement.expiresAtMillis?.let { exp ->
                            val fmt = SimpleDateFormat("MMM d, yyyy", Locale.getDefault()).format(Date(exp))
                            Text(
                                text = if (effectiveStatus == SubscriptionStatus.EXPIRED) {
                                    "Expired on $fmt (3-day grace window ended)"
                                } else {
                                    "Valid through $fmt"
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = if (effectiveStatus == SubscriptionStatus.EXPIRED) ext.callEnd else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                // Payment Verification Error Banner (Honest, Never Faked)
                if (!entitlement.lastErrorMessage.isNullOrBlank()) {
                    item {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = ext.callHold.copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, ext.callHold.copy(alpha = 0.5f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("billing_error_banner"),
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Warning,
                                    contentDescription = "Verification notice",
                                    tint = ext.callHold,
                                    modifier = Modifier.size(20.dp),
                                )
                                Text(
                                    text = entitlement.lastErrorMessage,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f),
                                )
                                IconButton(
                                    onClick = viewModel::clearBillingError,
                                    modifier = Modifier.size(28.dp),
                                ) {
                                    Icon(Icons.Default.Close, contentDescription = "Dismiss error", modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }
                }

                // 2. Distribution Channel & Plans
                item {
                    SoftphoneSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                        SectionHeader(
                            title = "Commercial Plans & Distribution",
                            subtitle = "Supports Google Play Billing or Direct HTTPS License Server",
                            icon = Icons.Default.Verified,
                        )
                        Spacer(Modifier.height(10.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            DistributionChannel.entries.forEach { channel ->
                                FilterChip(
                                    selected = selectedChannel == channel,
                                    onClick = {
                                        selectedChannel = channel
                                        viewModel.updateVerificationEndpoint(endpointInput, channel)
                                    },
                                    label = { Text(channel.label) },
                                    modifier = Modifier.testTag("channel_${channel.name.lowercase()}"),
                                )
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        listOf(
                            PlanType.MONTHLY_SUBSCRIPTION,
                            PlanType.ANNUAL_SUBSCRIPTION,
                            PlanType.ONE_TIME_LICENSE,
                        ).forEach { plan ->
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                                border = BorderStroke(1.dp, ext.cardBorder),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp),
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                        Text(plan.label, style = MaterialTheme.typography.titleSmall)
                                        Text(
                                            text = "${plan.billingCycleLabel} • Verified server-side before activation",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    OutlinedButton(
                                        onClick = { viewModel.attemptPurchasePlan(plan, selectedChannel) },
                                        enabled = !state.isVerifyingLicense,
                                        modifier = Modifier.testTag("plan_btn_${plan.name.lowercase()}"),
                                    ) {
                                        Text("Select")
                                    }
                                }
                            }
                        }
                    }
                }

                // 3. License Key Activation & Restore Purchases
                item {
                    SoftphoneSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                        SectionHeader(
                            title = "License Activation & Validation",
                            subtitle = "HTTPS server-side verification only • Zero hardcoded credentials",
                            icon = Icons.Default.Key,
                        )
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(
                            value = endpointInput,
                            onValueChange = { endpointInput = it },
                            label = { Text("HTTPS License Verification Endpoint") },
                            placeholder = { Text("https://licensing.yourcompany.com/api/verify") },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("license_endpoint_input"),
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = licenseKeyInput,
                            onValueChange = { licenseKeyInput = it.uppercase() },
                            label = { Text("Commercial License Key") },
                            placeholder = { Text("UNIP-XXXX-XXXX-XXXX") },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("license_key_input"),
                        )
                        Spacer(Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Button(
                                onClick = {
                                    viewModel.activateLicense(
                                        licenseKey = licenseKeyInput,
                                        verificationEndpoint = endpointInput,
                                        accountEmail = accountEmail,
                                    )
                                },
                                enabled = !state.isVerifyingLicense && licenseKeyInput.isNotBlank(),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("activate_license_button"),
                            ) {
                                if (state.isVerifyingLicense) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.onPrimary,
                                    )
                                    Spacer(Modifier.width(8.dp))
                                }
                                Text("Verify & Activate")
                            }
                            OutlinedButton(
                                onClick = { viewModel.restorePurchases(selectedChannel) },
                                enabled = !state.isVerifyingLicense,
                                modifier = Modifier.testTag("restore_purchases_button"),
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Restore")
                            }
                        }
                        if (entitlement.edition != EditionTier.FREE) {
                            Spacer(Modifier.height(6.dp))
                            TextButton(
                                onClick = viewModel::resetToFreeEdition,
                                modifier = Modifier.align(Alignment.End),
                            ) {
                                Text("Deactivate & Switch to Free Edition")
                            }
                        }
                    }
                }

                // 4. Feature Access Matrix
                item {
                    SoftphoneSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                        SectionHeader(
                            title = "Feature Access Matrix",
                            subtitle = "Transparent Free vs Premium capabilities",
                            icon = Icons.Default.CheckCircle,
                        )
                        Spacer(Modifier.height(8.dp))
                        PremiumFeature.entries.forEach { feature ->
                            val unlocked = entitlement.hasFeatureAccess(feature)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                    Text(feature.label, style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        text = feature.description,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                RouteBadgePill(
                                    label = if (feature == PremiumFeature.ESSENTIAL_CALLING) {
                                        "Always Free"
                                    } else if (unlocked) {
                                        "Active"
                                    } else {
                                        "Premium"
                                    },
                                    accentColor = if (unlocked) ext.callActive else MaterialTheme.colorScheme.onSurfaceVariant,
                                    selected = unlocked,
                                    icon = if (unlocked) Icons.Default.CheckCircle else Icons.Default.Lock,
                                )
                            }
                            HorizontalDivider(color = ext.cardBorder)
                        }
                    }
                }

                // 5. Business Customer Profile & Admin Management
                item {
                    SoftphoneSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                        SectionHeader(
                            title = "Business Profile & Admin Policies",
                            subtitle = "Organization metadata and local compliance defaults",
                            icon = Icons.Default.AdminPanelSettings,
                        )
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(
                            value = orgName,
                            onValueChange = { orgName = it },
                            label = { Text("Organization / Company Name") },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = accountEmail,
                            onValueChange = { accountEmail = it },
                            label = { Text("Account / Billing Email") },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = adminName,
                                onValueChange = { adminName = it },
                                label = { Text("Admin Contact") },
                                singleLine = true,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(1.4f),
                            )
                            OutlinedTextField(
                                value = seatCountText,
                                onValueChange = { if (it.all(Char::isDigit) && it.length <= 5) seatCountText = it },
                                label = { Text("Seats") },
                                singleLine = true,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(0.6f),
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        AdminPolicyToggle("Enforce App Lock Policy", "Recommend PIN/Biometric lock for company devices", enforceAppLock) {
                            enforceAppLock = it
                        }
                        AdminPolicyToggle("Enforce SIP TLS Security Warning", "Flag non-TLS SIP accounts in settings", enforceTlsWarn) {
                            enforceTlsWarn = it
                        }
                        AdminPolicyToggle("Mask Sensitive Info by Default", "Mask SIP URIs, phone numbers & IP addresses", defaultMask) {
                            defaultMask = it
                        }
                        Spacer(Modifier.height(8.dp))
                        Button(
                            onClick = {
                                viewModel.updateBusinessProfile(
                                    BusinessCustomerProfile(
                                        organizationName = orgName.trim(),
                                        accountEmail = accountEmail.trim(),
                                        adminContactName = adminName.trim(),
                                        seatCount = seatCountText.toIntOrNull()?.coerceIn(1, 10000) ?: 1,
                                        enforceAppLockPolicy = enforceAppLock,
                                        enforceTlsWarningPolicy = enforceTlsWarn,
                                        defaultMaskSensitiveInfo = defaultMask,
                                    )
                                )
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("save_business_profile_button"),
                        ) {
                            Icon(Icons.Default.Business, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Save Business Profile & Policies")
                        }
                    }
                }

                // 6. Company Branding Configuration
                item {
                    SoftphoneSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                        SectionHeader(
                            title = "Company Branding Configuration",
                            subtitle = "Applies custom header title & accent when Premium/Business is active",
                            icon = Icons.Default.Palette,
                        )
                        Spacer(Modifier.height(10.dp))
                        AdminPolicyToggle(
                            title = "Enable Company Branding",
                            subtitle = if (entitlement.hasFeatureAccess(PremiumFeature.COMPANY_BRANDING)) {
                                "Active on your verified license"
                            } else {
                                "Configuration saves locally; activates automatically once a Premium/Business license is verified"
                            },
                            checked = brandingEnabled,
                            onCheckedChange = { brandingEnabled = it },
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = companyTitle,
                            onValueChange = { companyTitle = it },
                            label = { Text("Company Display Title") },
                            placeholder = { Text("e.g. Acme Telecom Desk") },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = customTagline,
                            onValueChange = { customTagline = it },
                            label = { Text("Custom Company Tagline") },
                            placeholder = { Text("e.g. Enterprise Voice Connected") },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(8.dp))
                        Text("Brand Accent Color", style = MaterialTheme.typography.labelLarge)
                        Spacer(Modifier.height(6.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            AccentPalette.entries.forEach { palette ->
                                FilterChip(
                                    selected = brandAccent == palette,
                                    onClick = { brandAccent = palette },
                                    leadingIcon = {
                                        Box(
                                            modifier = Modifier
                                                .size(12.dp)
                                                .clip(CircleShape)
                                                .background(Color(palette.darkPrimaryHex))
                                        )
                                    },
                                    label = { Text(palette.label) },
                                )
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        OutlinedButton(
                            onClick = {
                                viewModel.updateCompanyBranding(
                                    CompanyBrandingConfig(
                                        enabled = brandingEnabled,
                                        companyDisplayTitle = companyTitle.trim(),
                                        customTagline = customTagline.trim(),
                                        brandAccent = brandAccent,
                                    )
                                )
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Save Branding Configuration")
                        }
                    }
                }

                // 7. Verified Purchase & Activation History
                item {
                    SoftphoneSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                        SectionHeader(
                            title = "Purchase & Activation History (${state.purchaseHistory.size})",
                            subtitle = "Populated only from verified server or store receipts",
                            icon = Icons.Default.ReceiptLong,
                        )
                        Spacer(Modifier.height(8.dp))
                        if (state.purchaseHistory.isEmpty()) {
                            Text(
                                text = "No verified purchases or license activations recorded yet.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            state.purchaseHistory.forEach { item ->
                                val dt = SimpleDateFormat("MMM d, yyyy HH:mm", Locale.getDefault())
                                    .format(Date(item.timestampMillis))
                                Column(modifier = Modifier.padding(vertical = 6.dp)) {
                                    Text(
                                        text = "${item.planType} • ${item.status}",
                                        style = MaterialTheme.typography.titleSmall,
                                    )
                                    Text(
                                        text = "Order: ${item.orderId} • $dt • ${item.channel}",
                                        fontFamily = JetBrainsMonoFamily,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    if (item.detail.isNotBlank()) {
                                        Text(
                                            text = item.detail,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                HorizontalDivider(color = ext.cardBorder)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AdminPolicyToggle(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
