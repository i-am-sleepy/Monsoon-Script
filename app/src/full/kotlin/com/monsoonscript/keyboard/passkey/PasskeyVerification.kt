package com.monsoonscript.keyboard.passkey

import android.annotation.TargetApi
import android.app.Activity
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal

/**
 * "Confirm it's you" before a passkey is made or used (E1.30.4, D113): the phone's own prompt, fingerprint or the screen lock. A passkey is a strong login, so
 * the answer says "user verified" only when this prompt succeeded. [done] is called once on the main thread, unless [cancel] came first (nothing is delivered).
 */
@TargetApi(Build.VERSION_CODES.R)
internal class PasskeyVerification(private val activity: Activity) {
    enum class Outcome { VERIFIED, CANCELLED, ERROR }

    private var cancelCurrent: (() -> Unit)? = null

    /** Whether the phone can ask at all: a fingerprint or a screen lock is set up. */
    fun available(): Boolean {
        val manager = activity.getSystemService(BiometricManager::class.java) ?: return false
        return manager.canAuthenticate(AUTHENTICATORS) == BiometricManager.BIOMETRIC_SUCCESS
    }

    fun show(title: String, subtitle: String?, done: (Outcome) -> Unit) {
        var ended = false
        fun end(o: Outcome) {
            if (ended) return
            ended = true
            cancelCurrent = null
            done(o)
        }
        val builder = BiometricPrompt.Builder(activity).setTitle(title).setAllowedAuthenticators(AUTHENTICATORS)
        if (subtitle != null) builder.setSubtitle(subtitle)
        val signal = CancellationSignal()
        cancelCurrent = {
            if (!ended) {
                ended = true
                signal.cancel()
            }
        }
        try {
            builder.build().authenticate(signal, activity.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) = end(Outcome.VERIFIED)

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) =
                    end(if (errorCode == ERROR_CANCELED || errorCode == ERROR_USER_CANCELED || errorCode == ERROR_NEGATIVE_BUTTON) Outcome.CANCELLED else Outcome.ERROR)
            })
        } catch (e: RuntimeException) {
            end(Outcome.ERROR)
        }
    }

    /** The screen is going away: take the prompt down and deliver nothing. */
    fun cancel() {
        val c = cancelCurrent
        cancelCurrent = null
        c?.invoke()
    }

    private companion object {
        const val AUTHENTICATORS = BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL
        const val ERROR_CANCELED = 5
        const val ERROR_USER_CANCELED = 10
        const val ERROR_NEGATIVE_BUTTON = 13
    }
}
