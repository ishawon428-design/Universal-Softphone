package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.billing.BillingManager
import com.example.billing.BusinessCustomerProfile
import com.example.billing.CompanyBrandingConfig
import com.example.billing.DistributionChannel
import com.example.billing.PaymentVerificationResult
import com.example.core.data.CallQualityRecordEntity
import com.example.core.data.ContactEntity
import com.example.core.data.SipAccountEntity
import com.example.core.data.SoftphoneDatabase
import com.example.core.data.SoftphoneRepository
import com.example.core.model.AccentPalette
import com.example.core.model.RoutingMode
import com.example.core.model.SipAccountConfig
import com.example.core.model.SipTransport
import com.example.core.model.SoftphonePreferences
import com.example.core.model.ThemeMode
import com.example.core.preferences.SettingsPreferencesStore
import com.example.core.security.BackupPayload
import com.example.core.security.BackupSipProfile
import com.example.core.security.CrashGuardManager
import com.example.core.security.EncryptedBackupCrypto
import com.example.core.security.EncryptedBackupManager
import com.example.core.security.SecureCredentialStore
import com.example.telephony.SimDiscoveryManager
import com.example.telephony.SimDiscoveryState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun `read official app identity from context`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("Universal Softphone", context.getString(R.string.app_name))
        assertEquals("UniPhone", context.getString(R.string.app_short_name))
        assertEquals("Shawon Ahmed Abhi", context.getString(R.string.developer_name))
        assertEquals("One App. Every Call.", context.getString(R.string.app_tagline))
        assertEquals("com.shawon.universalsoftphone", context.packageName)
    }

    @Test
    fun `sim discovery reports permission required without inventing sims`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val manager = SimDiscoveryManager(context)
        manager.refresh()
        assertTrue(manager.state.value is SimDiscoveryState.PermissionRequired)
    }

    @Test
    fun `room database persists contacts with preferred sip account and speed dial`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, SoftphoneDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = db.contactDao()
            val insertedId = dao.upsert(
                ContactEntity(
                    name = "Alex Mercer",
                    phoneNumber = "+15550101",
                    sipUri = "sip:alex@pbx.example.com",
                    speedDialSlot = 2,
                    isFavorite = true,
                    preferredRouteType = "SIP",
                    preferredSipAccountId = 3,
                    notes = "Use Office PBX line",
                )
            )
            val all = dao.observeAllContacts().first()
            assertEquals(1, all.size)
            assertEquals("Alex Mercer", all.first().name)
            assertEquals(3, all.first().preferredSipAccountId)
            assertEquals("Alex Mercer", dao.getBySpeedDialSlot(2)?.name)
            assertNotNull(dao.observeById(insertedId).first())
        } finally {
            db.close()
        }
    }

    @Test
    fun `sip account dao supports multiple profiles with exactly one active at a time`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, SoftphoneDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val sipDao = db.sipAccountDao()
            val id1 = sipDao.upsertAndOptionallyActivate(
                SipAccountEntity(
                    id = 0,
                    profileLabel = "Office PBX",
                    username = "1001",
                    domain = "office.pbx.example",
                    port = 5061,
                    transport = "TLS",
                    enabled = true,
                    isActive = true,
                ),
                makeActive = true,
            )
            val id2 = sipDao.upsertAndOptionallyActivate(
                SipAccountEntity(
                    id = 0,
                    profileLabel = "Home VoIP",
                    username = "2002",
                    domain = "home.voip.example",
                    port = 5060,
                    transport = "UDP",
                    enabled = true,
                    isActive = false,
                ),
                makeActive = false,
            )

            assertEquals(2, sipDao.getAllAccounts().size)
            assertEquals(id1, sipDao.getActiveAccount()?.id)

            // Switch active profile to #2 and verify #1 is deactivated atomically
            sipDao.markOnlyActive(id2)
            val allAfterSwitch = sipDao.getAllAccounts()
            assertEquals(1, allAfterSwitch.count { it.isActive })
            assertEquals(id2, sipDao.getActiveAccount()?.id)
            assertFalse(allAfterSwitch.first { it.id == id1 }.isActive)
            assertTrue(allAfterSwitch.first { it.id == id2 }.isActive)
        } finally {
            db.close()
        }
    }

    @Test
    fun `call quality dao persists real call quality records and supports unavailable nulls`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, SoftphoneDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val qualityDao = db.callQualityDao()
            qualityDao.insert(
                CallQualityRecordEntity(
                    callId = "call-1@pbx.example",
                    remoteDisplay = "Alex Mercer",
                    routeLabel = "SIP • Office PBX",
                    timestampMillis = 1_700_000_000_000L,
                    durationSeconds = 95L,
                    qualityTier = "EXCELLENT",
                    codec = "PCMU/8000",
                    rttMs = 42L,
                    jitterMs = 4.5,
                    packetLossPercent = 0.0,
                    networkType = "Wi-Fi",
                    signalSummary = "-58 dBm (4/4)",
                    hadNetworkChangeWarning = false,
                    sipResponseCode = 200,
                )
            )
            qualityDao.insert(
                CallQualityRecordEntity(
                    callId = "call-2@pbx.example",
                    remoteDisplay = "Unknown SIP",
                    routeLabel = "SIP • Home VoIP",
                    timestampMillis = 1_700_000_060_000L,
                    durationSeconds = 0L,
                    qualityTier = "UNAVAILABLE",
                    codec = null,
                    rttMs = null,
                    jitterMs = null,
                    packetLossPercent = null,
                    networkType = "Cellular",
                    signalSummary = "Unavailable",
                    hadNetworkChangeWarning = true,
                    sipResponseCode = 486,
                )
            )
            val records = qualityDao.observeRecentQualityRecords().first()
            assertEquals(2, records.size)
            assertEquals("UNAVAILABLE", records[0].qualityTier)
            assertNull(records[0].rttMs)
            assertNull(records[0].jitterMs)
            assertEquals("EXCELLENT", records[1].qualityTier)
            assertEquals(42L, records[1].rttMs)

            qualityDao.deleteAll()
            assertTrue(qualityDao.observeRecentQualityRecords().first().isEmpty())
        } finally {
            db.close()
        }
    }

    @Test
    fun `encrypted backup crypto encrypts decrypts and rejects wrong passphrase or tampering`() {
        val payload = BackupPayload(
            preferences = SoftphonePreferences(
                themeMode = ThemeMode.DARK,
                accentPalette = AccentPalette.COBALT_BLUE,
                routingMode = RoutingMode.SIP_PREFERRED,
                sessionTimeoutSeconds = 60,
                maskSensitiveInfo = true,
            ),
            sipAccounts = listOf(
                BackupSipProfile(
                    config = SipAccountConfig(
                        profileLabel = "Enterprise PBX",
                        username = "3001",
                        domain = "voice.company.com",
                        port = 5061,
                        transport = SipTransport.TLS,
                        enabled = true,
                        isActive = true,
                    ),
                    encryptedOnlyPassword = "VerySecretSipPassword!",
                )
            ),
            contacts = listOf(
                ContactEntity(
                    name = "Sarah Chen",
                    phoneNumber = "+15559990001",
                    sipUri = "sip:sarah@voice.company.com",
                    isFavorite = true,
                    preferredRouteType = "SIP",
                    notes = "VIP client",
                )
            ),
        )

        val encrypted = EncryptedBackupCrypto.encrypt(payload, "StrongPassphrase!2026")
        // Verify plaintext secrets never leak into the encrypted JSON envelope
        assertFalse(encrypted.contains("VerySecretSipPassword!"))
        assertFalse(encrypted.contains("Sarah Chen"))
        assertFalse(encrypted.contains("voice.company.com"))

        val decrypted = EncryptedBackupCrypto.decrypt(encrypted, "StrongPassphrase!2026")
        assertEquals(ThemeMode.DARK, decrypted.preferences.themeMode)
        assertEquals(AccentPalette.COBALT_BLUE, decrypted.preferences.accentPalette)
        assertEquals(RoutingMode.SIP_PREFERRED, decrypted.preferences.routingMode)
        assertEquals(true, decrypted.preferences.maskSensitiveInfo)
        assertEquals(1, decrypted.sipAccounts.size)
        assertEquals("Enterprise PBX", decrypted.sipAccounts.first().config.profileLabel)
        assertEquals("VerySecretSipPassword!", decrypted.sipAccounts.first().encryptedOnlyPassword)
        assertEquals(1, decrypted.contacts.size)
        assertEquals("Sarah Chen", decrypted.contacts.first().name)
        assertTrue(decrypted.contacts.first().isFavorite)

        // Wrong passphrase must fail GCM authentication
        try {
            EncryptedBackupCrypto.decrypt(encrypted, "WrongPassphrase!2026")
            fail("Expected decryption with wrong passphrase to throw")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message!!.contains("passphrase", ignoreCase = true))
        }

        // Tampered ciphertext must fail GCM authentication
        val tampered = encrypted.replaceFirst("\"ciphertext\": \"", "\"ciphertext\": \"AA")
        try {
            EncryptedBackupCrypto.decrypt(tampered, "StrongPassphrase!2026")
            fail("Expected tampered backup to fail authentication")
        } catch (_: Exception) {
            // Expected AEAD rejection
        }
    }

    @Test
    fun `encrypted backup manager performs full room backup wipe and restore round trip`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, SoftphoneDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val credStore = SecureCredentialStore(context)
            val prefsStore = SettingsPreferencesStore(context)
            val repo = SoftphoneRepository(db, credStore, prefsStore)
            val backupMgr = EncryptedBackupManager(repo, prefsStore)

            prefsStore.setThemeMode(ThemeMode.LIGHT)
            prefsStore.setAccentPalette(AccentPalette.EMERALD_GREEN)
            prefsStore.setMaskSensitiveInfo(true)

            repo.saveSipAccount(
                SipAccountConfig(
                    profileLabel = "HQ Trunk",
                    username = "5005",
                    domain = "hq.example.org",
                    port = 5061,
                    transport = SipTransport.TLS,
                    enabled = true,
                    isActive = true,
                ),
                newPassword = null,
                makeActive = true,
            )
            repo.upsertContact(
                ContactEntity(
                    name = "Nadia Karim",
                    phoneNumber = "+15552223333",
                    sipUri = "sip:nadia@hq.example.org",
                    isFavorite = true,
                    preferredRouteType = "SIP",
                )
            )

            val encrypted = backupMgr.createEncryptedBackup("RestoreTestPass#99", includeSipPasswords = false)

            // Wipe everything and verify empty
            repo.secureWipeAllLocalData()
            assertTrue(repo.getAllContactsSnapshot().isEmpty())
            assertTrue(repo.sipAccountsFlow.first().isEmpty())

            // Restore from encrypted backup
            val summary = backupMgr.restoreEncryptedBackup(encrypted, "RestoreTestPass#99")
            assertEquals(1, summary.sipProfilesRestored)
            assertEquals(1, summary.contactsRestored)
            assertEquals(1, summary.favoritesRestored)
            assertTrue(summary.preferencesRestored)

            val restoredPrefs = prefsStore.getSnapshot()
            assertEquals(ThemeMode.LIGHT, restoredPrefs.themeMode)
            assertEquals(AccentPalette.EMERALD_GREEN, restoredPrefs.accentPalette)
            assertTrue(restoredPrefs.maskSensitiveInfo)

            val restoredContacts = repo.getAllContactsSnapshot()
            assertEquals(1, restoredContacts.size)
            assertEquals("Nadia Karim", restoredContacts.first().name)
            assertTrue(restoredContacts.first().isFavorite)
        } finally {
            db.close()
        }
    }

    @Test
    fun `billing manager persists business profile branding and honest verification errors`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, SoftphoneDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val billing = BillingManager(db.commercialAccountDao(), db.purchaseHistoryDao())

            billing.updateBusinessProfile(
                BusinessCustomerProfile(
                    organizationName = "Northstar Telecom",
                    accountEmail = "ops@northstar.example",
                    adminContactName = "Shawon Admin",
                    seatCount = 25,
                    enforceAppLockPolicy = true,
                )
            )
            billing.updateCompanyBranding(
                CompanyBrandingConfig(
                    enabled = true,
                    companyDisplayTitle = "Northstar Desk",
                    customTagline = "Global SIP Desk",
                    brandAccent = AccentPalette.INDIGO_VIOLET,
                )
            )

            val result = billing.activateLicense(
                licenseKey = "UNIP-ABCD-EFGH-1234",
                verificationEndpoint = "",
                accountEmail = "ops@northstar.example",
            )
            assertTrue(result is PaymentVerificationResult.BackendNotConfigured)

            val snapshot = billing.getEntitlementSnapshot()
            assertEquals("Northstar Telecom", snapshot.businessProfile.organizationName)
            assertEquals(25, snapshot.businessProfile.seatCount)
            assertEquals("Northstar Desk", snapshot.brandingConfig.companyDisplayTitle)
            assertEquals(AccentPalette.INDIGO_VIOLET, snapshot.brandingConfig.brandAccent)
            assertNotNull(snapshot.lastErrorMessage)

            val restoreResult = billing.restorePurchases(DistributionChannel.GOOGLE_PLAY_BILLING)
            assertTrue(restoreResult is PaymentVerificationResult.BackendNotConfigured)
        } finally {
            db.close()
        }
    }

    @Test
    fun `crash guard persists redacted local error entries without leaking secrets`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val guard = CrashGuardManager(context)
        guard.clearLogs()
        guard.recordHandledError(
            source = "SipEngine",
            message = "Register failed Authorization: Digest response=\"secret999\" password=MySipPassword!",
        )
        assertEquals(1, guard.entries.value.size)
        val logged = guard.entries.value.first().redactedMessage
        assertFalse(logged.contains("secret999"))
        assertFalse(logged.contains("MySipPassword!"))
        assertTrue(logged.contains("[REDACTED]"))
        guard.clearLogs()
        assertTrue(guard.entries.value.isEmpty())
    }

    @Test
    fun `billing manager never unlocks premium on pending bkash order and syncs active or revoked server state`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, SoftphoneDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val billing = BillingManager(db.commercialAccountDao(), db.purchaseHistoryDao())

            // Submitting a manual bKash order MUST remain pending and NEVER unlock Premium
            billing.recordPendingBkashOrder(
                com.example.billing.PaymentOrderDto(
                    orderId = "UP-261201-XYZ789",
                    planId = "yearly",
                    planName = "Yearly Premium",
                    amountBdt = 699,
                    bkashTrxId = "BK12345678",
                    senderBkashNumber = "01711223344",
                    customerName = "Test User",
                    customerPhone = "01711223344",
                    deviceId = "UPDEV-TEST1",
                    status = "PENDING",
                    createdAtMillis = System.currentTimeMillis(),
                    updatedAtMillis = System.currentTimeMillis(),
                )
            )
            val afterPending = billing.getEntitlementSnapshot()
            assertFalse(afterPending.isPremiumActive())
            assertTrue(afterPending.hasFeatureAccess(com.example.billing.PremiumFeature.ESSENTIAL_CALLING))
            assertEquals(1, billing.purchaseHistoryFlow.first().size)

            // Applying server-verified ACTIVE subscription unlocks Premium
            val now = System.currentTimeMillis()
            val activeSub = com.example.billing.ServerSubscriptionDto(
                id = "SUB-1",
                deviceId = "UPDEV-TEST1",
                customerName = "Test User",
                customerPhone = "01711223344",
                planId = "lifetime",
                planName = "Lifetime Premium",
                isLifetime = true,
                status = "ACTIVE",
                effectiveStatus = "ACTIVE",
                activatedAtMillis = now,
                expiresAtMillis = null,
                activationCodeMasked = "UNIPHONE-••••-••••-ABCD",
                orderId = "UP-261201-XYZ789",
                updatedAtMillis = now,
            )
            billing.applyServerSubscription(activeSub, "https://api.example.com")
            val afterActive = billing.getEntitlementSnapshot()
            assertTrue(afterActive.isPremiumActive())
            assertEquals(com.example.billing.PlanType.ONE_TIME_LICENSE, afterActive.planType)

            // Admin revoking subscription reverts Premium cleanly while keeping Essential Calling free
            billing.applyServerSubscription(
                activeSub.copy(status = "REVOKED", effectiveStatus = "REVOKED"),
                "https://api.example.com",
            )
            val afterRevoked = billing.getEntitlementSnapshot()
            assertFalse(afterRevoked.isPremiumActive())
            assertTrue(afterRevoked.hasFeatureAccess(com.example.billing.PremiumFeature.ESSENTIAL_CALLING))
        } finally {
            db.close()
        }
    }

    @Test
    fun `dialer view model handles contacts multi-number prompt, empty contact error, and recents callback`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, SoftphoneDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val viewModelStore = androidx.lifecycle.ViewModelStore()
        val audioController = com.example.telephony.AudioRouteController(context)
        val rtpEngine = com.example.sip.RtpAudioEngine(context)
        val sipEngine = com.example.sip.NativeSipEngine(context, audioController, rtpEngine)
        try {
            val credStore = SecureCredentialStore(context)
            val prefsStore = SettingsPreferencesStore(context)
            val repo = SoftphoneRepository(db, credStore, prefsStore)
            val simManager = SimDiscoveryManager(context)
            val cellularManager = com.example.telephony.CellularCallManager(context)
            val factory = object : androidx.lifecycle.ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T =
                    com.example.dialer.DialerViewModel(
                        repository = repo,
                        preferencesStore = prefsStore,
                        simDiscoveryManager = simManager,
                        cellularCallManager = cellularManager,
                        sipEngine = sipEngine,
                        smartCallRouter = com.example.routing.SmartCallRouter(),
                    ) as T
            }
            val vm = androidx.lifecycle.ViewModelProvider(viewModelStore, factory)[com.example.dialer.DialerViewModel::class.java]

            val receivedEvents = java.util.concurrent.CopyOnWriteArrayList<com.example.dialer.DialerEvent>()
            val collectorScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default)
            val eventJob = collectorScope.launch {
                vm.events.collect { receivedEvents.add(it) }
            }
            val stateJob = collectorScope.launch {
                vm.uiState.collect { }
            }

            try {
                // 1. Contact with no phone/SIP emits a clear error message instead of doing nothing
                vm.initiateCallForContact(ContactEntity(id = 10, name = "No Number Contact"))
                val deadline1 = System.currentTimeMillis() + 5_000L
                while (receivedEvents.none { it is com.example.dialer.DialerEvent.ShowMessage } && System.currentTimeMillis() < deadline1) {
                    org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                    Thread.sleep(25)
                }
                assertTrue(
                    receivedEvents.any { it is com.example.dialer.DialerEvent.ShowMessage && it.message.contains("No phone number") }
                )

                // 2. Contact with multiple numbers opens number selection prompt
                val multiContact = ContactEntity(
                    id = 11,
                    name = "Multi Number Contact",
                    phoneNumber = "+8801711000001",
                    additionalPhoneNumbers = "+8801811000002",
                )
                vm.initiateCallForContact(multiContact)
                val deadline2 = System.currentTimeMillis() + 5_000L
                while (vm.uiState.value.numberSelectionPrompt == null && System.currentTimeMillis() < deadline2) {
                    org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                    Thread.sleep(25)
                }
                val prompt = vm.uiState.value.numberSelectionPrompt
                assertNotNull(prompt)
                assertEquals(2, prompt!!.endpoints.size)

                // 3. Recents record with blank number emits a clear error message
                receivedEvents.clear()
                vm.initiateCallbackForRecord(
                    com.example.core.data.CallRecordEntity(number = "   ", displayName = "Unknown")
                )
                val deadline3 = System.currentTimeMillis() + 5_000L
                while (receivedEvents.none { it is com.example.dialer.DialerEvent.ShowMessage } && System.currentTimeMillis() < deadline3) {
                    org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                    Thread.sleep(25)
                }
                assertTrue(
                    receivedEvents.any { it is com.example.dialer.DialerEvent.ShowMessage && it.message.contains("unavailable") }
                )
            } finally {
                eventJob.cancel()
                stateJob.cancel()
            }
        } finally {
            viewModelStore.clear()
            sipEngine.release()
            db.close()
        }
    }

    @Test
    fun `firebase auth helper resolves generated default web client id from google services`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val clientId = com.example.firebase.FirebaseAuthHelper.resolveDefaultWebClientId(context)
        val hasGeneratedRes = context.resources.getIdentifier(
            "default_web_client_id",
            "string",
            context.packageName,
        ) != 0
        if (hasGeneratedRes) {
            assertTrue(
                "Expected generated Web OAuth Client ID ending in .apps.googleusercontent.com, got: '$clientId'",
                clientId.endsWith(".apps.googleusercontent.com"),
            )
        } else {
            assertEquals("", clientId)
        }
    }
}
