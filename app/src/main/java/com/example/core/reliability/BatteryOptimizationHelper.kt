package com.example.core.reliability

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.provider.Settings

data class BatteryOptimizationStatus(
    val isIgnoringOptimizations: Boolean,
    val androidApiLevel: Int,
    val statusLabel: String,
    val guidance: String,
)

/**
 * Checks real Android Doze / Battery Optimization status and opens the standard
 * system Battery Optimization Settings screen (Play-policy compliant; does NOT
 * request the restricted REQUEST_IGNORE_BATTERY_OPTIMIZATIONS permission).
 */
object BatteryOptimizationHelper {

    fun inspect(context: Context): BatteryOptimizationStatus {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val ignoring = runCatching {
            pm?.isIgnoringBatteryOptimizations(context.packageName) ?: false
        }.getOrDefault(false)

        val api = Build.VERSION.SDK_INT
        val statusLabel = if (ignoring) {
            "Unrestricted (Exempt from Doze throttling)"
        } else {
            "Optimized (Android Doze may delay background SIP)"
        }

        val guidance = buildString {
            if (!ignoring) {
                append("For reliable background SIP registration while the app is open in the background, set UniPhone battery usage to Unrestricted in Android Settings. ")
            } else {
                append("UniPhone is set to Unrestricted battery mode for background SIP keep-alive. ")
            }
            append("Android ${Build.VERSION.RELEASE} (API $api) note: Force-stopping the app from system settings terminates all background services until reopened; incoming calls after force-stop require an external SIP Push Proxy (FCM).")
        }

        return BatteryOptimizationStatus(
            isIgnoringOptimizations = ignoring,
            androidApiLevel = api,
            statusLabel = statusLabel,
            guidance = guidance,
        )
    }

    fun openBatteryOptimizationSettings(context: Context): Boolean {
        val settingsIntent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(settingsIntent)
            true
        }.getOrElse {
            runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                        data = android.net.Uri.fromParts("package", context.packageName, null)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                )
                true
            }.getOrDefault(false)
        }
    }
}
