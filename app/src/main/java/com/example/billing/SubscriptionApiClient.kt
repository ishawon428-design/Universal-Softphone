package com.example.billing

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder

/**
 * Real HTTP/HTTPS API client for the Universal Softphone Subscription & Private Admin backend.
 *
 * Security guarantees:
 * - Enforces HTTPS for all public/remote servers (allows cleartext HTTP strictly for loopback/emulator local testing).
 * - Never embeds admin credentials or signing secrets in the Android client.
 * - Never simulates verification, fake payment approvals, or offline activation code redemption.
 */
class SubscriptionApiClient(
    private val connectTimeoutMs: Int = 8_000,
    private val readTimeoutMs: Int = 10_000,
) {
    fun validateBaseUrl(rawUrl: String): Pair<String?, String?> {
        val trimmed = rawUrl.trim().trimEnd('/')
        if (trimmed.isBlank()) {
            return null to "Subscription backend HTTPS URL is not configured yet. Deploy /backend and enter its HTTPS URL."
        }
        val uri = runCatching { URI(trimmed) }.getOrNull()
            ?: return null to "Invalid backend URL format."
        val scheme = uri.scheme?.lowercase() ?: ""
        val host = uri.host?.lowercase() ?: ""
        if (host.isBlank()) {
            return null to "Backend URL must include a valid host."
        }
        val isLocalLoopback = host == "127.0.0.1" || host == "localhost" || host == "10.0.2.2"
        if (scheme == "https") {
            return trimmed to null
        }
        if (scheme == "http" && isLocalLoopback) {
            return trimmed to null
        }
        return null to "HTTPS is strictly required for remote subscription backend URLs."
    }

    suspend fun fetchPlans(baseUrl: String): SubscriptionApiResult<PlansCatalogResponse> =
        requestJson(baseUrl, "GET", "/api/v1/plans") { json ->
            val plansArr = json.optJSONArray("plans") ?: JSONArray()
            val plans = parsePlans(plansArr)
            val cfgObj = json.optJSONObject("paymentConfig")
            val paymentConfig = BkashPaymentConfig(
                method = cfgObj?.optString("method", "bKash") ?: "bKash",
                paymentNumber = cfgObj?.optString("paymentNumber", BkashPaymentConfig.DEFAULT_BKASH_NUMBER)
                    ?: BkashPaymentConfig.DEFAULT_BKASH_NUMBER,
                paymentType = cfgObj?.optString("paymentType", "Manual Send Money") ?: "Manual Send Money",
                whatsappIntlNumber = cfgObj?.optString("whatsappIntlNumber", BkashPaymentConfig.DEFAULT_WHATSAPP_INTL)
                    ?: BkashPaymentConfig.DEFAULT_WHATSAPP_INTL,
            )
            PlansCatalogResponse(plans = plans, paymentConfig = paymentConfig)
        }

    suspend fun submitBkashOrder(
        baseUrl: String,
        orderId: String,
        planId: String,
        bkashTrxId: String,
        senderBkashNumber: String,
        customerName: String,
        customerPhone: String,
        deviceId: String,
    ): SubscriptionApiResult<PaymentOrderDto> {
        val payload = JSONObject().apply {
            put("orderId", orderId)
            put("planId", planId)
            put("bkashTrxId", bkashTrxId.trim().uppercase())
            put("senderBkashNumber", senderBkashNumber.trim())
            put("customerName", customerName.trim())
            put("customerPhone", customerPhone.trim())
            put("deviceId", deviceId)
        }
        return requestJson(baseUrl, "POST", "/api/v1/orders", body = payload) { json ->
            parseOrder(json.getJSONObject("order"))
        }
    }

    suspend fun checkOrderStatus(
        baseUrl: String,
        orderId: String,
    ): SubscriptionApiResult<PaymentOrderDto> {
        val safeId = URLEncoder.encode(orderId.trim(), "UTF-8")
        return requestJson(baseUrl, "GET", "/api/v1/orders/$safeId") { json ->
            parseOrder(json.getJSONObject("order"))
        }
    }

    suspend fun redeemActivationCode(
        baseUrl: String,
        activationCode: String,
        deviceId: String,
        customerName: String,
        customerPhone: String,
    ): SubscriptionApiResult<RedeemActivationResponse> {
        val payload = JSONObject().apply {
            put("activationCode", activationCode.trim().uppercase())
            put("deviceId", deviceId)
            put("customerName", customerName.trim())
            put("customerPhone", customerPhone.trim())
        }
        return requestJson(baseUrl, "POST", "/api/v1/activations/redeem", body = payload) { json ->
            RedeemActivationResponse(
                activated = json.optBoolean("activated", false),
                subscription = parseSubscription(json.getJSONObject("subscription")),
                message = json.optString("message", "Subscription activated."),
            )
        }
    }

    suspend fun fetchSubscriptionStatus(
        baseUrl: String,
        deviceId: String,
    ): SubscriptionApiResult<SubscriptionStatusResponse> {
        val safeDev = URLEncoder.encode(deviceId, "UTF-8")
        return requestJson(baseUrl, "GET", "/api/v1/subscriptions/status?deviceId=$safeDev") { json ->
            val subObj = json.optJSONObject("subscription")
            SubscriptionStatusResponse(
                active = json.optBoolean("active", false),
                subscription = subObj?.let { parseSubscription(it) },
            )
        }
    }

    // --- ADMIN APIs ---

    suspend fun adminBootstrapStatus(baseUrl: String): SubscriptionApiResult<AdminBootstrapStatus> =
        requestJson(baseUrl, "GET", "/api/v1/admin/bootstrap-status") { json ->
            AdminBootstrapStatus(
                configured = json.optBoolean("configured", false),
                envManaged = json.optBoolean("envManaged", false),
            )
        }

    suspend fun adminBootstrap(baseUrl: String, password: String): SubscriptionApiResult<Boolean> {
        val payload = JSONObject().apply { put("password", password) }
        return requestJson(baseUrl, "POST", "/api/v1/admin/bootstrap", body = payload) { json ->
            json.optBoolean("configured", false)
        }
    }

    suspend fun adminLogin(baseUrl: String, password: String): SubscriptionApiResult<AdminLoginResponse> {
        val payload = JSONObject().apply { put("password", password) }
        return requestJson(baseUrl, "POST", "/api/v1/admin/login", body = payload) { json ->
            AdminLoginResponse(
                token = json.getString("token"),
                expiresAtMillis = json.optLong("expiresAtMillis", 0L),
            )
        }
    }

    suspend fun adminLogout(baseUrl: String, token: String): SubscriptionApiResult<Boolean> =
        requestJson(baseUrl, "POST", "/api/v1/admin/logout", bearerToken = token) { json ->
            json.optBoolean("loggedOut", true)
        }

    suspend fun adminDashboard(
        baseUrl: String,
        token: String,
    ): SubscriptionApiResult<Pair<AdminDashboardSummary, List<SubscriptionPlanDto>>> =
        requestJson(baseUrl, "GET", "/api/v1/admin/dashboard", bearerToken = token) { json ->
            val dashObj = json.getJSONObject("dashboard")
            val summary = AdminDashboardSummary(
                totalPremiumUsers = dashObj.optInt("totalPremiumUsers", 0),
                activeSubscriptions = dashObj.optInt("activeSubscriptions", 0),
                pendingPaymentRequests = dashObj.optInt("pendingPaymentRequests", 0),
                expiredSubscriptions = dashObj.optInt("expiredSubscriptions", 0),
                lifetimeUsers = dashObj.optInt("lifetimeUsers", 0),
            )
            val plans = parsePlans(json.optJSONArray("plans") ?: JSONArray())
            summary to plans
        }

    suspend fun adminUpdatePlans(
        baseUrl: String,
        token: String,
        plans: List<SubscriptionPlanDto>,
    ): SubscriptionApiResult<List<SubscriptionPlanDto>> {
        val arr = JSONArray()
        plans.forEach { p ->
            arr.put(
                JSONObject().apply {
                    put("id", p.id)
                    put("name", p.name)
                    put("priceBdt", p.priceBdt)
                    put("durationLabel", p.durationLabel)
                    if (p.durationDays != null) put("durationDays", p.durationDays) else put("durationDays", JSONObject.NULL)
                    put("isLifetime", p.isLifetime)
                    put("badge", p.badge)
                    put("active", p.active)
                }
            )
        }
        val payload = JSONObject().apply { put("plans", arr) }
        return requestJson(baseUrl, "PUT", "/api/v1/admin/plans", bearerToken = token, body = payload) { json ->
            parsePlans(json.optJSONArray("plans") ?: JSONArray())
        }
    }

    suspend fun adminListPayments(
        baseUrl: String,
        token: String,
    ): SubscriptionApiResult<List<PaymentOrderDto>> =
        requestJson(baseUrl, "GET", "/api/v1/admin/payments", bearerToken = token) { json ->
            val arr = json.optJSONArray("payments") ?: JSONArray()
            buildList {
                for (i in 0 until arr.length()) {
                    add(parseOrder(arr.getJSONObject(i)))
                }
            }
        }

    suspend fun adminApprovePayment(
        baseUrl: String,
        token: String,
        orderId: String,
        note: String = "Approved after bKash verification",
    ): SubscriptionApiResult<PaymentOrderDto> {
        val safeId = URLEncoder.encode(orderId, "UTF-8")
        val payload = JSONObject().apply { put("note", note) }
        return requestJson(
            baseUrl,
            "POST",
            "/api/v1/admin/payments/$safeId/approve",
            bearerToken = token,
            body = payload,
        ) { json ->
            parseOrder(json.getJSONObject("order"))
        }
    }

    suspend fun adminRejectPayment(
        baseUrl: String,
        token: String,
        orderId: String,
        note: String,
    ): SubscriptionApiResult<PaymentOrderDto> {
        val safeId = URLEncoder.encode(orderId, "UTF-8")
        val payload = JSONObject().apply { put("note", note.ifBlank { "Payment could not be verified" }) }
        return requestJson(
            baseUrl,
            "POST",
            "/api/v1/admin/payments/$safeId/reject",
            bearerToken = token,
            body = payload,
        ) { json ->
            parseOrder(json.getJSONObject("order"))
        }
    }

    suspend fun adminListCodes(
        baseUrl: String,
        token: String,
    ): SubscriptionApiResult<List<ActivationCodeDto>> =
        requestJson(baseUrl, "GET", "/api/v1/admin/codes", bearerToken = token) { json ->
            val arr = json.optJSONArray("codes") ?: JSONArray()
            buildList {
                for (i in 0 until arr.length()) {
                    add(parseCode(arr.getJSONObject(i)))
                }
            }
        }

    suspend fun adminGenerateCode(
        baseUrl: String,
        token: String,
        planId: String,
        orderId: String = "",
        validityHours: Int = 168,
        durationDaysOverride: Int? = null,
        isLifetimeOverride: Boolean? = null,
        customerName: String = "",
        customerPhone: String = "",
    ): SubscriptionApiResult<ActivationCodeDto> {
        val payload = JSONObject().apply {
            put("planId", planId)
            if (orderId.isNotBlank()) put("orderId", orderId.trim())
            put("validityHours", validityHours)
            if (durationDaysOverride != null) put("durationDays", durationDaysOverride)
            if (isLifetimeOverride != null) put("isLifetime", isLifetimeOverride)
            if (customerName.isNotBlank()) put("customerName", customerName.trim())
            if (customerPhone.isNotBlank()) put("customerPhone", customerPhone.trim())
        }
        return requestJson(
            baseUrl,
            "POST",
            "/api/v1/admin/codes/generate",
            bearerToken = token,
            body = payload,
        ) { json ->
            parseCode(json.getJSONObject("activationCode"))
        }
    }

    suspend fun adminRevokeCode(
        baseUrl: String,
        token: String,
        code: String,
    ): SubscriptionApiResult<ActivationCodeDto> {
        val safeCode = URLEncoder.encode(code.trim().uppercase(), "UTF-8")
        return requestJson(
            baseUrl,
            "POST",
            "/api/v1/admin/codes/$safeCode/revoke",
            bearerToken = token,
        ) { json ->
            parseCode(json.getJSONObject("activationCode"))
        }
    }

    suspend fun adminListSubscriptions(
        baseUrl: String,
        token: String,
    ): SubscriptionApiResult<List<ServerSubscriptionDto>> =
        requestJson(baseUrl, "GET", "/api/v1/admin/subscriptions", bearerToken = token) { json ->
            val arr = json.optJSONArray("subscriptions") ?: JSONArray()
            buildList {
                for (i in 0 until arr.length()) {
                    add(parseSubscription(arr.getJSONObject(i)))
                }
            }
        }

    suspend fun adminExtendSubscription(
        baseUrl: String,
        token: String,
        subscriptionId: String,
        extraDays: Int = 30,
        makeLifetime: Boolean = false,
    ): SubscriptionApiResult<ServerSubscriptionDto> {
        val safeId = URLEncoder.encode(subscriptionId, "UTF-8")
        val payload = JSONObject().apply {
            put("extraDays", extraDays)
            put("makeLifetime", makeLifetime)
        }
        return requestJson(
            baseUrl,
            "POST",
            "/api/v1/admin/subscriptions/$safeId/extend",
            bearerToken = token,
            body = payload,
        ) { json ->
            parseSubscription(json.getJSONObject("subscription"))
        }
    }

    suspend fun adminRevokeSubscription(
        baseUrl: String,
        token: String,
        subscriptionId: String,
        reason: String = "Revoked by administrator",
    ): SubscriptionApiResult<ServerSubscriptionDto> {
        val safeId = URLEncoder.encode(subscriptionId, "UTF-8")
        val payload = JSONObject().apply { put("reason", reason) }
        return requestJson(
            baseUrl,
            "POST",
            "/api/v1/admin/subscriptions/$safeId/revoke",
            bearerToken = token,
            body = payload,
        ) { json ->
            parseSubscription(json.getJSONObject("subscription"))
        }
    }

    suspend fun adminListAuditLogs(
        baseUrl: String,
        token: String,
    ): SubscriptionApiResult<List<AuditLogDto>> =
        requestJson(baseUrl, "GET", "/api/v1/admin/audit-logs", bearerToken = token) { json ->
            val arr = json.optJSONArray("auditLogs") ?: JSONArray()
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    add(
                        AuditLogDto(
                            id = obj.optString("id"),
                            timestampMillis = obj.optLong("timestampMillis", 0L),
                            action = obj.optString("action"),
                            actor = obj.optString("actor"),
                            summary = obj.optString("summary"),
                        )
                    )
                }
            }
        }

    private suspend fun <T> requestJson(
        baseUrl: String,
        method: String,
        path: String,
        bearerToken: String? = null,
        body: JSONObject? = null,
        parser: (JSONObject) -> T,
    ): SubscriptionApiResult<T> = withContext(Dispatchers.IO) {
        val (validatedBase, errMsg) = validateBaseUrl(baseUrl)
        if (validatedBase == null) {
            return@withContext SubscriptionApiResult.BackendNotConfigured(
                errMsg ?: "Subscription backend URL is not configured."
            )
        }

        var conn: HttpURLConnection? = null
        try {
            conn = (URL("$validatedBase$path").openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                setRequestProperty("Accept", "application/json")
                if (!bearerToken.isNullOrBlank()) {
                    setRequestProperty("Authorization", "Bearer $bearerToken")
                }
                if (body != null) {
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                }
            }
            if (body != null) {
                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                    writer.write(body.toString())
                }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val raw = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            val json = runCatching { JSONObject(raw.ifBlank { "{}" }) }.getOrElse { JSONObject() }

            if (code in 200..299) {
                SubscriptionApiResult.Success(parser(json))
            } else {
                SubscriptionApiResult.Error(
                    httpCode = code,
                    errorCode = json.optString("error", "HTTP_$code"),
                    message = json.optString("message", "Server rejected request (HTTP $code)."),
                )
            }
        } catch (t: Throwable) {
            SubscriptionApiResult.Error(
                httpCode = 0,
                errorCode = "NETWORK_ERROR",
                message = "Unable to reach subscription backend: ${t.localizedMessage ?: "Network unavailable"}.",
            )
        } finally {
            conn?.disconnect()
        }
    }

    private fun parsePlans(arr: JSONArray): List<SubscriptionPlanDto> = buildList {
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            val durationDays = if (obj.isNull("durationDays")) null else obj.optInt("durationDays")
            add(
                SubscriptionPlanDto(
                    id = obj.optString("id"),
                    name = obj.optString("name"),
                    priceBdt = obj.optInt("priceBdt"),
                    durationLabel = obj.optString("durationLabel"),
                    durationDays = durationDays,
                    isLifetime = obj.optBoolean("isLifetime", false),
                    badge = obj.optString("badge", ""),
                    active = obj.optBoolean("active", true),
                )
            )
        }
    }

    private fun parseOrder(obj: JSONObject): PaymentOrderDto = PaymentOrderDto(
        orderId = obj.optString("orderId"),
        planId = obj.optString("planId"),
        planName = obj.optString("planName"),
        amountBdt = obj.optInt("amountBdt"),
        bkashTrxId = obj.optString("bkashTrxId", ""),
        senderBkashNumber = obj.optString("senderBkashNumber", ""),
        customerName = obj.optString("customerName", ""),
        customerPhone = obj.optString("customerPhone", ""),
        deviceId = obj.optString("deviceId", ""),
        status = obj.optString("status", "PENDING"),
        createdAtMillis = obj.optLong("createdAtMillis", 0L),
        updatedAtMillis = obj.optLong("updatedAtMillis", 0L),
        adminNote = obj.optString("adminNote", ""),
        issuedCodeMasked = obj.optString("issuedCodeMasked", "").ifBlank { null },
    )

    private fun parseCode(obj: JSONObject): ActivationCodeDto = ActivationCodeDto(
        code = obj.optString("code"),
        planId = obj.optString("planId"),
        planName = obj.optString("planName"),
        isLifetime = obj.optBoolean("isLifetime", false),
        durationDays = if (obj.isNull("durationDays")) null else obj.optInt("durationDays"),
        validityHours = obj.optInt("validityHours", 168),
        createdAtMillis = obj.optLong("createdAtMillis", 0L),
        codeExpiresAtMillis = if (obj.isNull("codeExpiresAtMillis")) null else obj.optLong("codeExpiresAtMillis"),
        status = obj.optString("status", "ACTIVE"),
        orderId = obj.optString("orderId", ""),
        customerName = obj.optString("customerName", ""),
        customerPhone = obj.optString("customerPhone", ""),
        redeemedAtMillis = if (obj.isNull("redeemedAtMillis")) null else obj.optLong("redeemedAtMillis"),
        redeemedByDeviceId = obj.optString("redeemedByDeviceId", "").ifBlank { null },
    )

    private fun parseSubscription(obj: JSONObject): ServerSubscriptionDto = ServerSubscriptionDto(
        id = obj.optString("id"),
        deviceId = obj.optString("deviceId"),
        customerName = obj.optString("customerName", ""),
        customerPhone = obj.optString("customerPhone", ""),
        planId = obj.optString("planId"),
        planName = obj.optString("planName"),
        isLifetime = obj.optBoolean("isLifetime", false),
        status = obj.optString("status", "ACTIVE"),
        effectiveStatus = obj.optString("effectiveStatus", obj.optString("status", "ACTIVE")),
        activatedAtMillis = obj.optLong("activatedAtMillis", 0L),
        expiresAtMillis = if (obj.isNull("expiresAtMillis")) null else obj.optLong("expiresAtMillis"),
        activationCodeMasked = obj.optString("activationCodeMasked", "").ifBlank { null },
        orderId = obj.optString("orderId", ""),
        updatedAtMillis = obj.optLong("updatedAtMillis", 0L),
    )
}
