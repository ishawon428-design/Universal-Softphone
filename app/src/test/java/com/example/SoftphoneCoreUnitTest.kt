package com.example

import com.example.billing.DistributionChannel
import com.example.billing.EditionTier
import com.example.billing.LicenseEntitlement
import com.example.billing.LicenseValidationUtils
import com.example.billing.NetworkLicenseVerifier
import com.example.billing.PaymentVerificationResult
import com.example.billing.PlanType
import com.example.billing.PremiumFeature
import com.example.billing.SubscriptionStatus
import com.example.contacts.ContactDuplicateDetector
import com.example.contacts.ContactPortability
import com.example.core.data.CallRecordEntity
import com.example.core.data.ContactEntity
import com.example.core.model.CallQualityTier
import com.example.core.model.CallRoute
import com.example.core.model.RouteType
import com.example.core.model.RoutingMode
import com.example.core.model.SimSubscriptionInfo
import com.example.core.model.SipAccountConfig
import com.example.core.model.SipRegistrationState
import com.example.core.model.SipTransport
import com.example.core.quality.CallQualityCalculator
import com.example.core.security.CrashGuardManager
import com.example.core.security.LogRedactor
import com.example.core.security.SensitiveDataMasker
import com.example.dialer.T9Matcher
import com.example.routing.PhoneNumberFormatter
import com.example.routing.RouteDecision
import com.example.routing.SmartCallRouter
import com.example.sip.EventDeduplicator
import com.example.sip.G711Codec
import com.example.sip.LongCallRtpTracker
import com.example.sip.NetworkSwitchDebouncer
import com.example.sip.SipErrorExplainer
import com.example.sip.SipProtocol
import com.example.sip.SipReconnectPolicy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class SoftphoneCoreUnitTest {

    private val router = SmartCallRouter()

    private val testSim1 = SimSubscriptionInfo(
        subscriptionId = 1,
        slotIndex = 0,
        displayName = "Work Line",
        carrierName = "Carrier A",
        phoneNumber = "+15551001000",
        isEmbedded = false,
        networkTypeLabel = "5G NR",
        mccMnc = "310-410",
        isAvailable = true,
        simStateLabel = "Ready",
        phoneAccountHandleId = "1",
    )

    private val testEsim = SimSubscriptionInfo(
        subscriptionId = 2,
        slotIndex = 1,
        displayName = "Travel eSIM",
        carrierName = "Carrier B",
        phoneNumber = "+442079460958",
        isEmbedded = true,
        networkTypeLabel = "4G LTE",
        mccMnc = "234-15",
        isAvailable = true,
        simStateLabel = "Ready",
        phoneAccountHandleId = "2",
    )

    private val configuredSip = SipAccountConfig(
        id = 1,
        profileLabel = "Office PBX",
        username = "1001",
        domain = "pbx.example.com",
        port = 5061,
        transport = SipTransport.TLS,
        enabled = true,
        isActive = true,
        hasStoredPassword = true,
    )

    private val secondarySip = SipAccountConfig(
        id = 2,
        profileLabel = "Home VoIP",
        username = "2002",
        domain = "home.example.com",
        port = 5060,
        transport = SipTransport.UDP,
        enabled = true,
        isActive = false,
        hasStoredPassword = true,
    )

    @Test
    fun sipPreferredFailureNeverSilentlySwitchesToPaidSim() {
        val decision = router.resolveRoute(
            rawDestination = "+15559990000",
            routingMode = RoutingMode.SIP_PREFERRED,
            defaultSimSubId = 1,
            activeSims = listOf(testSim1, testEsim),
            sipConfig = configuredSip,
            sipRegState = SipRegistrationState.Failed(503, "Service Unavailable"),
        )
        assertTrue(decision is RouteDecision.ConfirmSipFallback)
        val fallback = decision as RouteDecision.ConfirmSipFallback
        assertEquals(2, fallback.availableSimRoutes.size)
        assertTrue(fallback.sipErrorReason.contains("503"))
    }

    @Test
    fun sipUriAlwaysRoutesViaSipAndNeverFallsBackToSim() {
        assertTrue(PhoneNumberFormatter.isSipUri("sip:alice@pbx.example.com"))
        assertTrue(PhoneNumberFormatter.isSipUri("alice@pbx.example.com"))
        assertFalse(PhoneNumberFormatter.isSipUri("+15551234567"))

        val failedDecision = router.resolveRoute(
            rawDestination = "sip:bob@pbx.example.com",
            routingMode = RoutingMode.SIM_PREFERRED,
            defaultSimSubId = 1,
            activeSims = listOf(testSim1),
            sipConfig = configuredSip,
            sipRegState = SipRegistrationState.Unregistered,
        )
        assertTrue(failedDecision is RouteDecision.NoRouteAvailable)
        assertTrue((failedDecision as RouteDecision.NoRouteAvailable).isSipOnlyDestination)

        val registeredDecision = router.resolveRoute(
            rawDestination = "bob@pbx.example.com",
            routingMode = RoutingMode.SIM_PREFERRED,
            defaultSimSubId = 1,
            activeSims = listOf(testSim1),
            sipConfig = configuredSip,
            sipRegState = SipRegistrationState.Registered(
                uri = configuredSip.sipUri,
                transport = SipTransport.TLS,
                expiresSeconds = 300,
                registeredAtMillis = 1000L,
                accountId = 1,
            ),
        )
        assertTrue(registeredDecision is RouteDecision.DirectRoute)
        val direct = registeredDecision as RouteDecision.DirectRoute
        assertTrue(direct.route is CallRoute.SipRoute)
        assertEquals("sip:bob@pbx.example.com", direct.destination)
    }

    @Test
    fun contactSpecificSimRouteOverridesGlobalMode() {
        val contact = ContactEntity(
            id = 5,
            name = "London Office",
            phoneNumber = "+442079460000",
            preferredRouteType = RouteType.SIM.name,
            preferredSimSubscriptionId = 2,
        )
        val decision = router.resolveRoute(
            rawDestination = "+442079460000",
            routingMode = RoutingMode.ASK_EVERY_TIME,
            defaultSimSubId = 1,
            activeSims = listOf(testSim1, testEsim),
            sipConfig = configuredSip,
            sipRegState = SipRegistrationState.Unregistered,
            contact = contact,
        )
        assertTrue(decision is RouteDecision.DirectRoute)
        val simRoute = (decision as RouteDecision.DirectRoute).route as CallRoute.SimRoute
        assertEquals(2, simRoute.sim.subscriptionId)
    }

    @Test
    fun contactSpecificPreferredSipAccountRequiresMatchingActiveProfile() {
        val contact = ContactEntity(
            id = 9,
            name = "Home Desk",
            phoneNumber = "+15558880000",
            preferredRouteType = RouteType.SIP.name,
            preferredSipAccountId = 2,
        )
        // Active SIP is profile #1, contact prefers profile #2 -> prompts confirmation instead of silent wrong account
        val mismatchDecision = router.resolveRoute(
            rawDestination = "+15558880000",
            routingMode = RoutingMode.SIM_PREFERRED,
            defaultSimSubId = 1,
            activeSims = listOf(testSim1),
            sipConfig = configuredSip,
            sipRegState = SipRegistrationState.Registered(
                uri = configuredSip.sipUri,
                transport = SipTransport.TLS,
                expiresSeconds = 300,
                registeredAtMillis = 1000L,
                accountId = 1,
            ),
            contact = contact,
            savedSipAccounts = listOf(configuredSip, secondarySip),
        )
        assertTrue(mismatchDecision is RouteDecision.ConfirmSipFallback)
        val fallback = mismatchDecision as RouteDecision.ConfirmSipFallback
        assertEquals(2, fallback.requiredSipAccountId)
        assertTrue(fallback.sipErrorReason.contains("Home VoIP"))

        // When profile #2 is active and registered -> routes directly via SIP #2
        val matchDecision = router.resolveRoute(
            rawDestination = "+15558880000",
            routingMode = RoutingMode.SIM_PREFERRED,
            defaultSimSubId = 1,
            activeSims = listOf(testSim1),
            sipConfig = secondarySip.copy(isActive = true),
            sipRegState = SipRegistrationState.Registered(
                uri = secondarySip.sipUri,
                transport = SipTransport.UDP,
                expiresSeconds = 300,
                registeredAtMillis = 1000L,
                accountId = 2,
            ),
            contact = contact,
            savedSipAccounts = listOf(configuredSip, secondarySip),
        )
        assertTrue(matchDecision is RouteDecision.DirectRoute)
        val sipRoute = (matchDecision as RouteDecision.DirectRoute).route as CallRoute.SipRoute
        assertEquals(2, sipRoute.accountId)
    }

    @Test
    fun sipProtocolParsesChallengeAndComputesDigestAuth() {
        val raw401 = "SIP/2.0 401 Unauthorized\r\n" +
            "Via: SIP/2.0/TLS 192.168.1.5:5061;branch=z9hG4bK-abc\r\n" +
            "Call-ID: call123@pbx.example.com\r\n" +
            "CSeq: 1 REGISTER\r\n" +
            "WWW-Authenticate: Digest realm=\"pbx.example.com\", nonce=\"dcd98b7102dd2f0e8b11d0f600bfb0c093\", qop=\"auth\", algorithm=MD5\r\n" +
            "Content-Length: 0\r\n\r\n"

        val parsed = SipProtocol.parse(raw401)
        assertNotNull(parsed)
        assertEquals(401, parsed!!.statusCode)
        assertEquals("REGISTER", parsed.cseqMethod)

        val challenge = SipProtocol.parseDigestChallenge(parsed)
        assertNotNull(challenge)
        assertEquals("pbx.example.com", challenge!!.realm)
        assertEquals("auth", challenge.qop)

        val (headerName, headerVal) = SipProtocol.buildAuthorizationHeader(
            challenge = challenge,
            username = "1001",
            password = "super-secret-password",
            method = "REGISTER",
            digestUri = "sip:pbx.example.com",
        )
        assertEquals("Authorization", headerName)
        assertTrue(headerVal.contains("username=\"1001\""))
        assertTrue(headerVal.contains("response=\""))
        assertFalse(headerVal.contains("super-secret-password"))
    }

    @Test
    fun sipProtocolBuildsValidRfc3515ReferRequest() {
        val refer = SipProtocol.buildReferRequest(
            requestUri = "sip:1002@pbx.example.com",
            transportToken = "TLS",
            contactHost = "198.51.100.5",
            contactPort = 5061,
            localAor = "sip:1001@pbx.example.com",
            localTag = "tag-local",
            remoteUri = "sip:1002@pbx.example.com",
            remoteTag = "tag-remote",
            callId = "call-refer-1@pbx.example.com",
            cseq = 3,
            referToUri = "sip:1003@pbx.example.com",
        )
        assertTrue(refer.startsWith("REFER sip:1002@pbx.example.com SIP/2.0"))
        assertTrue(refer.contains("CSeq: 3 REFER"))
        assertTrue(refer.contains("Refer-To: <sip:1003@pbx.example.com>"))
        assertTrue(refer.contains("Referred-By: <sip:1001@pbx.example.com>"))
        assertTrue(refer.contains("To: <sip:1002@pbx.example.com>;tag=tag-remote"))
    }

    @Test
    fun sipErrorExplainerCoversRfcCodesAndTransportErrors() {
        val authErr = SipErrorExplainer.explain(401, "Unauthorized")
        assertTrue(authErr.title.contains("401"))
        assertTrue(authErr.recoveryHint.contains("password", ignoreCase = true))

        val referErr = SipErrorExplainer.explain(405, "Method Not Allowed")
        assertTrue(referErr.explanation.contains("REFER", ignoreCase = true))

        val tlsErr = SipErrorExplainer.explain(null, "SSLHandshakeException: hostname mismatch")
        assertTrue(tlsErr.title.contains("TLS", ignoreCase = true))
    }

    @Test
    fun callQualityCalculatorClassifiesAllTiersAndNeverFabricatesUnavailableMetrics() {
        val (unavailableTier, _) = CallQualityCalculator.evaluateTier(
            isConnected = true,
            rttMs = null,
            jitterMs = null,
            packetLossPercent = null,
            signalLevelBars = null,
        )
        assertEquals(CallQualityTier.UNAVAILABLE, unavailableTier)

        val (excellentTier, _) = CallQualityCalculator.evaluateTier(
            isConnected = true,
            rttMs = 65L,
            jitterMs = 6.2,
            packetLossPercent = 0.2,
            signalLevelBars = 4,
        )
        assertEquals(CallQualityTier.EXCELLENT, excellentTier)

        val (goodTier, _) = CallQualityCalculator.evaluateTier(
            isConnected = true,
            rttMs = 190L,
            jitterMs = 18.0,
            packetLossPercent = 1.4,
            signalLevelBars = 3,
        )
        assertEquals(CallQualityTier.GOOD, goodTier)

        val (fairTier, fairReason) = CallQualityCalculator.evaluateTier(
            isConnected = true,
            rttMs = 310L,
            jitterMs = 35.0,
            packetLossPercent = 3.5,
            signalLevelBars = 2,
        )
        assertEquals(CallQualityTier.FAIR, fairTier)
        assertTrue(fairReason.contains("RTT"))

        val (poorTier, _) = CallQualityCalculator.evaluateTier(
            isConnected = true,
            rttMs = 520L,
            jitterMs = 80.0,
            packetLossPercent = 9.0,
            signalLevelBars = 1,
        )
        assertEquals(CallQualityTier.POOR, poorTier)

        val (offlineTier, _) = CallQualityCalculator.evaluateTier(
            isConnected = false,
            rttMs = 30L,
            jitterMs = 2.0,
            packetLossPercent = 0.0,
            signalLevelBars = 4,
        )
        assertEquals(CallQualityTier.POOR, offlineTier)
    }

    @Test
    fun duplicateContactDetectorFindsPhoneSipAndNameDuplicatesDeterministically() {
        val contacts = listOf(
            ContactEntity(id = 1, name = "Alice Primary", phoneNumber = "+1 (555) 123-4567", isFavorite = true),
            ContactEntity(id = 2, name = "Alice Copy", phoneNumber = "5551234567"),
            ContactEntity(id = 3, name = "Bob SIP 1", sipUri = "sip:bob@pbx.example.com"),
            ContactEntity(id = 4, name = "Bob SIP 2", sipUri = "BOB@pbx.example.com"),
            ContactEntity(id = 5, name = "Charlie Unique", phoneNumber = "+15559998888"),
        )
        val clusters = ContactDuplicateDetector.findDuplicateClusters(contacts)
        assertEquals(2, clusters.size)
        val phoneCluster = clusters.first { it.primary.id == 1L }
        assertEquals(listOf(2L), phoneCluster.duplicates.map { it.id })
        val sipCluster = clusters.first { it.primary.id == 3L }
        assertEquals(listOf(4L), sipCluster.duplicates.map { it.id })
    }

    @Test
    fun sdpOfferBuildAndParsePreservesMediaAndDirection() {
        val offer = SipProtocol.buildSdpOffer("203.0.113.10", 40000, "sendonly")
        val endpoint = SipProtocol.parseSdp(offer)
        assertNotNull(endpoint)
        assertEquals("203.0.113.10", endpoint!!.remoteIp)
        assertEquals(40000, endpoint.remotePort)
        assertEquals(0, endpoint.payloadType)
        assertEquals(101, endpoint.telephoneEventPayloadType)
        assertEquals("sendonly", endpoint.direction)
    }

    @Test
    fun g711UlawAndAlawRoundTripAccuracy() {
        val samples = shortArrayOf(0, 500, -500, 4000, -4000, 16000, -16000)
        for (sample in samples) {
            val ulawDecoded = G711Codec.ulawToLinear(G711Codec.linearToUlaw(sample))
            val alawDecoded = G711Codec.alawToLinear(G711Codec.linearToAlaw(sample))
            val tolerance = (abs(sample.toInt()) * 0.12).toInt().coerceAtLeast(64)
            assertTrue("u-law mismatch for $sample -> $ulawDecoded", abs(ulawDecoded - sample) <= tolerance)
            assertTrue("a-law mismatch for $sample -> $alawDecoded", abs(alawDecoded - sample) <= tolerance)
        }
    }

    @Test
    fun t9MatcherFindsContactsByKeypadSequence() {
        val contacts = listOf(
            ContactEntity(id = 1, name = "Alex Mercer", phoneNumber = "+15551112222"),
            ContactEntity(id = 2, name = "Sarah Lin", phoneNumber = "+15553334444", sipUri = "sip:sarah@pbx.example.com"),
        )
        val t9Results = T9Matcher.filterContacts(contacts, "2539") // A-L-E-X
        assertEquals(1, t9Results.size)
        assertEquals("Alex Mercer", t9Results.first().name)

        val sipResults = T9Matcher.filterContacts(contacts, "pbx.example")
        assertEquals(1, sipResults.size)
        assertEquals("Sarah Lin", sipResults.first().name)
    }

    @Test
    fun logRedactorNeverExposesCredentials() {
        val raw = "Authorization: Digest username=\"1001\", response=\"deadbeef1234\"\npassword=MySecret123"
        val redacted = LogRedactor.redactSipText(raw)
        assertFalse(redacted.contains("deadbeef1234"))
        assertFalse(redacted.contains("MySecret123"))
        assertTrue(redacted.contains("[REDACTED]"))
    }

    @Test
    fun portabilityExportsValidVCardAndCsv() {
        val vcf = ContactPortability.exportContactsToVCard(
            listOf(ContactEntity(name = "Jane Doe", phoneNumber = "+15550100", sipUri = "sip:jane@example.com"))
        )
        assertTrue(vcf.contains("BEGIN:VCARD"))
        assertTrue(vcf.contains("FN:Jane Doe"))
        assertTrue(vcf.contains("IMPP;TYPE=SIP:sip:jane@example.com"))

        val csv = ContactPortability.exportCallHistoryToCsv(
            listOf(CallRecordEntity(number = "+15550100", displayName = "Jane Doe", routeLabel = "SIM 1", durationSeconds = 42))
        )
        assertTrue(csv.contains("Timestamp,Name,Number"))
        assertTrue(csv.contains("\"Jane Doe\""))
    }

    @Test
    fun crashReportRedactionAndSensitiveMaskingProtectCredentials() {
        val rawCrash = "RuntimeException: SIP fail Authorization: Bearer eyJhbGciOiJIUzI1NiJ9.secret\n" +
            "sip:alice:SuperSecret99@pbx.example.com\n" +
            "X-License-Key: UNIP-ABCD-1234-9999\n" +
            "passphrase=BackupPass2026!"
        val sanitized = LogRedactor.redactErrorReport(rawCrash)
        assertFalse(sanitized.contains("eyJhbGciOiJIUzI1NiJ9"))
        assertFalse(sanitized.contains("SuperSecret99"))
        assertFalse(sanitized.contains("UNIP-ABCD-1234-9999"))
        assertFalse(sanitized.contains("BackupPass2026!"))
        assertTrue(sanitized.contains("[REDACTED]"))

        val entry = CrashGuardManager.sanitizeThrowable(
            threadName = "sip-io",
            throwable = IllegalStateException("Auth failed token=topsecret_abc123"),
        )
        assertFalse(entry.redactedMessage.contains("topsecret_abc123"))
        assertFalse(entry.redactedStackPreview.contains("topsecret_abc123"))

        assertEquals("sip:al•••@pbx.example.com", SensitiveDataMasker.maskPhoneOrSip("sip:alice123@pbx.example.com"))
        assertEquals("+••••6789", SensitiveDataMasker.maskPhoneOrSip("+15551236789"))
        assertEquals("203.0.•••.•••:5061", SensitiveDataMasker.maskIpAddress("203.0.113.42:5061"))
    }

    @Test
    fun commercialEntitlementAlwaysKeepsEssentialCallingFreeAndHandlesExpiryGracePeriod() {
        val now = 1_750_000_000_000L
        val freeEntitlement = LicenseEntitlement()
        assertTrue(freeEntitlement.hasFeatureAccess(PremiumFeature.ESSENTIAL_CALLING, now))
        assertFalse(freeEntitlement.hasFeatureAccess(PremiumFeature.COMPANY_BRANDING, now))
        assertEquals(SubscriptionStatus.FREE_TIER, freeEntitlement.effectiveStatus(now))

        val activePremium = LicenseEntitlement(
            edition = EditionTier.PREMIUM,
            planType = PlanType.ANNUAL_SUBSCRIPTION,
            status = SubscriptionStatus.ACTIVE,
            expiresAtMillis = now + 86_400_000L,
        )
        assertEquals(SubscriptionStatus.ACTIVE, activePremium.effectiveStatus(now))
        assertTrue(activePremium.hasFeatureAccess(PremiumFeature.COMPANY_BRANDING, now))
        assertTrue(activePremium.hasFeatureAccess(PremiumFeature.ESSENTIAL_CALLING, now))

        // Within 3-day grace window after expiry
        val inGrace = activePremium.copy(expiresAtMillis = now - 86_400_000L)
        assertEquals(SubscriptionStatus.GRACE_PERIOD, inGrace.effectiveStatus(now))
        assertTrue(inGrace.hasFeatureAccess(PremiumFeature.COMPANY_BRANDING, now))

        // Beyond 3-day grace window -> expired, premium locked, essential calling STILL unlocked
        val expired = activePremium.copy(expiresAtMillis = now - (5L * 86_400_000L))
        assertEquals(SubscriptionStatus.EXPIRED, expired.effectiveStatus(now))
        assertFalse(expired.hasFeatureAccess(PremiumFeature.COMPANY_BRANDING, now))
        assertTrue(expired.hasFeatureAccess(PremiumFeature.ESSENTIAL_CALLING, now))
    }

    @Test
    fun licenseValidationEnforcesHttpsBlocksSsrfAndVerifiesHmac() = runTest {
        assertTrue(LicenseValidationUtils.isValidLicenseKeySyntax("UNIP-ABCD-1234-WXYZ"))
        assertFalse(LicenseValidationUtils.isValidLicenseKeySyntax("bad-key"))
        assertEquals("UNIP-••••-••••-WXYZ", LicenseValidationUtils.maskLicenseKey("UNIP-ABCD-1234-WXYZ"))

        // HTTPS-only and SSRF protection
        assertTrue(LicenseValidationUtils.validateVerificationEndpoint("http://licensing.example.com/verify").isFailure)
        assertTrue(LicenseValidationUtils.validateVerificationEndpoint("https://localhost/verify").isFailure)
        assertTrue(LicenseValidationUtils.validateVerificationEndpoint("https://127.0.0.1/verify").isFailure)
        assertTrue(LicenseValidationUtils.validateVerificationEndpoint("https://192.168.1.5/verify").isFailure)
        assertTrue(LicenseValidationUtils.validateVerificationEndpoint("https://10.0.0.1/verify").isFailure)
        assertTrue(LicenseValidationUtils.validateVerificationEndpoint("https://licensing.example.com/api/verify").isSuccess)

        // HMAC-SHA256 signature verification
        val payload = """{"valid":true,"plan":"ANNUAL"}"""
        val secretBytes = "test-signing-secret".toByteArray(Charsets.UTF_8)
        val mac = javax.crypto.Mac.getInstance("HmacSHA256").apply {
            init(javax.crypto.spec.SecretKeySpec(secretBytes, "HmacSHA256"))
        }.doFinal(payload.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
        assertTrue(LicenseValidationUtils.verifyHmacSha256Signature(payload, mac, secretBytes))
        assertFalse(LicenseValidationUtils.verifyHmacSha256Signature(payload, "0000", secretBytes))

        // Honest unconfigured backend behavior (never fakes verification)
        val verifier = NetworkLicenseVerifier()
        val unconfigured = verifier.verifyLicenseKey("UNIP-ABCD-1234-WXYZ", "", "admin@acme.com")
        assertTrue(unconfigured is PaymentVerificationResult.BackendNotConfigured)

        val playStatus = verifier.queryPlayBillingStatus()
        assertTrue(playStatus is PaymentVerificationResult.BackendNotConfigured)
        assertEquals(DistributionChannel.GOOGLE_PLAY_BILLING, (playStatus as PaymentVerificationResult.BackendNotConfigured).channel)
    }

    @Test
    fun reliabilityHelpersPreventDuplicateEventsDebounceNetworkSwitchesAndHandleOfflineBackoff() {
        // Duplicate registration / incoming call suppression
        val dedup = EventDeduplicator(windowMillis = 5_000L)
        assertTrue(dedup.shouldProcess("call-abc", nowMillis = 1_000L))
        assertFalse(dedup.shouldProcess("call-abc", nowMillis = 2_500L)) // Retransmission suppressed
        assertTrue(dedup.shouldProcess("call-abc", nowMillis = 7_000L))  // Window expired

        // Network switch debouncing (Wi-Fi -> 5G rapid flaps)
        val debouncer = NetworkSwitchDebouncer(debounceWindowMs = 2_500L)
        assertTrue(debouncer.onNetworkEvent("wifi-1", nowMillis = 10_000L))
        assertFalse(debouncer.onNetworkEvent("wifi-1", nowMillis = 11_000L)) // Duplicate same-network event suppressed
        assertTrue(debouncer.onNetworkEvent("cell-2", nowMillis = 11_500L))  // Genuine network change accepted immediately
        assertFalse(debouncer.onNetworkEvent("cell-2", nowMillis = 12_000L)) // Duplicate cellular event suppressed
        assertTrue(debouncer.onNetworkEvent("cell-2", nowMillis = 14_500L))  // Accepted after debounce window

        // Offline -> reconnect exponential backoff
        val backoff0 = SipReconnectPolicy.nextDelayMs(0)
        val backoff1 = SipReconnectPolicy.nextDelayMs(1)
        val backoff10 = SipReconnectPolicy.nextDelayMs(10)
        assertTrue(backoff1 > backoff0)
        assertEquals(60_000L, backoff10)
    }

    @Test
    fun longDurationCallRtpTrackerHandles16BitSequenceWraparoundAccurately() {
        val tracker = LongCallRtpTracker()
        // Simulate 3+ hour call wrapping past 65535 -> 0 -> 5 with 2 real lost packets (65534 and 2)
        val seqs = listOf(65530, 65531, 65532, 65533, /* 65534 lost */ 65535, 0, 1, /* 2 lost */ 3, 4, 5)
        seqs.forEach { tracker.recordIncomingPacket(it) }
        assertEquals(10L, tracker.packetsReceived)
        assertEquals(2L, tracker.packetsLost)
        val lossPct = tracker.packetLossPercent()
        assertNotNull(lossPct)
        assertTrue("Expected ~16.67% loss, got $lossPct", lossPct!! in 16.0..17.5)
    }

    @Test
    fun contactMultipleEndpointsParsingAndDeduplication() {
        val multiContact = ContactEntity(
            id = 42,
            name = "Tariq Hasan",
            phoneNumber = "+8801711000000",
            additionalPhoneNumbers = "+8801811000000, +880 1711-000000, +8801911000000",
            sipUri = "sip:tariq@pbx.example.com",
        )
        val phones = multiContact.allPhoneNumbers()
        assertEquals(3, phones.size)
        assertEquals("+8801711000000", phones[0])
        assertEquals("+8801811000000", phones[1])
        assertEquals("+8801911000000", phones[2])

        val endpoints = multiContact.allCallableEndpoints()
        assertEquals(4, endpoints.size)
        assertFalse(endpoints[0].isSip)
        assertTrue(endpoints[3].isSip)
        assertEquals("sip:tariq@pbx.example.com", endpoints[3].address)

        val emptyContact = ContactEntity(id = 43, name = "Empty Contact")
        assertTrue(emptyContact.allCallableEndpoints().isEmpty())
    }

    @Test
    fun subscriptionCatalogAndBkashWhatsAppProofAndHttpsEnforcement() {
        val plans = com.example.billing.DefaultSubscriptionCatalog.plans
        assertEquals(4, plans.size)
        assertEquals(99, plans.first { it.id == "monthly" }.priceBdt)
        assertEquals(399, plans.first { it.id == "half_yearly" }.priceBdt)
        assertEquals(699, plans.first { it.id == "yearly" }.priceBdt)
        assertEquals(999, plans.first { it.id == "lifetime" }.priceBdt)
        assertTrue(plans.first { it.id == "lifetime" }.isLifetime)

        val bkashCfg = com.example.billing.BkashPaymentConfig()
        assertEquals("01326202270", bkashCfg.paymentNumber)
        assertEquals("8801326202270", bkashCfg.whatsappIntlNumber)

        val proofMsg = com.example.billing.WhatsAppPaymentHelper.buildPaymentProofMessage(
            orderId = "UP-261201-ABC123",
            planName = "Yearly Premium",
            amountBdt = 699,
            bkashTrxId = "bk9x8a7c",
            senderBkashNumber = "01711223344",
            customerName = "Shawon",
            customerPhone = "01711223344",
            deviceId = "UPDEV-1234567890",
        )
        assertTrue(proofMsg.contains("UP-261201-ABC123"))
        assertTrue(proofMsg.contains("Yearly Premium"))
        assertTrue(proofMsg.contains("৳699"))
        assertTrue(proofMsg.contains("BK9X8A7C"))
        assertTrue(proofMsg.contains("01711223344"))

        val apiClient = com.example.billing.SubscriptionApiClient()
        // Blank URL rejected
        assertTrue(apiClient.validateBaseUrl("").first == null)
        // Cleartext remote HTTP strictly rejected
        assertTrue(apiClient.validateBaseUrl("http://api.uniphone.example.com").first == null)
        // Remote HTTPS accepted
        assertEquals("https://api.uniphone.example.com", apiClient.validateBaseUrl("https://api.uniphone.example.com/").first)
        // Loopback local test server allowed
        assertEquals("http://127.0.0.1:8787", apiClient.validateBaseUrl("http://127.0.0.1:8787").first)
    }

    @Test
    fun firebaseCreditCodeCryptoAndSubscriptionStatusEvaluation() {
        val codes = (1..25).map { com.example.firebase.CreditCodeCrypto.generateActivationCode() }.toSet()
        assertEquals(25, codes.size)
        val sample = codes.first()
        assertTrue(sample.matches(Regex("^UNIPHONE-[A-Z0-9]{4}-[A-Z0-9]{4}-[A-Z0-9]{4}$")))

        val normalized = com.example.firebase.CreditCodeCrypto.normalizeCode("  ${sample.lowercase()}  ")
        assertEquals(sample, normalized)

        val hash1 = com.example.firebase.CreditCodeCrypto.sha256Hex(normalized)
        val hash2 = com.example.firebase.CreditCodeCrypto.sha256Hex(sample)
        assertEquals(64, hash1.length)
        assertEquals(hash1, hash2)
        assertTrue(hash1.matches(Regex("^[a-f0-9]{64}$")))

        val masked = com.example.firebase.CreditCodeCrypto.maskCode(sample)
        assertTrue(masked.startsWith("UNIPHONE-****-****-"))
        assertTrue(masked.endsWith(sample.takeLast(4)))

        val now = 1_800_000_000_000L
        val activeCode = com.example.firebase.FirebaseCreditCodeDoc(
            status = "ACTIVE",
            expiresAtMillis = now + 3_600_000L,
        )
        assertEquals("ACTIVE", activeCode.effectiveStatus(now))

        val expiredCode = activeCode.copy(expiresAtMillis = now - 1_000L)
        assertEquals("EXPIRED", expiredCode.effectiveStatus(now))

        val activeSub = com.example.firebase.FirebaseSubscriptionDoc(
            uid = "u1",
            status = "ACTIVE",
            lifetime = false,
            expiresAtMillis = now + 86_400_000L,
        )
        assertEquals("ACTIVE", activeSub.effectiveStatus(now))
        assertEquals("EXPIRED", activeSub.copy(expiresAtMillis = now - 1_000L).effectiveStatus(now))
        assertEquals("REVOKED", activeSub.copy(revoked = true).effectiveStatus(now))
        assertEquals("ACTIVE", activeSub.copy(lifetime = true, expiresAtMillis = 0L).effectiveStatus(now))
    }
}

