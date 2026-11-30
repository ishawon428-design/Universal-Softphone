package com.example.sip

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.os.Build
import android.telecom.Connection
import android.telecom.ConnectionRequest
import android.telecom.ConnectionService
import android.telecom.DisconnectCause
import android.telecom.PhoneAccount
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import com.example.app.UniversalSoftphoneApp

/**
 * Self-managed Android Telecom ConnectionService for standalone VoIP/SIP calls.
 * Registers with CAPABILITY_SELF_MANAGED so Android coordinates audio focus, Bluetooth routing,
 * and concurrent cellular calls without replacing the system default dialer.
 */
class SoftphoneConnectionService : ConnectionService() {

    companion object {
        private const val ACCOUNT_ID = "universal_softphone_sip_account"

        fun getPhoneAccountHandle(context: Context): PhoneAccountHandle =
            PhoneAccountHandle(
                ComponentName(context, SoftphoneConnectionService::class.java),
                ACCOUNT_ID
            )

        fun registerSelfManagedPhoneAccount(context: Context): Boolean {
            val telecom = context.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
                ?: return false
            return runCatching {
                val handle = getPhoneAccountHandle(context)
                val builder = PhoneAccount.builder(handle, "Universal Softphone SIP")
                    .addSupportedUriScheme(PhoneAccount.SCHEME_SIP)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    builder.setCapabilities(PhoneAccount.CAPABILITY_SELF_MANAGED)
                }
                telecom.registerPhoneAccount(builder.build())
                true
            }.getOrDefault(false)
        }
    }

    override fun onCreateOutgoingConnection(
        connectionManagerPhoneAccount: PhoneAccountHandle?,
        request: ConnectionRequest?,
    ): Connection {
        val conn = SoftphoneSipConnection(applicationContext)
        conn.setAddress(request?.address ?: Uri.parse("sip:unknown"), TelecomManager.PRESENTATION_ALLOWED)
        conn.setDialing()
        return conn
    }

    override fun onCreateIncomingConnection(
        connectionManagerPhoneAccount: PhoneAccountHandle?,
        request: ConnectionRequest?,
    ): Connection {
        val conn = SoftphoneSipConnection(applicationContext)
        conn.setAddress(request?.address ?: Uri.parse("sip:incoming"), TelecomManager.PRESENTATION_ALLOWED)
        conn.setRinging()
        return conn
    }
}

private class SoftphoneSipConnection(private val appContext: Context) : Connection() {
    init {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            connectionProperties = PROPERTY_SELF_MANAGED
        }
        audioModeIsVoip = true
        connectionCapabilities = CAPABILITY_HOLD or CAPABILITY_SUPPORT_HOLD or CAPABILITY_MUTE
    }

    override fun onAnswer() {
        (appContext as? UniversalSoftphoneApp)?.container?.sipEngine?.answerIncomingCall()
        setActive()
    }

    override fun onReject() {
        (appContext as? UniversalSoftphoneApp)?.container?.sipEngine?.rejectIncomingCall()
        setDisconnected(DisconnectCause(DisconnectCause.REJECTED))
        destroy()
    }

    override fun onDisconnect() {
        (appContext as? UniversalSoftphoneApp)?.container?.sipEngine?.endActiveCall()
        setDisconnected(DisconnectCause(DisconnectCause.LOCAL))
        destroy()
    }

    override fun onHold() {
        (appContext as? UniversalSoftphoneApp)?.container?.sipEngine?.toggleHold()
        setOnHold()
    }

    override fun onUnhold() {
        (appContext as? UniversalSoftphoneApp)?.container?.sipEngine?.toggleHold()
        setActive()
    }
}
