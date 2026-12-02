package com.example.billing

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.WorkspacePremium
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.ui.RouteBadgePill
import com.example.core.ui.SectionHeader
import com.example.core.ui.SoftphoneSurfaceCard
import com.example.firebase.AdminCreditRow
import com.example.firebase.ControlRoomDashboardMetrics
import com.example.firebase.FirebaseRedemptionHistoryDoc
import com.example.firebase.GeneratedCreditItem
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalSoftphoneColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun ControlRoomDashboardTab(
    metrics: ControlRoomDashboardMetrics,
    plans: List<SubscriptionPlanDto>,
    isLoading: Boolean,
    onSavePlans: (List<SubscriptionPlanDto>) -> Unit,
) {
    val ext = LocalSoftphoneColors.current
    val priceInputs = remember(plans) {
        mutableStateMapOf<String, String>().apply {
            plans.forEach { put(it.id, it.priceBdt.toString()) }
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = 12.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            SectionHeader(
                title = "Live Firebase Analytics",
                subtitle = "Real-time Premium users and credit code inventory",
                icon = Icons.Default.WorkspacePremium,
            )
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                MetricTile("Total Users", metrics.totalUsers.toString(), MaterialTheme.colorScheme.primary, Modifier.weight(1f))
                MetricTile("Total Premium", metrics.totalPremiumUsers.toString(), ext.sipAccent, Modifier.weight(1f))
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                MetricTile("Active Premium", metrics.activePremiumUsers.toString(), ext.callActive, Modifier.weight(1f))
                MetricTile("Lifetime Users", metrics.lifetimePremiumUsers.toString(), ext.sim2Accent, Modifier.weight(1f))
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                MetricTile("Generated Codes", metrics.totalGeneratedCodes.toString(), MaterialTheme.colorScheme.secondary, Modifier.weight(1f))
                MetricTile("Used Codes", metrics.usedCodes.toString(), ext.callActive, Modifier.weight(1f))
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                MetricTile("Unused Active", metrics.unusedActiveCodes.toString(), ext.callHold, Modifier.weight(1f))
                MetricTile("Expired / Revoked", metrics.expiredOrRevokedCodes.toString(), ext.callEnd, Modifier.weight(1f))
            }
        }

        item {
            Spacer(Modifier.height(4.dp))
            SoftphoneSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                Text("Dynamic BDT Plan Pricing", style = MaterialTheme.typography.titleMedium)
                Text(
                    text = "Saved prices sync automatically to every customer's Premium screen via Firebase.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
                plans.forEach { plan ->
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
                                text = plan.durationLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        OutlinedTextField(
                            value = priceInputs[plan.id] ?: plan.priceBdt.toString(),
                            onValueChange = { raw ->
                                if (raw.all(Char::isDigit) && raw.length <= 6) {
                                    priceInputs[plan.id] = raw
                                }
                            },
                            label = { Text("BDT ৳") },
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
                            val parsed = priceInputs[p.id]?.toIntOrNull()?.coerceAtLeast(1) ?: p.priceBdt
                            p.copy(priceBdt = parsed)
                        }
                        onSavePlans(updated)
                    },
                    enabled = !isLoading,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("control_room_save_plans_button"),
                ) {
                    Text("Save Pricing to Firebase")
                }
            }
        }
    }
}

@Composable
internal fun ControlRoomCreditsTab(
    plans: List<SubscriptionPlanDto>,
    codes: List<AdminCreditRow>,
    lastGeneratedBatch: List<GeneratedCreditItem>,
    isLoading: Boolean,
    onGenerateCodes: (
        plan: SubscriptionPlanDto,
        quantity: Int,
        validityHours: Int,
        customDurationDays: Int?,
        customLifetime: Boolean?,
        orderId: String,
        customerName: String,
        customerPhone: String,
    ) -> Unit,
    onCopyCode: (String) -> Unit,
    onCopyAllBatch: (List<GeneratedCreditItem>) -> Unit,
    onRevokeCode: (String) -> Unit,
) {
    val ext = LocalSoftphoneColors.current
    var selectedPlanId by remember(plans) { mutableStateOf(plans.firstOrNull()?.id ?: "monthly") }
    var quantity by remember { mutableIntStateOf(1) }
    var validityHours by remember { mutableIntStateOf(168) }
    var useCustomDuration by remember { mutableStateOf(false) }
    var customDaysInput by remember { mutableStateOf("45") }
    var customerName by remember { mutableStateOf("") }
    var customerPhone by remember { mutableStateOf("") }
    var orderId by remember { mutableStateOf("") }
    var codeFilter by remember { mutableStateOf("ALL") }

    val selectedPlan = plans.firstOrNull { it.id == selectedPlanId } ?: DefaultSubscriptionCatalog.plans.first()

    val filteredCodes = remember(codes, codeFilter) {
        when (codeFilter) {
            "ACTIVE" -> codes.filter { it.status == "ACTIVE" }
            "USED" -> codes.filter { it.status == "USED" }
            "INACTIVE" -> codes.filter { it.status == "REVOKED" || it.status == "EXPIRED" }
            else -> codes
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = 12.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Generator Card
        item {
            SoftphoneSurfaceCard(
                borderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.5f),
                modifier = Modifier.fillMaxWidth(),
            ) {
                SectionHeader(
                    title = "Generate Premium Credit Codes",
                    subtitle = "Cryptographically unique one-time codes stored hashed in Firebase",
                    icon = Icons.Default.Key,
                )
                Spacer(Modifier.height(10.dp))

                Text("1. Plan", style = MaterialTheme.typography.labelLarge)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    plans.forEach { plan ->
                        FilterChip(
                            selected = selectedPlanId == plan.id,
                            onClick = { selectedPlanId = plan.id },
                            label = { Text("${plan.durationLabel} (${plan.formattedPrice})") },
                        )
                    }
                }

                Spacer(Modifier.height(8.dp))
                Text("2. Batch Quantity", style = MaterialTheme.typography.labelLarge)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(1, 3, 5, 10, 20).forEach { qty ->
                        FilterChip(
                            selected = quantity == qty,
                            onClick = { quantity = qty },
                            label = { Text(if (qty == 1) "Single (1)" else "$qty Codes") },
                        )
                    }
                }

                Spacer(Modifier.height(8.dp))
                Text("3. Code Redemption Expiry", style = MaterialTheme.typography.labelLarge)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(24 to "24 Hours", 168 to "7 Days", 720 to "30 Days", 0 to "No Expiry").forEach { (hrs, label) ->
                        FilterChip(
                            selected = validityHours == hrs,
                            onClick = { validityHours = hrs },
                            label = { Text(label) },
                        )
                    }
                }

                if (!selectedPlan.isLifetime) {
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("Custom Duration Override (Days)", style = MaterialTheme.typography.bodySmall)
                        Switch(checked = useCustomDuration, onCheckedChange = { useCustomDuration = it })
                    }
                    if (useCustomDuration) {
                        OutlinedTextField(
                            value = customDaysInput,
                            onValueChange = { if (it.all(Char::isDigit) && it.length <= 4) customDaysInput = it },
                            label = { Text("Custom Subscription Days") },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }

                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = customerName,
                        onValueChange = { customerName = it },
                        label = { Text("Customer Note (Optional)") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = orderId,
                        onValueChange = { orderId = it.uppercase() },
                        label = { Text("Order ID (Optional)") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f),
                    )
                }

                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = {
                        val customDays = if (useCustomDuration && !selectedPlan.isLifetime) {
                            customDaysInput.toIntOrNull()?.coerceAtLeast(1)
                        } else {
                            null
                        }
                        onGenerateCodes(
                            selectedPlan,
                            quantity,
                            validityHours,
                            customDays,
                            if (selectedPlan.isLifetime) true else null,
                            orderId,
                            customerName,
                            customerPhone,
                        )
                    },
                    enabled = !isLoading,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("control_room_generate_codes_button"),
                ) {
                    Icon(Icons.Default.Key, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        if (quantity == 1) "Generate 1 Activation Code"
                        else "Generate $quantity Activation Codes"
                    )
                }
            }
        }

        // Just Generated Batch Copy Box
        if (lastGeneratedBatch.isNotEmpty()) {
            item {
                SoftphoneSurfaceCard(
                    borderColor = ext.callActive.copy(alpha = 0.7f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("generated_batch_card"),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Ready to Send (${lastGeneratedBatch.size})",
                                style = MaterialTheme.typography.titleMedium,
                                color = ext.callActive,
                            )
                            Text(
                                text = "${lastGeneratedBatch.first().planName} • Copy and send to customer",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (lastGeneratedBatch.size > 1) {
                            FilledTonalButton(
                                onClick = { onCopyAllBatch(lastGeneratedBatch) },
                                modifier = Modifier.testTag("copy_all_generated_codes_button"),
                            ) {
                                Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Copy All")
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    lastGeneratedBatch.forEach { item ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = item.codePlaintext,
                                style = MaterialTheme.typography.titleSmall,
                                fontFamily = JetBrainsMonoFamily,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(onClick = { onCopyCode(item.codePlaintext) }) {
                                Icon(Icons.Default.ContentCopy, contentDescription = "Copy code")
                            }
                        }
                    }
                }
            }
        }

        // Filter Chips for Code History
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf(
                    "ALL" to "All (${codes.size})",
                    "ACTIVE" to "Unused (${codes.count { it.status == "ACTIVE" }})",
                    "USED" to "Redeemed (${codes.count { it.status == "USED" }})",
                    "INACTIVE" to "Revoked/Expired",
                ).forEach { (key, label) ->
                    FilterChip(
                        selected = codeFilter == key,
                        onClick = { codeFilter = key },
                        label = { Text(label) },
                    )
                }
            }
        }

        if (filteredCodes.isEmpty()) {
            item {
                SoftphoneSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "No activation codes in this category yet.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        items(filteredCodes, key = { it.codeHash }) { row ->
            val accent = when (row.status) {
                "ACTIVE" -> ext.callActive
                "USED" -> MaterialTheme.colorScheme.primary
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
                    Text(
                        text = row.displayCode,
                        style = MaterialTheme.typography.titleSmall,
                        fontFamily = JetBrainsMonoFamily,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    RouteBadgePill(label = row.status, accentColor = accent)
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "${row.planName} • ${if (row.lifetime) "Lifetime" else "${row.durationDays ?: 30} days"}" +
                        if (row.orderId.isNotBlank()) " • Order ${row.orderId}" else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (row.usedByEmail.isNotBlank()) {
                    Text(
                        text = "Redeemed by ${row.usedByEmail} • ${row.redeemedAtMillis?.let(::formatControlRoomDate) ?: ""}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                } else if (row.codeExpiresAtMillis != null) {
                    Text(
                        text = "Code expires: ${formatControlRoomDate(row.codeExpiresAtMillis)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (row.isPlaintextAvailable) {
                        FilledTonalButton(onClick = { onCopyCode(row.displayCode) }) {
                            Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Copy Code")
                        }
                    }
                    if (row.status == "ACTIVE") {
                        OutlinedButton(onClick = { onRevokeCode(row.codeHash) }) {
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
internal fun ControlRoomUsersTab(
    subscriptions: List<ServerSubscriptionDto>,
    redemptions: List<FirebaseRedemptionHistoryDoc>,
    plans: List<SubscriptionPlanDto>,
    onExtendDays: (String, Int) -> Unit,
    onMakeLifetime: (String) -> Unit,
    onRevoke: (String) -> Unit,
    onGenerateReplacement: (ServerSubscriptionDto) -> Unit,
) {
    val ext = LocalSoftphoneColors.current
    var searchQuery by remember { mutableStateOf("") }

    val filtered = remember(subscriptions, searchQuery) {
        val q = searchQuery.trim()
        if (q.isBlank()) subscriptions
        else subscriptions.filter {
            it.customerName.contains(q, ignoreCase = true) ||
                it.customerPhone.contains(q, ignoreCase = true) ||
                it.planName.contains(q, ignoreCase = true) ||
                it.id.contains(q, ignoreCase = true)
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = 12.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                label = { Text("Search users by email, name, phone, or plan") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("control_room_user_search"),
            )
        }

        if (filtered.isEmpty()) {
            item {
                SoftphoneSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                    SectionHeader(
                        title = "No Matching Subscriptions",
                        subtitle = "Activated user subscriptions will appear here automatically.",
                        icon = Icons.Default.People,
                    )
                }
            }
        }

        items(filtered, key = { it.id }) { sub ->
            val accent = when (sub.effectiveStatus) {
                "ACTIVE" -> ext.callActive
                "REVOKED" -> ext.callEnd
                else -> ext.callHold
            }
            val userRedemptions = redemptions.count { it.uid == sub.id }

            SoftphoneSurfaceCard(
                borderColor = accent.copy(alpha = 0.45f),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = sub.customerName.ifBlank { sub.id.take(16) },
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "${sub.planName} • $userRedemptions redemption(s)",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    RouteBadgePill(label = sub.effectiveStatus, accentColor = accent)
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = if (sub.isLifetime) "Validity: Lifetime"
                    else "Expires: ${sub.expiresAtMillis?.let(::formatControlRoomDate) ?: "N/A"}",
                    style = MaterialTheme.typography.labelMedium,
                    fontFamily = JetBrainsMonoFamily,
                )
                sub.activationCodeMasked?.let {
                    Text(
                        text = "Last Code: $it",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = JetBrainsMonoFamily,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                HorizontalDivider(color = ext.cardBorder, modifier = Modifier.padding(vertical = 8.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilledTonalButton(onClick = { onExtendDays(sub.id, 30) }) { Text("+30d") }
                    FilledTonalButton(onClick = { onExtendDays(sub.id, 180) }) { Text("+6m") }
                    FilledTonalButton(onClick = { onMakeLifetime(sub.id) }) { Text("Lifetime") }
                    OutlinedButton(onClick = { onGenerateReplacement(sub) }) { Text("Replacement Code") }
                    if (sub.effectiveStatus != "REVOKED") {
                        Button(
                            onClick = { onRevoke(sub.id) },
                            colors = ButtonDefaults.buttonColors(containerColor = ext.callEnd),
                        ) { Text("Revoke") }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ControlRoomOrdersTab(
    orders: List<PaymentOrderDto>,
    plans: List<SubscriptionPlanDto>,
    onApprove: (PaymentOrderDto) -> Unit,
    onReject: (PaymentOrderDto) -> Unit,
    onGenerateForOrder: (PaymentOrderDto) -> Unit,
) {
    val ext = LocalSoftphoneColors.current
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = 12.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (orders.isEmpty()) {
            item {
                SoftphoneSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "No manual bKash payment requests yet.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        items(orders, key = { it.orderId }) { order ->
            val accent = when (order.status.uppercase()) {
                "APPROVED" -> ext.callActive
                "REJECTED" -> ext.callEnd
                else -> ext.callHold
            }
            SoftphoneSurfaceCard(
                borderColor = accent.copy(alpha = 0.5f),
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
                Text("${order.planName} • ৳${order.amountBdt}", style = MaterialTheme.typography.titleMedium)
                Text(
                    text = "TrxID: ${order.bkashTrxId} • Sender: ${order.senderBkashNumber}\nCustomer: ${order.customerName.ifBlank { "—" }} ${order.customerPhone}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (order.status.equals("PENDING", ignoreCase = true)) {
                        Button(onClick = { onApprove(order) }) {
                            Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Approve")
                        }
                        OutlinedButton(onClick = { onReject(order) }) {
                            Icon(Icons.Default.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Reject")
                        }
                    }
                    FilledTonalButton(onClick = { onGenerateForOrder(order) }) {
                        Icon(Icons.Default.Key, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Issue Code")
                    }
                }
            }
        }
    }
}

@Composable
internal fun ControlRoomAuditLogsTab(logs: List<AuditLogDto>) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = 12.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (logs.isEmpty()) {
            item {
                SoftphoneSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                    Text("No audit logs recorded yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        items(logs, key = { it.id }) { log ->
            SoftphoneSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = log.action,
                        style = MaterialTheme.typography.labelLarge,
                        fontFamily = JetBrainsMonoFamily,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = formatControlRoomDate(log.timestampMillis),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(log.summary, style = MaterialTheme.typography.bodySmall)
                if (log.actor.isNotBlank()) {
                    Text(
                        text = "Actor: ${log.actor}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun MetricTile(
    label: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    SoftphoneSurfaceCard(
        borderColor = accent.copy(alpha = 0.45f),
        modifier = modifier,
    ) {
        Text(
            text = value,
            style = MaterialTheme.typography.headlineMedium,
            fontFamily = JetBrainsMonoFamily,
            color = accent,
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun formatControlRoomDate(millis: Long): String {
    if (millis <= 0L) return "Recent"
    return SimpleDateFormat("MMM d, yyyy HH:mm", Locale.getDefault()).format(Date(millis))
}
