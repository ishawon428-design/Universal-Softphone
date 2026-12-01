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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.WorkspacePremium
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PremiumSubscriptionScreen(
    viewModel: SubscriptionViewModel,
    onNavigateBack: () -> Unit,
    onShowSnackbar: (String) -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val ext = LocalSoftphoneColors.current

    var selectedPlanForPayment by remember { mutableStateOf<SubscriptionPlanDto?>(null) }
    var activationCodeInput by remember { mutableStateOf("") }
    var customerNameInput by remember { mutableStateOf("") }
    var customerPhoneInput by remember { mutableStateOf("") }
    var serverUrlInput by remember(state.backendBaseUrl) { mutableStateOf(state.backendBaseUrl) }
    var showServerConfig by remember(state.backendBaseUrl) { mutableStateOf(state.backendBaseUrl.isBlank()) }

    BackHandler(onBack = onNavigateBack)

    LaunchedEffect(Unit) {
        viewModel.messages.collect { onShowSnackbar(it) }
    }

    val isPremium = state.entitlement.isPremiumActive()
    val statusAccent = if (isPremium) ext.callActive else MaterialTheme.colorScheme.primary

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Premium Subscription") },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack, modifier = Modifier.testTag("premium_back_button")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(
                        onClick = { viewModel.refreshCatalogAndSubscription(silent = false) },
                        enabled = !state.isLoading,
                        modifier = Modifier.testTag("premium_refresh_button"),
                    ) {
                        if (state.isLoading) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Default.Refresh, contentDescription = "Sync subscription status")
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
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 680.dp)
                    .padding(horizontal = 16.dp),
                contentPadding = PaddingValues(top = 8.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // 1. Current Subscription Status Hero Card
                item {
                    SoftphoneSurfaceCard(
                        borderColor = statusAccent.copy(alpha = 0.5f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("premium_status_card"),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(
                                    imageVector = if (isPremium) Icons.Default.Verified else Icons.Default.WorkspacePremium,
                                    contentDescription = null,
                                    tint = statusAccent,
                                    modifier = Modifier.size(30.dp),
                                )
                                Column {
                                    Text(
                                        text = if (isPremium) {
                                            state.serverSubscription?.planName ?: state.entitlement.planType.label
                                        } else {
                                            "Free Edition"
                                        },
                                        style = MaterialTheme.typography.titleLarge,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = state.entitlement.effectiveStatus().label,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = statusAccent,
                                    )
                                }
                            }
                            RouteBadgePill(
                                label = if (isPremium) "ACTIVE" else "FREE",
                                accentColor = statusAccent,
                                selected = isPremium,
                            )
                        }

                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "Essential SIM/eSIM and primary SIP calling are always Free. Upgrade to Premium for unlimited SIP profiles, enterprise analytics, and branding.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )

                        state.entitlement.expiresAtMillis?.let { exp ->
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "Valid Until: ${formatSubDate(exp)}",
                                style = MaterialTheme.typography.labelMedium,
                                fontFamily = JetBrainsMonoFamily,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                        if (isPremium && state.entitlement.expiresAtMillis == null && state.entitlement.planType == PlanType.ONE_TIME_LICENSE) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "Validity: Lifetime (One-Time License)",
                                style = MaterialTheme.typography.labelMedium,
                                fontFamily = JetBrainsMonoFamily,
                                color = ext.callActive,
                            )
                        }
                        state.entitlement.maskedLicenseKey?.let { masked ->
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "Activation Key: $masked",
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = JetBrainsMonoFamily,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                // Status / Error Feedback Banners
                state.statusBanner?.let { msg ->
                    item {
                        SoftphoneSurfaceCard(
                            borderColor = ext.callActive.copy(alpha = 0.55f),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(Icons.Default.CheckCircle, contentDescription = null, tint = ext.callActive)
                                Text(msg, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }

                state.errorBanner?.let { err ->
                    item {
                        SoftphoneSurfaceCard(
                            borderColor = ext.callEnd.copy(alpha = 0.55f),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(Icons.Default.Warning, contentDescription = null, tint = ext.callEnd)
                                Text(err, style = MaterialTheme.typography.bodySmall, color = ext.callEnd)
                            }
                        }
                    }
                }

                // 2. Subscription Plans (BDT Pricing)
                item {
                    SectionHeader(
                        title = "Choose a Premium Plan",
                        subtitle = if (state.plansSyncedFromServer) {
                            "Live pricing synced from server • Pay via manual bKash"
                        } else {
                            "Standard BDT pricing • Pay via manual bKash Send Money"
                        },
                        icon = Icons.Default.WorkspacePremium,
                    )
                }

                items(state.plans, key = { it.id }) { plan ->
                    val accent = if (plan.isLifetime) ext.sim2Accent else MaterialTheme.colorScheme.primary
                    SoftphoneSurfaceCard(
                        onClick = { selectedPlanForPayment = plan },
                        borderColor = if (plan.badge.isNotBlank()) accent.copy(alpha = 0.5f) else ext.cardBorder,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("plan_card_${plan.id}"),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        text = plan.name,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    if (plan.badge.isNotBlank()) {
                                        RouteBadgePill(label = plan.badge, accentColor = accent)
                                    }
                                }
                                Text(
                                    text = "Duration: ${plan.durationLabel}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text(
                                    text = plan.formattedPrice,
                                    style = MaterialTheme.typography.headlineSmall,
                                    fontFamily = JetBrainsMonoFamily,
                                    color = accent,
                                )
                                Text(
                                    text = "BDT",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        FilledTonalButton(
                            onClick = { selectedPlanForPayment = plan },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("select_plan_${plan.id}"),
                        ) {
                            Icon(Icons.Default.AccountBalanceWallet, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Pay ${plan.formattedPrice} via bKash")
                        }
                    }
                }

                // 3. Activation Code Redemption Card
                item {
                    SoftphoneSurfaceCard(
                        borderColor = ext.sipAccent.copy(alpha = 0.45f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("redeem_code_card"),
                    ) {
                        SectionHeader(
                            title = "Already Have an Activation Code?",
                            subtitle = "Enter the one-time code issued by the administrator after bKash verification",
                            icon = Icons.Default.Key,
                        )
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(
                            value = activationCodeInput,
                            onValueChange = { activationCodeInput = it.uppercase() },
                            label = { Text("Activation Code") },
                            placeholder = { Text("UNIPHONE-XXXX-XXXX-XXXX") },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("activation_code_input"),
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = customerNameInput,
                                onValueChange = { customerNameInput = it },
                                label = { Text("Your Name (Optional)") },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedTextField(
                                value = customerPhoneInput,
                                onValueChange = { customerPhoneInput = it },
                                label = { Text("Phone (Optional)") },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.weight(1f),
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        Button(
                            onClick = {
                                viewModel.redeemActivationCode(
                                    rawCode = activationCodeInput,
                                    customerName = customerNameInput,
                                    customerPhone = customerPhoneInput,
                                    onSuccess = { activationCodeInput = "" },
                                )
                            },
                            enabled = !state.isLoading && activationCodeInput.trim().length >= 8,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("redeem_activation_button"),
                        ) {
                            Icon(Icons.Default.Verified, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Verify & Activate Premium")
                        }
                    }
                }

                // 4. Recent Submitted bKash Orders & Status
                if (state.submittedOrders.isNotEmpty()) {
                    item {
                        SectionHeader(
                            title = "Your Submitted bKash Orders",
                            subtitle = "Tap Refresh in the top bar to check admin approval status",
                            icon = Icons.Default.AccountBalanceWallet,
                        )
                    }
                    items(state.submittedOrders, key = { it.orderId }) { order ->
                        val orderAccent = when (order.status.uppercase()) {
                            "APPROVED" -> ext.callActive
                            "REJECTED" -> ext.callEnd
                            else -> ext.callHold
                        }
                        SoftphoneSurfaceCard(
                            borderColor = orderAccent.copy(alpha = 0.45f),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = order.orderId,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontFamily = JetBrainsMonoFamily,
                                )
                                RouteBadgePill(label = order.status, accentColor = orderAccent)
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "${order.planName} • ৳${order.amountBdt} • TrxID: ${order.bkashTrxId}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (order.adminNote.isNotBlank()) {
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = "Admin Note: ${order.adminNote}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = orderAccent,
                                )
                            }
                        }
                    }
                }

                // 5. Subscription Backend HTTPS Server Configuration
                item {
                    SoftphoneSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            SectionHeader(
                                title = "Verification Server (HTTPS)",
                                subtitle = if (state.backendBaseUrl.isBlank()) {
                                    "Not configured — required for order submission & activation"
                                } else {
                                    state.backendBaseUrl
                                },
                                icon = Icons.Default.CloudSync,
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedButton(
                                onClick = { showServerConfig = !showServerConfig },
                                modifier = Modifier.testTag("toggle_server_config_button"),
                            ) {
                                Text(if (showServerConfig) "Hide" else "Configure")
                            }
                        }
                        if (showServerConfig) {
                            Spacer(Modifier.height(10.dp))
                            OutlinedTextField(
                                value = serverUrlInput,
                                onValueChange = { serverUrlInput = it },
                                label = { Text("Backend Base URL (https://...)") },
                                placeholder = { Text("https://api.yourdomain.com") },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("backend_url_input"),
                            )
                            Spacer(Modifier.height(8.dp))
                            Button(
                                onClick = { viewModel.saveBackendBaseUrl(serverUrlInput) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("save_backend_url_button"),
                            ) {
                                Text("Save & Sync Backend")
                            }
                        }
                    }
                }
            }
        }
    }

    // Manual bKash Payment Sheet
    selectedPlanForPayment?.let { plan ->
        BkashManualPaymentSheet(
            plan = plan,
            paymentConfig = state.paymentConfig,
            deviceId = state.deviceId,
            isLoading = state.isLoading,
            onDismiss = { selectedPlanForPayment = null },
            onCopyNumber = { num ->
                copyToClipboard(context, "bKash Number", num)
                onShowSnackbar("bKash number $num copied to clipboard.")
            },
            onSubmitOrder = { orderId, trxId, senderNum, custName, custPhone ->
                viewModel.submitBkashPaymentRequest(
                    orderId = orderId,
                    plan = plan,
                    bkashTrxId = trxId,
                    senderBkashNumber = senderNum,
                    customerName = custName,
                    customerPhone = custPhone,
                )
            },
            onSendWhatsAppProof = { orderId, trxId, senderNum, custName, custPhone ->
                val message = WhatsAppPaymentHelper.buildPaymentProofMessage(
                    orderId = orderId,
                    planName = plan.name,
                    amountBdt = plan.priceBdt,
                    bkashTrxId = trxId,
                    senderBkashNumber = senderNum,
                    customerName = custName,
                    customerPhone = custPhone,
                    deviceId = state.deviceId,
                )
                val opened = WhatsAppPaymentHelper.openWhatsAppProof(
                    context = context,
                    whatsappIntlNumber = state.paymentConfig.whatsappIntlNumber,
                    message = message,
                )
                if (!opened) {
                    copyToClipboard(context, "WhatsApp Payment Proof", message)
                    onShowSnackbar("WhatsApp not found. Payment proof message copied to clipboard — send to ${state.paymentConfig.paymentNumber}.")
                }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BkashManualPaymentSheet(
    plan: SubscriptionPlanDto,
    paymentConfig: BkashPaymentConfig,
    deviceId: String,
    isLoading: Boolean,
    onDismiss: () -> Unit,
    onCopyNumber: (String) -> Unit,
    onSubmitOrder: (orderId: String, trxId: String, senderNumber: String, customerName: String, customerPhone: String) -> Unit,
    onSendWhatsAppProof: (orderId: String, trxId: String, senderNumber: String, customerName: String, customerPhone: String) -> Unit,
) {
    val ext = LocalSoftphoneColors.current
    val orderId = remember(plan.id) { DefaultSubscriptionCatalog.generateLocalOrderId() }
    var bkashTrxId by remember { mutableStateOf("") }
    var senderNumber by remember { mutableStateOf("") }
    var customerName by remember { mutableStateOf("") }
    var customerPhone by remember { mutableStateOf("") }
    var orderSubmitted by remember { mutableStateOf(false) }

    val canSubmit = bkashTrxId.trim().length >= 4 && senderNumber.filter(Char::isDigit).length >= 10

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
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Manual bKash Payment", style = MaterialTheme.typography.titleLarge)
            Text(
                text = "${plan.name} • ${plan.formattedPrice} (${plan.durationLabel})",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
            )

            // Step 1: Payment Instructions Card
            SoftphoneSurfaceCard(
                borderColor = ext.sim2Accent.copy(alpha = 0.55f),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Step 1 — Send Money via bKash", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text(
                            text = "${paymentConfig.method} (${paymentConfig.paymentType})",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = paymentConfig.paymentNumber,
                            style = MaterialTheme.typography.headlineSmall,
                            fontFamily = JetBrainsMonoFamily,
                            color = ext.sim2Accent,
                            modifier = Modifier.testTag("bkash_payment_number"),
                        )
                    }
                    FilledTonalButton(
                        onClick = { onCopyNumber(paymentConfig.paymentNumber) },
                        modifier = Modifier.testTag("copy_bkash_number_button"),
                    ) {
                        Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Copy")
                    }
                }
                HorizontalDivider(color = ext.cardBorder, modifier = Modifier.padding(vertical = 8.dp))
                Text(
                    text = "Order ID: $orderId\nAmount to Send: ${plan.formattedPrice} (BDT)\nNote: Submitting payment creates a PENDING order. Premium activates ONLY after manual admin verification and code redemption.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // Step 2: Transaction Details
            Text("Step 2 — Enter bKash Transaction Details", style = MaterialTheme.typography.titleSmall)
            OutlinedTextField(
                value = bkashTrxId,
                onValueChange = { bkashTrxId = it.uppercase() },
                label = { Text("bKash Transaction ID (TrxID) *") },
                placeholder = { Text("e.g. BK9X8A7C21") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("bkash_trx_input"),
            )
            OutlinedTextField(
                value = senderNumber,
                onValueChange = { senderNumber = it },
                label = { Text("Your Sender bKash Number *") },
                placeholder = { Text("01XXXXXXXXX") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("bkash_sender_input"),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = customerName,
                    onValueChange = { customerName = it },
                    label = { Text("Your Name") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = customerPhone,
                    onValueChange = { customerPhone = it },
                    label = { Text("Contact Phone") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(1f),
                )
            }

            Button(
                onClick = {
                    orderSubmitted = true
                    onSubmitOrder(orderId, bkashTrxId, senderNumber, customerName, customerPhone)
                },
                enabled = canSubmit && !isLoading,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("submit_bkash_order_button"),
            ) {
                Text(if (orderSubmitted) "Re-Submit Payment Request (Pending)" else "Submit Payment Request (Pending)")
            }

            // Step 3: Send Proof on WhatsApp
            OutlinedButton(
                onClick = {
                    onSendWhatsAppProof(orderId, bkashTrxId, senderNumber, customerName, customerPhone)
                },
                enabled = canSubmit,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("send_whatsapp_proof_button"),
            ) {
                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Send Payment Proof on WhatsApp")
            }

            Text(
                text = "Step 3: After the admin verifies your bKash transaction, you will receive a one-time Activation Code to enter on the Premium screen.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(18.dp))
        }
    }
}

private fun copyToClipboard(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
}

private fun formatSubDate(millis: Long): String {
    return SimpleDateFormat("MMM d, yyyy HH:mm", Locale.getDefault()).format(Date(millis))
}
