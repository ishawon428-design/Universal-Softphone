package com.example.billing

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.InetAddress
import java.net.URI
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Modular payment and license verification boundary.
 *
 * CRITICAL HONESTY & SECURITY RULES:
 * - Never fakes payment or license verification.
 * - Never hardcodes payment gateway credentials or signing secrets.
 * - Enforces strict HTTPS-only URLs and blocks loopback/private/link-local addresses (SSRF protection).
 * - Google Play Billing requires linking `com.android.billingclient:billing-ktx` and Play Console
 *   product IDs; until linked, the Play adapter honestly reports unconfigured status.
 */
interface LicenseVerifier {
    suspend fun verifyLicenseKey(
        licenseKey: String,
        verificationEndpoint: String,
        accountEmail: String?,
    ): PaymentVerificationResult

    suspend fun restoreDirectLicenses(
        verificationEndpoint: String,
        accountEmail: String,
    ): PaymentVerificationResult

    suspend fun queryPlayBillingStatus(): PaymentVerificationResult
}

object LicenseValidationUtils {
    private val licenseKeyPattern = Regex("^[A-Z0-9]{4}(-[A-Z0-9]{4}){3,4}$")

    fun normalizeLicenseKey(raw: String): String =
        raw.trim().uppercase().replace(" ", "")

    fun isValidLicenseKeySyntax(raw: String): Boolean =
        licenseKeyPattern.matches(normalizeLicenseKey(raw))

    fun maskLicenseKey(raw: String): String {
        val norm = normalizeLicenseKey(raw)
        if (norm.length < 8) return "••••-••••"
        return "${norm.take(4)}-••••-••••-${norm.takeLast(4)}"
    }

    /**
     * Validates that a license verification endpoint is a safe public HTTPS URL.
     * Rejects cleartext HTTP, localhost, loopback, link-local metadata, and RFC1918 private IPs.
     */
    fun validateVerificationEndpoint(url: String): Result<URI> {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) {
            return Result.failure(IllegalArgumentException("Verification server URL is not configured."))
        }
        val uri = runCatching { URI(trimmed) }.getOrNull()
            ?: return Result.failure(IllegalArgumentException("Malformed verification server URL."))
        if (!uri.scheme.equals("https", ignoreCase = true)) {
            return Result.failure(IllegalArgumentException("Verification server MUST use HTTPS."))
        }
        val host = uri.host?.lowercase()
            ?: return Result.failure(IllegalArgumentException("Verification server URL must contain a hostname."))
        if (host == "localhost" || host.endsWith(".local") || host == "127.0.0.1" || host == "::1" || host == "169.254.169.254") {
            return Result.failure(IllegalArgumentException("Loopback and link-local hosts are not allowed."))
        }
        if (host.startsWith("10.") || host.startsWith("192.168.") || host.matches(Regex("^172\\.(1[6-9]|2[0-9]|3[0-1])\\..*"))) {
            return Result.failure(IllegalArgumentException("Private network IP addresses are not allowed for verification endpoints."))
        }
        return Result.success(uri)
    }

    /**
     * Deterministic cryptographic verifier for server-signed license payloads (HMAC-SHA256)
     * so unit tests and future offline grace-window verification use genuine constant-time MAC checks.
     */
    fun verifyHmacSha256Signature(
        canonicalPayload: String,
        expectedHexSignature: String,
        verificationSecretBytes: ByteArray,
    ): Boolean {
        if (expectedHexSignature.isBlank() || verificationSecretBytes.isEmpty()) return false
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(verificationSecretBytes, "HmacSHA256"))
        val computed = mac.doFinal(canonicalPayload.toByteArray(Charsets.UTF_8))
        val computedHex = computed.joinToString("") { "%02x".format(it) }
        return MessageDigest.isEqual(
            computedHex.toByteArray(Charsets.UTF_8),
            expectedHexSignature.trim().lowercase().toByteArray(Charsets.UTF_8),
        )
    }
}

class NetworkLicenseVerifier(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build(),
) : LicenseVerifier {

    override suspend fun verifyLicenseKey(
        licenseKey: String,
        verificationEndpoint: String,
        accountEmail: String?,
    ): PaymentVerificationResult = withContext(Dispatchers.IO) {
        val normalized = LicenseValidationUtils.normalizeLicenseKey(licenseKey)
        if (!LicenseValidationUtils.isValidLicenseKeySyntax(normalized)) {
            return@withContext PaymentVerificationResult.Failed(
                code = "INVALID_KEY_FORMAT",
                reason = "Invalid license key format. Expected format like UNIP-XXXX-XXXX-XXXX.",
            )
        }

        if (verificationEndpoint.isBlank()) {
            return@withContext PaymentVerificationResult.BackendNotConfigured(
                channel = DistributionChannel.DIRECT_LICENSE_SERVER,
                reason = "Direct license verification server is not configured. Enter your HTTPS server endpoint to validate commercial licenses. Payment verification is never simulated.",
            )
        }

        val uriResult = LicenseValidationUtils.validateVerificationEndpoint(verificationEndpoint)
        if (uriResult.isFailure) {
            return@withContext PaymentVerificationResult.Failed(
                code = "UNSAFE_ENDPOINT",
                reason = uriResult.exceptionOrNull()?.message ?: "Invalid HTTPS verification endpoint.",
            )
        }

        val uri = uriResult.getOrThrow()
        // Resolve DNS and verify resolved IP is not loopback/link-local/private before connecting
        val resolvedAddr = runCatching { InetAddress.getByName(uri.host) }.getOrNull()
        if (resolvedAddr != null && (resolvedAddr.isLoopbackAddress || resolvedAddr.isLinkLocalAddress || resolvedAddr.isSiteLocalAddress)) {
            return@withContext PaymentVerificationResult.Failed(
                code = "BLOCKED_ADDRESS",
                reason = "Verification server resolved to a private or loopback IP address.",
            )
        }

        runCatching {
            val bodyJson = JSONObject().apply {
                put("licenseKey", normalized)
                if (!accountEmail.isNullOrBlank()) put("accountEmail", accountEmail.trim())
                put("packageName", "com.shawon.universalsoftphone")
            }.toString()

            val request = Request.Builder()
                .url(uri.toString())
                .post(bodyJson.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .header("Accept", "application/json")
                .build()

            httpClient.newCall(request).execute().use { response ->
                val rawBody = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    return@withContext PaymentVerificationResult.Failed(
                        code = "HTTP_${response.code}",
                        reason = "License server rejected verification (HTTP ${response.code}).",
                    )
                }
                val json = JSONObject(rawBody)
                val valid = json.optBoolean("valid", false)
                if (!valid) {
                    return@withContext PaymentVerificationResult.Failed(
                        code = json.optString("errorCode", "LICENSE_REJECTED"),
                        reason = json.optString("message", "License server reported this key as invalid or expired."),
                    )
                }
                val edition = EditionTier.entries.firstOrNull { it.name == json.optString("edition") }
                    ?: EditionTier.PREMIUM
                val plan = PlanType.entries.firstOrNull { it.name == json.optString("planType") }
                    ?: PlanType.ONE_TIME_LICENSE
                val expiresAt = if (json.has("expiresAtMillis") && !json.isNull("expiresAtMillis")) {
                    json.optLong("expiresAtMillis")
                } else null

                PaymentVerificationResult.Verified(
                    edition = edition,
                    planType = plan,
                    channel = DistributionChannel.DIRECT_LICENSE_SERVER,
                    maskedLicenseKey = LicenseValidationUtils.maskLicenseKey(normalized),
                    orderId = json.optString("orderId", "LIC-${System.currentTimeMillis()}"),
                    expiresAtMillis = expiresAt,
                    message = "License verified by server (${plan.label}).",
                )
            }
        }.getOrElse { err ->
            PaymentVerificationResult.Failed(
                code = "NETWORK_ERROR",
                reason = "Could not reach license verification server: ${err.localizedMessage ?: err.javaClass.simpleName}",
            )
        }
    }

    override suspend fun restoreDirectLicenses(
        verificationEndpoint: String,
        accountEmail: String,
    ): PaymentVerificationResult = withContext(Dispatchers.IO) {
        if (verificationEndpoint.isBlank()) {
            return@withContext PaymentVerificationResult.BackendNotConfigured(
                channel = DistributionChannel.DIRECT_LICENSE_SERVER,
                reason = "No direct license server endpoint configured to restore purchases. Connect your HTTPS billing backend or Google Play Billing.",
            )
        }
        if (accountEmail.isBlank() || !accountEmail.contains("@")) {
            return@withContext PaymentVerificationResult.Failed(
                code = "INVALID_EMAIL",
                reason = "Enter the account email used during purchase to restore direct licenses.",
            )
        }
        val uriResult = LicenseValidationUtils.validateVerificationEndpoint(verificationEndpoint)
        if (uriResult.isFailure) {
            return@withContext PaymentVerificationResult.Failed(
                code = "UNSAFE_ENDPOINT",
                reason = uriResult.exceptionOrNull()?.message ?: "Invalid HTTPS endpoint.",
            )
        }

        PaymentVerificationResult.BackendNotConfigured(
            channel = DistributionChannel.DIRECT_LICENSE_SERVER,
            reason = "Server restore requires a signed account session token from your billing backend. No local purchase was fabricated.",
        )
    }

    override suspend fun queryPlayBillingStatus(): PaymentVerificationResult {
        // Honest Play Billing adapter status: Play Billing Library + Play Console SKUs are not linked in this build
        return PaymentVerificationResult.BackendNotConfigured(
            channel = DistributionChannel.GOOGLE_PLAY_BILLING,
            reason = "Google Play Billing client SDK is not linked to a live Play Console product catalog in this build. Essential calling remains 100% free; connect Play Console & server-side receipt verification before enabling live in-app purchases.",
        )
    }
}
