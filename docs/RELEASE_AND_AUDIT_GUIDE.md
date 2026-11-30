# Universal Softphone (UniPhone) — Architecture, PJSIP NDK Integration & Release Guide

**App Name:** Universal Softphone • **Short Name:** UniPhone • **Tagline:** One App. Every Call.  
**Developer:** Shawon Ahmed Abhi • **Package Name:** `com.shawon.universalsoftphone`

## 1. Standalone Architecture
Universal Softphone is built as a standalone Android application (`applicationId = com.shawon.universalsoftphone`, `namespace = com.example`). It **does not** request `RoleManager.ROLE_DIALER` and keeps incoming cellular calls under the system Phone app.

### Modular Packages (`com.example.*`)
- `app` — `UniversalSoftphoneApp`, `AppContainer` (constructor injection), `SoftphoneViewModelFactory`, `SoftphoneAppShell`
- `core` — Domain models, Room Database (`contacts`, `call_records`, `sip_accounts`), `SecureCredentialStore` (AndroidKeyStore AES-256-GCM + PBKDF2 App Lock + `LogRedactor`), `SettingsPreferencesStore` (DataStore), and reusable Material 3 design system
- `telephony` — `SimDiscoveryManager` (`SubscriptionManager` / `TelephonyManager`), `CellularCallManager` (`TelecomManager.placeCall` + `PhoneAccountHandle`), `AudioRouteController` (`AudioManager`, `AudioFocusRequest`, Bluetooth SCO/LE)
- `sip` — `SipEngine` interface, `NativeSipEngine` (RFC 3261 UDP/TCP/TLS/WSS + Digest Auth MD5/SHA-256 + network recovery), `StunClient` (RFC 5389), `RtpAudioEngine` (RFC 3550 + G.711 PCMU/PCMA + RFC 4733 DTMF + measured jitter/loss), `SoftphoneConnectionService` (self-managed Telecom `PhoneAccount`)
- `routing` — `SmartCallRouter` & `PhoneNumberFormatter` (enforces SIP URI routing, contact route prefs, and strict user-confirmed fallback on SIP failure)
- `dialer`, `contacts`, `recents`, `incall`, `settings`, `notifications` — Feature ViewModels, Compose UI screens, `IncomingCallActivity` (lock-screen), `SipForegroundService` (`phoneCall|microphone`), and `CallNotificationManager` (`CallStyle`)

## 2. Optional PJSIP (`pjsua2`) Android NDK Integration in Android Studio
The bundled `NativeSipEngine` implements genuine RFC 3261 signaling (UDP/TCP/TLS/WSS), RFC 5389 STUN, and RFC 3550 G.711 RTP natively in Kotlin without C/C++ NDK toolchains.
To enable **SRTP (DTLS/SDES), full ICE/TURN relay, and wideband codecs (Opus, G.722, AMR-WB)** via PJSIP:
1. Build `pjproject` (>= 2.14) against Android NDK r26+ with OpenSSL 3.x, Opus, and SWIG for `arm64-v8a` and `armeabi-v7a`.
2. Place `libpjsua2.so` and `libc++_shared.so` in `app/src/main/jniLibs/<abi>/`.
3. Add the SWIG-generated `org.pjsip.pjsua2.*` Java classes under `app/src/main/java/`.
4. Create `PjsipSipEngine : SipEngine` wrapping `Endpoint`, `Account`, `Call`, and `AudioMedia` callbacks.
5. Swap `NativeSipEngine` for `PjsipSipEngine` in `AppContainer.kt`.

## 3. Background Incoming SIP & Push Proxy Requirements
- While running, `SipForegroundService` (`foregroundServiceType="phoneCall|microphone"`) keeps the SIP transport registered and displays `NotificationCompat.CallStyle` + `IncomingCallActivity` lock-screen full-screen alerts.
- Android OS **force-stop** terminates all processes and services. Reliable incoming SIP delivery after force-stop or deep Doze requires a **provider-side SIP Push Proxy** (e.g., Kamailio/OpenSIPS + Flexisip) holding incoming INVITEs while sending a high-priority FCM data message to wake the app and trigger `REGISTER`.

## 4. Permissions Documentation
- `INTERNET`, `ACCESS_NETWORK_STATE`: SIP signaling, STUN, and RTP media.
- `READ_PHONE_STATE`, `READ_PHONE_NUMBERS`: Discover real active SIM/eSIM subscriptions.
- `CALL_PHONE`: Requested only when placing a direct outgoing cellular SIM call.
- `MANAGE_OWN_CALLS`: Self-managed Android Telecom `ConnectionService` for standalone SIP calls.
- `RECORD_AUDIO`, `MODIFY_AUDIO_SETTINGS`, `BLUETOOTH_CONNECT`: VoIP microphone, earpiece/speaker/Bluetooth audio routing.
- `READ_CONTACTS`: Optional; requested only on explicit "Import Device Contacts" action.
- `POST_NOTIFICATIONS`, `USE_FULL_SCREEN_INTENT`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_PHONE_CALL`, `FOREGROUND_SERVICE_MICROPHONE`, `VIBRATE`, `WAKE_LOCK`: Foreground SIP registration & lock-screen incoming SIP call alerts.
- Broad storage permissions (`READ_EXTERNAL_STORAGE`, `READ_MEDIA_*`) are **never** requested; contact avatars use the zero-permission Android Photo Picker (`PickVisualMedia`).

## 5. Physical Device Test Checklist Before Production Release
- Dual physical SIM + eSIM subscription discovery & outgoing call placement via `TelecomManager`.
- Live SIP `REGISTER`, `401/407` Digest Auth, TLS certificate verification, incoming & outgoing `INVITE` audio calls, Hold/Resume, and DTMF against a real SIP server.
- Wi-Fi ↔ 4G/5G handover recovery, Bluetooth headset switching, lock-screen incoming call answer/decline, and Android 10–16 permission behavior.
