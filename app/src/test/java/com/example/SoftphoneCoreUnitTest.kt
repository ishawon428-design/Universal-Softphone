package com.example

import com.example.contacts.ContactPortability
import com.example.core.data.CallRecordEntity
import com.example.core.data.ContactEntity
import com.example.core.model.CallRoute
import com.example.core.model.RouteType
import com.example.core.model.RoutingMode
import com.example.core.model.SimSubscriptionInfo
import com.example.core.model.SipAccountConfig
import com.example.core.model.SipRegistrationState
import com.example.core.model.SipTransport
import com.example.core.security.LogRedactor
import com.example.dialer.T9Matcher
import com.example.routing.PhoneNumberFormatter
import com.example.routing.RouteDecision
import com.example.routing.SmartCallRouter
import com.example.sip.G711Codec
import com.example.sip.SipProtocol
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
        username = "1001",
        domain = "pbx.example.com",
        port = 5061,
        transport = SipTransport.TLS,
        enabled = true,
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
}
