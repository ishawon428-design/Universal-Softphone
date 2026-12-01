package com.example.notifications

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R

/**
 * Schedules real local Android call-back reminders via AlarmManager.setAndAllowWhileIdle()
 * (inexact alarm — avoids requiring restricted SCHEDULE_EXACT_ALARM Play Store permission).
 */
class CallReminderScheduler(private val context: Context) {

    companion object {
        const val CHANNEL_CALL_REMINDERS = "call_reminders_channel"
        const val EXTRA_REMINDER_ID = "extra_reminder_id"
        const val EXTRA_DISPLAY_NAME = "extra_display_name"
        const val EXTRA_NUMBER = "extra_number"
        const val EXTRA_NOTE = "extra_note"
    }

    fun scheduleReminder(
        reminderId: Int,
        triggerAtMillis: Long,
        displayName: String,
        number: String,
        note: String,
    ): Boolean {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return false
        val safeTrigger = triggerAtMillis.coerceAtLeast(System.currentTimeMillis() + 5_000L)
        val pendingIntent = buildPendingIntent(reminderId, displayName, number, note)
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, safeTrigger, pendingIntent)
            } else {
                alarmManager.set(AlarmManager.RTC_WAKEUP, safeTrigger, pendingIntent)
            }
            true
        }.getOrDefault(false)
    }

    fun cancelReminder(reminderId: Int) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pendingIntent = buildPendingIntent(reminderId, "", "", "")
        runCatching { alarmManager.cancel(pendingIntent) }
    }

    private fun buildPendingIntent(
        reminderId: Int,
        displayName: String,
        number: String,
        note: String,
    ): PendingIntent {
        val intent = Intent(context, CallReminderReceiver::class.java).apply {
            putExtra(EXTRA_REMINDER_ID, reminderId)
            putExtra(EXTRA_DISPLAY_NAME, displayName)
            putExtra(EXTRA_NUMBER, number)
            putExtra(EXTRA_NOTE, note)
        }
        return PendingIntent.getBroadcast(
            context,
            reminderId,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}

class CallReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val reminderId = intent.getIntExtra(CallReminderScheduler.EXTRA_REMINDER_ID, 3000)
        val displayName = intent.getStringExtra(CallReminderScheduler.EXTRA_DISPLAY_NAME).orEmpty().ifBlank { "Contact" }
        val number = intent.getStringExtra(CallReminderScheduler.EXTRA_NUMBER).orEmpty()
        val note = intent.getStringExtra(CallReminderScheduler.EXTRA_NOTE).orEmpty()

        ensureReminderChannel(context)

        val openIntent = PendingIntent.getActivity(
            context,
            reminderId,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val bodyText = buildString {
            if (number.isNotBlank()) append("Number: $number")
            if (note.isNotBlank()) {
                if (isNotEmpty()) append(" • ")
                append(note)
            }
            if (isEmpty()) append("Scheduled call-back reminder from Universal Softphone")
        }

        val notification = NotificationCompat.Builder(context, CallReminderScheduler.CHANNEL_CALL_REMINDERS)
            .setSmallIcon(android.R.drawable.ic_menu_call)
            .setContentTitle("Call Reminder: $displayName")
            .setContentText(bodyText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(bodyText))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(openIntent)
            .build()

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            runCatching {
                NotificationManagerCompat.from(context).notify(3000 + (reminderId and 0x0FFF), notification)
            }
        }
    }

    private fun ensureReminderChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val channel = NotificationChannel(
            CallReminderScheduler.CHANNEL_CALL_REMINDERS,
            context.getString(R.string.notification_channel_call_reminders),
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = context.getString(R.string.notification_channel_call_reminders_desc)
        }
        nm.createNotificationChannel(channel)
    }
}
