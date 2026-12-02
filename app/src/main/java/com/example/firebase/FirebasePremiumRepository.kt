package com.example.firebase

import android.content.Context
import com.example.R
import com.example.billing.AuditLogDto
import com.example.billing.BkashPaymentConfig
import com.example.billing.DefaultSubscriptionCatalog
import com.example.billing.PaymentOrderDto
import com.example.billing.ServerSubscriptionDto
import com.example.billing.SubscriptionPlanDto
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

sealed interface FirestoreStreamResult<out T> {
    data class Success<T>(val data: T) : FirestoreStreamResult<T>
    data class Error(val message: String, val cause: Throwable? = null) : FirestoreStreamResult<Nothing>
}

data class AdminControlRoomSnapshot(
    val metrics: ControlRoomDashboardMetrics = ControlRoomDashboardMetrics(),
    val plans: List<SubscriptionPlanDto> = DefaultSubscriptionCatalog.plans,
    val codes: List<AdminCreditRow> = emptyList(),
    val subscriptions: List<ServerSubscriptionDto> = emptyList(),
    val users: List<FirebaseUserProfileDoc> = emptyList(),
    val orders: List<PaymentOrderDto> = emptyList(),
    val redemptions: List<FirebaseRedemptionHistoryDoc> = emptyList(),
    val auditLogs: List<AuditLogDto> = emptyList(),
)

/**
 * Single authoritative Firebase Auth + Cloud Firestore repository for Universal Softphone's
 * Automated Premium Control Room and Customer Activation System.
 *
 * Always targets the single named Firestore database configured in `firebase_applet_config.xml`.
 */
class FirebasePremiumRepository(
    private val appContext: Context,
) {
    private val databaseId: String by lazy {
        appContext.getString(R.string.firestore_database_id)
    }

    private fun ensureFirebaseApp(): FirebaseApp? {
        return runCatching {
            FirebaseApp.getApps(appContext).firstOrNull() ?: FirebaseApp.initializeApp(appContext)
        }.getOrNull()
    }

    fun getAuthOrNull(): FirebaseAuth? {
        if (ensureFirebaseApp() == null) return null
        return runCatching { FirebaseAuth.getInstance() }.getOrNull()
    }

    private fun getFirestoreOrNull(): FirebaseFirestore? {
        val app = ensureFirebaseApp() ?: return null
        return runCatching { FirebaseFirestore.getInstance(app, databaseId) }.getOrNull()
    }

    fun observeAuthState(): Flow<FirebaseUser?> {
        val auth = getAuthOrNull() ?: return emptyFlow()
        return FirebaseAuthHelper.authStateFlow(auth)
    }

    fun currentUser(): FirebaseUser? = getAuthOrNull()?.currentUser

    private fun requireFirestore(): FirebaseFirestore =
        getFirestoreOrNull() ?: throw IllegalStateException("Firebase is not initialized.")

    private fun requireAuthenticatedUser(): FirebaseUser =
        getAuthOrNull()?.currentUser ?: throw IllegalStateException("Please sign in with Google first.")

    // =========================================================================
    // Real-Time Auth-Gated Streams (Two-Tier CancellationException Unwrapping)
    // =========================================================================

    fun observeUserSubscription(uid: String): Flow<FirestoreStreamResult<ServerSubscriptionDto?>> {
        val db = getFirestoreOrNull() ?: return emptyFlow()
        val path = "subscriptions/$uid"
        return db.collection("subscriptions")
            .document(uid)
            .snapshots()
            .map<DocumentSnapshot, FirestoreStreamResult<ServerSubscriptionDto?>> { snapshot ->
                val doc = if (snapshot.exists()) {
                    snapshot.toObject(
                        FirebaseSubscriptionDoc::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
                    )
                } else {
                    null
                }
                FirestoreStreamResult.Success(doc?.toDto())
            }
            .catch { error ->
                val fsException = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (error is CancellationException && fsException == null) throw error
                val cause = fsException ?: error
                FirestoreErrorHandler.handleFirestoreError(cause, OperationType.GET, path, getAuthOrNull())
                emit(FirestoreStreamResult.Error(FirestoreErrorHandler.userFriendlyMessage(cause), cause))
            }
    }

    fun observePremiumPlans(): Flow<FirestoreStreamResult<List<SubscriptionPlanDto>>> {
        val db = getFirestoreOrNull() ?: return emptyFlow()
        val path = "premium_plans"
        return db.collection("premium_plans")
            .orderBy("sortOrder", Query.Direction.ASCENDING)
            .snapshots()
            .map<_, FirestoreStreamResult<List<SubscriptionPlanDto>>> { querySnap ->
                val plans = querySnap.documents.mapNotNull { doc ->
                    doc.toObject(
                        FirebasePremiumPlanDoc::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
                    )?.toDto()
                }.filter { it.active }
                FirestoreStreamResult.Success(plans)
            }
            .catch { error ->
                val fsException = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (error is CancellationException && fsException == null) throw error
                val cause = fsException ?: error
                FirestoreErrorHandler.handleFirestoreError(cause, OperationType.LIST, path, getAuthOrNull())
                emit(FirestoreStreamResult.Error(FirestoreErrorHandler.userFriendlyMessage(cause), cause))
            }
    }

    fun observeUserPaymentOrders(uid: String): Flow<FirestoreStreamResult<List<PaymentOrderDto>>> {
        val db = getFirestoreOrNull() ?: return emptyFlow()
        val path = "payment_orders"
        return db.collection("payment_orders")
            .whereEqualTo("uid", uid)
            .snapshots()
            .map<_, FirestoreStreamResult<List<PaymentOrderDto>>> { querySnap ->
                val orders = querySnap.documents.mapNotNull { doc ->
                    doc.toObject(
                        FirebasePaymentOrderDoc::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
                    )?.toDto()
                }.sortedByDescending { it.createdAtMillis }
                FirestoreStreamResult.Success(orders)
            }
            .catch { error ->
                val fsException = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (error is CancellationException && fsException == null) throw error
                val cause = fsException ?: error
                FirestoreErrorHandler.handleFirestoreError(cause, OperationType.LIST, path, getAuthOrNull())
                emit(FirestoreStreamResult.Error(FirestoreErrorHandler.userFriendlyMessage(cause), cause))
            }
    }

    fun observeUserRedemptionHistory(uid: String): Flow<FirestoreStreamResult<List<FirebaseRedemptionHistoryDoc>>> {
        val db = getFirestoreOrNull() ?: return emptyFlow()
        val path = "redemption_history"
        return db.collection("redemption_history")
            .whereEqualTo("uid", uid)
            .snapshots()
            .map<_, FirestoreStreamResult<List<FirebaseRedemptionHistoryDoc>>> { querySnap ->
                val history = querySnap.documents.mapNotNull { doc ->
                    doc.toObject(
                        FirebaseRedemptionHistoryDoc::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
                    )
                }.sortedByDescending { it.redeemedAt?.toDate()?.time ?: 0L }
                FirestoreStreamResult.Success(history)
            }
            .catch { error ->
                val fsException = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (error is CancellationException && fsException == null) throw error
                val cause = fsException ?: error
                FirestoreErrorHandler.handleFirestoreError(cause, OperationType.LIST, path, getAuthOrNull())
                emit(FirestoreStreamResult.Error(FirestoreErrorHandler.userFriendlyMessage(cause), cause))
            }
    }

    // =========================================================================
    // Customer Operations
    // =========================================================================

    suspend fun syncCurrentUserProfile(deviceId: String): Result<Unit> {
        val path = "users"
        return try {
            val user = requireAuthenticatedUser()
            val db = requireFirestore()
            val ref = db.collection("users").document(user.uid)
            val snap = ref.get().await()
            val email = user.email?.trim()?.take(254)?.ifBlank { "${user.uid}@uniphone.local" }
                ?: "${user.uid}@uniphone.local"
            val displayName = user.displayName.orEmpty().trim().take(120)
            val phone = user.phoneNumber.orEmpty().trim().take(40)
            val safeDevice = deviceId.trim().take(128)

            if (snap.exists()) {
                ref.update(
                    mapOf(
                        "email" to email,
                        "displayName" to displayName,
                        "phone" to phone,
                        "deviceId" to safeDevice,
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                ).await()
            } else {
                ref.set(
                    mapOf(
                        "uid" to user.uid,
                        "email" to email,
                        "displayName" to displayName,
                        "phone" to phone,
                        "deviceId" to safeDevice,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FirestoreErrorHandler.handleFirestoreError(e, OperationType.WRITE, path, getAuthOrNull())
            Result.failure(e)
        }
    }

    suspend fun fetchAppPaymentConfig(): Result<BkashPaymentConfig> {
        val path = "app_configuration/default"
        return try {
            requireAuthenticatedUser()
            val db = requireFirestore()
            val snap = db.collection("app_configuration").document("default").get().await()
            val config = snap.toObject(
                FirebaseAppConfigDoc::class.java,
                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
            )?.toPaymentConfig() ?: BkashPaymentConfig()
            Result.success(config)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FirestoreErrorHandler.handleFirestoreError(e, OperationType.GET, path, getAuthOrNull())
            Result.failure(e)
        }
    }

    suspend fun fetchCurrentSubscriptionOnce(): Result<ServerSubscriptionDto?> {
        val user = getAuthOrNull()?.currentUser
            ?: return Result.failure(IllegalStateException("Sign in with Google to sync subscription."))
        val path = "subscriptions/${user.uid}"
        return try {
            val db = requireFirestore()
            val snap = db.collection("subscriptions").document(user.uid).get().await()
            val dto = if (snap.exists()) {
                snap.toObject(
                    FirebaseSubscriptionDoc::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
                )?.toDto()
            } else {
                null
            }
            Result.success(dto)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FirestoreErrorHandler.handleFirestoreError(e, OperationType.GET, path, getAuthOrNull())
            Result.failure(e)
        }
    }

    suspend fun submitPendingBkashOrder(
        orderId: String,
        plan: SubscriptionPlanDto,
        bkashTrxId: String,
        senderBkashNumber: String,
        customerName: String,
        customerPhone: String,
        deviceId: String,
    ): Result<PaymentOrderDto> {
        val cleanOrderId = orderId.trim().take(80)
        val path = "payment_orders/$cleanOrderId"
        return try {
            val user = requireAuthenticatedUser()
            val db = requireFirestore()
            val cleanTrx = bkashTrxId.trim().uppercase().take(64)
            val cleanSender = senderBkashNumber.trim().take(24)
            require(cleanOrderId.isNotEmpty()) { "Invalid order ID." }
            require(cleanTrx.length >= 4) { "Enter a valid bKash Transaction ID (TrxID)." }
            require(cleanSender.length >= 8) { "Enter a valid sender bKash number." }

            val email = user.email.orEmpty().trim().take(254)
            val safeName = customerName.trim().ifBlank { user.displayName.orEmpty() }.take(120)
            val safePhone = customerPhone.trim().take(40)
            val safeDevice = deviceId.trim().take(128)

            db.collection("payment_orders").document(cleanOrderId).set(
                mapOf(
                    "orderId" to cleanOrderId,
                    "uid" to user.uid,
                    "email" to email,
                    "planId" to plan.id.take(64),
                    "planName" to plan.name.take(80),
                    "amountBdt" to plan.priceBdt.coerceIn(0, 1_000_000),
                    "bkashTrxId" to cleanTrx,
                    "senderBkashNumber" to cleanSender,
                    "customerName" to safeName,
                    "customerPhone" to safePhone,
                    "deviceId" to safeDevice,
                    "status" to "PENDING",
                    "adminNote" to "",
                    "issuedCodeMasked" to "",
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            ).await()

            val now = System.currentTimeMillis()
            Result.success(
                PaymentOrderDto(
                    orderId = cleanOrderId,
                    planId = plan.id,
                    planName = plan.name,
                    amountBdt = plan.priceBdt,
                    bkashTrxId = cleanTrx,
                    senderBkashNumber = cleanSender,
                    customerName = safeName,
                    customerPhone = safePhone,
                    deviceId = safeDevice,
                    status = "PENDING",
                    createdAtMillis = now,
                    updatedAtMillis = now,
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FirestoreErrorHandler.handleFirestoreError(e, OperationType.CREATE, path, getAuthOrNull())
            Result.failure(e)
        }
    }

    /**
     * Atomically validates and redeems a one-time activation code via a Firestore transaction.
     * Security Rules enforce:
     * - Code exists by exact SHA-256 hash
     * - Code is ACTIVE, unused, and unexpired
     * - Code transitions atomically to USED with usedByUid == auth.uid
     * - User subscription expiry and plan match the redeemed code strictly
     * - Activation record, redemption history, and audit log commit in the same transaction
     */
    suspend fun redeemActivationCode(
        rawCode: String,
        deviceId: String,
        customerName: String,
        customerPhone: String,
    ): Result<ServerSubscriptionDto> {
        val normalized = CreditCodeCrypto.normalizeCode(rawCode)
        if (normalized.length < 8) {
            return Result.failure(IllegalArgumentException("Enter a valid activation code (e.g., UNIPHONE-XXXX-XXXX-XXXX)."))
        }
        val codeHash = CreditCodeCrypto.sha256Hex(normalized)
        val path = "credit_codes/$codeHash"

        return try {
            val user = requireAuthenticatedUser()
            val db = requireFirestore()
            val email = user.email?.trim()?.take(254)?.ifBlank { "${user.uid}@uniphone.local" }
                ?: "${user.uid}@uniphone.local"
            val safeName = customerName.trim().ifBlank { user.displayName.orEmpty() }.take(120)
            val safePhone = customerPhone.trim().take(40)
            val safeDevice = deviceId.trim().take(128)

            val codeRef = db.collection("credit_codes").document(codeHash)
            val subRef = db.collection("subscriptions").document(user.uid)
            val actRef = db.collection("activation_records").document(codeHash)
            val histRef = db.collection("redemption_history").document(codeHash)
            val logRef = db.collection("audit_logs").document("redeem_$codeHash")

            val activatedSub = db.runTransaction { tx ->
                val codeSnap = tx.get(codeRef)
                if (!codeSnap.exists()) {
                    throw IllegalArgumentException("Invalid activation code. Please check the code and try again.")
                }
                val codeDoc = codeSnap.toObject(
                    FirebaseCreditCodeDoc::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
                ) ?: throw IllegalStateException("Activation code data is unreadable.")

                val now = System.currentTimeMillis()
                when {
                    codeDoc.status.equals("USED", ignoreCase = true) || codeDoc.usedByUid.isNotBlank() ->
                        throw IllegalStateException("This activation code has already been used.")
                    codeDoc.status.equals("REVOKED", ignoreCase = true) ->
                        throw IllegalStateException("This activation code has been revoked by the administrator.")
                    codeDoc.expiresAtMillis > 0L && codeDoc.expiresAtMillis <= now ->
                        throw IllegalStateException("This activation code has expired.")
                    !codeDoc.status.equals("ACTIVE", ignoreCase = true) ->
                        throw IllegalStateException("This activation code is no longer active.")
                }

                val existingSubSnap = tx.get(subRef)
                val existingSub = if (existingSubSnap.exists()) {
                    existingSubSnap.toObject(
                        FirebaseSubscriptionDoc::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
                    )
                } else {
                    null
                }

                val baseMillis = if (existingSub != null && existingSub.expiresAtMillis > now) {
                    existingSub.expiresAtMillis
                } else {
                    now
                }
                val newExpiresAtMillis = if (codeDoc.lifetime) {
                    0L
                } else {
                    baseMillis + (codeDoc.durationDays.coerceAtLeast(1) * 86_400_000L)
                }

                tx.update(
                    codeRef,
                    mapOf(
                        "status" to "USED",
                        "usedByUid" to user.uid,
                        "usedByEmail" to email,
                        "usedByDeviceId" to safeDevice,
                        "usedAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                )

                tx.set(
                    subRef,
                    mapOf(
                        "uid" to user.uid,
                        "email" to email,
                        "customerName" to safeName,
                        "customerPhone" to safePhone,
                        "deviceId" to safeDevice,
                        "planId" to codeDoc.planId,
                        "planName" to codeDoc.planName,
                        "lifetime" to codeDoc.lifetime,
                        "status" to "ACTIVE",
                        "revoked" to false,
                        "revokeReason" to "",
                        "lastCodeHash" to codeHash,
                        "lastCodeMasked" to codeDoc.codeMasked,
                        "orderId" to codeDoc.orderId,
                        "expiresAtMillis" to newExpiresAtMillis,
                        "activatedAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                )

                tx.set(
                    actRef,
                    mapOf(
                        "uid" to user.uid,
                        "email" to email,
                        "customerName" to safeName,
                        "customerPhone" to safePhone,
                        "deviceId" to safeDevice,
                        "planId" to codeDoc.planId,
                        "planName" to codeDoc.planName,
                        "lifetime" to codeDoc.lifetime,
                        "durationDays" to codeDoc.durationDays,
                        "codeHash" to codeHash,
                        "codeMasked" to codeDoc.codeMasked,
                        "orderId" to codeDoc.orderId,
                        "status" to "ACTIVATED",
                        "expiresAtMillis" to newExpiresAtMillis,
                        "activatedAt" to FieldValue.serverTimestamp(),
                    )
                )

                tx.set(
                    histRef,
                    mapOf(
                        "uid" to user.uid,
                        "email" to email,
                        "codeHash" to codeHash,
                        "codeMasked" to codeDoc.codeMasked,
                        "planId" to codeDoc.planId,
                        "planName" to codeDoc.planName,
                        "lifetime" to codeDoc.lifetime,
                        "durationDays" to codeDoc.durationDays,
                        "deviceId" to safeDevice,
                        "expiresAtMillis" to newExpiresAtMillis,
                        "source" to "CODE_REDEMPTION",
                        "redeemedAt" to FieldValue.serverTimestamp(),
                    )
                )

                tx.set(
                    logRef,
                    mapOf(
                        "action" to "CODE_REDEEMED",
                        "actorUid" to user.uid,
                        "actorEmail" to email,
                        "targetId" to codeHash,
                        "summary" to "Redeemed ${codeDoc.codeMasked} for ${codeDoc.planName}",
                        "createdAt" to FieldValue.serverTimestamp(),
                    )
                )

                ServerSubscriptionDto(
                    id = user.uid,
                    deviceId = safeDevice,
                    customerName = safeName.ifBlank { email },
                    customerPhone = safePhone,
                    planId = codeDoc.planId,
                    planName = codeDoc.planName,
                    isLifetime = codeDoc.lifetime,
                    status = "ACTIVE",
                    effectiveStatus = "ACTIVE",
                    activatedAtMillis = now,
                    expiresAtMillis = if (codeDoc.lifetime) null else newExpiresAtMillis,
                    activationCodeMasked = codeDoc.codeMasked,
                    orderId = codeDoc.orderId,
                    updatedAtMillis = now,
                )
            }.await()

            Result.success(activatedSub)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FirestoreErrorHandler.handleFirestoreError(e, OperationType.WRITE, path, getAuthOrNull())
            Result.failure(e)
        }
    }

    // =========================================================================
    // Server-Verified Administrator Control Room Operations
    // =========================================================================

    /**
     * Verifies administrator authority directly against Cloud Firestore Security Rules.
     * NEVER trusts a client-side admin flag — attempts a real privileged read on `audit_logs`
     * and bootstraps the owner's `administrators/{uid}` + default `premium_plans` if allowed by rules.
     */
    suspend fun verifyAdminAccessAndBootstrap(): Result<FirebaseAdministratorDoc> {
        val path = "administrators"
        return try {
            val user = requireAuthenticatedUser()
            val db = requireFirestore()

            // Privileged server check: only verified admins can list audit_logs
            db.collection("audit_logs").limit(1).get().await()

            val adminRef = db.collection("administrators").document(user.uid)
            val adminSnap = adminRef.get().await()
            val email = user.email?.trim()?.take(254)?.ifBlank { "${user.uid}@uniphone.local" }
                ?: "${user.uid}@uniphone.local"
            val displayName = user.displayName.orEmpty().trim().ifBlank { "Administrator" }.take(120)

            if (!adminSnap.exists()) {
                adminRef.set(
                    mapOf(
                        "uid" to user.uid,
                        "email" to email,
                        "displayName" to displayName,
                        "role" to "OWNER",
                        "active" to true,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                ).await()
            }

            // Ensure default BDT plans & payment config exist on first Control Room launch
            val plansSnap = db.collection("premium_plans").limit(1).get().await()
            if (plansSnap.isEmpty) {
                seedDefaultPlansAndConfig(db)
            }

            val updatedSnap = adminRef.get().await()
            val adminDoc = updatedSnap.toObject(
                FirebaseAdministratorDoc::class.java,
                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
            ) ?: FirebaseAdministratorDoc(
                id = user.uid,
                uid = user.uid,
                email = email,
                displayName = displayName,
                role = "OWNER",
                active = true,
            )
            Result.success(adminDoc)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FirestoreErrorHandler.handleFirestoreError(e, OperationType.GET, path, getAuthOrNull())
            Result.failure(e)
        }
    }

    private suspend fun seedDefaultPlansAndConfig(db: FirebaseFirestore) {
        val batch = db.batch()
        DefaultSubscriptionCatalog.plans.forEachIndexed { idx, plan ->
            batch.set(
                db.collection("premium_plans").document(plan.id),
                mapOf(
                    "name" to plan.name,
                    "priceBdt" to plan.priceBdt,
                    "durationLabel" to plan.durationLabel,
                    "durationDays" to (plan.durationDays ?: 0),
                    "lifetime" to plan.isLifetime,
                    "badge" to plan.badge,
                    "active" to true,
                    "sortOrder" to idx,
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            )
        }
        batch.set(
            db.collection("app_configuration").document("default"),
            mapOf(
                "bkashNumber" to BkashPaymentConfig.DEFAULT_BKASH_NUMBER,
                "bkashPaymentType" to "Manual Send Money",
                "whatsappIntlNumber" to BkashPaymentConfig.DEFAULT_WHATSAPP_INTL,
                "supportEmail" to "ishawon428@gmail.com",
                "premiumEnabled" to true,
                "updatedAt" to FieldValue.serverTimestamp(),
            )
        )
        batch.commit().await()
    }

    suspend fun loadAdminControlRoomSnapshot(): Result<AdminControlRoomSnapshot> {
        return try {
            requireAuthenticatedUser()
            val db = requireFirestore()
            val now = System.currentTimeMillis()

            val usersSnap = db.collection("users").get().await()
            val plansSnap = db.collection("premium_plans").orderBy("sortOrder", Query.Direction.ASCENDING).get().await()
            val codesSnap = db.collection("credit_codes").get().await()
            val vaultSnap = db.collection("admin_code_vault").get().await()
            val subsSnap = db.collection("subscriptions").get().await()
            val ordersSnap = db.collection("payment_orders").get().await()
            val redemptionsSnap = db.collection("redemption_history").get().await()
            val logsSnap = db.collection("audit_logs").get().await()

            val users = usersSnap.documents.mapNotNull {
                it.toObject(FirebaseUserProfileDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            }

            val plans = plansSnap.documents.mapNotNull {
                it.toObject(FirebasePremiumPlanDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)?.toDto()
            }.ifEmpty { DefaultSubscriptionCatalog.plans }

            val plaintextByHash = vaultSnap.documents.associate { doc ->
                val v = doc.toObject(FirebaseAdminCodeVaultDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                doc.id to (v?.codePlaintext ?: "")
            }

            val codeRows = codesSnap.documents.mapNotNull { doc ->
                val c = doc.toObject(FirebaseCreditCodeDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    ?: return@mapNotNull null
                val plain = plaintextByHash[doc.id].orEmpty()
                AdminCreditRow(
                    codeHash = doc.id,
                    displayCode = plain.ifBlank { c.codeMasked },
                    isPlaintextAvailable = plain.isNotBlank(),
                    planId = c.planId,
                    planName = c.planName,
                    durationDays = if (c.lifetime) null else c.durationDays,
                    lifetime = c.lifetime,
                    status = c.effectiveStatus(now),
                    createdAtMillis = c.createdAt?.toDate()?.time ?: 0L,
                    codeExpiresAtMillis = c.expiresAtMillis.takeIf { it > 0L },
                    orderId = c.orderId,
                    customerName = c.customerName,
                    customerPhone = c.customerPhone,
                    usedByEmail = c.usedByEmail,
                    redeemedAtMillis = c.usedAt?.toDate()?.time,
                    batchId = c.batchId,
                )
            }.sortedByDescending { it.createdAtMillis }

            val subs = subsSnap.documents.mapNotNull {
                it.toObject(FirebaseSubscriptionDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)?.toDto(now)
            }.sortedByDescending { it.updatedAtMillis }

            val orders = ordersSnap.documents.mapNotNull {
                it.toObject(FirebasePaymentOrderDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)?.toDto()
            }.sortedByDescending { it.createdAtMillis }

            val redemptions = redemptionsSnap.documents.mapNotNull {
                it.toObject(FirebaseRedemptionHistoryDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            }.sortedByDescending { it.redeemedAt?.toDate()?.time ?: 0L }

            val logs = logsSnap.documents.mapNotNull {
                it.toObject(FirebaseAuditLogDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)?.toDto()
            }.sortedByDescending { it.timestampMillis }.take(150)

            val activeSubs = subs.count { it.effectiveStatus == "ACTIVE" }
            val expiredSubs = subs.count { it.effectiveStatus != "ACTIVE" }
            val lifetimeSubs = subs.count { it.effectiveStatus == "ACTIVE" && it.isLifetime }
            val usedCodes = codeRows.count { it.status == "USED" }
            val unusedActiveCodes = codeRows.count { it.status == "ACTIVE" }
            val expiredOrRevokedCodes = codeRows.count { it.status == "EXPIRED" || it.status == "REVOKED" }
            val pendingOrders = orders.count { it.status.equals("PENDING", ignoreCase = true) }

            val metrics = ControlRoomDashboardMetrics(
                totalUsers = maxOf(users.size, subs.size),
                totalPremiumUsers = subs.size,
                activePremiumUsers = activeSubs,
                expiredPremiumUsers = expiredSubs,
                lifetimePremiumUsers = lifetimeSubs,
                totalGeneratedCodes = codeRows.size,
                usedCodes = usedCodes,
                unusedActiveCodes = unusedActiveCodes,
                expiredOrRevokedCodes = expiredOrRevokedCodes,
                pendingPaymentOrders = pendingOrders,
            )

            Result.success(
                AdminControlRoomSnapshot(
                    metrics = metrics,
                    plans = plans,
                    codes = codeRows,
                    subscriptions = subs,
                    users = users,
                    orders = orders,
                    redemptions = redemptions,
                    auditLogs = logs,
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FirestoreErrorHandler.handleFirestoreError(e, OperationType.LIST, "control_room_snapshot", getAuthOrNull())
            Result.failure(e)
        }
    }

    suspend fun adminGenerateCreditCodes(
        plan: SubscriptionPlanDto,
        quantity: Int,
        validityHours: Int,
        customDurationDays: Int? = null,
        customLifetime: Boolean? = null,
        orderId: String = "",
        customerName: String = "",
        customerPhone: String = "",
    ): Result<List<GeneratedCreditItem>> {
        val path = "credit_codes"
        return try {
            val admin = requireAuthenticatedUser()
            val db = requireFirestore()
            val count = quantity.coerceIn(1, 25)
            val lifetime = customLifetime ?: plan.isLifetime
            val durationDays = if (lifetime) 0 else (customDurationDays ?: plan.durationDays ?: 30).coerceIn(1, 36500)
            val hours = validityHours.coerceIn(0, 87600)
            val expiresAtMillis = if (hours > 0) System.currentTimeMillis() + hours * 3_600_000L else 0L
            val batchId = "BATCH-${System.currentTimeMillis()}"
            val adminEmail = admin.email.orEmpty().trim().take(254)
            val cleanOrderId = orderId.trim().take(80)
            val cleanCustomerName = customerName.trim().take(120)
            val cleanCustomerPhone = customerPhone.trim().take(40)

            val generated = mutableListOf<GeneratedCreditItem>()
            val batch = db.batch()

            repeat(count) {
                val rawCode = CreditCodeCrypto.generateActivationCode()
                val codeHash = CreditCodeCrypto.sha256Hex(rawCode)
                val masked = CreditCodeCrypto.maskCode(rawCode)

                batch.set(
                    db.collection("credit_codes").document(codeHash),
                    mapOf(
                        "codeMasked" to masked,
                        "planId" to plan.id.take(64),
                        "planName" to plan.name.take(80),
                        "durationDays" to durationDays,
                        "lifetime" to lifetime,
                        "validityHours" to hours,
                        "status" to "ACTIVE",
                        "expiresAtMillis" to expiresAtMillis,
                        "batchId" to batchId,
                        "orderId" to cleanOrderId,
                        "customerName" to cleanCustomerName,
                        "customerPhone" to cleanCustomerPhone,
                        "createdByUid" to admin.uid,
                        "usedByUid" to "",
                        "usedByEmail" to "",
                        "usedByDeviceId" to "",
                        "createdAt" to FieldValue.serverTimestamp(),
                        "usedAt" to null,
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                )

                batch.set(
                    db.collection("admin_code_vault").document(codeHash),
                    mapOf(
                        "codePlaintext" to rawCode,
                        "codeMasked" to masked,
                        "planId" to plan.id.take(64),
                        "planName" to plan.name.take(80),
                        "batchId" to batchId,
                        "createdByUid" to admin.uid,
                        "createdAt" to FieldValue.serverTimestamp(),
                    )
                )

                generated.add(
                    GeneratedCreditItem(
                        codeHash = codeHash,
                        codePlaintext = rawCode,
                        codeMasked = masked,
                        planId = plan.id,
                        planName = plan.name,
                        durationDays = if (lifetime) null else durationDays,
                        lifetime = lifetime,
                        expiresAtMillis = expiresAtMillis.takeIf { it > 0L },
                        batchId = batchId,
                    )
                )
            }

            if (cleanOrderId.isNotBlank() && generated.isNotEmpty()) {
                val orderRef = db.collection("payment_orders").document(cleanOrderId)
                val orderSnap = orderRef.get().await()
                if (orderSnap.exists()) {
                    batch.update(
                        orderRef,
                        mapOf(
                            "status" to "APPROVED",
                            "issuedCodeMasked" to generated.first().codeMasked,
                            "adminNote" to "Approved & activation code issued",
                            "updatedAt" to FieldValue.serverTimestamp(),
                        )
                    )
                }
            }

            batch.set(
                db.collection("audit_logs").document("gen_${System.currentTimeMillis()}"),
                mapOf(
                    "action" to "CODE_GENERATED",
                    "actorUid" to admin.uid,
                    "actorEmail" to adminEmail,
                    "targetId" to batchId,
                    "summary" to "Generated $count ${plan.name} activation code(s)" +
                        if (cleanOrderId.isNotBlank()) " for order $cleanOrderId" else "",
                    "createdAt" to FieldValue.serverTimestamp(),
                )
            )

            batch.commit().await()
            Result.success(generated)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FirestoreErrorHandler.handleFirestoreError(e, OperationType.CREATE, path, getAuthOrNull())
            Result.failure(e)
        }
    }

    suspend fun adminRevokeCreditCode(codeHash: String): Result<Unit> {
        val path = "credit_codes/$codeHash"
        return try {
            val admin = requireAuthenticatedUser()
            val db = requireFirestore()
            val batch = db.batch()
            batch.update(
                db.collection("credit_codes").document(codeHash),
                mapOf(
                    "status" to "REVOKED",
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            )
            batch.set(
                db.collection("audit_logs").document("revoke_code_${System.currentTimeMillis()}"),
                mapOf(
                    "action" to "CODE_REVOKED",
                    "actorUid" to admin.uid,
                    "actorEmail" to admin.email.orEmpty().take(254),
                    "targetId" to codeHash.take(64),
                    "summary" to "Revoked unused activation code",
                    "createdAt" to FieldValue.serverTimestamp(),
                )
            )
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FirestoreErrorHandler.handleFirestoreError(e, OperationType.UPDATE, path, getAuthOrNull())
            Result.failure(e)
        }
    }

    suspend fun adminSavePremiumPlans(plans: List<SubscriptionPlanDto>): Result<List<SubscriptionPlanDto>> {
        val path = "premium_plans"
        return try {
            val admin = requireAuthenticatedUser()
            val db = requireFirestore()
            val batch = db.batch()
            plans.forEachIndexed { idx, plan ->
                batch.set(
                    db.collection("premium_plans").document(plan.id),
                    mapOf(
                        "name" to plan.name.trim().take(80),
                        "priceBdt" to plan.priceBdt.coerceIn(0, 1_000_000),
                        "durationLabel" to plan.durationLabel.trim().take(40),
                        "durationDays" to (plan.durationDays ?: 0).coerceIn(0, 36500),
                        "lifetime" to plan.isLifetime,
                        "badge" to plan.badge.trim().take(40),
                        "active" to plan.active,
                        "sortOrder" to idx,
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                )
            }
            batch.set(
                db.collection("audit_logs").document("plans_${System.currentTimeMillis()}"),
                mapOf(
                    "action" to "PLANS_UPDATED",
                    "actorUid" to admin.uid,
                    "actorEmail" to admin.email.orEmpty().take(254),
                    "targetId" to "premium_plans",
                    "summary" to "Updated ${plans.size} Premium plan pricing definitions",
                    "createdAt" to FieldValue.serverTimestamp(),
                )
            )
            batch.commit().await()
            Result.success(plans)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FirestoreErrorHandler.handleFirestoreError(e, OperationType.WRITE, path, getAuthOrNull())
            Result.failure(e)
        }
    }

    suspend fun adminUpdatePaymentOrderStatus(
        orderId: String,
        newStatus: String,
        adminNote: String,
    ): Result<Unit> {
        val path = "payment_orders/$orderId"
        return try {
            val admin = requireAuthenticatedUser()
            val db = requireFirestore()
            val batch = db.batch()
            batch.update(
                db.collection("payment_orders").document(orderId),
                mapOf(
                    "status" to newStatus,
                    "adminNote" to adminNote.trim().take(300),
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            )
            batch.set(
                db.collection("audit_logs").document("order_${System.currentTimeMillis()}"),
                mapOf(
                    "action" to "ORDER_$newStatus",
                    "actorUid" to admin.uid,
                    "actorEmail" to admin.email.orEmpty().take(254),
                    "targetId" to orderId.take(80),
                    "summary" to "Marked bKash order $orderId as $newStatus",
                    "createdAt" to FieldValue.serverTimestamp(),
                )
            )
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FirestoreErrorHandler.handleFirestoreError(e, OperationType.UPDATE, path, getAuthOrNull())
            Result.failure(e)
        }
    }

    suspend fun adminExtendOrUpgradeSubscription(
        targetUid: String,
        extraDays: Int,
        makeLifetime: Boolean,
    ): Result<Unit> {
        val path = "subscriptions/$targetUid"
        return try {
            val admin = requireAuthenticatedUser()
            val db = requireFirestore()
            val subRef = db.collection("subscriptions").document(targetUid)
            val snap = subRef.get().await()
            val existing = snap.toObject(
                FirebaseSubscriptionDoc::class.java,
                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
            ) ?: throw IllegalStateException("Subscription not found for user $targetUid.")

            val now = System.currentTimeMillis()
            val nextExpiry = if (makeLifetime) {
                0L
            } else {
                val base = if (existing.expiresAtMillis > now) existing.expiresAtMillis else now
                base + (extraDays.coerceAtLeast(1) * 86_400_000L)
            }

            val batch = db.batch()
            batch.update(
                subRef,
                mapOf(
                    "planId" to if (makeLifetime) "lifetime" else existing.planId,
                    "planName" to if (makeLifetime) "Lifetime Premium" else existing.planName,
                    "lifetime" to makeLifetime,
                    "status" to "ACTIVE",
                    "revoked" to false,
                    "revokeReason" to "",
                    "expiresAtMillis" to nextExpiry,
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            )
            batch.set(
                db.collection("redemption_history").document("admin_ext_${System.currentTimeMillis()}"),
                mapOf(
                    "uid" to targetUid,
                    "email" to existing.email.ifBlank { "$targetUid@uniphone.local" },
                    "codeHash" to "",
                    "codeMasked" to "ADMIN-GRANT",
                    "planId" to if (makeLifetime) "lifetime" else existing.planId,
                    "planName" to if (makeLifetime) "Lifetime Premium" else existing.planName,
                    "lifetime" to makeLifetime,
                    "durationDays" to if (makeLifetime) 0 else extraDays.coerceAtLeast(1),
                    "deviceId" to existing.deviceId,
                    "expiresAtMillis" to nextExpiry,
                    "source" to "ADMIN_EXTENSION",
                    "redeemedAt" to FieldValue.serverTimestamp(),
                )
            )
            batch.set(
                db.collection("audit_logs").document("sub_ext_${System.currentTimeMillis()}"),
                mapOf(
                    "action" to if (makeLifetime) "SUBSCRIPTION_LIFETIME" else "SUBSCRIPTION_EXTENDED",
                    "actorUid" to admin.uid,
                    "actorEmail" to admin.email.orEmpty().take(254),
                    "targetId" to targetUid.take(128),
                    "summary" to if (makeLifetime) {
                        "Upgraded ${existing.email.ifBlank { targetUid }} to Lifetime Premium"
                    } else {
                        "Extended ${existing.email.ifBlank { targetUid }} by $extraDays days"
                    },
                    "createdAt" to FieldValue.serverTimestamp(),
                )
            )
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FirestoreErrorHandler.handleFirestoreError(e, OperationType.UPDATE, path, getAuthOrNull())
            Result.failure(e)
        }
    }

    suspend fun adminRevokeSubscription(
        targetUid: String,
        reason: String = "Revoked by administrator",
    ): Result<Unit> {
        val path = "subscriptions/$targetUid"
        return try {
            val admin = requireAuthenticatedUser()
            val db = requireFirestore()
            val batch = db.batch()
            batch.update(
                db.collection("subscriptions").document(targetUid),
                mapOf(
                    "status" to "REVOKED",
                    "revoked" to true,
                    "revokeReason" to reason.trim().take(240),
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            )
            batch.set(
                db.collection("audit_logs").document("sub_rev_${System.currentTimeMillis()}"),
                mapOf(
                    "action" to "SUBSCRIPTION_REVOKED",
                    "actorUid" to admin.uid,
                    "actorEmail" to admin.email.orEmpty().take(254),
                    "targetId" to targetUid.take(128),
                    "summary" to "Revoked Premium access for $targetUid ($reason)",
                    "createdAt" to FieldValue.serverTimestamp(),
                )
            )
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FirestoreErrorHandler.handleFirestoreError(e, OperationType.UPDATE, path, getAuthOrNull())
            Result.failure(e)
        }
    }
}
