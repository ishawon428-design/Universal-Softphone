package com.example.telephony

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import androidx.core.content.ContextCompat
import com.example.core.model.SimSubscriptionInfo

sealed interface CellularCallResult {
    data class Placed(val simLabel: String) : CellularCallResult
    data class OpenedSystemDialer(val reason: String) : CellularCallResult
    data object PermissionRequired : CellularCallResult
    data class Failed(val reason: String) : CellularCallResult
}

/**
 * Places genuine outgoing cellular calls through Android TelecomManager using the exact
 * PhoneAccountHandle for the selected SIM/eSIM subscription.
 *
 * Incoming cellular calls remain handled by the system Phone application; this app never
 * requests RoleManager.ROLE_DIALER.
 */
class CellularCallManager(private val context: Context) {

    private val telecomManager: TelecomManager? =
        context.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager

    fun hasCallPhonePermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) ==
            PackageManager.PERMISSION_GRANTED

    fun isCellularCallingSupported(): Boolean =
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)

    @SuppressLint("MissingPermission")
    fun placeOutgoingSimCall(
        destinationNumber: String,
        selectedSim: SimSubscriptionInfo?,
    ): CellularCallResult {
        val cleaned = destinationNumber.trim()
        if (cleaned.isEmpty()) {
            return CellularCallResult.Failed("Phone number is empty.")
        }
        if (!isCellularCallingSupported()) {
            return CellularCallResult.Failed("This device does not support cellular telephony.")
        }

        val telUri = Uri.fromParts("tel", cleaned, null)

        if (!hasCallPhonePermission()) {
            return CellularCallResult.PermissionRequired
        }

        val telecom = telecomManager
        if (telecom != null) {
            val matchedHandle = resolvePhoneAccountHandle(telecom, selectedSim)
            val placed = runCatching {
                val extras = Bundle().apply {
                    if (matchedHandle != null) {
                        putParcelable(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, matchedHandle)
                    }
                    putBoolean(TelecomManager.EXTRA_START_CALL_WITH_SPEAKERPHONE, false)
                }
                telecom.placeCall(telUri, extras)
                true
            }.getOrElse { false }

            if (placed) {
                val simLabel = selectedSim?.let { "${it.slotLabel} (${it.carrierName})" } ?: "System Default SIM"
                return CellularCallResult.Placed(simLabel)
            }
        }

        // Fallback to ACTION_CALL intent with subscription hint if TelecomManager.placeCall throws SecurityException on vendor ROMs
        val callIntentPlaced = runCatching {
            val intent = Intent(Intent.ACTION_CALL, telUri).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (selectedSim != null) {
                    putExtra("android.telecom.extra.PHONE_ACCOUNT_HANDLE", resolvePhoneAccountHandle(telecom, selectedSim))
                    putExtra("com.android.phone.extra.slot", selectedSim.slotIndex)
                    putExtra("subscription", selectedSim.subscriptionId)
                }
            }
            context.startActivity(intent)
            true
        }.getOrElse { false }

        if (callIntentPlaced) {
            val simLabel = selectedSim?.let { "${it.slotLabel} (${it.carrierName})" } ?: "Cellular SIM"
            return CellularCallResult.Placed(simLabel)
        }

        // Last resort: open system dialer pre-filled (no permission required)
        return runCatching {
            val dialIntent = Intent(Intent.ACTION_DIAL, telUri).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(dialIntent)
            CellularCallResult.OpenedSystemDialer("Handed number to system dialer.")
        }.getOrElse { error ->
            CellularCallResult.Failed(error.localizedMessage ?: "Unable to start cellular call.")
        }
    }

    @SuppressLint("MissingPermission")
    private fun resolvePhoneAccountHandle(
        telecom: TelecomManager?,
        sim: SimSubscriptionInfo?,
    ): PhoneAccountHandle? {
        if (telecom == null || sim == null) return null
        val handles = runCatching { telecom.callCapablePhoneAccounts }.getOrDefault(emptyList())
        if (handles.isEmpty()) return null
        if (!sim.phoneAccountHandleId.isNullOrBlank()) {
            handles.firstOrNull { it.id == sim.phoneAccountHandleId }?.let { return it }
        }
        handles.firstOrNull { it.id == sim.subscriptionId.toString() }?.let { return it }
        return handles.getOrNull(sim.slotIndex)
    }
}
