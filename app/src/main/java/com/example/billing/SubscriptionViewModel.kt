package com.example.billing

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.data.PurchaseHistoryEntity
import com.example.core.security.SecureCredentialStore
import com.example.firebase.AdminCreditRow
import com.example.firebase.ControlRoomDashboardMetrics
import com.example.firebase.FirebaseAuthHelper
import com.example.firebase.FirebasePremiumRepository
import com.example.firebase.FirebaseRedemptionHistoryDoc
import com.example.firebase.FirebaseUserProfileDoc
import com.example.firebase.FirestoreErrorHandler
import com.example.firebase.FirestoreStreamResult
import com.example.firebase.GeneratedCreditItem
import com.google.firebase.auth.FirebaseUser
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SubscriptionUiState(
    val signedInUid: String? = null,
    val signedInEmail: String? = null,
    val signedInDisplayName: String? = null,
    val deviceId: String = "",
    val plans: List<SubscriptionPlanDto> = DefaultSubscriptionCatalog.plans,
    val plansSyncedFromFirebase: Boolean = false,
    val paymentConfig: BkashPaymentConfig = BkashPaymentConfig(),
    val entitlement: LicenseEntitlement = LicenseEntitlement(),
    val serverSubscription: ServerSubscriptionDto? = null,
    val purchaseHistory: List<PurchaseHistoryEntity> = emptyList(),
    val redemptionHistory: List<FirebaseRedemptionHistoryDoc> = emptyList(),
    val submittedOrders: List<PaymentOrderDto> = emptyList(),
    val isLoading: Boolean = false,
    val isSigningIn: Boolean = false,
    val statusBanner: String? = null,
    val errorBanner: String? = null,
) {
    val isSignedIn: Boolean get() = !signedInUid.isNullOrBlank()
}

data class ControlRoomUiState(
    val isAdminVerified: Boolean = false,
    val adminEmail: String = "",
    val adminRole: String = "",
    val isLoading: Boolean = false,
    val isCheckingAuth: Boolean = false,
    val authError: String? = null,
    val failedAttemptCount: Int = 0,
    val lockedUntilMillis: Long = 0L,
    val metrics: ControlRoomDashboardMetrics = ControlRoomDashboardMetrics(),
    val plans: List<SubscriptionPlanDto> = DefaultSubscriptionCatalog.plans,
    val codes: List<AdminCreditRow> = emptyList(),
    val subscriptions: List<ServerSubscriptionDto> = emptyList(),
    val users: List<FirebaseUserProfileDoc> = emptyList(),
    val orders: List<PaymentOrderDto> = emptyList(),
    val redemptions: List<FirebaseRedemptionHistoryDoc> = emptyList(),
    val auditLogs: List<AuditLogDto> = emptyList(),
    val lastGeneratedBatch: List<GeneratedCreditItem> = emptyList(),
)

/**
 * Coordinates the Firebase-automated Premium Activation system for ordinary users
 * and the hidden server-verified Administrator Control Room.
 *
 * Security invariants:
 * - Zero hardcoded passwords or admin secrets in client code.
 * - Zero user-facing server URL or Firebase configuration inputs.
 * - Firestore reads/writes are strictly gated behind Google Sign-In (`currentUser != null`).
 * - Admin Control Room access is verified server-side via Cloud Firestore Security Rules.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SubscriptionViewModel(
    private val billingManager: BillingManager,
    private val credentialStore: SecureCredentialStore,
    private val firebaseRepository: FirebasePremiumRepository,
) : ViewModel() {

    private val _authUser = MutableStateFlow<FirebaseUser?>(firebaseRepository.currentUser())
    private val _deviceId = MutableStateFlow("")
    private val _plans = MutableStateFlow(DefaultSubscriptionCatalog.plans)
    private val _plansSynced = MutableStateFlow(false)
    private val _paymentConfig = MutableStateFlow(BkashPaymentConfig())
    private val _serverSub = MutableStateFlow<ServerSubscriptionDto?>(null)
    private val _submittedOrders = MutableStateFlow<List<PaymentOrderDto>>(emptyList())
    private val _redemptionHistory = MutableStateFlow<List<FirebaseRedemptionHistoryDoc>>(emptyList())
    private val _isLoading = MutableStateFlow(false)
    private val _isSigningIn = MutableStateFlow(false)
    private val _statusBanner = MutableStateFlow<String?>(null)
    private val _errorBanner = MutableStateFlow<String?>(null)

    private val _controlRoomState = MutableStateFlow(ControlRoomUiState())
    val controlRoomState: StateFlow<ControlRoomUiState> = _controlRoomState.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 24)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    private val authSliceFlow = combine(
        _authUser,
        _deviceId,
        _plans,
        _plansSynced,
        _paymentConfig,
    ) { user, devId, plans, synced, payCfg ->
        AuthCatalogSlice(user, devId, plans, synced, payCfg)
    }

    private val dataSliceFlow = combine(
        _serverSub,
        _submittedOrders,
        _redemptionHistory,
        _isLoading,
        _isSigningIn,
    ) { sub, orders, history, loading, signingIn ->
        DataOpsSlice(sub, orders, history, loading, signingIn)
    }

    private val bannerSliceFlow = combine(_statusBanner, _errorBanner) { status, err -> status to err }

    val uiState: StateFlow<SubscriptionUiState> = combine(
        billingManager.entitlementFlow,
        billingManager.purchaseHistoryFlow,
        authSliceFlow,
        dataSliceFlow,
        bannerSliceFlow,
    ) { entitlement, localHistory, authCatalog, dataOps, banners ->
        SubscriptionUiState(
            signedInUid = authCatalog.user?.uid,
            signedInEmail = authCatalog.user?.email,
            signedInDisplayName = authCatalog.user?.displayName,
            deviceId = authCatalog.deviceId,
            plans = authCatalog.plans,
            plansSyncedFromFirebase = authCatalog.plansSynced,
            paymentConfig = authCatalog.paymentConfig,
            entitlement = entitlement,
            serverSubscription = dataOps.serverSub,
            purchaseHistory = localHistory,
            redemptionHistory = dataOps.redemptions,
            submittedOrders = dataOps.orders,
            isLoading = dataOps.isLoading,
            isSigningIn = dataOps.isSigningIn,
            statusBanner = banners.first,
            errorBanner = banners.second,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = SubscriptionUiState(),
    )

    init {
        viewModelScope.launch {
            _deviceId.value = credentialStore.getOrCreateInstallDeviceId()
        }

        // Track Firebase Auth user transitions cleanly
        viewModelScope.launch {
            firebaseRepository.observeAuthState().collect { user ->
                _authUser.value = user
                if (user == null) {
                    _serverSub.value = null
                    _submittedOrders.value = emptyList()
                    _redemptionHistory.value = emptyList()
                    _plansSynced.value = false
                    _controlRoomState.update {
                        ControlRoomUiState(
                            failedAttemptCount = it.failedAttemptCount,
                            lockedUntilMillis = it.lockedUntilMillis,
                        )
                    }
                } else {
                    val devId = _deviceId.value.ifBlank {
                        credentialStore.getOrCreateInstallDeviceId().also { _deviceId.value = it }
                    }
                    firebaseRepository.syncCurrentUserProfile(devId)
                    firebaseRepository.fetchAppPaymentConfig().onSuccess { cfg ->
                        _paymentConfig.value = cfg
                    }
                }
            }
        }

        // Auth-gated real-time subscription listener (auto-syncs to local Room cache for offline display)
        viewModelScope.launch {
            _authUser.flatMapLatest { user ->
                if (user == null) flowOf(null) else firebaseRepository.observeUserSubscription(user.uid)
            }.collect { streamResult ->
                when (streamResult) {
                    is FirestoreStreamResult.Success -> {
                        val sub = streamResult.data
                        _serverSub.value = sub
                        billingManager.applyServerSubscription(sub, "firebase")
                    }
                    is FirestoreStreamResult.Error -> {
                        // Offline or transient failure: preserve last cached entitlement cleanly
                        _errorBanner.value = streamResult.message
                    }
                    null -> Unit
                }
            }
        }

        // Auth-gated live BDT pricing plans stream
        viewModelScope.launch {
            _authUser.flatMapLatest { user ->
                if (user == null) flowOf(null) else firebaseRepository.observePremiumPlans()
            }.collect { streamResult ->
                if (streamResult is FirestoreStreamResult.Success && streamResult.data.isNotEmpty()) {
                    _plans.value = streamResult.data
                    _plansSynced.value = true
                }
            }
        }

        // Auth-gated user pending bKash orders stream
        viewModelScope.launch {
            _authUser.flatMapLatest { user ->
                if (user == null) flowOf(null) else firebaseRepository.observeUserPaymentOrders(user.uid)
            }.collect { streamResult ->
                if (streamResult is FirestoreStreamResult.Success) {
                    _submittedOrders.value = streamResult.data
                }
            }
        }

        // Auth-gated user redemption history stream
        viewModelScope.launch {
            _authUser.flatMapLatest { user ->
                if (user == null) flowOf(null) else firebaseRepository.observeUserRedemptionHistory(user.uid)
            }.collect { streamResult ->
                if (streamResult is FirestoreStreamResult.Success) {
                    _redemptionHistory.value = streamResult.data
                }
            }
        }
    }

    // =========================================================================
    // Authentication (Google Sign-In via Jetpack Credential Manager)
    // =========================================================================

    fun trySilentSignIn(activityContext: Context) {
        viewModelScope.launch {
            val auth = firebaseRepository.getAuthOrNull() ?: return@launch
            if (auth.currentUser != null) return@launch
            FirebaseAuthHelper.trySilentGoogleSignIn(activityContext, auth)
        }
    }

    fun signInWithGoogle(activityContext: Context, onSignedIn: (FirebaseUser) -> Unit = {}) {
        viewModelScope.launch {
            val auth = firebaseRepository.getAuthOrNull()
            if (auth == null) {
                val msg = "Firebase Authentication is unavailable on this build."
                _errorBanner.value = msg
                _controlRoomState.update { it.copy(authError = msg) }
                _messages.emit(msg)
                return@launch
            }
            _isSigningIn.value = true
            _errorBanner.value = null
            _controlRoomState.update { it.copy(isCheckingAuth = true, authError = null) }

            val result = FirebaseAuthHelper.signInWithGoogle(activityContext, auth)
            _isSigningIn.value = false
            _controlRoomState.update { it.copy(isCheckingAuth = false) }

            result.onSuccess { user ->
                _authUser.value = user
                _statusBanner.value = "Signed in as ${user.email ?: user.displayName ?: "Google User"}."
                _messages.emit("Signed in with Google.")
                onSignedIn(user)
            }.onFailure { err ->
                val msg = err.localizedMessage ?: "Google Sign-In failed."
                _errorBanner.value = msg
                _controlRoomState.update { it.copy(authError = msg) }
                _messages.emit(msg)
            }
        }
    }

    fun signOut(context: Context) {
        viewModelScope.launch {
            val auth = firebaseRepository.getAuthOrNull() ?: return@launch
            FirebaseAuthHelper.signOut(
                context = context,
                auth = auth,
                onBeforeSignOut = {
                    _controlRoomState.value = ControlRoomUiState()
                    _authUser.value = null
                },
            )
            _statusBanner.value = "Signed out."
            _messages.emit("Signed out of Firebase account.")
        }
    }

    // =========================================================================
    // Ordinary Customer Premium Operations
    // =========================================================================

    fun syncSubscriptionStatus(silent: Boolean = false) {
        viewModelScope.launch {
            if (_authUser.value == null) {
                if (!silent) {
                    _errorBanner.value = "Sign in with Google to sync your Premium subscription."
                }
                return@launch
            }
            _isLoading.value = true
            _errorBanner.value = null
            firebaseRepository.fetchAppPaymentConfig().onSuccess { _paymentConfig.value = it }
            firebaseRepository.fetchCurrentSubscriptionOnce()
                .onSuccess { sub ->
                    _serverSub.value = sub
                    billingManager.applyServerSubscription(sub, "firebase")
                    if (!silent) {
                        val active = sub?.effectiveStatus.equals("ACTIVE", ignoreCase = true)
                        _statusBanner.value = if (active) {
                            "Premium Verified: ${sub?.planName ?: "Premium"} is active."
                        } else {
                            "Synced with Firebase (Free Edition)."
                        }
                    }
                }
                .onFailure { err ->
                    if (!silent) {
                        _errorBanner.value = FirestoreErrorHandler.userFriendlyMessage(err)
                    }
                }
            _isLoading.value = false
        }
    }

    fun redeemActivationCode(
        rawCode: String,
        customerName: String,
        customerPhone: String,
        onSuccess: () -> Unit = {},
    ) {
        viewModelScope.launch {
            if (_authUser.value == null) {
                val msg = "Please sign in with Google first so your Premium subscription is linked to your account."
                _errorBanner.value = msg
                _messages.emit(msg)
                return@launch
            }
            val devId = _deviceId.value.ifBlank {
                credentialStore.getOrCreateInstallDeviceId().also { _deviceId.value = it }
            }
            _isLoading.value = true
            _errorBanner.value = null
            _statusBanner.value = null

            firebaseRepository.redeemActivationCode(
                rawCode = rawCode,
                deviceId = devId,
                customerName = customerName,
                customerPhone = customerPhone,
            ).onSuccess { sub ->
                _serverSub.value = sub
                billingManager.applyServerSubscription(sub, "firebase")
                billingManager.recordActivationHistory(
                    orderId = sub.orderId.ifBlank { "FB-${System.currentTimeMillis()}" },
                    planName = sub.planName,
                    expiresAtMillis = sub.expiresAtMillis,
                    detail = "Activated via Firebase one-time code ${sub.activationCodeMasked.orEmpty()}",
                )
                val msg = "${sub.planName} activated successfully!"
                _statusBanner.value = msg
                _messages.emit(msg)
                onSuccess()
            }.onFailure { err ->
                val msg = when (err) {
                    is IllegalArgumentException, is IllegalStateException -> err.message ?: "Activation failed."
                    else -> FirestoreErrorHandler.userFriendlyMessage(err)
                }
                _errorBanner.value = msg
                _messages.emit(msg)
            }

            _isLoading.value = false
        }
    }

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
            if (_authUser.value == null) {
                val msg = "Please sign in with Google before submitting a bKash verification request."
                _errorBanner.value = msg
                _messages.emit(msg)
                return@launch
            }
            val devId = _deviceId.value.ifBlank {
                credentialStore.getOrCreateInstallDeviceId().also { _deviceId.value = it }
            }
            _isLoading.value = true
            _errorBanner.value = null
            _statusBanner.value = null

            firebaseRepository.submitPendingBkashOrder(
                orderId = orderId,
                plan = plan,
                bkashTrxId = bkashTrxId,
                senderBkashNumber = senderBkashNumber,
                customerName = customerName,
                customerPhone = customerPhone,
                deviceId = devId,
            ).onSuccess { order ->
                billingManager.recordPendingBkashOrder(order)
                _statusBanner.value = "Order ${order.orderId} submitted as PENDING. Send proof on WhatsApp and enter your Activation Code once issued."
                _messages.emit("Payment request ${order.orderId} submitted (Pending admin verification).")
                onSubmitted(order)
            }.onFailure { err ->
                val msg = FirestoreErrorHandler.userFriendlyMessage(err)
                _errorBanner.value = msg
                _messages.emit(msg)
            }
            _isLoading.value = false
        }
    }

    // =========================================================================
    // Hidden Administrator Control Room Operations (Server-Verified)
    // =========================================================================

    fun verifyControlRoomAdmin() {
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val cur = _controlRoomState.value
            if (cur.lockedUntilMillis > now) {
                val remainSec = ((cur.lockedUntilMillis - now) / 1000L).coerceAtLeast(1L)
                _controlRoomState.update {
                    it.copy(authError = "Too many unauthorized attempts. Try again in ${remainSec}s.")
                }
                return@launch
            }

            val user = firebaseRepository.currentUser()
            if (user == null) {
                _controlRoomState.update {
                    it.copy(
                        isAdminVerified = false,
                        isCheckingAuth = false,
                        authError = null,
                    )
                }
                return@launch
            }

            _controlRoomState.update { it.copy(isCheckingAuth = true, authError = null) }

            firebaseRepository.verifyAdminAccessAndBootstrap()
                .onSuccess { adminDoc ->
                    _controlRoomState.update {
                        it.copy(
                            isAdminVerified = true,
                            adminEmail = adminDoc.email.ifBlank { user.email.orEmpty() },
                            adminRole = adminDoc.role,
                            isCheckingAuth = false,
                            authError = null,
                            failedAttemptCount = 0,
                            lockedUntilMillis = 0L,
                        )
                    }
                    refreshControlRoom()
                }
                .onFailure { _ ->
                    val nextFails = _controlRoomState.value.failedAttemptCount + 1
                    val lockUntil = if (nextFails >= 5) System.currentTimeMillis() + 60_000L else 0L
                    _controlRoomState.update {
                        it.copy(
                            isAdminVerified = false,
                            isCheckingAuth = false,
                            failedAttemptCount = nextFails,
                            lockedUntilMillis = lockUntil,
                            authError = if (lockUntil > 0L) {
                                "Access denied for ${user.email ?: "this account"}. Rate-limited for 60 seconds."
                            } else {
                                "Access denied: ${user.email ?: "this account"} is not an authorized Control Room administrator."
                            },
                        )
                    }
                }
        }
    }

    fun refreshControlRoom() {
        viewModelScope.launch {
            if (!_controlRoomState.value.isAdminVerified) return@launch
            _controlRoomState.update { it.copy(isLoading = true) }
            firebaseRepository.loadAdminControlRoomSnapshot()
                .onSuccess { snap ->
                    _controlRoomState.update {
                        it.copy(
                            isLoading = false,
                            metrics = snap.metrics,
                            plans = snap.plans,
                            codes = snap.codes,
                            subscriptions = snap.subscriptions,
                            users = snap.users,
                            orders = snap.orders,
                            redemptions = snap.redemptions,
                            auditLogs = snap.auditLogs,
                        )
                    }
                    if (snap.plans.isNotEmpty()) {
                        _plans.value = snap.plans
                        _plansSynced.value = true
                    }
                }
                .onFailure { err ->
                    _controlRoomState.update { it.copy(isLoading = false) }
                    _messages.emit(FirestoreErrorHandler.userFriendlyMessage(err))
                }
        }
    }

    fun adminGenerateCodes(
        plan: SubscriptionPlanDto,
        quantity: Int = 1,
        validityHours: Int = 168,
        customDurationDays: Int? = null,
        customLifetime: Boolean? = null,
        orderId: String = "",
        customerName: String = "",
        customerPhone: String = "",
    ) {
        viewModelScope.launch {
            if (!_controlRoomState.value.isAdminVerified) return@launch
            _controlRoomState.update { it.copy(isLoading = true) }
            firebaseRepository.adminGenerateCreditCodes(
                plan = plan,
                quantity = quantity,
                validityHours = validityHours,
                customDurationDays = customDurationDays,
                customLifetime = customLifetime,
                orderId = orderId,
                customerName = customerName,
                customerPhone = customerPhone,
            ).onSuccess { generated ->
                _controlRoomState.update {
                    it.copy(
                        isLoading = false,
                        lastGeneratedBatch = generated,
                    )
                }
                _messages.emit("Generated ${generated.size} activation code(s) for ${plan.name}.")
                refreshControlRoom()
            }.onFailure { err ->
                _controlRoomState.update { it.copy(isLoading = false) }
                _messages.emit(FirestoreErrorHandler.userFriendlyMessage(err))
            }
        }
    }

    fun adminRevokeCode(codeHash: String) {
        viewModelScope.launch {
            if (!_controlRoomState.value.isAdminVerified) return@launch
            firebaseRepository.adminRevokeCreditCode(codeHash)
                .onSuccess {
                    _messages.emit("Unused activation code revoked.")
                    refreshControlRoom()
                }
                .onFailure { err ->
                    _messages.emit(FirestoreErrorHandler.userFriendlyMessage(err))
                }
        }
    }

    fun adminSavePlans(updatedPlans: List<SubscriptionPlanDto>) {
        viewModelScope.launch {
            if (!_controlRoomState.value.isAdminVerified) return@launch
            _controlRoomState.update { it.copy(isLoading = true) }
            firebaseRepository.adminSavePremiumPlans(updatedPlans)
                .onSuccess { saved ->
                    _plans.value = saved
                    _plansSynced.value = true
                    _controlRoomState.update { it.copy(isLoading = false, plans = saved) }
                    _messages.emit("Premium pricing updated in Firebase.")
                    refreshControlRoom()
                }
                .onFailure { err ->
                    _controlRoomState.update { it.copy(isLoading = false) }
                    _messages.emit(FirestoreErrorHandler.userFriendlyMessage(err))
                }
        }
    }

    fun adminApproveOrder(orderId: String) {
        viewModelScope.launch {
            if (!_controlRoomState.value.isAdminVerified) return@launch
            firebaseRepository.adminUpdatePaymentOrderStatus(
                orderId = orderId,
                newStatus = "APPROVED",
                adminNote = "Approved after bKash verification",
            ).onSuccess {
                _messages.emit("Order $orderId approved.")
                refreshControlRoom()
            }.onFailure { err ->
                _messages.emit(FirestoreErrorHandler.userFriendlyMessage(err))
            }
        }
    }

    fun adminRejectOrder(orderId: String, reason: String = "bKash transaction could not be verified") {
        viewModelScope.launch {
            if (!_controlRoomState.value.isAdminVerified) return@launch
            firebaseRepository.adminUpdatePaymentOrderStatus(
                orderId = orderId,
                newStatus = "REJECTED",
                adminNote = reason,
            ).onSuccess {
                _messages.emit("Order $orderId marked as REJECTED.")
                refreshControlRoom()
            }.onFailure { err ->
                _messages.emit(FirestoreErrorHandler.userFriendlyMessage(err))
            }
        }
    }

    fun adminExtendSubscription(targetUid: String, extraDays: Int, makeLifetime: Boolean) {
        viewModelScope.launch {
            if (!_controlRoomState.value.isAdminVerified) return@launch
            firebaseRepository.adminExtendOrUpgradeSubscription(targetUid, extraDays, makeLifetime)
                .onSuccess {
                    _messages.emit(
                        if (makeLifetime) "Upgraded user to Lifetime Premium."
                        else "Extended subscription by $extraDays days."
                    )
                    refreshControlRoom()
                }
                .onFailure { err ->
                    _messages.emit(FirestoreErrorHandler.userFriendlyMessage(err))
                }
        }
    }

    fun adminRevokeSubscription(targetUid: String, reason: String = "Revoked by administrator") {
        viewModelScope.launch {
            if (!_controlRoomState.value.isAdminVerified) return@launch
            firebaseRepository.adminRevokeSubscription(targetUid, reason)
                .onSuccess {
                    _messages.emit("Premium subscription revoked.")
                    refreshControlRoom()
                }
                .onFailure { err ->
                    _messages.emit(FirestoreErrorHandler.userFriendlyMessage(err))
                }
        }
    }

    private data class AuthCatalogSlice(
        val user: FirebaseUser?,
        val deviceId: String,
        val plans: List<SubscriptionPlanDto>,
        val plansSynced: Boolean,
        val paymentConfig: BkashPaymentConfig,
    )

    private data class DataOpsSlice(
        val serverSub: ServerSubscriptionDto?,
        val orders: List<PaymentOrderDto>,
        val redemptions: List<FirebaseRedemptionHistoryDoc>,
        val isLoading: Boolean,
        val isSigningIn: Boolean,
    )
}
