package com.example.firebase

import android.util.Log
import com.google.firebase.auth.FirebaseAuth
import org.json.JSONArray
import org.json.JSONObject

enum class OperationType {
    CREATE,
    UPDATE,
    DELETE,
    LIST,
    GET,
    WRITE,
}

object FirestoreErrorHandler {
    private const val TAG = "FirestoreError"

    fun handleFirestoreError(
        error: Throwable,
        operationType: OperationType,
        path: String?,
        auth: FirebaseAuth? = runCatching { FirebaseAuth.getInstance() }.getOrNull(),
    ): String {
        val user = auth?.currentUser
        val providers = JSONArray().apply {
            user?.providerData?.forEach { info ->
                put(
                    JSONObject().apply {
                        put("providerId", info.providerId)
                        put("displayName", info.displayName ?: JSONObject.NULL)
                        put("email", info.email ?: JSONObject.NULL)
                    }
                )
            }
        }
        val payload = JSONObject().apply {
            put("error", error.message ?: error.toString())
            put("operationType", operationType.name.lowercase())
            put("path", path ?: JSONObject.NULL)
            put(
                "authInfo",
                JSONObject().apply {
                    put("userId", user?.uid ?: JSONObject.NULL)
                    put("email", user?.email ?: JSONObject.NULL)
                    put("emailVerified", user?.isEmailVerified ?: false)
                    put("providerInfo", providers)
                }
            )
        }
        val json = payload.toString()
        Log.e(TAG, "Firestore Error: $json", error)
        return json
    }

    fun userFriendlyMessage(error: Throwable): String {
        val raw = error.message.orEmpty()
        return when {
            raw.contains("PERMISSION_DENIED", ignoreCase = true) ->
                "Access denied by Firebase Security Rules. Please verify your account permissions."
            raw.contains("UNAVAILABLE", ignoreCase = true) ||
                raw.contains("Unable to resolve host", ignoreCase = true) ||
                raw.contains("offline", ignoreCase = true) ->
                "Network unavailable. Showing last cached subscription status."
            raw.contains("UNAUTHENTICATED", ignoreCase = true) ->
                "Please sign in with Google to sync with Firebase."
            else -> error.localizedMessage ?: "Firebase operation failed. Please try again."
        }
    }
}
