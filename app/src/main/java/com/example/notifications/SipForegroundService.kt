package com.example.notifications

import android.Manifest
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.app.UniversalSoftphoneApp
import com.example.core.model.ActiveCallPhase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Foreground service keeping SIP registration alive while permitted by Android OS background
 * execution rules. Uses foregroundServiceType="phoneCall" (and includes "microphone" during
 * active calls when RECORD_AUDIO is granted, downgrading back to phoneCall when the call ends).
 *
 * Manages collector Job instances safely so repeated onStartCommand() calls never leak duplicate
 * StateFlow collectors.
 */
class SipForegroundService : Service() {

    companion object {
        const val ACTION_START = "com.example.action.START_SIP_SERVICE"
        const val ACTION_STOP = "com.example.action.STOP_SIP_SERVICE"

        fun start(context: Context) {
            val intent = Intent(context, SipForegroundService::class.java).apply {
                action = ACTION_START
            }
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, SipForegroundService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching { context.startService(intent) }
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var registrationCollectorJob: Job? = null
    private var activeCallCollectorJob: Job? = null
    private var micForegroundActive: Boolean = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        val app = application as? UniversalSoftphoneApp ?: return START_NOT_STICKY
        val container = app.container
        val notifMgr = container.callNotificationManager

        val initialNotif = notifMgr.buildSipServiceNotification(container.sipEngine.registrationState.value)
        startForegroundSafely(initialNotif, includeMicrophone = false)

        serviceScope.launch {
            val (cfg, pwd) = container.repository.getSipAccountWithPassword()
            if (cfg.enabled && cfg.isConfigured && !pwd.isNullOrEmpty()) {
                container.sipEngine.register(cfg, pwd)
            }
        }

        // Replace any existing collectors so repeated starts never create duplicate observers
        registrationCollectorJob?.cancel()
        registrationCollectorJob = serviceScope.launch {
            container.sipEngine.registrationState.collect { regState ->
                com.example.widget.SoftphoneQuickWidgetProvider.requestUpdate(this@SipForegroundService)
                val updated = notifMgr.buildSipServiceNotification(regState)
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                    ContextCompat.checkSelfPermission(this@SipForegroundService, Manifest.permission.POST_NOTIFICATIONS) ==
                    PackageManager.PERMISSION_GRANTED
                ) {
                    runCatching {
                        NotificationManagerCompat.from(this@SipForegroundService)
                            .notify(CallNotificationManager.NOTIF_ID_SIP_SERVICE, updated)
                    }
                }
            }
        }

        activeCallCollectorJob?.cancel()
        activeCallCollectorJob = serviceScope.launch {
            container.sipEngine.activeCall.collect { callState ->
                if (callState.phase == ActiveCallPhase.RINGING_INCOMING) {
                    val prefs = container.preferencesStore.preferencesFlow.first()
                    notifMgr.showIncomingSipCallNotification(
                        callerName = callState.remoteName,
                        callerNumber = callState.remoteNumber,
                        ringtoneUriString = prefs.ringtoneUri,
                        vibrate = prefs.vibrationEnabled,
                        callId = callState.callId,
                    )
                } else {
                    notifMgr.dismissIncomingCallNotification()
                    if (callState.phase == ActiveCallPhase.CONNECTED) {
                        val hasMic = ContextCompat.checkSelfPermission(
                            this@SipForegroundService,
                            Manifest.permission.RECORD_AUDIO
                        ) == PackageManager.PERMISSION_GRANTED
                        if (hasMic && !micForegroundActive) {
                            val updated = notifMgr.buildSipServiceNotification(container.sipEngine.registrationState.value)
                            startForegroundSafely(updated, includeMicrophone = true)
                        }
                    } else if (!callState.isActive && micForegroundActive) {
                        val updated = notifMgr.buildSipServiceNotification(container.sipEngine.registrationState.value)
                        startForegroundSafely(updated, includeMicrophone = false)
                    }
                }
            }
        }

        return START_STICKY
    }

    private fun startForegroundSafely(notification: android.app.Notification, includeMicrophone: Boolean) {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                var types = ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL
                if (includeMicrophone) {
                    types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                }
                startForeground(CallNotificationManager.NOTIF_ID_SIP_SERVICE, notification, types)
            } else {
                startForeground(CallNotificationManager.NOTIF_ID_SIP_SERVICE, notification)
            }
            micForegroundActive = includeMicrophone
        }
    }

    override fun onDestroy() {
        registrationCollectorJob?.cancel()
        activeCallCollectorJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }
}

class CallActionReceiver : BroadcastReceiver() {
    companion object {
        const val ACTION_ANSWER_SIP = "com.example.action.ANSWER_SIP"
        const val ACTION_DECLINE_SIP = "com.example.action.DECLINE_SIP"
        const val ACTION_END_SIP = "com.example.action.END_SIP"
    }

    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as? UniversalSoftphoneApp ?: return
        val container = app.container
        when (intent.action) {
            ACTION_ANSWER_SIP -> {
                container.callNotificationManager.dismissIncomingCallNotification()
                container.sipEngine.answerIncomingCall()
                context.startActivity(
                    Intent(context, com.example.MainActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                    }
                )
            }
            ACTION_DECLINE_SIP -> {
                container.callNotificationManager.dismissIncomingCallNotification()
                container.sipEngine.rejectIncomingCall()
            }
            ACTION_END_SIP -> {
                container.callNotificationManager.dismissIncomingCallNotification()
                container.sipEngine.endActiveCall()
            }
        }
    }
}
