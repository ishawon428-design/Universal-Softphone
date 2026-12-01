package com.example.settings

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import com.example.core.model.NetworkDiagnosticsSnapshot
import com.example.telephony.AudioRouteController
import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * Collects real, verifiable Android network, signal strength, audio device, and permission diagnostics.
 * Never fabricates telemetry values — unavailable hardware/OS signals report "Unavailable".
 */
class NetworkDiagnosticsCollector(
    private val context: Context,
    private val audioRouteController: AudioRouteController,
) {
    fun captureSnapshot(stunMappedAddress: String?): NetworkDiagnosticsSnapshot {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val activeNetwork = cm?.activeNetwork
        val caps = if (activeNetwork != null) cm.getNetworkCapabilities(activeNetwork) else null

        val isConnected = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        val networkType = when {
            caps == null -> "Offline"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Cellular Data"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
            else -> "Connected"
        }
        val isMetered = cm?.isActiveNetworkMetered ?: false
        val isVpn = caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true

        val (signalDbm, signalBars, signalSummary) = readRealSignalStrength(caps, networkType)

        val localIp = runCatching {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                .filter { it.isUp && !it.isLoopback }
                .flatMap { it.inetAddresses.toList() }
                .filterIsInstance<Inet4Address>()
                .firstOrNull { !it.isLoopbackAddress }
                ?.hostAddress
        }.getOrNull()

        val hasNotifPerm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

        val hasBtPerm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

        return NetworkDiagnosticsSnapshot(
            isConnected = isConnected,
            networkType = networkType,
            isMetered = isMetered,
            isVpnActive = isVpn,
            localIpAddress = localIp,
            stunMappedAddress = stunMappedAddress,
            signalStrengthDbm = signalDbm,
            signalLevelBars = signalBars,
            signalSummary = signalSummary,
            audioModeLabel = audioRouteController.getCurrentAudioModeLabel(),
            activeAudioDevice = audioRouteController.getActiveOutputDeviceLabel(),
            microphonePermissionGranted = ContextCompat.checkSelfPermission(
                context, Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED,
            phoneStatePermissionGranted = ContextCompat.checkSelfPermission(
                context, Manifest.permission.READ_PHONE_STATE
            ) == PackageManager.PERMISSION_GRANTED,
            callPhonePermissionGranted = ContextCompat.checkSelfPermission(
                context, Manifest.permission.CALL_PHONE
            ) == PackageManager.PERMISSION_GRANTED,
            notificationsPermissionGranted = hasNotifPerm,
            bluetoothPermissionGranted = hasBtPerm,
            contactsPermissionGranted = ContextCompat.checkSelfPermission(
                context, Manifest.permission.READ_CONTACTS
            ) == PackageManager.PERMISSION_GRANTED,
        )
    }

    private fun readRealSignalStrength(
        caps: NetworkCapabilities?,
        networkType: String,
    ): Triple<Int?, Int?, String> {
        if (caps == null) return Triple(null, null, "Unavailable (Offline)")

        // 1. Android 10+ NetworkCapabilities.signalStrength (real dBm for Wi-Fi / transport when reported by OS)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val dbm = runCatching { caps.signalStrength }.getOrDefault(NetworkCapabilities.SIGNAL_STRENGTH_UNSPECIFIED)
            if (dbm != NetworkCapabilities.SIGNAL_STRENGTH_UNSPECIFIED && dbm in -140..-1) {
                val bars = when {
                    dbm >= -55 -> 4
                    dbm >= -67 -> 3
                    dbm >= -78 -> 2
                    dbm >= -88 -> 1
                    else -> 0
                }
                return Triple(dbm, bars, "$dbm dBm ($bars/4 • $networkType)")
            }
        }

        // 2. Android 9+ TelephonyManager.signalStrength (real cellular level 0..4 when available)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
            networkType == "Cellular Data" &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED
        ) {
            val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
            val level = runCatching { tm?.signalStrength?.level }.getOrNull()
            if (level != null && level in 0..4) {
                return Triple(null, level, "Cellular $level/4 bars")
            }
        }

        return Triple(null, null, "Unavailable")
    }
}
