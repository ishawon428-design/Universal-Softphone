package com.example.telephony

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.telecom.TelecomManager
import android.telephony.SubscriptionInfo
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import com.example.core.model.SimSubscriptionInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

sealed interface SimDiscoveryState {
    data object PermissionRequired : SimDiscoveryState
    data class Ready(
        val subscriptions: List<SimSubscriptionInfo>,
        val telephonySupported: Boolean,
        val lastRefreshedMillis: Long = System.currentTimeMillis(),
    ) : SimDiscoveryState
}

class SimDiscoveryManager(private val context: Context) {

    private val _state = MutableStateFlow<SimDiscoveryState>(SimDiscoveryState.PermissionRequired)
    val state: StateFlow<SimDiscoveryState> = _state.asStateFlow()

    private var listenerRegistered = false
    private val subscriptionManager: SubscriptionManager? =
        context.getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE) as? SubscriptionManager
    private val telephonyManager: TelephonyManager? =
        context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
    private val telecomManager: TelecomManager? =
        context.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager

    private val changeListener = object : SubscriptionManager.OnSubscriptionsChangedListener() {
        override fun onSubscriptionsChanged() {
            refresh()
        }
    }

    fun hasPhoneStatePermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_PHONE_STATE) ==
            PackageManager.PERMISSION_GRANTED

    fun hasPhoneNumbersPermission(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_PHONE_NUMBERS) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            hasPhoneStatePermission()
        }

    fun startObserving() {
        refresh()
        val subMgr = subscriptionManager ?: return
        if (!listenerRegistered && hasPhoneStatePermission()) {
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    subMgr.addOnSubscriptionsChangedListener(
                        context.mainExecutor,
                        changeListener
                    )
                } else {
                    @Suppress("DEPRECATION")
                    subMgr.addOnSubscriptionsChangedListener(changeListener)
                }
                listenerRegistered = true
            }
        }
    }

    fun stopObserving() {
        val subMgr = subscriptionManager ?: return
        if (listenerRegistered) {
            runCatching {
                subMgr.removeOnSubscriptionsChangedListener(changeListener)
            }
            listenerRegistered = false
        }
    }

    @SuppressLint("MissingPermission")
    fun refresh() {
        val telephonySupported = context.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)
        if (!hasPhoneStatePermission()) {
            _state.value = SimDiscoveryState.PermissionRequired
            return
        }

        val subMgr = subscriptionManager
        if (subMgr == null) {
            _state.value = SimDiscoveryState.Ready(
                subscriptions = emptyList(),
                telephonySupported = telephonySupported,
            )
            return
        }

        val activeList: List<SubscriptionInfo> = runCatching {
            subMgr.activeSubscriptionInfoList ?: emptyList()
        }.getOrDefault(emptyList())

        val phoneAccountHandles = runCatching {
            telecomManager?.callCapablePhoneAccounts ?: emptyList()
        }.getOrDefault(emptyList())

        val mapped = activeList.sortedBy { it.simSlotIndex }.map { info ->
            val subTm = runCatching {
                telephonyManager?.createForSubscriptionId(info.subscriptionId)
            }.getOrNull()

            val phoneNumber = extractPhoneNumber(subMgr, info)
            val isEmbedded = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                info.isEmbedded
            } else {
                false
            }

            val simState = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    telephonyManager?.getSimState(info.simSlotIndex) ?: TelephonyManager.SIM_STATE_UNKNOWN
                } else {
                    telephonyManager?.simState ?: TelephonyManager.SIM_STATE_UNKNOWN
                }
            }.getOrDefault(TelephonyManager.SIM_STATE_UNKNOWN)

            val networkType = runCatching {
                val dataType = subTm?.dataNetworkType ?: TelephonyManager.NETWORK_TYPE_UNKNOWN
                if (dataType != TelephonyManager.NETWORK_TYPE_UNKNOWN) {
                    formatNetworkType(dataType)
                } else {
                    formatNetworkType(subTm?.voiceNetworkType ?: TelephonyManager.NETWORK_TYPE_UNKNOWN)
                }
            }.getOrDefault("Unknown")

            val mccMnc = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val mcc = info.mccString.orEmpty()
                    val mnc = info.mncString.orEmpty()
                    if (mcc.isNotBlank() && mnc.isNotBlank()) "$mcc-$mnc" else null
                } else {
                    @Suppress("DEPRECATION")
                    if (info.mcc > 0) "${info.mcc}-${info.mnc}" else null
                }
            }.getOrNull()

            val matchedHandle = phoneAccountHandles.firstOrNull { handle ->
                val id = handle.id.orEmpty()
                val iccId = runCatching { info.iccId.orEmpty() }.getOrDefault("")
                id == info.subscriptionId.toString() ||
                    (iccId.isNotBlank() && id.contains(iccId, ignoreCase = true))
            } ?: phoneAccountHandles.getOrNull(info.simSlotIndex)

            SimSubscriptionInfo(
                subscriptionId = info.subscriptionId,
                slotIndex = info.simSlotIndex.coerceAtLeast(0),
                displayName = info.displayName?.toString().orEmpty().ifBlank { "SIM ${info.simSlotIndex + 1}" },
                carrierName = info.carrierName?.toString().orEmpty().ifBlank { "Unknown Carrier" },
                phoneNumber = phoneNumber?.takeIf { it.isNotBlank() },
                isEmbedded = isEmbedded,
                networkTypeLabel = networkType,
                mccMnc = mccMnc,
                isAvailable = simState == TelephonyManager.SIM_STATE_READY || simState == TelephonyManager.SIM_STATE_UNKNOWN,
                simStateLabel = formatSimState(simState),
                phoneAccountHandleId = matchedHandle?.id,
            )
        }

        _state.value = SimDiscoveryState.Ready(
            subscriptions = mapped,
            telephonySupported = telephonySupported,
        )
    }

    @SuppressLint("MissingPermission")
    private fun extractPhoneNumber(subMgr: SubscriptionManager, info: SubscriptionInfo): String? {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                if (hasPhoneNumbersPermission() || hasPhoneStatePermission()) {
                    subMgr.getPhoneNumber(info.subscriptionId).takeIf { it.isNotBlank() }
                } else {
                    null
                }
            } else {
                @Suppress("DEPRECATION")
                info.number?.takeIf { it.isNotBlank() }
            }
        }.getOrNull()
    }

    private fun formatSimState(state: Int): String = when (state) {
        TelephonyManager.SIM_STATE_READY -> "Ready"
        TelephonyManager.SIM_STATE_ABSENT -> "Absent"
        TelephonyManager.SIM_STATE_PIN_REQUIRED -> "PIN Locked"
        TelephonyManager.SIM_STATE_PUK_REQUIRED -> "PUK Locked"
        TelephonyManager.SIM_STATE_NETWORK_LOCKED -> "Network Locked"
        TelephonyManager.SIM_STATE_NOT_READY -> "Initializing"
        TelephonyManager.SIM_STATE_PERM_DISABLED -> "Disabled"
        TelephonyManager.SIM_STATE_CARD_IO_ERROR -> "I/O Error"
        TelephonyManager.SIM_STATE_CARD_RESTRICTED -> "Restricted"
        else -> "Active"
    }

    private fun formatNetworkType(type: Int): String = when (type) {
        TelephonyManager.NETWORK_TYPE_NR -> "5G NR"
        TelephonyManager.NETWORK_TYPE_LTE -> "4G LTE"
        TelephonyManager.NETWORK_TYPE_HSPAP -> "3G HSPA+"
        TelephonyManager.NETWORK_TYPE_HSPA,
        TelephonyManager.NETWORK_TYPE_HSDPA,
        TelephonyManager.NETWORK_TYPE_HSUPA -> "3G HSPA"
        TelephonyManager.NETWORK_TYPE_UMTS -> "3G UMTS"
        TelephonyManager.NETWORK_TYPE_EDGE -> "2G EDGE"
        TelephonyManager.NETWORK_TYPE_GPRS -> "2G GPRS"
        TelephonyManager.NETWORK_TYPE_IWLAN -> "VoWiFi / IWLAN"
        TelephonyManager.NETWORK_TYPE_GSM -> "2G GSM"
        TelephonyManager.NETWORK_TYPE_CDMA,
        TelephonyManager.NETWORK_TYPE_1xRTT -> "CDMA"
        TelephonyManager.NETWORK_TYPE_EVDO_0,
        TelephonyManager.NETWORK_TYPE_EVDO_A,
        TelephonyManager.NETWORK_TYPE_EVDO_B -> "3G EVDO"
        else -> "Unavailable"
    }
}
