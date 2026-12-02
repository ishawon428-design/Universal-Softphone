package com.example.firebase

import android.annotation.SuppressLint
import android.content.Context
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

/**
 * Firebase Authentication helper strictly using Google Sign-In via Jetpack Credential Manager.
 * Uses `R.string.default_web_client_id` generated from `app/google-services.json`.
 */
object FirebaseAuthHelper {
    private const val TAG = "FirebaseAuthHelper"

    fun authStateFlow(auth: FirebaseAuth): Flow<FirebaseUser?> = callbackFlow {
        val listener = FirebaseAuth.AuthStateListener { firebaseAuth ->
            trySend(firebaseAuth.currentUser)
        }
        auth.addAuthStateListener(listener)
        awaitClose { auth.removeAuthStateListener(listener) }
    }

    /**
     * Interactive "Sign in with Google" button flow using GetSignInWithGoogleOption.
     */
    suspend fun signInWithGoogle(
        activityContext: Context,
        auth: FirebaseAuth,
    ): Result<FirebaseUser> {
        return try {
            val webClientId = resolveDefaultWebClientId(activityContext)
            if (webClientId.isBlank()) {
                return Result.failure(
                    IllegalStateException(
                        "Google Sign-In is not configured (missing default_web_client_id from google-services.json)."
                    )
                )
            }
            val credentialManager = CredentialManager.create(activityContext)
            val googleOption = GetSignInWithGoogleOption.Builder(webClientId).build()
            val request = GetCredentialRequest.Builder()
                .addCredentialOption(googleOption)
                .build()

            val result = credentialManager.getCredential(
                context = activityContext,
                request = request,
            )
            val credential = result.credential
            if (credential is CustomCredential &&
                credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
            ) {
                val googleIdTokenCredential = GoogleIdTokenCredential.createFrom(credential.data)
                val firebaseCredential = GoogleAuthProvider.getCredential(googleIdTokenCredential.idToken, null)
                val authResult = auth.signInWithCredential(firebaseCredential).await()
                val user = authResult.user
                    ?: return Result.failure(IllegalStateException("Google Sign-In succeeded but returned no Firebase user."))
                Result.success(user)
            } else {
                Result.failure(IllegalStateException("Unexpected credential type received from Credential Manager."))
            }
        } catch (e: GetCredentialCancellationException) {
            Result.failure(Exception("Sign-in cancelled."))
        } catch (e: NoCredentialException) {
            Result.failure(Exception("No Google account available on this device. Add a Google account in Android Settings and try again."))
        } catch (e: GetCredentialException) {
            Log.e(TAG, "Credential Manager sign-in failed", e)
            Result.failure(Exception("Google Sign-In failed: ${e.errorMessage ?: e.localizedMessage ?: "unknown error"}"))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Firebase Google Sign-In failed", e)
            Result.failure(e)
        }
    }

    /**
     * Silent auto sign-in attempt for returning users using GetGoogleIdOption.
     */
    suspend fun trySilentGoogleSignIn(
        activityContext: Context,
        auth: FirebaseAuth,
    ): FirebaseUser? {
        if (auth.currentUser != null) return auth.currentUser
        return try {
            val webClientId = resolveDefaultWebClientId(activityContext)
            if (webClientId.isBlank()) return null
            val credentialManager = CredentialManager.create(activityContext)
            val googleIdOption = GetGoogleIdOption.Builder()
                .setFilterByAuthorizedAccounts(true)
                .setServerClientId(webClientId)
                .setAutoSelectEnabled(true)
                .build()
            val request = GetCredentialRequest.Builder()
                .addCredentialOption(googleIdOption)
                .build()
            val result = credentialManager.getCredential(activityContext, request)
            val credential = result.credential
            if (credential is CustomCredential &&
                credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
            ) {
                val token = GoogleIdTokenCredential.createFrom(credential.data)
                val authResult = auth.signInWithCredential(
                    GoogleAuthProvider.getCredential(token.idToken, null)
                ).await()
                authResult.user
            } else {
                null
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Safe sign-out running credential cleanup in NonCancellable before auth.signOut().
     */
    suspend fun signOut(
        context: Context,
        auth: FirebaseAuth,
        onBeforeSignOut: suspend () -> Unit = {},
    ) {
        withContext(NonCancellable) {
            runCatching { onBeforeSignOut() }
            runCatching {
                CredentialManager.create(context).clearCredentialState(ClearCredentialStateRequest())
            }
            runCatching { auth.signOut() }
        }
    }

    /**
     * Resolves the Web OAuth Client ID (`default_web_client_id`) generated at build time by the
     * Google Services Gradle plugin from `app/google-services.json` (`oauth_client` with `client_type: 3`).
     *
     * Lookup via `resources.getIdentifier` avoids a compile-time `R.string.default_web_client_id`
     * failure when `MissingGoogleServicesStrategy.WARN` runs in CI without `google-services.json`,
     * while returning the exact real generated Web Client ID whenever `google-services.json` is present.
     */
    @SuppressLint("DiscouragedApi")
    internal fun resolveDefaultWebClientId(context: Context): String {
        val res = context.resources
        val resId = res.getIdentifier("default_web_client_id", "string", context.packageName)
            .takeIf { it != 0 }
            ?: res.getIdentifier("default_web_client_id", "string", "com.example")
        if (resId == 0) return ""
        return runCatching { context.getString(resId).trim() }.getOrDefault("")
    }
}
