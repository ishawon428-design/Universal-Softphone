package com.example.settings

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import androidx.core.content.ContextCompat
import com.example.core.model.NetworkDiagnosticsSnapshot
import com.example.telephony.AudioRouteController
import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * Collects real, verifiable Android network, interface, audio device, and permission diagnostics.
 * Never fabricates telemetry values.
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

        return NetworkDiagnosticsSnapshot(
            isConnected = isConnected,
            networkType = networkType,
            isMetered = isMetered,
            isVpnActive = isVpn,
            localIpAddress = localIp,
            stunMappedAddress = stunMappedAddress,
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
        )
    }
}
