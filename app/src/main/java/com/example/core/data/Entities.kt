package com.example.core.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.example.core.model.CallDirection
import com.example.core.model.CallQualityTier
import com.example.core.model.CallStatus
import com.example.core.model.RouteType
import com.example.core.model.SipAccountConfig
import com.example.core.model.SipTransport

data class ContactEndpoint(
    val address: String,
    val label: String,
    val isSip: Boolean,
)

@Entity(
    tableName = "contacts",
    indices = [
        Index(value = ["phoneNumber"]),
        Index(value = ["sipUri"]),
        Index(value = ["speedDialSlot"]),
    ]
)
data class ContactEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val phoneNumber: String = "",
    val additionalPhoneNumbers: String = "",
    val sipUri: String = "",
    val groupName: String = "General",
    val isFavorite: Boolean = false,
    val speedDialSlot: Int? = null, // 1..9
    val photoUri: String? = null,
    val preferredRouteType: String? = null, // "SIM" or "SIP" or null (Follow Global)
    val preferredSimSubscriptionId: Int? = null,
    val preferredSipAccountId: Int? = null,
    val notes: String = "",
    val updatedAtMillis: Long = System.currentTimeMillis(),
) {
    fun allPhoneNumbers(): List<String> {
        val rawTokens = buildList {
            if (phoneNumber.isNotBlank()) addAll(phoneNumber.split(',', ';', '\n'))
            if (additionalPhoneNumbers.isNotBlank()) addAll(additionalPhoneNumbers.split(',', ';', '\n'))
        }
        val seenDigits = mutableSetOf<String>()
        val result = mutableListOf<String>()
        for (token in rawTokens) {
            val cleaned = token.trim()
            if (cleaned.isBlank()) continue
            val key = cleaned.filter { it.isDigit() || it == '+' || it == '*' || it == '#' }.ifBlank { cleaned }
            if (seenDigits.add(key)) {
                result.add(cleaned)
            }
        }
        return result
    }

    fun allCallableEndpoints(): List<ContactEndpoint> = buildList {
        val phones = allPhoneNumbers()
        phones.forEachIndexed { idx, num ->
            val lbl = if (phones.size == 1) "Phone" else if (idx == 0) "Primary Phone" else "Phone ${idx + 1}"
            add(ContactEndpoint(address = num, label = lbl, isSip = false))
        }
        val sip = sipUri.trim()
        if (sip.isNotBlank()) {
            add(ContactEndpoint(address = sip, label = "SIP URI", isSip = true))
        }
    }
}

@Entity(
    tableName = "call_records",
    indices = [
        Index(value = ["timestampMillis"]),
        Index(value = ["number"]),
    ]
)
data class CallRecordEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val number: String,
    val displayName: String? = null,
    val timestampMillis: Long = System.currentTimeMillis(),
    val durationSeconds: Long = 0,
    val direction: String = CallDirection.OUTGOING.name,
    val status: String = CallStatus.COMPLETED.name,
    val routeType: String = RouteType.SIM.name,
    val routeLabel: String = "",
    val simSubscriptionId: Int? = null,
    val sipResponseCode: Int? = null,
    val note: String = "",
    val reminderAtMillis: Long? = null,
    val reminderLabel: String? = null,
) {
    val directionEnum: CallDirection
        get() = CallDirection.entries.firstOrNull { it.name == direction } ?: CallDirection.OUTGOING

    val statusEnum: CallStatus
        get() = CallStatus.entries.firstOrNull { it.name == status } ?: CallStatus.COMPLETED

    val routeTypeEnum: RouteType
        get() = RouteType.entries.firstOrNull { it.name == routeType } ?: RouteType.SIM
}

/**
 * Stores ONLY non-secret SIP account profile metadata.
 * Supports multiple saved profiles with at most one active profile at a time (`isActive = true`).
 * The SIP password is NEVER stored in Room — it is encrypted via AndroidKeyStore AES-256-GCM
 * inside SecureCredentialStore keyed by account id.
 */
@Entity(tableName = "sip_accounts")
data class SipAccountEntity(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val profileLabel: String = "",
    val displayName: String = "",
    val username: String = "",
    val authUsername: String = "",
    val domain: String = "",
    val port: Int = 5061,
    val transport: String = SipTransport.TLS.name,
    val stunServer: String = "stun.l.google.com:19302",
    val turnServer: String = "",
    val iceEnabled: Boolean = false,
    val srtpEnabled: Boolean = false,
    val expiresSeconds: Int = 300,
    val autoRegister: Boolean = true,
    val enabled: Boolean = false,
    val isActive: Boolean = false,
) {
    fun toDomain(hasStoredPassword: Boolean): SipAccountConfig = SipAccountConfig(
        id = id,
        profileLabel = profileLabel,
        displayName = displayName,
        username = username,
        authUsername = authUsername,
        domain = domain,
        port = port,
        transport = SipTransport.entries.firstOrNull { it.name == transport } ?: SipTransport.TLS,
        stunServer = stunServer,
        turnServer = turnServer,
        iceEnabled = iceEnabled,
        srtpEnabled = srtpEnabled,
        expiresSeconds = expiresSeconds,
        autoRegister = autoRegister,
        enabled = enabled,
        isActive = isActive,
        hasStoredPassword = hasStoredPassword,
    )

    companion object {
        fun fromDomain(config: SipAccountConfig): SipAccountEntity = SipAccountEntity(
            id = config.id,
            profileLabel = config.profileLabel.trim(),
            displayName = config.displayName.trim(),
            username = config.username.trim(),
            authUsername = config.authUsername.trim(),
            domain = config.domain.trim(),
            port = config.port.coerceIn(1, 65535),
            transport = config.transport.name,
            stunServer = config.stunServer.trim(),
            turnServer = config.turnServer.trim(),
            iceEnabled = config.iceEnabled,
            srtpEnabled = config.srtpEnabled,
            expiresSeconds = config.expiresSeconds.coerceIn(60, 3600),
            autoRegister = config.autoRegister,
            enabled = config.enabled,
            isActive = config.isActive,
        )
    }
}

/**
 * Stores real, measurable post-call quality telemetry snapshots for SIP calls.
 * Null fields indicate metrics that were unavailable on the device/network — never fabricated.
 */
@Entity(
    tableName = "call_quality_history",
    indices = [Index(value = ["timestampMillis"])]
)
data class CallQualityRecordEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val callId: String = "",
    val remoteDisplay: String,
    val routeLabel: String,
    val timestampMillis: Long = System.currentTimeMillis(),
    val durationSeconds: Long = 0,
    val qualityTier: String = CallQualityTier.UNAVAILABLE.name,
    val codec: String? = null,
    val rttMs: Long? = null,
    val jitterMs: Double? = null,
    val packetLossPercent: Double? = null,
    val networkType: String = "Unavailable",
    val signalSummary: String = "Unavailable",
    val hadNetworkChangeWarning: Boolean = false,
    val sipResponseCode: Int? = null,
) {
    val tierEnum: CallQualityTier
        get() = CallQualityTier.entries.firstOrNull { it.name == qualityTier } ?: CallQualityTier.UNAVAILABLE
}

/**
 * Stores non-secret commercial license metadata, business customer profile, and company branding.
 * Never stores payment credentials, credit card numbers, or raw unmasked license secrets.
 */
@Entity(tableName = "commercial_account")
data class CommercialAccountEntity(
    @PrimaryKey val id: Int = 1,
    val edition: String = com.example.billing.EditionTier.FREE.name,
    val planType: String = com.example.billing.PlanType.FREE.name,
    val status: String = com.example.billing.SubscriptionStatus.FREE_TIER.name,
    val distributionChannel: String = com.example.billing.DistributionChannel.GOOGLE_PLAY_BILLING.name,
    val maskedLicenseKey: String? = null,
    val verificationEndpoint: String = "",
    val activatedAtMillis: Long? = null,
    val expiresAtMillis: Long? = null,
    val lastVerifiedAtMillis: Long? = null,
    val lastErrorMessage: String? = null,
    val organizationName: String = "",
    val accountEmail: String = "",
    val adminContactName: String = "",
    val seatCount: Int = 1,
    val enforceAppLockPolicy: Boolean = false,
    val enforceTlsWarningPolicy: Boolean = false,
    val defaultMaskSensitiveInfo: Boolean = false,
    val brandingEnabled: Boolean = false,
    val companyDisplayTitle: String = "",
    val customTagline: String = "",
    val brandAccent: String = com.example.core.model.AccentPalette.SIGNAL_TEAL.name,
) {
    fun toDomain(): com.example.billing.LicenseEntitlement = com.example.billing.LicenseEntitlement(
        edition = com.example.billing.EditionTier.entries.firstOrNull { it.name == edition }
            ?: com.example.billing.EditionTier.FREE,
        planType = com.example.billing.PlanType.entries.firstOrNull { it.name == planType }
            ?: com.example.billing.PlanType.FREE,
        status = com.example.billing.SubscriptionStatus.entries.firstOrNull { it.name == status }
            ?: com.example.billing.SubscriptionStatus.FREE_TIER,
        distributionChannel = com.example.billing.DistributionChannel.entries.firstOrNull { it.name == distributionChannel }
            ?: com.example.billing.DistributionChannel.GOOGLE_PLAY_BILLING,
        maskedLicenseKey = maskedLicenseKey,
        verificationEndpoint = verificationEndpoint,
        activatedAtMillis = activatedAtMillis,
        expiresAtMillis = expiresAtMillis,
        lastVerifiedAtMillis = lastVerifiedAtMillis,
        lastErrorMessage = lastErrorMessage,
        businessProfile = com.example.billing.BusinessCustomerProfile(
            organizationName = organizationName,
            accountEmail = accountEmail,
            adminContactName = adminContactName,
            seatCount = seatCount.coerceAtLeast(1),
            enforceAppLockPolicy = enforceAppLockPolicy,
            enforceTlsWarningPolicy = enforceTlsWarningPolicy,
            defaultMaskSensitiveInfo = defaultMaskSensitiveInfo,
        ),
        brandingConfig = com.example.billing.CompanyBrandingConfig(
            enabled = brandingEnabled,
            companyDisplayTitle = companyDisplayTitle,
            customTagline = customTagline,
            brandAccent = com.example.core.model.AccentPalette.entries.firstOrNull { it.name == brandAccent }
                ?: com.example.core.model.AccentPalette.SIGNAL_TEAL,
        ),
    )

    companion object {
        fun fromDomain(ent: com.example.billing.LicenseEntitlement): CommercialAccountEntity = CommercialAccountEntity(
            id = 1,
            edition = ent.edition.name,
            planType = ent.planType.name,
            status = ent.status.name,
            distributionChannel = ent.distributionChannel.name,
            maskedLicenseKey = ent.maskedLicenseKey,
            verificationEndpoint = ent.verificationEndpoint,
            activatedAtMillis = ent.activatedAtMillis,
            expiresAtMillis = ent.expiresAtMillis,
            lastVerifiedAtMillis = ent.lastVerifiedAtMillis,
            lastErrorMessage = ent.lastErrorMessage,
            organizationName = ent.businessProfile.organizationName.trim(),
            accountEmail = ent.businessProfile.accountEmail.trim(),
            adminContactName = ent.businessProfile.adminContactName.trim(),
            seatCount = ent.businessProfile.seatCount.coerceAtLeast(1),
            enforceAppLockPolicy = ent.businessProfile.enforceAppLockPolicy,
            enforceTlsWarningPolicy = ent.businessProfile.enforceTlsWarningPolicy,
            defaultMaskSensitiveInfo = ent.businessProfile.defaultMaskSensitiveInfo,
            brandingEnabled = ent.brandingConfig.enabled,
            companyDisplayTitle = ent.brandingConfig.companyDisplayTitle.trim(),
            customTagline = ent.brandingConfig.customTagline.trim(),
            brandAccent = ent.brandingConfig.brandAccent.name,
        )
    }
}

@Entity(
    tableName = "purchase_history",
    indices = [Index(value = ["timestampMillis"])]
)
data class PurchaseHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val orderId: String,
    val planType: String,
    val channel: String,
    val status: String,
    val timestampMillis: Long = System.currentTimeMillis(),
    val expiresAtMillis: Long? = null,
    val detail: String = "",
)

