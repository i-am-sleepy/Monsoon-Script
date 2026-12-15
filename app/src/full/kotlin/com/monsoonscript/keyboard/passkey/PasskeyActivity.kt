package com.monsoonscript.keyboard.passkey

import android.annotation.TargetApi
import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.credentials.CreatePublicKeyCredentialRequest
import androidx.credentials.CreatePublicKeyCredentialResponse
import androidx.credentials.GetCredentialResponse
import androidx.credentials.GetPublicKeyCredentialOption
import androidx.credentials.PublicKeyCredential
import androidx.credentials.exceptions.CreateCredentialUnknownException
import androidx.credentials.exceptions.GetCredentialUnknownException
import androidx.credentials.provider.PendingIntentHandler
import com.monsoonscript.keyboard.R
import com.monsoonscript.keyboard.autofill.UnlockGate
import com.monsoonscript.keyboard.vault.VaultHub
import com.monsoonscript.keyboard.voice.CrashLog
import com.monsoonscript.vault.PasskeyCreate
import com.monsoonscript.vault.VaultError
import com.monsoonscript.vault.VaultException
import com.monsoonscript.vault.WebAuthnRequests

/**
 * The invisible screen behind a tap in Android's passkey sheet (E1.30.4, D113). It makes sure the vault is open (the unlock card opens over it if not), works out
 * who is asking and for which site ([PasskeyPlans]), asks the owner to confirm with the phone's fingerprint or screen lock when the site wants that
 * ([PasskeyVerification]), and then lets the vault process make or sign the passkey (the private key never leaves that process). It shows nothing of its own.
 * MODE_UNLOCK is the "Unlock vault" row: after the unlock it hands the list of passkeys back to Android.
 */
@TargetApi(34)
internal class PasskeyActivity : Activity() {
    private var gate: UnlockGate? = null
    private var verification: PasskeyVerification? = null
    private var mode = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.decorView.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        mode = intent.getStringExtra(X_MODE).orEmpty()
        if (savedInstanceState != null) { // recreated by the system: start over from the sheet
            cancel()
            return
        }
        gate = UnlockGate(this, ::proceed, ::cancel)
    }

    override fun onResume() {
        super.onResume()
        gate?.resume()
    }

    override fun onDestroy() {
        verification?.cancel()
        super.onDestroy()
    }

    private fun proceed() {
        try {
            when (mode) {
                MODE_UNLOCK -> unlockList()
                MODE_GET -> signIn()
                MODE_CREATE -> create()
                else -> cancel()
            }
        } catch (e: PasskeyProblem) {
            problem(getString(e.text))
        } catch (e: Exception) {
            survived(e)
            problem(getString(R.string.vault_err_generic, e.message ?: e.javaClass.simpleName))
        }
    }

    /** "Unlock vault" was tapped and the vault is open now: the same list the sheet would have shown, handed back to Android. */
    private fun unlockList() {
        val request = PendingIntentHandler.retrieveBeginGetCredentialRequest(intent) ?: return cancel()
        VaultHub.client(this).async({ v -> PasskeyEntries.find(v, request) }) { r ->
            r.fold({ lookup -> finishWith { PendingIntentHandler.setBeginGetCredentialResponse(it, PasskeyEntries.response(this, lookup)) } }, ::fail)
        }
    }

    private fun signIn() {
        val request = PendingIntentHandler.retrieveProviderGetCredentialRequest(intent) ?: return cancel()
        val entryId = intent.getStringExtra(X_ENTRY) ?: return cancel()
        val option = request.credentialOptions.filterIsInstance<GetPublicKeyCredentialOption>().firstOrNull() ?: return cancel()
        val g = PasskeyPlans.get(this, request.callingAppInfo, option.requestJson, option.clientDataHash)
        verify(g.request.userVerification, getString(R.string.passkey_verify_signin, g.plan.rpId)) { verified ->
            VaultHub.client(this).async({ v ->
                // the passkey must belong to the site that is asking (the row was made for it, this keeps it true if the request or the vault changed meanwhile)
                if (v.passkeysFor(g.plan.rpId, g.request.allowIds).none { it.entryId == entryId }) throw VaultException(VaultError.NOT_FOUND, "The passkey is gone")
                v.signPasskey(entryId, g.plan.clientDataHash, g.plan.clientDataJson, verified)
            }) { r ->
                r.fold(
                    { json -> finishWith { PendingIntentHandler.setGetCredentialResponse(it, GetCredentialResponse(PublicKeyCredential(json))) } },
                    { e -> if (e is VaultException && e.code == VaultError.NOT_FOUND) problem(getString(R.string.passkey_err_not_found)) else fail(e) },
                )
            }
        }
    }

    private fun create() {
        val request = PendingIntentHandler.retrieveProviderCreateCredentialRequest(intent) ?: return cancel()
        val call = request.callingRequest as? CreatePublicKeyCredentialRequest ?: return cancel()
        val c = PasskeyPlans.create(this, request.callingAppInfo, call.requestJson, call.clientDataHash)
        if (!c.request.supportsEs256) throw PasskeyProblem(R.string.passkey_err_algorithm)
        verify(c.request.userVerification, getString(R.string.passkey_verify_create, c.plan.rpId)) { verified ->
            val q = PasskeyCreate(
                rpId = c.plan.rpId, rpName = c.request.rpName, userId = c.request.userId, userName = c.request.userName, userDisplayName = c.request.userDisplayName,
                clientDataJson = c.plan.clientDataJson, userVerified = verified, excludeIds = c.request.excludeIds,
            )
            VaultHub.client(this).async({ it.createPasskey(q) }) { r ->
                r.fold(
                    { created ->
                        Toast.makeText(this, R.string.passkey_saved, Toast.LENGTH_SHORT).show()
                        finishWith { PendingIntentHandler.setCreateCredentialResponse(it, CreatePublicKeyCredentialResponse(created.responseJson)) }
                    },
                    { e -> if (e is VaultException && e.code == VaultError.INVALID) problem(getString(R.string.passkey_err_exists)) else fail(e) },
                )
            }
        }
    }

    /**
     * The site's wish decides: "required" must be confirmed (no fingerprint or screen lock = refused), "preferred" is confirmed when the phone can, and
     * "discouraged" is never asked. [then] gets whether the owner was verified, which goes into the passkey's answer.
     */
    private fun verify(policy: String, subtitle: String, then: (Boolean) -> Unit) {
        if (policy == WebAuthnRequests.UV_DISCOURAGED) return then(false)
        val v = PasskeyVerification(this).also { verification = it }
        if (!v.available()) {
            if (policy == WebAuthnRequests.UV_REQUIRED) throw PasskeyProblem(R.string.passkey_err_verify_needed)
            return then(false)
        }
        v.show(getString(R.string.passkey_verify_title), subtitle) { outcome ->
            when (outcome) {
                PasskeyVerification.Outcome.VERIFIED -> then(true)
                PasskeyVerification.Outcome.CANCELLED -> cancel()
                PasskeyVerification.Outcome.ERROR -> problem(getString(R.string.vault_err_generic, "verification"))
            }
        }
    }

    private fun finishWith(fill: (Intent) -> Unit) {
        if (isFinishing) return
        try {
            val result = Intent()
            fill(result)
            setResult(RESULT_OK, result)
        } catch (e: Exception) {
            survived(e)
            setResult(RESULT_CANCELED)
        }
        finish()
    }

    private fun fail(e: Throwable) {
        if (isFinishing) return
        problem(VaultHub.message(this, e))
    }

    /** Tells the owner and Android what went wrong (the site then shows its own "could not sign in"); the unlock row just closes. */
    private fun problem(text: String) {
        if (isFinishing) return
        Toast.makeText(this, text, Toast.LENGTH_LONG).show()
        val result = Intent()
        try {
            when (mode) {
                MODE_GET -> PendingIntentHandler.setGetCredentialException(result, GetCredentialUnknownException(text))
                MODE_CREATE -> PendingIntentHandler.setCreateCredentialException(result, CreateCredentialUnknownException(text))
                else -> return cancel()
            }
            setResult(RESULT_OK, result)
        } catch (e: Exception) {
            setResult(RESULT_CANCELED)
        }
        finish()
    }

    private fun cancel() {
        setResult(RESULT_CANCELED)
        finish()
    }

    private fun survived(e: Exception) {
        try {
            CrashLog.record(this, "Passkey screen", e)
        } catch (x: Throwable) {
            // the record must never be the next problem
        }
    }

    companion object {
        const val X_MODE = "monsoon.passkey.mode"
        const val X_ENTRY = "monsoon.passkey.entry"
        const val MODE_UNLOCK = "unlock"
        const val MODE_GET = "get"
        const val MODE_CREATE = "create"
    }
}
