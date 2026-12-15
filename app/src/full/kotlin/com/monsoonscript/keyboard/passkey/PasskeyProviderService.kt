package com.monsoonscript.keyboard.passkey

import android.annotation.TargetApi
import android.os.CancellationSignal
import android.os.OutcomeReceiver
import androidx.credentials.exceptions.ClearCredentialException
import androidx.credentials.exceptions.CreateCredentialException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.provider.BeginCreateCredentialRequest
import androidx.credentials.provider.BeginCreateCredentialResponse
import androidx.credentials.provider.BeginCreatePublicKeyCredentialRequest
import androidx.credentials.provider.BeginGetCredentialRequest
import androidx.credentials.provider.BeginGetCredentialResponse
import androidx.credentials.provider.CredentialProviderService
import androidx.credentials.provider.ProviderClearCredentialStateRequest
import com.monsoonscript.keyboard.vault.VaultHub
import com.monsoonscript.keyboard.vault.VaultPrefs
import com.monsoonscript.keyboard.voice.CrashLog
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The password vault as an Android passkey provider (E1.30.4, D113): Android's Credential Manager asks here when an app or a browser page wants to make or use
 * a passkey. Only passkeys (logins stay with Autofill). The answer is rows for the sheet (see [PasskeyEntries]); the key is only used after the tap, inside the
 * vault process (see [PasskeyActivity]). Like the Autofill service this lives in the keyboard's own process, so nothing here may throw: whatever goes wrong
 * is written to the problem report and the request simply gets no rows.
 */
@TargetApi(34)
internal class PasskeyProviderService : CredentialProviderService() {
    override fun onBeginGetCredentialRequest(
        request: BeginGetCredentialRequest,
        cancellationSignal: CancellationSignal,
        callback: OutcomeReceiver<BeginGetCredentialResponse, GetCredentialException>,
    ) {
        try {
            beginGet(request, cancellationSignal, callback)
        } catch (e: Exception) {
            survived("Passkey sign-in request", e)
            answer(callback, BeginGetCredentialResponse())
        }
    }

    private fun beginGet(request: BeginGetCredentialRequest, cancellationSignal: CancellationSignal, callback: OutcomeReceiver<BeginGetCredentialResponse, GetCredentialException>) {
        if (!VaultPrefs(this).hasVault) return answer(callback, BeginGetCredentialResponse())
        val cancelled = AtomicBoolean(false)
        cancellationSignal.setOnCancelListener { cancelled.set(true) }
        VaultHub.client(this).async({ v -> if (v.status().unlocked) PasskeyEntries.find(v, request) else null }) { r ->
            if (cancelled.get()) return@async
            try {
                val response = r.fold(
                    onSuccess = { lookup -> if (lookup == null) PasskeyEntries.unlockResponse(this) else PasskeyEntries.response(this, lookup) },
                    onFailure = { e -> if (VaultHub.isLocked(e)) PasskeyEntries.unlockResponse(this) else BeginGetCredentialResponse() },
                )
                answer(callback, response)
            } catch (e: Exception) {
                survived("Passkey sign-in answer", e)
                answer(callback, BeginGetCredentialResponse())
            }
        }
    }

    override fun onBeginCreateCredentialRequest(
        request: BeginCreateCredentialRequest,
        cancellationSignal: CancellationSignal,
        callback: OutcomeReceiver<BeginCreateCredentialResponse, CreateCredentialException>,
    ) {
        try {
            val response = if (request is BeginCreatePublicKeyCredentialRequest && VaultPrefs(this).hasVault) PasskeyEntries.createResponse(this) else BeginCreateCredentialResponse()
            callback.onResult(response)
        } catch (e: Exception) {
            survived("Passkey create request", e)
            try {
                callback.onResult(BeginCreateCredentialResponse())
            } catch (x: Exception) {
                // the request is gone already
            }
        }
    }

    /** Nothing is kept per app here, so there is nothing to clear. */
    override fun onClearCredentialStateRequest(
        request: ProviderClearCredentialStateRequest,
        cancellationSignal: CancellationSignal,
        callback: OutcomeReceiver<Void?, ClearCredentialException>,
    ) {
        try {
            callback.onResult(null)
        } catch (e: Exception) {
            // the request is gone already
        }
    }

    private fun answer(callback: OutcomeReceiver<BeginGetCredentialResponse, GetCredentialException>, response: BeginGetCredentialResponse) {
        try {
            callback.onResult(response)
        } catch (e: Exception) {
            // the request is gone already
        }
    }

    private fun survived(what: String, e: Exception) {
        try {
            CrashLog.record(this, what, e)
        } catch (x: Throwable) {
            // the record must never be the next problem
        }
    }
}
