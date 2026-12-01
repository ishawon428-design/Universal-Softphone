package com.example.billing

import com.example.core.data.CommercialAccountDao
import com.example.core.data.CommercialAccountEntity
import com.example.core.data.PurchaseHistoryDao
import com.example.core.data.PurchaseHistoryEntity
import com.example.core.model.AccentPalette
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Commercial monetization repository completely decoupled from SIP and SIM calling engines.
 * Never interrupts active calls and never unlocks premium entitlements without real server
 * or store verification.
 */
class BillingManager(
    private val commercialDao: CommercialAccountDao,
    private val purchaseHistoryDao: PurchaseHistoryDao,
    private val verifier: LicenseVerifier = NetworkLicenseVerifier(),
) {
    val entitlementFlow: Flow<LicenseEntitlement> = commercialDao.observeAccount().map { entity ->
        entity?.toDomain() ?: LicenseEntitlement()
    }

    val purchaseHistoryFlow: Flow<List<PurchaseHistoryEntity>> = purchaseHistoryDao.observeAllPurchases()

    suspend fun getEntitlementSnapshot(): LicenseEntitlement =
        commercialDao.getAccount()?.toDomain() ?: LicenseEntitlement()

    suspend fun activateLicense(
        licenseKey: String,
        verificationEndpoint: String,
        accountEmail: String?,
    ): PaymentVerificationResult {
        val current = getEntitlementSnapshot()
        val result = verifier.verifyLicenseKey(licenseKey, verificationEndpoint, accountEmail)
        val now = System.currentTimeMillis()
        when (result) {
            is PaymentVerificationResult.Verified -> {
                val updated = current.copy(
                    edition = result.edition,
                    planType = result.planType,
                    status = SubscriptionStatus.ACTIVE,
                    distributionChannel = result.channel,
                    maskedLicenseKey = result.maskedLicenseKey,
                    verificationEndpoint = verificationEndpoint.trim(),
                    activatedAtMillis = now,
                    expiresAtMillis = result.expiresAtMillis,
                    lastVerifiedAtMillis = now,
                    lastErrorMessage = null,
                )
                commercialDao.upsert(CommercialAccountEntity.fromDomain(updated))
                purchaseHistoryDao.insert(
                    PurchaseHistoryEntity(
                        orderId = result.orderId,
                        planType = result.planType.name,
                        channel = result.channel.name,
                        status = SubscriptionStatus.ACTIVE.name,
                        timestampMillis = now,
                        expiresAtMillis = result.expiresAtMillis,
                        detail = result.message,
                    )
                )
            }
            is PaymentVerificationResult.BackendNotConfigured -> {
                val updated = current.copy(
                    verificationEndpoint = verificationEndpoint.trim(),
                    lastErrorMessage = result.reason,
                )
                commercialDao.upsert(CommercialAccountEntity.fromDomain(updated))
            }
            is PaymentVerificationResult.Failed -> {
                val updated = current.copy(
                    verificationEndpoint = verificationEndpoint.trim(),
                    lastErrorMessage = "${result.code}: ${result.reason}",
                )
                commercialDao.upsert(CommercialAccountEntity.fromDomain(updated))
            }
        }
        return result
    }

    suspend fun attemptPurchasePlan(
        planType: PlanType,
        channel: DistributionChannel,
    ): PaymentVerificationResult {
        val current = getEntitlementSnapshot()
        val result = when (channel) {
            DistributionChannel.GOOGLE_PLAY_BILLING -> verifier.queryPlayBillingStatus()
            DistributionChannel.DIRECT_LICENSE_SERVER -> PaymentVerificationResult.BackendNotConfigured(
                channel = DistributionChannel.DIRECT_LICENSE_SERVER,
                reason = "Direct checkout for ${planType.label} requires your commercial billing portal. Purchase a license key externally and activate it via your HTTPS verification endpoint.",
            )
        }
        val msg = when (result) {
            is PaymentVerificationResult.BackendNotConfigured -> result.reason
            is PaymentVerificationResult.Failed -> "${result.code}: ${result.reason}"
            is PaymentVerificationResult.Verified -> null
        }
        if (msg != null) {
            commercialDao.upsert(
                CommercialAccountEntity.fromDomain(
                    current.copy(distributionChannel = channel, lastErrorMessage = msg)
                )
            )
        }
        return result
    }

    suspend fun restorePurchases(channel: DistributionChannel): PaymentVerificationResult {
        val current = getEntitlementSnapshot()
        val result = when (channel) {
            DistributionChannel.GOOGLE_PLAY_BILLING -> verifier.queryPlayBillingStatus()
            DistributionChannel.DIRECT_LICENSE_SERVER -> verifier.restoreDirectLicenses(
                verificationEndpoint = current.verificationEndpoint,
                accountEmail = current.businessProfile.accountEmail,
            )
        }
        val msg = when (result) {
            is PaymentVerificationResult.BackendNotConfigured -> result.reason
            is PaymentVerificationResult.Failed -> "${result.code}: ${result.reason}"
            is PaymentVerificationResult.Verified -> null
        }
        if (msg != null) {
            commercialDao.upsert(
                CommercialAccountEntity.fromDomain(current.copy(lastErrorMessage = msg))
            )
        }
        return result
    }

    suspend fun updateBusinessProfile(profile: BusinessCustomerProfile) {
        val current = getEntitlementSnapshot()
        commercialDao.upsert(
            CommercialAccountEntity.fromDomain(
                current.copy(businessProfile = profile)
            )
        )
    }

    suspend fun updateCompanyBranding(branding: CompanyBrandingConfig) {
        val current = getEntitlementSnapshot()
        commercialDao.upsert(
            CommercialAccountEntity.fromDomain(
                current.copy(brandingConfig = branding)
            )
        )
    }

    suspend fun updateVerificationEndpoint(endpoint: String, channel: DistributionChannel) {
        val current = getEntitlementSnapshot()
        commercialDao.upsert(
            CommercialAccountEntity.fromDomain(
                current.copy(
                    verificationEndpoint = endpoint.trim(),
                    distributionChannel = channel,
                )
            )
        )
    }

    suspend fun clearLastError() {
        val current = getEntitlementSnapshot()
        commercialDao.upsert(
            CommercialAccountEntity.fromDomain(current.copy(lastErrorMessage = null))
        )
    }

    suspend fun applyServerSubscription(
        sub: ServerSubscriptionDto?,
        verificationEndpoint: String,
    ) {
        val current = getEntitlementSnapshot()
        val now = System.currentTimeMillis()
        if (sub == null) {
            // Server has no active subscription for this device
            if (current.distributionChannel == DistributionChannel.DIRECT_LICENSE_SERVER &&
                current.edition != EditionTier.FREE
            ) {
                commercialDao.upsert(
                    CommercialAccountEntity.fromDomain(
                        current.copy(
                            edition = EditionTier.FREE,
                            planType = PlanType.FREE,
                            status = SubscriptionStatus.EXPIRED,
                            lastVerifiedAtMillis = now,
                            verificationEndpoint = verificationEndpoint.trim(),
                        )
                    )
                )
            }
            return
        }

        val mappedPlan = when {
            sub.isLifetime || sub.planId.equals("lifetime", ignoreCase = true) -> PlanType.ONE_TIME_LICENSE
            sub.planId.equals("yearly", ignoreCase = true) || sub.planId.equals("half_yearly", ignoreCase = true) -> PlanType.ANNUAL_SUBSCRIPTION
            else -> PlanType.MONTHLY_SUBSCRIPTION
        }

        val effective = sub.effectiveStatus.uppercase()
        val mappedStatus = when (effective) {
            "ACTIVE" -> SubscriptionStatus.ACTIVE
            "REVOKED" -> SubscriptionStatus.EXPIRED
            "EXPIRED" -> SubscriptionStatus.EXPIRED
            else -> SubscriptionStatus.UNVERIFIED
        }
        val mappedEdition = if (mappedStatus == SubscriptionStatus.ACTIVE) EditionTier.PREMIUM else EditionTier.FREE

        val updated = current.copy(
            edition = mappedEdition,
            planType = if (mappedEdition == EditionTier.PREMIUM) mappedPlan else PlanType.FREE,
            status = mappedStatus,
            distributionChannel = DistributionChannel.DIRECT_LICENSE_SERVER,
            maskedLicenseKey = sub.activationCodeMasked ?: current.maskedLicenseKey,
            verificationEndpoint = verificationEndpoint.trim(),
            activatedAtMillis = sub.activatedAtMillis.takeIf { it > 0L } ?: current.activatedAtMillis,
            expiresAtMillis = sub.expiresAtMillis,
            lastVerifiedAtMillis = now,
            lastErrorMessage = if (effective == "REVOKED") "Subscription was revoked by administrator." else null,
        )
        commercialDao.upsert(CommercialAccountEntity.fromDomain(updated))
    }

    suspend fun recordActivationHistory(
        orderId: String,
        planName: String,
        expiresAtMillis: Long?,
        detail: String,
    ) {
        purchaseHistoryDao.insert(
            PurchaseHistoryEntity(
                orderId = orderId.ifBlank { "ACT-${System.currentTimeMillis()}" },
                planType = planName,
                channel = "BKASH_ACTIVATION_CODE",
                status = SubscriptionStatus.ACTIVE.name,
                timestampMillis = System.currentTimeMillis(),
                expiresAtMillis = expiresAtMillis,
                detail = detail,
            )
        )
    }

    suspend fun recordPendingBkashOrder(order: PaymentOrderDto) {
        purchaseHistoryDao.insert(
            PurchaseHistoryEntity(
                orderId = order.orderId,
                planType = order.planName,
                channel = "BKASH_MANUAL",
                status = order.status,
                timestampMillis = order.createdAtMillis.takeIf { it > 0L } ?: System.currentTimeMillis(),
                expiresAtMillis = null,
                detail = "bKash ৳${order.amountBdt} • TrxID ${order.bkashTrxId} • Pending admin approval",
            )
        )
    }

    suspend fun resetToFreeEdition() {
        val current = getEntitlementSnapshot()
        commercialDao.upsert(
            CommercialAccountEntity.fromDomain(
                current.copy(
                    edition = EditionTier.FREE,
                    planType = PlanType.FREE,
                    status = SubscriptionStatus.FREE_TIER,
                    maskedLicenseKey = null,
                    activatedAtMillis = null,
                    expiresAtMillis = null,
                    lastVerifiedAtMillis = null,
                    lastErrorMessage = null,
                )
            )
        )
    }
}
