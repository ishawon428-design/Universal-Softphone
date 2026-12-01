package com.example.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.example.MainActivity
import com.example.R
import com.example.app.UniversalSoftphoneApp
import com.example.core.model.SipRegistrationState
import com.example.telephony.SimDiscoveryState

/**
 * Optional Android Home Screen Widget displaying live SIP & SIM readiness with
 * one-tap quick launch into Dialer, Recents, and Contacts.
 * Compatible with Android 10–16 without requiring extra widget libraries.
 */
class SoftphoneQuickWidgetProvider : AppWidgetProvider() {

    companion object {
        const val EXTRA_INITIAL_ROUTE = "extra_widget_initial_route"

        fun requestUpdate(context: Context) {
            runCatching {
                val appWidgetManager = AppWidgetManager.getInstance(context)
                val ids = appWidgetManager.getAppWidgetIds(
                    ComponentName(context, SoftphoneQuickWidgetProvider::class.java)
                )
                if (ids.isNotEmpty()) {
                    ids.forEach { id -> updateSingleWidget(context, appWidgetManager, id) }
                }
            }
        }

        private fun updateSingleWidget(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetId: Int,
        ) {
            val views = RemoteViews(context.packageName, R.layout.widget_softphone_quick)
            val app = context.applicationContext as? UniversalSoftphoneApp

            val sipStatus = when (val reg = app?.container?.sipEngine?.registrationState?.value) {
                is SipRegistrationState.Registered -> "SIP Ready • ${reg.transport.protocolToken}"
                is SipRegistrationState.Registering -> "SIP Connecting..."
                is SipRegistrationState.Failed -> "SIP Offline"
                is SipRegistrationState.Unregistered -> "SIP Idle"
                else -> "SIP Not Configured"
            }

            val simCount = (app?.container?.simDiscoveryManager?.state?.value as? SimDiscoveryState.Ready)
                ?.subscriptions?.size ?: 0
            val simText = if (simCount > 0) "$simCount SIM/eSIM Ready" else "SIM Standby"

            views.setTextViewText(R.id.widget_status_text, "$sipStatus  •  $simText")

            views.setOnClickPendingIntent(
                R.id.widget_btn_dialer,
                launchPendingIntent(context, "dialer", 301),
            )
            views.setOnClickPendingIntent(
                R.id.widget_btn_recents,
                launchPendingIntent(context, "recents", 302),
            )
            views.setOnClickPendingIntent(
                R.id.widget_btn_contacts,
                launchPendingIntent(context, "contacts", 303),
            )
            views.setOnClickPendingIntent(
                R.id.widget_root,
                launchPendingIntent(context, "dialer", 300),
            )

            appWidgetManager.updateAppWidget(appWidgetId, views)
        }

        private fun launchPendingIntent(context: Context, route: String, requestCode: Int): PendingIntent {
            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(EXTRA_INITIAL_ROUTE, route)
            }
            return PendingIntent.getActivity(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        }
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        appWidgetIds.forEach { appWidgetId ->
            updateSingleWidget(context, appWidgetManager, appWidgetId)
        }
    }
}
