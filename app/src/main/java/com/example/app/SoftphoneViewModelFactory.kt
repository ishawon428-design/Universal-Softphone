package com.example.app

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.example.contacts.ContactsViewModel
import com.example.dialer.DialerViewModel
import com.example.incall.InCallViewModel
import com.example.recents.RecentsViewModel
import com.example.settings.SettingsViewModel

class SoftphoneViewModelFactory(
    private val appContext: Context,
    private val container: AppContainer,
) : ViewModelProvider.Factory {

    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T = when {
        modelClass.isAssignableFrom(DialerViewModel::class.java) -> DialerViewModel(
            repository = container.repository,
            preferencesStore = container.preferencesStore,
            simDiscoveryManager = container.simDiscoveryManager,
            cellularCallManager = container.cellularCallManager,
            sipEngine = container.sipEngine,
            smartCallRouter = container.smartCallRouter,
        ) as T

        modelClass.isAssignableFrom(ContactsViewModel::class.java) -> ContactsViewModel(
            repository = container.repository,
            simDiscoveryManager = container.simDiscoveryManager,
            callReminderScheduler = container.callReminderScheduler,
        ) as T

        modelClass.isAssignableFrom(RecentsViewModel::class.java) -> RecentsViewModel(
            repository = container.repository,
            callReminderScheduler = container.callReminderScheduler,
        ) as T

        modelClass.isAssignableFrom(InCallViewModel::class.java) -> InCallViewModel(
            sipEngine = container.sipEngine,
            audioQualityManager = container.audioQualityManager,
            diagnosticsCollector = container.diagnosticsCollector,
            postCallSummary = container.lastPostCallSummary,
            onDismissPostCallSummary = container::dismissPostCallSummary,
        ) as T

        modelClass.isAssignableFrom(SettingsViewModel::class.java) -> SettingsViewModel(
            appContext = appContext,
            repository = container.repository,
            preferencesStore = container.preferencesStore,
            credentialStore = container.credentialStore,
            simDiscoveryManager = container.simDiscoveryManager,
            sipEngine = container.sipEngine,
            diagnosticsCollector = container.diagnosticsCollector,
            encryptedBackupManager = container.encryptedBackupManager,
            crashGuardManager = container.crashGuardManager,
            billingManager = container.billingManager,
        ) as T

        modelClass.isAssignableFrom(com.example.billing.SubscriptionViewModel::class.java) -> com.example.billing.SubscriptionViewModel(
            billingManager = container.billingManager,
            credentialStore = container.credentialStore,
            firebaseRepository = container.firebasePremiumRepository,
        ) as T

        else -> throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
    }
}
