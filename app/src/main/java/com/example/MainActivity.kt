package com.example

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.ViewModelProvider
import com.example.app.SoftphoneAppShell
import com.example.app.SoftphoneViewModelFactory
import com.example.app.UniversalSoftphoneApp
import com.example.billing.SubscriptionViewModel
import com.example.contacts.ContactsViewModel
import com.example.dialer.DialerViewModel
import com.example.incall.InCallViewModel
import com.example.recents.RecentsViewModel
import com.example.settings.SettingsViewModel
import com.example.widget.SoftphoneQuickWidgetProvider

class MainActivity : ComponentActivity() {

    private val pendingRouteState = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        pendingRouteState.value = intent?.getStringExtra(SoftphoneQuickWidgetProvider.EXTRA_INITIAL_ROUTE)

        val app = application as UniversalSoftphoneApp
        val factory = SoftphoneViewModelFactory(applicationContext, app.container)

        val dialerViewModel = ViewModelProvider(this, factory)[DialerViewModel::class.java]
        val recentsViewModel = ViewModelProvider(this, factory)[RecentsViewModel::class.java]
        val contactsViewModel = ViewModelProvider(this, factory)[ContactsViewModel::class.java]
        val inCallViewModel = ViewModelProvider(this, factory)[InCallViewModel::class.java]
        val settingsViewModel = ViewModelProvider(this, factory)[SettingsViewModel::class.java]
        val subscriptionViewModel = ViewModelProvider(this, factory)[SubscriptionViewModel::class.java]

        setContent {
            SoftphoneAppShell(
                dialerViewModel = dialerViewModel,
                recentsViewModel = recentsViewModel,
                contactsViewModel = contactsViewModel,
                inCallViewModel = inCallViewModel,
                settingsViewModel = settingsViewModel,
                subscriptionViewModel = subscriptionViewModel,
                requestedRoute = pendingRouteState.value,
                onRequestedRouteConsumed = { pendingRouteState.value = null },
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val route = intent.getStringExtra(SoftphoneQuickWidgetProvider.EXTRA_INITIAL_ROUTE)
        if (!route.isNullOrBlank()) {
            pendingRouteState.value = route
        }
    }
}
