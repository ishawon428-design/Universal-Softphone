package com.example.telephony

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import com.example.core.model.AudioRoute
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Controls Android AudioManager communication mode, AudioFocus, speakerphone, earpiece,
 * wired headset, and Bluetooth audio routing for active VoIP/SIP calls.
 */
class AudioRouteController(private val context: Context) {

    private val audioManager: AudioManager? =
        context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    private val _currentRoute = MutableStateFlow(AudioRoute.EARPIECE)
    val currentRoute: StateFlow<AudioRoute> = _currentRoute.asStateFlow()

    private val _availableRoutes = MutableStateFlow(listOf(AudioRoute.EARPIECE, AudioRoute.SPEAKER))
    val availableRoutes: StateFlow<List<AudioRoute>> = _availableRoutes.asStateFlow()

    private var focusRequest: AudioFocusRequest? = null
    private var previousAudioMode: Int = AudioManager.MODE_NORMAL
    private var inCommunicationSession: Boolean = false

    fun refreshAvailableRoutes() {
        val am = audioManager ?: return
        val routes = mutableListOf<AudioRoute>()
        routes.add(AudioRoute.EARPIECE)
        routes.add(AudioRoute.SPEAKER)

        val devices = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { am.availableCommunicationDevices }.getOrDefault(emptyList())
        } else {
            runCatching { am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList() }.getOrDefault(emptyList())
        }

        val hasBluetooth = devices.any {
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && it.type == AudioDeviceInfo.TYPE_BLE_HEADSET)
        }
        val hasWired = devices.any {
            it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                it.type == AudioDeviceInfo.TYPE_USB_HEADSET
        }
        if (hasBluetooth) routes.add(AudioRoute.BLUETOOTH)
        if (hasWired) routes.add(AudioRoute.WIRED_HEADSET)
        _availableRoutes.value = routes.distinct()
    }

    fun acquireVoiceCallAudioFocus(preferBluetooth: Boolean = true) {
        val am = audioManager ?: return
        if (!inCommunicationSession) {
            previousAudioMode = am.mode
            inCommunicationSession = true
        }
        refreshAvailableRoutes()

        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val attrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
                val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                    .setAudioAttributes(attrs)
                    .setAcceptsDelayedFocusGain(false)
                    .setOnAudioFocusChangeListener { }
                    .build()
                focusRequest = req
                am.requestAudioFocus(req)
            } else {
                @Suppress("DEPRECATION")
                am.requestAudioFocus(
                    null,
                    AudioManager.STREAM_VOICE_CALL,
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT
                )
            }
            am.mode = AudioManager.MODE_IN_COMMUNICATION
        }

        val targetRoute = when {
            preferBluetooth && AudioRoute.BLUETOOTH in _availableRoutes.value -> AudioRoute.BLUETOOTH
            AudioRoute.WIRED_HEADSET in _availableRoutes.value -> AudioRoute.WIRED_HEADSET
            else -> AudioRoute.EARPIECE
        }
        setAudioRoute(targetRoute)
    }

    fun setAudioRoute(route: AudioRoute) {
        val am = audioManager ?: return
        refreshAvailableRoutes()
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val devices = am.availableCommunicationDevices
                val targetDevice = when (route) {
                    AudioRoute.SPEAKER -> devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                    AudioRoute.EARPIECE -> devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE }
                    AudioRoute.BLUETOOTH -> devices.firstOrNull {
                        it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
                    }
                    AudioRoute.WIRED_HEADSET -> devices.firstOrNull {
                        it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                            it.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                            it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES
                    }
                }
                if (targetDevice != null) {
                    am.setCommunicationDevice(targetDevice)
                } else {
                    am.clearCommunicationDevice()
                }
            } else {
                @Suppress("DEPRECATION")
                when (route) {
                    AudioRoute.SPEAKER -> {
                        am.stopBluetoothSco()
                        am.isBluetoothScoOn = false
                        am.isSpeakerphoneOn = true
                    }
                    AudioRoute.BLUETOOTH -> {
                        am.isSpeakerphoneOn = false
                        am.startBluetoothSco()
                        am.isBluetoothScoOn = true
                    }
                    AudioRoute.EARPIECE, AudioRoute.WIRED_HEADSET -> {
                        am.stopBluetoothSco()
                        am.isBluetoothScoOn = false
                        am.isSpeakerphoneOn = false
                    }
                }
            }
            _currentRoute.value = route
        }
    }

    fun setMicrophoneMute(muted: Boolean) {
        runCatching {
            audioManager?.isMicrophoneMute = muted
        }
    }

    fun releaseVoiceCallAudioFocus() {
        val am = audioManager ?: return
        runCatching {
            am.isMicrophoneMute = false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                am.clearCommunicationDevice()
            } else {
                @Suppress("DEPRECATION")
                am.isSpeakerphoneOn = false
                @Suppress("DEPRECATION")
                am.stopBluetoothSco()
                @Suppress("DEPRECATION")
                am.isBluetoothScoOn = false
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                focusRequest?.let { am.abandonAudioFocusRequest(it) }
                focusRequest = null
            } else {
                @Suppress("DEPRECATION")
                am.abandonAudioFocus(null)
            }
            am.mode = if (inCommunicationSession) previousAudioMode else AudioManager.MODE_NORMAL
            inCommunicationSession = false
            _currentRoute.value = AudioRoute.EARPIECE
        }
    }

    fun getCurrentAudioModeLabel(): String {
        val am = audioManager ?: return "Unavailable"
        return when (am.mode) {
            AudioManager.MODE_NORMAL -> "Normal"
            AudioManager.MODE_RINGTONE -> "Ringtone"
            AudioManager.MODE_IN_CALL -> "In Cellular Call"
            AudioManager.MODE_IN_COMMUNICATION -> "In VoIP Communication"
            else -> "Mode ${am.mode}"
        }
    }

    fun getActiveOutputDeviceLabel(): String {
        val am = audioManager ?: return "Unavailable"
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val comm = am.communicationDevice
                if (comm != null) {
                    return@runCatching "${comm.productName} (${formatDeviceType(comm.type)})"
                }
            }
            val outputs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            val preferred = outputs.firstOrNull {
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                    it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                    it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE ||
                    it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
            }
            preferred?.let { "${it.productName} (${formatDeviceType(it.type)})" } ?: "System Default"
        }.getOrDefault("System Default")
    }

    private fun formatDeviceType(type: Int): String = when (type) {
        AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "Earpiece"
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "Speaker"
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "Bluetooth SCO"
        AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Wired Headset"
        AudioDeviceInfo.TYPE_USB_HEADSET -> "USB Headset"
        else -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && type == AudioDeviceInfo.TYPE_BLE_HEADSET) {
            "Bluetooth LE"
        } else {
            "Audio Device"
        }
    }
}
