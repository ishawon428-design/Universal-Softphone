package com.example.core.security

import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import androidx.core.content.ContextCompat

/**
 * Native Android 10+ (API 29+) BiometricPrompt helper with graceful PIN fallback on
 * older Android releases or devices without enrolled biometric credentials.
 */
object BiometricAuthHelper {

    enum class BiometricStatus(val label: String) {
        AVAILABLE("Biometric hardware enrolled & ready"),
        NONE_ENROLLED("Biometric hardware present, none enrolled in Android Settings"),
        NOT_AVAILABLE("Biometric authentication unavailable on this device/API"),
    }

    fun checkAvailability(context: Context): BiometricStatus {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return BiometricStatus.NOT_AVAILABLE
        }
        val manager = context.getSystemService(BiometricManager::class.java)
            ?: return BiometricStatus.NOT_AVAILABLE

        val result = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            manager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.BIOMETRIC_WEAK)
        } else {
            @Suppress("DEPRECATION")
            manager.canAuthenticate()
        }
        return when (result) {
            BiometricManager.BIOMETRIC_SUCCESS -> BiometricStatus.AVAILABLE
            BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> BiometricStatus.NONE_ENROLLED
            else -> BiometricStatus.NOT_AVAILABLE
        }
    }

    fun authenticate(
        context: Context,
        title: String = "Unlock Universal Softphone",
        subtitle: String = "Verify your identity to access UniPhone",
        negativeButtonText: String = "Use PIN",
        onSuccess: () -> Unit,
        onFallbackToPin: () -> Unit,
        onError: (String) -> Unit,
    ): CancellationSignal? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            onFallbackToPin()
            return null
        }
        val signal = CancellationSignal()
        val executor = ContextCompat.getMainExecutor(context)

        return runCatching {
            val builder = BiometricPrompt.Builder(context)
                .setTitle(title)
                .setSubtitle(subtitle)
                .setNegativeButton(negativeButtonText, executor) { _, _ ->
                    onFallbackToPin()
                }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                builder.setAllowedAuthenticators(
                    BiometricManager.Authenticators.BIOMETRIC_STRONG or
                        BiometricManager.Authenticators.BIOMETRIC_WEAK
                )
            }
            val prompt = builder.build()
            prompt.authenticate(
                signal,
                executor,
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                        onSuccess()
                    }

                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                        if (errorCode == BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED ||
                            errorCode == BiometricPrompt.BIOMETRIC_ERROR_CANCELED
                        ) {
                            onFallbackToPin()
                        } else {
                            onError(errString?.toString() ?: "Biometric authentication failed")
                        }
                    }

                    override fun onAuthenticationFailed() {
                        // System prompt displays retry message; keep dialog open
                    }
                }
            )
            signal
        }.getOrElse { err ->
            onError(err.localizedMessage ?: "Unable to launch biometric prompt")
            onFallbackToPin()
            null
        }
    }
}
