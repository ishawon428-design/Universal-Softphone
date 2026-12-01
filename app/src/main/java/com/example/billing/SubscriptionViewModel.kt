package com.example.billing

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.data.PurchaseHistoryEntity
import com.example.core.security.SecureCredentialStore
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SubscriptionUiState(
    val backendBaseUrl: String = "",
    val deviceId: String = "",
    val plans: List<SubscriptionPlanDto> = DefaultSubscriptionCatalog.plans,
    val plansSyncedFromServer: Boolean = false,
    val paymentConfig: BkashPaymentConfig = BkashPaymentConfig(),
    val entitlement: LicenseEntitlement = LicenseEntitlement(),
    val serverSubscription: ServerSubscriptionDto? = null,
    val purchaseHistory: List<PurchaseHistoryEntity> = emptyList(),
    val submittedOrders: List<PaymentOrderDto> = emptyList(),
    val isLoading: Boolean = false,
    val statusBanner: String? = null,
    val errorBanner: String? = null,
)

data class AdminPanelUiState(
    val isAuthenticated: Boolean = false,
    val sessionExpiresAtMillis: Long = 0L,
    val isLoading: Boolean = false,
    val bootstrapStatus: AdminBootstrapStatus? = null,
    val authError: String? = null,
    val dashboard: AdminDashboardSummary = AdminDashboardSummary(),
    val plans: List<SubscriptionPlanDto> = DefaultSubscriptionCatalog.plans,
    val payments: List<PaymentOrderDto> = emptyList(),
    val codes: List<ActivationCodeDto> = emptyList(),
    val subscriptions: List<ServerSubscriptionDto> = emptyList(),
    val auditLogs: List<AuditLogDto> = emptyList(),
    val lastGeneratedCode: ActivationCodeDto? = null,
)

/**
 * Coordinates the Premium Subscription (bKash manual payment + server-validated activation codes)
 * and the Private Admin Panel.
 *
 * Security design:
 * - Admin bearer session token is held strictly in memory and cleared on logout/expiry.
 * - No hardcoded passwords or offline activation code bypasses.
 * - Submitting a bKash order NEVER unlocks Premium until an admin approves and issues a code.
 */
class SubscriptionViewModel(
    private val billingManager: BillingManager,
    private val credentialStore: SecureCredentialStore,
    private val apiClient: SubscriptionApiClient = SubscriptionApiClient(),
) : ViewModel() {

    private val _deviceId = MutableStateFlow("")
    private val _plans = MutableStateFlow(DefaultSubscriptionCatalog.plans)
    private val _plansSyncedFromServer = MutableStateFlow(false)
    private val _paymentConfig = MutableStateFlow(BkashPaymentConfig())
    private val _serverSub = MutableStateFlow<ServerSubscriptionDto?>(null)
    private val _submittedOrders = MutableStateFlow<List<PaymentOrderDto>>(emptyList())
    private val _isLoading = MutableStateFlow(false)
    private val _statusBanner = MutableStateFlow<String?>(null)
    private val _errorBanner = MutableStateFlow<String?>(null)

    private var adminSessionToken: String? = null
    private val _adminState = MutableStateFlow(AdminPanelUiState())
    val adminState: StateFlow<AdminPanelUiState> = _adminState

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    private val catalogFlow = combine(
        _deviceId,
        _plans,
        _plansSyncedFromServer,
        _paymentConfig,
        _serverSub,
    ) { devId, plans, synced, payCfg, srvSub ->
        CatalogSlice(devId, plans, synced, payCfg, srvSub)
    }

    private val opsFlow = combine(
        _submittedOrders,
        _isLoading,
        _statusBanner,
        _errorBanner,
    ) { orders, loading, status, error ->
        OpsSlice(orders, loading, status, error)
    }

    val uiState: StateFlow<SubscriptionUiState> = combine(
        billingManager.entitlementFlow,
        billingManager.purchaseHistoryFlow,
        catalogFlow,
        opsFlow,
    ) { entitlement, history, catalog, ops ->
        SubscriptionUiState(
            backendBaseUrl = entitlement.verificationEndpoint,
            deviceId = catalog.deviceId,
            plans = catalog.plans,
            plansSyncedFromServer = catalog.plansSyncedFromServer,
            paymentConfig = catalog.paymentConfig,
            entitlement = entitlement,
            serverSubscription = catalog.serverSub,
            purchaseHistory = history,
            submittedOrders = ops.orders,
            isLoading = ops.isLoading,
            statusBanner = ops.statusBanner,
            errorBanner = ops.errorBanner,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = SubscriptionUiState(),
    )

    init {
        viewModelScope.launch {
            val id = credentialStore.getOrCreateInstallDeviceId()
            _deviceId.value = id
            val savedEndpoint = billingManager.getEntitlementSnapshot().verificationEndpoint
            if (savedEndpoint.isNotBlank()) {
                refreshCatalogAndSubscription(silent = true)
            }
        }
    }

    fun saveBackendBaseUrl(url: String) {
        viewModelScope.launch {
            val cleaned = url.trim().trimEnd('/')
            val (valid, err) = apiClient.validateBaseUrl(cleaned)
            if (cleaned.isNotEmpty() && valid == null) {
                _errorBanner.value = err
                _messages.emit(err ?: "Invalid backend URL.")
                return@launch
            }
            billingManager.updateVerificationEndpoint(cleaned, DistributionChannel.DIRECT_LICENSE_SERVER)
            _errorBanner.value = null
            if (cleaned.isNotEmpty()) {
                _messages.emit("Backend URL saved. Syncing plans and subscription status...")
                refreshCatalogAndSubscription(silent = false)
            } else {
                _plansSyncedFromServer.value = false
                _messages.emit("Backend URL cleared.")
            }
        }
    }

    fun refreshCatalogAndSubscription(silent: Boolean = false) {
        viewModelScope.launch {
            val baseUrl = billingManager.getEntitlementSnapshot().verificationEndpoint
            if (baseUrl.isBlank()) {
                if (!silent) {
                    _errorBanner.value = "Set your HTTPS Subscription Backend URL first to sync live plans and subscription status."
                }
                return@launch
            }
            _isLoading.value = true
            _errorBanner.value = null
            val devId = _deviceId.value.ifBlank { credentialStore.getOrCreateInstallDeviceId().also { _deviceId.value = it } }

            when (val planRes = apiClient.fetchPlans(baseUrl)) {
                is SubscriptionApiResult.Success -> {
                    if (planRes.data.plans.isNotEmpty()) {
                        _plans.value = planRes.data.plans
                    }
                    _paymentConfig.value = planRes.data.paymentConfig
                    _plansSyncedFromServer.value = true
                }
                is SubscriptionApiResult.BackendNotConfigured -> {
                    if (!silent) _errorBanner.value = planRes.message
                }
                is SubscriptionApiResult.Error -> {
                    if (!silent) _errorBanner.value = planRes.message
                }
            }

            when (val statusRes = apiClient.fetchSubscriptionStatus(baseUrl, devId)) {
                is SubscriptionApiResult.Success -> {
                    _serverSub.value = statusRes.data.subscription
                    billingManager.applyServerSubscription(statusRes.data.subscription, baseUrl)
                    if (!silent) {
                        val msg = if (statusRes.data.active) {
                            "Active subscription verified: ${statusRes.data.subscription?.planName ?: "Premium"}."
                        } else {
                            "Subscription status synced with server (Free Edition)."
                        }
                        _statusBanner.value = msg
                    }
                }
                is SubscriptionApiResult.BackendNotConfigured -> {
                    if (!silent) _errorBanner.value = statusRes.message
                }
                is SubscriptionApiResult.Error -> {
                    if (!silent) _errorBanner.value = statusRes.message
                }
            }

            // Refresh any locally tracked pending orders against the server
            val currentOrders = _submittedOrders.value
            if (currentOrders.isNotEmpty()) {
                val refreshed = currentOrders.map { order ->
                    when (val res = apiClient.checkOrderStatus(baseUrl, order.orderId)) {
                        is SubscriptionApiResult.Success -> order.copy(
                            status = res.data.status,
                            updatedAtMillis = res.data.updatedAtMillis,
                            adminNote = res.data.adminNote,
                        )
                        else -> order
                    }
                }
                _submittedOrders.value = refreshed
            }

            _isLoading.value = false
        }
    }

    /**
     * Submits a manual bKash payment request to the backend.
     * STRICT RULE: Always stays PENDING until verified by the Admin. NEVER activates Premium directly.
     */
    fun submitBkashPaymentRequest(
        orderId: String,
        plan: SubscriptionPlanDto,
        bkashTrxId: String,
        senderBkashNumber: String,
        customerName: String,
        customerPhone: String,
        onSubmitted: (PaymentOrderDto) -> Unit = {},
    ) {
        viewModelScope.launch {
            val baseUrl = billingManager.getEntitlementSnapshot().verificationEndpoint
            val devId = _deviceId.value.ifBlank { credentialStore.getOrCreateInstallDeviceId().also { _deviceId.value = it } }
            _isLoading.value = true
            _errorBanner.value = null
            _statusBanner.value = null

            when (
                val res = apiClient.submitBkashOrder(
                    baseUrl = baseUrl,
                    orderId = orderId,
                    planId = plan.id,
                    bkashTrxId = bkashTrxId,
                    senderBkashNumber = senderBkashNumber,
                    customerName = customerName,
                    customerPhone = customerPhone,
                    deviceId = devId,
                )
            ) {
                is SubscriptionApiResult.Success -> {
                    val order = res.data
                    _submittedOrders.update { list -> listOf(order) + list.filterNot { it.orderId == order.orderId } }
                    billingManager.recordPendingBkashOrder(order)
                    _statusBanner.value = "Order ${order.orderId} submitted as PENDING. Send proof on WhatsApp and wait for your one-time Activation Code."
                    _messages.emit("Payment request ${order.orderId} submitted (Pending admin verification).")
                    onSubmitted(order)
                }
                is SubscriptionApiResult.BackendNotConfigured -> {
                    _errorBanner.value = res.message
                    _messages.emit(res.message)
                }
                is SubscriptionApiResult.Error -> {
                    _errorBanner.value = res.message
                    _messages.emit(res.message)
                }
            }
            _isLoading.value = false
        }
    }

    /**
     * Redeems a one-time server-generated Activation Code via POST /api/v1/activations/redeem.
     * Premium unlocks ONLY when the server atomically validates and marks the code USED.
     */
    fun redeemActivationCode(
        rawCode: String,
        customerName: String,
        customerPhone: String,
        onSuccess: () -> Unit = {},
    ) {
        viewModelScope.launch {
            val trimmedCode = rawCode.trim().uppercase()
            if (trimmedCode.length < 8) {
                _errorBanner.value = "Enter a valid activation code (e.g. UNIPHONE-XXXX-XXXX-XXXX)."
                return@launch
            }
            val baseUrl = billingManager.getEntitlementSnapshot().verificationEndpoint
            val devId = _deviceId.value.ifBlank { credentialStore.getOrCreateInstallDeviceId().also { _deviceId.value = it } }
            _isLoading.value = true
            _errorBanner.value = null
            _statusBanner.value = null

            when (
                val res = apiClient.redeemActivationCode(
                    baseUrl = baseUrl,
                    activationCode = trimmedCode,
                    deviceId = devId,
                    customerName = customerName,
                    customerPhone = customerPhone,
                )
            ) {
                is SubscriptionApiResult.Success -> {
                    val sub = res.data.subscription
                    _serverSub.value = sub
                    billingManager.applyServerSubscription(sub, baseUrl)
                    billingManager.recordActivationHistory(
                        orderId = sub.orderId.ifBlank { sub.id },
                        planName = sub.planName,
                        expiresAtMillis = sub.expiresAtMillis,
                        detail = res.data.message,
                    )
                    _statusBanner.value = res.data.message
                    _messages.emit(res.data.message)
                    onSuccess()
                }
                is SubscriptionApiResult.BackendNotConfigured -> {
                    _errorBanner.value = res.message
                    _messages.emit(res.message)
                }
                is SubscriptionApiResult.Error -> {
                    _errorBanner.value = res.message
                    _messages.emit(res.message)
                }
            }
            _isLoading.value = false
        }
    }

    // --- PRIVATE ADMIN PANEL OPERATIONS ---

    fun checkAdminBootstrapStatus() {
        viewModelScope.launch {
            val baseUrl = billingManager.getEntitlementSnapshot().verificationEndpoint
            if (baseUrl.isBlank()) {
                _adminState.update {
                    it.copy(
                        bootstrapStatus = null,
                        authError = "Configure your HTTPS Subscription Backend URL first.",
                    )
                }
                return@launch
            }
            _adminState.update { it.copy(isLoading = true, authError = null) }
            when (val res = apiClient.adminBootstrapStatus(baseUrl)) {
                is SubscriptionApiResult.Success -> {
                    _adminState.update { it.copy(isLoading = false, bootstrapStatus = res.data, authError = null) }
                }
                is SubscriptionApiResult.BackendNotConfigured -> {
                    _adminState.update { it.copy(isLoading = false, authError = res.message) }
                }
                is SubscriptionApiResult.Error -> {
                    _adminState.update { it.copy(isLoading = false, authError = res.message) }
                }
            }
        }
    }

    fun adminBootstrapInitialPassword(password: String) {
        viewModelScope.launch {
            val baseUrl = billingManager.getEntitlementSnapshot().verificationEndpoint
            _adminState.update { it.copy(isLoading = true, authError = null) }
            when (val res = apiClient.adminBootstrap(baseUrl, password)) {
                is SubscriptionApiResult.Success -> {
                    _adminState.update {
                        it.copy(
                            isLoading = false,
                            bootstrapStatus = AdminBootstrapStatus(configured = true, envManaged = false),
                            authError = null,
                        )
                    }
                    _messages.emit("Server admin password initialized. Please sign in.")
                }
                is SubscriptionApiResult.BackendNotConfigured -> {
                    _adminState.update { it.copy(isLoading = false, authError = res.message) }
                }
                is SubscriptionApiResult.Error -> {
                    _adminState.update { it.copy(isLoading = false, authError = res.message) }
                }
            }
        }
    }

    fun adminLogin(password: String) {
        viewModelScope.launch {
            val baseUrl = billingManager.getEntitlementSnapshot().verificationEndpoint
            _adminState.update { it.copy(isLoading = true, authError = null) }
            when (val res = apiClient.adminLogin(baseUrl, password)) {
                is SubscriptionApiResult.Success -> {
                    adminSessionToken = res.data.token
                    _adminState.update {
                        it.copy(
                            isAuthenticated = true,
                            sessionExpiresAtMillis = res.data.expiresAtMillis,
                            isLoading = false,
                            authError = null,
                        )
                    }
                    refreshAdminAll()
                }
                is SubscriptionApiResult.BackendNotConfigured -> {
                    _adminState.update { it.copy(isLoading = false, authError = res.message) }
                }
                is SubscriptionApiResult.Error -> {
                    _adminState.update { it.copy(isLoading = false, authError = res.message) }
                }
            }
        }
    }

    fun adminLogout() {
        viewModelScope.launch {
            val token = adminSessionToken
            val baseUrl = billingManager.getEntitlementSnapshot().verificationEndpoint
            adminSessionToken = null
            _adminState.value = AdminPanelUiState()
            if (!token.isNullOrBlank() && baseUrl.isNotBlank()) {
                apiClient.adminLogout(baseUrl, token)
            }
            _messages.emit("Admin session signed out.")
        }
    }

    fun refreshAdminAll() {
        viewModelScope.launch {
            val token = adminSessionToken ?: return@launch
            val baseUrl = billingManager.getEntitlementSnapshot().verificationEndpoint
            _adminState.update { it.copy(isLoading = true) }

            val dashRes = apiClient.adminDashboard(baseUrl, token)
            if (handleUnauthorized(dashRes)) return@launch
            val payRes = apiClient.adminListPayments(baseUrl, token)
            val codesRes = apiClient.adminListCodes(baseUrl, token)
            val subsRes = apiClient.adminListSubscriptions(baseUrl, token)
            val logsRes = apiClient.adminListAuditLogs(baseUrl, token)

            _adminState.update { cur ->
                cur.copy(
                    isLoading = false,
                    dashboard = (dashRes as? SubscriptionApiResult.Success)?.data?.first ?: cur.dashboard,
                    plans = (dashRes as? SubscriptionApiResult.Success)?.data?.second?.ifEmpty { cur.plans } ?: cur.plans,
                    payments = (payRes as? SubscriptionApiResult.Success)?.data ?: cur.payments,
                    codes = (codesRes as? SubscriptionApiResult.Success)?.data ?: cur.codes,
                    subscriptions = (subsRes as? SubscriptionApiResult.Success)?.data ?: cur.subscriptions,
                    auditLogs = (logsRes as? SubscriptionApiResult.Success)?.data ?: cur.auditLogs,
                )
            }
            (dashRes as? SubscriptionApiResult.Success)?.data?.second?.takeIf { it.isNotEmpty() }?.let {
                _plans.value = it
                _plansSyncedFromServer.value = true
            }
        }
    }

    fun adminSavePlans(updatedPlans: List<SubscriptionPlanDto>) {
        viewModelScope.launch {
            val token = adminSessionToken ?: return@launch
            val baseUrl = billingManager.getEntitlementSnapshot().verificationEndpoint
            _adminState.update { it.copy(isLoading = true) }
            when (val res = apiClient.adminUpdatePlans(baseUrl, token, updatedPlans)) {
                is SubscriptionApiResult.Success -> {
                    _plans.value = res.data
                    _adminState.update { it.copy(isLoading = false, plans = res.data) }
                    _messages.emit("Subscription pricing updated on server.")
                    refreshAdminAll()
                }
                is SubscriptionApiResult.BackendNotConfigured -> {
                    _adminState.update { it.copy(isLoading = false) }
                    _messages.emit(res.message)
                }
                is SubscriptionApiResult.Error -> {
                    if (!handleUnauthorized(res)) {
                        _adminState.update { it.copy(isLoading = false) }
                        _messages.emit(res.message)
                    }
                }
            }
        }
    }

    fun adminApprovePayment(orderId: String, note: String = "Approved after bKash verification") {
        viewModelScope.launch {
            val token = adminSessionToken ?: return@launch
            val baseUrl = billingManager.getEntitlementSnapshot().verificationEndpoint
            when (val res = apiClient.adminApprovePayment(baseUrl, token, orderId, note)) {
                is SubscriptionApiResult.Success -> {
                    _messages.emit("Order $orderId approved. You can now generate its one-time Activation Code.")
                    refreshAdminAll()
                }
                is SubscriptionApiResult.BackendNotConfigured -> _messages.emit(res.message)
                is SubscriptionApiResult.Error -> if (!handleUnauthorized(res)) _messages.emit(res.message)
            }
        }
    }

    fun adminRejectPayment(orderId: String, reason: String) {
        viewModelScope.launch {
            val token = adminSessionToken ?: return@launch
            val baseUrl = billingManager.getEntitlementSnapshot().verificationEndpoint
            when (val res = apiClient.adminRejectPayment(baseUrl, token, orderId, reason)) {
                is SubscriptionApiResult.Success -> {
                    _messages.emit("Order $orderId marked as REJECTED.")
                    refreshAdminAll()
                }
                is SubscriptionApiResult.BackendNotConfigured -> _messages.emit(res.message)
                is SubscriptionApiResult.Error -> if (!handleUnauthorized(res)) _messages.emit(res.message)
            }
        }
    }

    fun adminGenerateActivationCode(
        planId: String,
        orderId: String = "",
        validityHours: Int = 168,
        durationDaysOverride: Int? = null,
        isLifetimeOverride: Boolean? = null,
        customerName: String = "",
        customerPhone: String = "",
    ) {
        viewModelScope.launch {
            val token = adminSessionToken ?: return@launch
            val baseUrl = billingManager.getEntitlementSnapshot().verificationEndpoint
            when (
                val res = apiClient.adminGenerateCode(
                    baseUrl = baseUrl,
                    token = token,
                    planId = planId,
                    orderId = orderId,
                    validityHours = validityHours,
                    durationDaysOverride = durationDaysOverride,
                    isLifetimeOverride = isLifetimeOverride,
                    customerName = customerName,
                    customerPhone = customerPhone,
                )
            ) {
                is SubscriptionApiResult.Success -> {
                    _adminState.update { it.copy(lastGeneratedCode = res.data) }
                    _messages.emit("Generated activation code: ${res.data.code}")
                    refreshAdminAll()
                }
                is SubscriptionApiResult.BackendNotConfigured -> _messages.emit(res.message)
                is SubscriptionApiResult.Error -> if (!handleUnauthorized(res)) _messages.emit(res.message)
            }
        }
    }

    fun adminRevokeActivationCode(code: String) {
        viewModelScope.launch {
            val token = adminSessionToken ?: return@launch
            val baseUrl = billingManager.getEntitlementSnapshot().verificationEndpoint
            when (val res = apiClient.adminRevokeCode(baseUrl, token, code)) {
                is SubscriptionApiResult.Success -> {
                    _messages.emit("Activation code revoked.")
                    refreshAdminAll()
                }
                is SubscriptionApiResult.BackendNotConfigured -> _messages.emit(res.message)
                is SubscriptionApiResult.Error -> if (!handleUnauthorized(res)) _messages.emit(res.message)
            }
        }
    }

    fun adminExtendSubscription(subscriptionId: String, extraDays: Int, makeLifetime: Boolean) {
        viewModelScope.launch {
            val token = adminSessionToken ?: return@launch
            val baseUrl = billingManager.getEntitlementSnapshot().verificationEndpoint
            when (val res = apiClient.adminExtendSubscription(baseUrl, token, subscriptionId, extraDays, makeLifetime)) {
                is SubscriptionApiResult.Success -> {
                    _messages.emit(
                        if (makeLifetime) "Upgraded $subscriptionId to Lifetime Premium."
                        else "Extended $subscriptionId by $extraDays days."
                    )
                    refreshAdminAll()
                }
                is SubscriptionApiResult.BackendNotConfigured -> _messages.emit(res.message)
                is SubscriptionApiResult.Error -> if (!handleUnauthorized(res)) _messages.emit(res.message)
            }
        }
    }

    fun adminRevokeSubscription(subscriptionId: String, reason: String = "Revoked by administrator") {
        viewModelScope.launch {
            val token = adminSessionToken ?: return@launch
            val baseUrl = billingManager.getEntitlementSnapshot().verificationEndpoint
            when (val res = apiClient.adminRevokeSubscription(baseUrl, token, subscriptionId, reason)) {
                is SubscriptionApiResult.Success -> {
                    _messages.emit("Revoked subscription $subscriptionId.")
                    refreshAdminAll()
                }
                is SubscriptionApiResult.BackendNotConfigured -> _messages.emit(res.message)
                is SubscriptionApiResult.Error -> if (!handleUnauthorized(res)) _messages.emit(res.message)
            }
        }
    }

    private fun handleUnauthorized(result: SubscriptionApiResult<*>): Boolean {
        if (result is SubscriptionApiResult.Error && result.httpCode == 401) {
            adminSessionToken = null
            _adminState.update {
                it.copy(
                    isAuthenticated = false,
                    isLoading = false,
                    authError = result.message,
                )
            }
            return true
        }
        return false
    }

    private data class CatalogSlice(
        val deviceId: String,
        val plans: List<SubscriptionPlanDto>,
        val plansSyncedFromServer: Boolean,
        val paymentConfig: BkashPaymentConfig,
        val serverSub: ServerSubscriptionDto?,
    )

    private data class OpsSlice(
        val orders: List<PaymentOrderDto>,
        val isLoading: Boolean,
        val statusBanner: String?,
        val errorBanner: String?,
    )
}
