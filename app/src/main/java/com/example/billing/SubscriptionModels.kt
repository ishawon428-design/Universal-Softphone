package com.example.billing

import android.content.Context
import android.content.Intent
import android.net.Uri
import java.net.URLEncoder
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class SubscriptionPlanDto(
    val id: String,
    val name: String,
    val priceBdt: Int,
    val durationLabel: String,
    val durationDays: Int?,
    val isLifetime: Boolean,
    val badge: String = "",
    val active: Boolean = true,
) {
    val formattedPrice: String get() = "৳$priceBdt"
}

data class BkashPaymentConfig(
    val method: String = "bKash",
    val paymentNumber: String = DEFAULT_BKASH_NUMBER,
    val paymentType: String = "Manual Send Money",
    val whatsappIntlNumber: String = DEFAULT_WHATSAPP_INTL,
) {
    companion object {
        const val DEFAULT_BKASH_NUMBER = "01326202270"
        const val DEFAULT_WHATSAPP_INTL = "8801326202270"
    }
}

data class PaymentOrderDto(
    val orderId: String,
    val planId: String,
    val planName: String,
    val amountBdt: Int,
    val bkashTrxId: String,
    val senderBkashNumber: String,
    val customerName: String,
    val customerPhone: String,
    val deviceId: String,
    val status: String, // PENDING, APPROVED, REJECTED
    val createdAtMillis: Long,
    val updatedAtMillis: Long,
    val adminNote: String = "",
    val issuedCodeMasked: String? = null,
)

data class ActivationCodeDto(
    val code: String,
    val planId: String,
    val planName: String,
    val isLifetime: Boolean,
    val durationDays: Int?,
    val validityHours: Int,
    val createdAtMillis: Long,
    val codeExpiresAtMillis: Long?,
    val status: String, // ACTIVE, USED, EXPIRED, REVOKED
    val orderId: String = "",
    val customerName: String = "",
    val customerPhone: String = "",
    val redeemedAtMillis: Long? = null,
    val redeemedByDeviceId: String? = null,
)

data class ServerSubscriptionDto(
    val id: String,
    val deviceId: String,
    val customerName: String,
    val customerPhone: String,
    val planId: String,
    val planName: String,
    val isLifetime: Boolean,
    val status: String,
    val effectiveStatus: String, // ACTIVE, EXPIRED, REVOKED
    val activatedAtMillis: Long,
    val expiresAtMillis: Long?,
    val activationCodeMasked: String?,
    val orderId: String,
    val updatedAtMillis: Long,
)

data class AdminDashboardSummary(
    val totalPremiumUsers: Int = 0,
    val activeSubscriptions: Int = 0,
    val pendingPaymentRequests: Int = 0,
    val expiredSubscriptions: Int = 0,
    val lifetimeUsers: Int = 0,
)

data class AuditLogDto(
    val id: String,
    val timestampMillis: Long,
    val action: String,
    val actor: String,
    val summary: String,
)

data class PlansCatalogResponse(
    val plans: List<SubscriptionPlanDto>,
    val paymentConfig: BkashPaymentConfig,
)

data class AdminLoginResponse(
    val token: String,
    val expiresAtMillis: Long,
)

data class AdminBootstrapStatus(
    val configured: Boolean,
    val envManaged: Boolean,
)

data class RedeemActivationResponse(
    val activated: Boolean,
    val subscription: ServerSubscriptionDto,
    val message: String,
)

data class SubscriptionStatusResponse(
    val active: Boolean,
    val subscription: ServerSubscriptionDto?,
)

sealed interface SubscriptionApiResult<out T> {
    data class Success<T>(val data: T) : SubscriptionApiResult<T>
    data class BackendNotConfigured(val message: String) : SubscriptionApiResult<Nothing>
    data class Error(
        val httpCode: Int,
        val errorCode: String,
        val message: String,
    ) : SubscriptionApiResult<Nothing>
}

object DefaultSubscriptionCatalog {
    val plans: List<SubscriptionPlanDto> = listOf(
        SubscriptionPlanDto(
            id = "monthly",
            name = "Monthly Premium",
            priceBdt = 99,
            durationLabel = "1 Month",
            durationDays = 30,
            isLifetime = false,
            badge = "",
        ),
        SubscriptionPlanDto(
            id = "half_yearly",
            name = "6 Months Premium",
            priceBdt = 399,
            durationLabel = "6 Months",
            durationDays = 180,
            isLifetime = false,
            badge = "Save 33%",
        ),
        SubscriptionPlanDto(
            id = "yearly",
            name = "Yearly Premium",
            priceBdt = 699,
            durationLabel = "1 Year",
            durationDays = 365,
            isLifetime = false,
            badge = "Most Popular",
        ),
        SubscriptionPlanDto(
            id = "lifetime",
            name = "Lifetime Premium",
            priceBdt = 999,
            durationLabel = "One-Time",
            durationDays = null,
            isLifetime = true,
            badge = "Best Value",
        ),
    )

    fun generateLocalOrderId(): String {
        val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        val random = SecureRandom()
        val suffix = buildString {
            repeat(6) { append(alphabet[random.nextInt(alphabet.length)]) }
        }
        val dateStamp = SimpleDateFormat("yyMMdd", Locale.US).format(Date())
        return "UP-$dateStamp-$suffix"
    }
}

object WhatsAppPaymentHelper {
    fun buildPaymentProofMessage(
        orderId: String,
        planName: String,
        amountBdt: Int,
        bkashTrxId: String,
        senderBkashNumber: String,
        customerName: String,
        customerPhone: String,
        deviceId: String,
    ): String {
        return buildString {
            appendLine("Universal Softphone (UniPhone) — bKash Payment Proof")
            appendLine("Order ID: $orderId")
            appendLine("Selected Plan: $planName")
            appendLine("Amount Paid: ৳$amountBdt (BDT)")
            appendLine("bKash TrxID: ${bkashTrxId.trim().uppercase()}")
            appendLine("Sender bKash Number: ${senderBkashNumber.trim()}")
            if (customerName.isNotBlank()) appendLine("Customer Name: ${customerName.trim()}")
            if (customerPhone.isNotBlank()) appendLine("Contact Phone: ${customerPhone.trim()}")
            appendLine("Install ID: ${deviceId.take(12)}")
            append("Please verify my manual bKash Send Money payment and send my one-time Activation Code.")
        }
    }

    fun buildWhatsAppUri(
        whatsappIntlNumber: String,
        message: String,
    ): Uri {
        val cleanPhone = whatsappIntlNumber.filter(Char::isDigit).ifBlank { BkashPaymentConfig.DEFAULT_WHATSAPP_INTL }
        val encoded = URLEncoder.encode(message, "UTF-8")
        return Uri.parse("https://wa.me/$cleanPhone?text=$encoded")
    }

    fun openWhatsAppProof(
        context: Context,
        whatsappIntlNumber: String,
        message: String,
    ): Boolean {
        val uri = buildWhatsAppUri(whatsappIntlNumber, message)
        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }
}
