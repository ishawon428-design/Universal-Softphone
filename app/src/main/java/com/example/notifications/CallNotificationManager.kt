package com.example.notifications

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.Ringtone
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.core.model.SipRegistrationState
import com.example.incall.IncomingCallActivity

class CallNotificationManager(private val context: Context) {

    companion object {
        const val CHANNEL_SIP_SERVICE = "sip_service_channel"
        const val CHANNEL_INCOMING_CALLS = "incoming_sip_calls_channel"
        const val NOTIF_ID_SIP_SERVICE = 1001
        const val NOTIF_ID_INCOMING_CALL = 1002
    }

    private var activeRingtone: Ringtone? = null
    private var lastNotifiedIncomingCallId: String? = null

    fun ensureChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return

        val serviceChannel = NotificationChannel(
            CHANNEL_SIP_SERVICE,
            context.getString(R.string.notification_channel_sip_service),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = context.getString(R.string.notification_channel_sip_service_desc)
            setShowBadge(false)
        }

        val incomingChannel = NotificationChannel(
            CHANNEL_INCOMING_CALLS,
            context.getString(R.string.notification_channel_incoming_calls),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = context.getString(R.string.notification_channel_incoming_calls_desc)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            enableVibration(true)
            setSound(
                RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE),
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
        }

        nm.createNotificationChannel(serviceChannel)
        nm.createNotificationChannel(incomingChannel)
    }

    fun buildSipServiceNotification(state: SipRegistrationState): Notification {
        ensureChannels()
        val openAppIntent = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val statusText = when (state) {
            is SipRegistrationState.Registered -> "Registered • ${state.uri} (${state.transport.protocolToken})"
            is SipRegistrationState.Registering -> "Registering with ${state.server}..."
            is SipRegistrationState.Failed -> "Registration issue: ${state.reason}"
            is SipRegistrationState.Unregistered -> "SIP service idle (Unregistered)"
            is SipRegistrationState.Unconfigured -> "SIP account not configured"
        }

        return NotificationCompat.Builder(context, CHANNEL_SIP_SERVICE)
            .setSmallIcon(android.R.drawable.stat_sys_phone_call)
            .setContentTitle(context.getString(R.string.app_name))
            .setContentText(statusText)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openAppIntent)
            .build()
    }

    fun showIncomingSipCallNotification(
        callerName: String?,
        callerNumber: String,
        ringtoneUriString: String?,
        vibrate: Boolean,
        callId: String = "",
    ) {
        val dedupKey = callId.ifBlank { callerNumber }
        if (dedupKey.isNotBlank() && dedupKey == lastNotifiedIncomingCallId) {
            return
        }
        lastNotifiedIncomingCallId = dedupKey
        ensureChannels()
        startRingtoneAndVibration(ringtoneUriString, vibrate)

        val fullScreenIntent = PendingIntent.getActivity(
            context,
            200,
            Intent(context, IncomingCallActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val answerIntent = PendingIntent.getBroadcast(
            context,
            201,
            Intent(context, CallActionReceiver::class.java).apply {
                action = CallActionReceiver.ACTION_ANSWER_SIP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val declineIntent = PendingIntent.getBroadcast(
            context,
            202,
            Intent(context, CallActionReceiver::class.java).apply {
                action = CallActionReceiver.ACTION_DECLINE_SIP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val caller = Person.Builder()
            .setName(callerName?.ifBlank { callerNumber } ?: callerNumber)
            .setImportant(true)
            .build()

        val notification = NotificationCompat.Builder(context, CHANNEL_INCOMING_CALLS)
            .setSmallIcon(android.R.drawable.sym_call_incoming)
            .setContentTitle(callerName?.ifBlank { callerNumber } ?: callerNumber)
            .setContentText("Incoming SIP Call • $callerNumber")
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setAutoCancel(false)
            .setOnlyAlertOnce(true)
            .setFullScreenIntent(fullScreenIntent, true)
            .setStyle(NotificationCompat.CallStyle.forIncomingCall(caller, declineIntent, answerIntent))
            .build()

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            runCatching {
                NotificationManagerCompat.from(context).notify(NOTIF_ID_INCOMING_CALL, notification)
            }
        }
    }

    fun dismissIncomingCallNotification() {
        lastNotifiedIncomingCallId = null
        stopRingtoneAndVibration()
        runCatching {
            NotificationManagerCompat.from(context).cancel(NOTIF_ID_INCOMING_CALL)
        }
    }

    private fun startRingtoneAndVibration(ringtoneUriString: String?, vibrate: Boolean) {
        stopRingtoneAndVibration()
        runCatching {
            val uri = ringtoneUriString?.let { Uri.parse(it) }
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            val ringtone = RingtoneManager.getRingtone(context, uri)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                ringtone?.isLooping = true
            }
            ringtone?.play()
            activeRingtone = ringtone
        }

        if (vibrate) {
            runCatching {
                val pattern = longArrayOf(0, 500, 600, 500)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                    vm?.defaultVibrator?.vibrate(VibrationEffect.createWaveform(pattern, 0))
                } else {
                    @Suppress("DEPRECATION")
                    val vibrator = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        vibrator?.vibrate(VibrationEffect.createWaveform(pattern, 0))
                    } else {
                        @Suppress("DEPRECATION")
                        vibrator?.vibrate(pattern, 0)
                    }
                }
            }
        }
    }

    fun stopRingtoneAndVibration() {
        runCatching { activeRingtone?.stop() }
        activeRingtone = null
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vm?.defaultVibrator?.cancel()
            } else {
                @Suppress("DEPRECATION")
                val vibrator = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                vibrator?.cancel()
            }
        }
    }
}
