package com.example.billing

import com.example.core.model.AccentPalette

enum class EditionTier(val label: String) {
    FREE("Free Edition"),
    PREMIUM("Premium Edition"),
    BUSINESS("Business / Team Edition"),
}

enum class PlanType(
    val label: String,
    val billingCycleLabel: String,
    val skuId: String,
) {
    FREE("Free Edition", "Always Free", "uniphone_free"),
    MONTHLY_SUBSCRIPTION("Premium Monthly", "Monthly Subscription", "uniphone_premium_monthly"),
    ANNUAL_SUBSCRIPTION("Premium Annual", "Annual Subscription", "uniphone_premium_annual"),
    ONE_TIME_LICENSE("Lifetime License", "One-Time License", "uniphone_lifetime_license"),
}

enum class DistributionChannel(val label: String) {
    GOOGLE_PLAY_BILLING("Google Play Billing"),
    DIRECT_LICENSE_SERVER("Direct Commercial License Server"),
}

enum class SubscriptionStatus(val label: String) {
    FREE_TIER("Free Edition Active"),
    ACTIVE("Active & Verified"),
    GRACE_PERIOD("Grace Period (Renewal Needed)"),
    EXPIRED("Expired — Reverted to Free"),
    UNVERIFIED("Unverified / Pending Backend"),
    VERIFICATION_ERROR("Verification Error"),
}

/**
 * Commercial feature access control flags.
 *
 * CRITICAL POLICY: Essential and emergency calling (SIM/eSIM dialing, primary SIP account calling,
 * incoming SIP calls, active call controls, contacts, call history, and core security) are NEVER
 * gated behind subscriptions and are always available in Free Edition.
 */
enum class PremiumFeature(
    val label: String,
    val description: String,
    val isEssentialCalling: Boolean = false,
) {
    ESSENTIAL_CALLING(
        label = "SIM/eSIM & Primary SIP Calling",
        description = "Emergency calls, cellular SIM/eSIM calls, primary SIP calling, and full in-call controls",
        isEssentialCalling = true,
    ),
    UNLIMITED_SIP_PROFILES(
        label = "Unlimited Saved SIP Profiles",
        description = "Save and switch across multiple SIP/PBX profiles beyond the primary account",
    ),
    COMPANY_BRANDING(
        label = "Company Branding Configuration",
        description = "Apply organization banner, workspace tagline, and custom brand accent",
    ),
    BUSINESS_ADMIN_CONTROLS(
        label = "Business Admin & Policy Profiles",
        description = "Organization seat tracking, admin compliance policies, and workspace defaults",
    ),
    EXTENDED_QUALITY_ANALYTICS(
        label = "Extended Call Quality Analytics",
        description = "Long-term quality archive and enterprise diagnostic exports",
    ),
    ULTRA_AUDIO_ENGINE(
        label = "Ultra Quality SIP Audio Engine",
        description = "G.722 16 kHz wideband voice, noise suppression, voice clarity EQ, adaptive jitter buffer, and PLC",
    ),
}

data class BusinessCustomerProfile(
    val organizationName: String = "",
    val accountEmail: String = "",
    val adminContactName: String = "",
    val seatCount: Int = 1,
    val enforceAppLockPolicy: Boolean = false,
    val enforceTlsWarningPolicy: Boolean = false,
    val defaultMaskSensitiveInfo: Boolean = false,
)

data class CompanyBrandingConfig(
    val enabled: Boolean = false,
    val companyDisplayTitle: String = "",
    val customTagline: String = "",
    val brandAccent: AccentPalette = AccentPalette.SIGNAL_TEAL,
)

data class LicenseEntitlement(
    val edition: EditionTier = EditionTier.FREE,
    val planType: PlanType = PlanType.FREE,
    val status: SubscriptionStatus = SubscriptionStatus.FREE_TIER,
    val distributionChannel: DistributionChannel = DistributionChannel.GOOGLE_PLAY_BILLING,
    val maskedLicenseKey: String? = null,
    val verificationEndpoint: String = "",
    val activatedAtMillis: Long? = null,
    val expiresAtMillis: Long? = null,
    val lastVerifiedAtMillis: Long? = null,
    val lastErrorMessage: String? = null,
    val businessProfile: BusinessCustomerProfile = BusinessCustomerProfile(),
    val brandingConfig: CompanyBrandingConfig = CompanyBrandingConfig(),
) {
    fun isPremiumActive(nowMillis: Long = System.currentTimeMillis()): Boolean {
        if (edition == EditionTier.FREE) return false
        if (planType == PlanType.ONE_TIME_LICENSE && status == SubscriptionStatus.ACTIVE) return true
        if (status != SubscriptionStatus.ACTIVE && status != SubscriptionStatus.GRACE_PERIOD) return false
        val exp = expiresAtMillis ?: return status == SubscriptionStatus.ACTIVE
        val graceWindowMs = 3L * 24L * 60L * 60L * 1000L // 3-day billing grace period
        return nowMillis <= (exp + graceWindowMs)
    }

    fun effectiveStatus(nowMillis: Long = System.currentTimeMillis()): SubscriptionStatus {
        if (edition == EditionTier.FREE) return SubscriptionStatus.FREE_TIER
        if (planType == PlanType.ONE_TIME_LICENSE) return status
        val exp = expiresAtMillis ?: return status
        val graceWindowMs = 3L * 24L * 60L * 60L * 1000L
        return when {
            status == SubscriptionStatus.VERIFICATION_ERROR -> SubscriptionStatus.VERIFICATION_ERROR
            nowMillis <= exp -> SubscriptionStatus.ACTIVE
            nowMillis <= exp + graceWindowMs -> SubscriptionStatus.GRACE_PERIOD
            else -> SubscriptionStatus.EXPIRED
        }
    }

    fun hasFeatureAccess(feature: PremiumFeature, nowMillis: Long = System.currentTimeMillis()): Boolean {
        // Emergency and essential calling are unconditionally unlocked at all times
        if (feature.isEssentialCalling) return true
        return isPremiumActive(nowMillis)
    }
}

sealed interface PaymentVerificationResult {
    data class Verified(
        val edition: EditionTier,
        val planType: PlanType,
        val channel: DistributionChannel,
        val maskedLicenseKey: String?,
        val orderId: String,
        val expiresAtMillis: Long?,
        val message: String,
    ) : PaymentVerificationResult

    data class BackendNotConfigured(
        val channel: DistributionChannel,
        val reason: String,
    ) : PaymentVerificationResult

    data class Failed(
        val code: String,
        val reason: String,
    ) : PaymentVerificationResult
}
