package com.example.core.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.example.core.model.CallDirection
import com.example.core.model.CallStatus
import com.example.core.model.RouteType
import com.example.core.model.SipAccountConfig
import com.example.core.model.SipTransport

@Entity(
    tableName = "contacts",
    indices = [
        Index(value = ["phoneNumber"]),
        Index(value = ["sipUri"]),
        Index(value = ["speedDialSlot"]),
    ]
)
data class ContactEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val phoneNumber: String = "",
    val sipUri: String = "",
    val groupName: String = "General",
    val isFavorite: Boolean = false,
    val speedDialSlot: Int? = null, // 1..9
    val photoUri: String? = null,
    val preferredRouteType: String? = null, // "SIM" or "SIP" or null (Follow Global)
    val preferredSimSubscriptionId: Int? = null,
    val notes: String = "",
    val updatedAtMillis: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "call_records",
    indices = [
        Index(value = ["timestampMillis"]),
        Index(value = ["number"]),
    ]
)
data class CallRecordEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val number: String,
    val displayName: String? = null,
    val timestampMillis: Long = System.currentTimeMillis(),
    val durationSeconds: Long = 0,
    val direction: String = CallDirection.OUTGOING.name,
    val status: String = CallStatus.COMPLETED.name,
    val routeType: String = RouteType.SIM.name,
    val routeLabel: String = "",
    val simSubscriptionId: Int? = null,
    val sipResponseCode: Int? = null,
    val note: String = "",
    val reminderAtMillis: Long? = null,
    val reminderLabel: String? = null,
) {
    val directionEnum: CallDirection
        get() = CallDirection.entries.firstOrNull { it.name == direction } ?: CallDirection.OUTGOING

    val statusEnum: CallStatus
        get() = CallStatus.entries.firstOrNull { it.name == status } ?: CallStatus.COMPLETED

    val routeTypeEnum: RouteType
        get() = RouteType.entries.firstOrNull { it.name == routeType } ?: RouteType.SIM
}

/**
 * Stores ONLY non-secret SIP account metadata.
 * The SIP password is NEVER stored in Room — it is encrypted via AndroidKeyStore AES-256-GCM
 * inside SecureCredentialStore.
 */
@Entity(tableName = "sip_accounts")
data class SipAccountEntity(
    @PrimaryKey val id: Int = 1,
    val displayName: String = "",
    val username: String = "",
    val authUsername: String = "",
    val domain: String = "",
    val port: Int = 5061,
    val transport: String = SipTransport.TLS.name,
    val stunServer: String = "stun.l.google.com:19302",
    val turnServer: String = "",
    val iceEnabled: Boolean = false,
    val srtpEnabled: Boolean = false,
    val expiresSeconds: Int = 300,
    val autoRegister: Boolean = true,
    val enabled: Boolean = false,
) {
    fun toDomain(hasStoredPassword: Boolean): SipAccountConfig = SipAccountConfig(
        id = id,
        displayName = displayName,
        username = username,
        authUsername = authUsername,
        domain = domain,
        port = port,
        transport = SipTransport.entries.firstOrNull { it.name == transport } ?: SipTransport.TLS,
        stunServer = stunServer,
        turnServer = turnServer,
        iceEnabled = iceEnabled,
        srtpEnabled = srtpEnabled,
        expiresSeconds = expiresSeconds,
        autoRegister = autoRegister,
        enabled = enabled,
        hasStoredPassword = hasStoredPassword,
    )

    companion object {
        fun fromDomain(config: SipAccountConfig): SipAccountEntity = SipAccountEntity(
            id = config.id,
            displayName = config.displayName.trim(),
            username = config.username.trim(),
            authUsername = config.authUsername.trim(),
            domain = config.domain.trim(),
            port = config.port.coerceIn(1, 65535),
            transport = config.transport.name,
            stunServer = config.stunServer.trim(),
            turnServer = config.turnServer.trim(),
            iceEnabled = config.iceEnabled,
            srtpEnabled = config.srtpEnabled,
            expiresSeconds = config.expiresSeconds.coerceIn(60, 3600),
            autoRegister = config.autoRegister,
            enabled = config.enabled,
        )
    }
}
