package com.example.firebase

import androidx.annotation.Keep
import com.example.billing.ActivationCodeDto
import com.example.billing.AuditLogDto
import com.example.billing.BkashPaymentConfig
import com.example.billing.PaymentOrderDto
import com.example.billing.ServerSubscriptionDto
import com.example.billing.SubscriptionPlanDto
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp
import java.security.MessageDigest
import java.security.SecureRandom

object CreditCodeCrypto {
    private const val CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    private val secureRandom = SecureRandom()

    fun normalizeCode(raw: String): String =
        raw.trim().uppercase().replace(Regex("\\s+"), "")

    fun sha256Hex(normalizedCode: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val bytes = digest.digest(normalizedCode.toByteArray(Charsets.UTF_8))
        return bytes.joinToString(separator = "") { "%02x".format(it) }
    }

    fun generateActivationCode(): String {
        val chars = CharArray(12) { CODE_ALPHABET[secureRandom.nextInt(CODE_ALPHABET.length)] }
        val s = String(chars)
        return "UNIPHONE-${s.substring(0, 4)}-${s.substring(4, 8)}-${s.substring(8, 12)}"
    }

    fun maskCode(code: String): String {
        val normalized = normalizeCode(code)
        val tail = normalized.takeLast(4).ifEmpty { "XXXX" }
        return "UNIPHONE-****-****-$tail"
    }
}

enum class CreditCodeStatus {
    ACTIVE,
    USED,
    REVOKED,
    EXPIRED;

    companion object {
        fun fromRaw(raw: String?): CreditCodeStatus =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: ACTIVE
    }
}

@Keep
@IgnoreExtraProperties
data class FirebaseUserProfileDoc(
    @DocumentId val id: String = "",
    val uid: String = "",
    val email: String = "",
    val displayName: String = "",
    val phone: String = "",
    val deviceId: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class FirebaseAdministratorDoc(
    @DocumentId val id: String = "",
    val uid: String = "",
    val email: String = "",
    val displayName: String = "",
    val role: String = "ADMIN",
    val active: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class FirebasePremiumPlanDoc(
    @DocumentId val id: String = "",
    val name: String = "",
    val priceBdt: Int = 0,
    val durationLabel: String = "",
    val durationDays: Int = 30,
    val lifetime: Boolean = false,
    val badge: String = "",
    val active: Boolean = true,
    val sortOrder: Int = 0,
    @ServerTimestamp val updatedAt: Timestamp? = null,
) {
    fun toDto(): SubscriptionPlanDto = SubscriptionPlanDto(
        id = id,
        name = name,
        priceBdt = priceBdt,
        durationLabel = durationLabel,
        durationDays = if (lifetime) null else durationDays,
        isLifetime = lifetime,
        badge = badge,
        active = active,
    )
}

@Keep
@IgnoreExtraProperties
data class FirebaseAppConfigDoc(
    @DocumentId val id: String = "",
    val bkashNumber: String = BkashPaymentConfig.DEFAULT_BKASH_NUMBER,
    val bkashPaymentType: String = "Manual Send Money",
    val whatsappIntlNumber: String = BkashPaymentConfig.DEFAULT_WHATSAPP_INTL,
    val supportEmail: String = "",
    val premiumEnabled: Boolean = true,
    @ServerTimestamp val updatedAt: Timestamp? = null,
) {
    fun toPaymentConfig(): BkashPaymentConfig = BkashPaymentConfig(
        method = "bKash",
        paymentNumber = bkashNumber.ifBlank { BkashPaymentConfig.DEFAULT_BKASH_NUMBER },
        paymentType = bkashPaymentType.ifBlank { "Manual Send Money" },
        whatsappIntlNumber = whatsappIntlNumber.ifBlank { BkashPaymentConfig.DEFAULT_WHATSAPP_INTL },
    )
}

@Keep
@IgnoreExtraProperties
data class FirebaseCreditCodeDoc(
    @DocumentId val id: String = "",
    val codeMasked: String = "",
    val planId: String = "",
    val planName: String = "",
    val durationDays: Int = 30,
    val lifetime: Boolean = false,
    val validityHours: Int = 168,
    val status: String = "ACTIVE",
    val expiresAtMillis: Long = 0L,
    val batchId: String = "",
    val orderId: String = "",
    val customerName: String = "",
    val customerPhone: String = "",
    val createdByUid: String = "",
    val usedByUid: String = "",
    val usedByEmail: String = "",
    val usedByDeviceId: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    val usedAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
) {
    fun effectiveStatus(nowMillis: Long = System.currentTimeMillis()): String {
        val base = CreditCodeStatus.fromRaw(status)
        if (base == CreditCodeStatus.ACTIVE && expiresAtMillis > 0L && expiresAtMillis <= nowMillis) {
            return CreditCodeStatus.EXPIRED.name
        }
        return base.name
    }

    fun toDto(plaintextCode: String? = null, nowMillis: Long = System.currentTimeMillis()): ActivationCodeDto =
        ActivationCodeDto(
            code = plaintextCode?.takeIf { it.isNotBlank() } ?: codeMasked,
            planId = planId,
            planName = planName,
            isLifetime = lifetime,
            durationDays = if (lifetime) null else durationDays,
            validityHours = validityHours,
            createdAtMillis = createdAt?.toDate()?.time ?: 0L,
            codeExpiresAtMillis = expiresAtMillis.takeIf { it > 0L },
            status = effectiveStatus(nowMillis),
            orderId = orderId,
            customerName = customerName,
            customerPhone = customerPhone,
            redeemedAtMillis = usedAt?.toDate()?.time,
            redeemedByDeviceId = usedByEmail.ifBlank { usedByDeviceId.ifBlank { null } },
        )
}

@Keep
@IgnoreExtraProperties
data class FirebaseAdminCodeVaultDoc(
    @DocumentId val id: String = "",
    val codePlaintext: String = "",
    val codeMasked: String = "",
    val planId: String = "",
    val planName: String = "",
    val batchId: String = "",
    val createdByUid: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class FirebaseSubscriptionDoc(
    @DocumentId val id: String = "",
    val uid: String = "",
    val email: String = "",
    val customerName: String = "",
    val customerPhone: String = "",
    val deviceId: String = "",
    val planId: String = "",
    val planName: String = "",
    val lifetime: Boolean = false,
    val status: String = "EXPIRED",
    val revoked: Boolean = false,
    val revokeReason: String = "",
    val lastCodeHash: String = "",
    val lastCodeMasked: String = "",
    val orderId: String = "",
    val expiresAtMillis: Long = 0L,
    @ServerTimestamp val activatedAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
) {
    fun effectiveStatus(nowMillis: Long = System.currentTimeMillis()): String {
        if (revoked || status.equals("REVOKED", ignoreCase = true)) return "REVOKED"
        if (lifetime && status.equals("ACTIVE", ignoreCase = true)) return "ACTIVE"
        if (status.equals("ACTIVE", ignoreCase = true) && expiresAtMillis > nowMillis) return "ACTIVE"
        return "EXPIRED"
    }

    fun toDto(nowMillis: Long = System.currentTimeMillis()): ServerSubscriptionDto = ServerSubscriptionDto(
        id = uid.ifBlank { id },
        deviceId = deviceId,
        customerName = customerName.ifBlank { email },
        customerPhone = customerPhone,
        planId = planId,
        planName = planName,
        isLifetime = lifetime,
        status = status,
        effectiveStatus = effectiveStatus(nowMillis),
        activatedAtMillis = activatedAt?.toDate()?.time ?: 0L,
        expiresAtMillis = if (lifetime) null else expiresAtMillis.takeIf { it > 0L },
        activationCodeMasked = lastCodeMasked.ifBlank { null },
        orderId = orderId,
        updatedAtMillis = updatedAt?.toDate()?.time ?: 0L,
    )
}

@Keep
@IgnoreExtraProperties
data class FirebaseRedemptionHistoryDoc(
    @DocumentId val id: String = "",
    val uid: String = "",
    val email: String = "",
    val codeHash: String = "",
    val codeMasked: String = "",
    val planId: String = "",
    val planName: String = "",
    val lifetime: Boolean = false,
    val durationDays: Int = 0,
    val deviceId: String = "",
    val expiresAtMillis: Long = 0L,
    val source: String = "CODE_REDEMPTION",
    @ServerTimestamp val redeemedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class FirebaseAuditLogDoc(
    @DocumentId val id: String = "",
    val action: String = "",
    val actorUid: String = "",
    val actorEmail: String = "",
    val targetId: String = "",
    val summary: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
) {
    fun toDto(): AuditLogDto = AuditLogDto(
        id = id,
        timestampMillis = createdAt?.toDate()?.time ?: 0L,
        action = action,
        actor = actorEmail.ifBlank { actorUid },
        summary = summary,
    )
}

@Keep
@IgnoreExtraProperties
data class FirebasePaymentOrderDoc(
    @DocumentId val id: String = "",
    val orderId: String = "",
    val uid: String = "",
    val email: String = "",
    val planId: String = "",
    val planName: String = "",
    val amountBdt: Int = 0,
    val bkashTrxId: String = "",
    val senderBkashNumber: String = "",
    val customerName: String = "",
    val customerPhone: String = "",
    val deviceId: String = "",
    val status: String = "PENDING",
    val adminNote: String = "",
    val issuedCodeMasked: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
) {
    fun toDto(): PaymentOrderDto = PaymentOrderDto(
        orderId = orderId.ifBlank { id },
        planId = planId,
        planName = planName,
        amountBdt = amountBdt,
        bkashTrxId = bkashTrxId,
        senderBkashNumber = senderBkashNumber,
        customerName = customerName.ifBlank { email },
        customerPhone = customerPhone,
        deviceId = deviceId,
        status = status,
        createdAtMillis = createdAt?.toDate()?.time ?: 0L,
        updatedAtMillis = updatedAt?.toDate()?.time ?: 0L,
        adminNote = adminNote,
        issuedCodeMasked = issuedCodeMasked.ifBlank { null },
    )
}

data class GeneratedCreditItem(
    val codeHash: String,
    val codePlaintext: String,
    val codeMasked: String,
    val planId: String,
    val planName: String,
    val durationDays: Int?,
    val lifetime: Boolean,
    val expiresAtMillis: Long?,
    val batchId: String,
)

data class ControlRoomDashboardMetrics(
    val totalUsers: Int = 0,
    val totalPremiumUsers: Int = 0,
    val activePremiumUsers: Int = 0,
    val expiredPremiumUsers: Int = 0,
    val lifetimePremiumUsers: Int = 0,
    val totalGeneratedCodes: Int = 0,
    val usedCodes: Int = 0,
    val unusedActiveCodes: Int = 0,
    val expiredOrRevokedCodes: Int = 0,
    val pendingPaymentOrders: Int = 0,
)

data class AdminCreditRow(
    val codeHash: String,
    val displayCode: String,
    val isPlaintextAvailable: Boolean,
    val planId: String,
    val planName: String,
    val durationDays: Int?,
    val lifetime: Boolean,
    val status: String,
    val createdAtMillis: Long,
    val codeExpiresAtMillis: Long?,
    val orderId: String,
    val customerName: String,
    val customerPhone: String,
    val usedByEmail: String,
    val redeemedAtMillis: Long?,
    val batchId: String,
)
