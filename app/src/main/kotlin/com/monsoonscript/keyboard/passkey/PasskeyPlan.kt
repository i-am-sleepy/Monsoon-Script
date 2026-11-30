package com.monsoonscript.keyboard.passkey

import android.annotation.TargetApi
import android.content.Context
import androidx.credentials.provider.CallingAppInfo
import com.monsoonscript.keyboard.R
import com.monsoonscript.vault.Passkeys
import com.monsoonscript.vault.WebAuthnRequests

/** Why a passkey request is turned down: [text] is the sentence for the owner (a string resource). */
internal class PasskeyProblem(val text: Int) : Exception()

/**
 * What a passkey is signed for (E1.30.4, D113): the site, the hash that is signed and the client data that goes back to the site with the answer. For a trusted
 * browser the browser brings its own client data, so [clientDataJson] is only the placeholder it swaps out ([Passkeys.PRIVILEGED_CLIENT_DATA]).
 */
internal class PasskeyPlan(val rpId: String, val clientDataHash: ByteArray, val clientDataJson: ByteArray)

/**
 * Works out, from Android's description of who is asking, whether and how a passkey request may be answered. A browser is trusted only when it is on the
 * allow lists in assets/passkey (Google's list of passkey-capable browsers and KeePassDX's community list); anything else that claims a web origin is refused.
 * For such a browser the site must really be the page's site. An ordinary app is known by its signing certificate (the site checks that), and the vault
 * writes the client data for it.
 */
@TargetApi(34)
internal object PasskeyPlans {
    class Get(val request: WebAuthnRequests.GetRequest, val plan: PasskeyPlan)

    class Create(val request: WebAuthnRequests.CreateRequest, val plan: PasskeyPlan)

    private val LISTS = listOf("passkey/privileged_apps_google.json", "passkey/privileged_apps_community.json")

    fun get(context: Context, info: CallingAppInfo, requestJson: String, clientDataHash: ByteArray?): Get {
        val parsed = WebAuthnRequests.parseGet(requestJson) ?: throw PasskeyProblem(R.string.passkey_err_bad_request)
        return Get(parsed, plan(context, info, parsed.rpId, parsed.challenge, false, clientDataHash))
    }

    fun create(context: Context, info: CallingAppInfo, requestJson: String, clientDataHash: ByteArray?): Create {
        val parsed = WebAuthnRequests.parseCreate(requestJson) ?: throw PasskeyProblem(R.string.passkey_err_bad_request)
        return Create(parsed, plan(context, info, parsed.rpId, parsed.challenge, true, clientDataHash))
    }

    private fun plan(context: Context, info: CallingAppInfo, rpId: String?, challenge: String, create: Boolean, clientDataHash: ByteArray?): PasskeyPlan {
        val origin = trustedOrigin(context, info)
        if (origin != null) {
            val site = rpId ?: WebAuthnRequests.hostOf(origin) ?: throw PasskeyProblem(R.string.passkey_err_bad_request)
            if (!WebAuthnRequests.rpMatchesOrigin(site, origin)) throw PasskeyProblem(R.string.passkey_err_site)
            val hash = clientDataHash ?: throw PasskeyProblem(R.string.passkey_err_no_hash)
            return PasskeyPlan(site, hash, Passkeys.PRIVILEGED_CLIENT_DATA)
        }
        val site = rpId ?: throw PasskeyProblem(R.string.passkey_err_bad_request)
        val certificate = info.signingInfo.apkContentsSigners.firstOrNull()?.toByteArray() ?: throw PasskeyProblem(R.string.passkey_err_bad_request)
        val data = WebAuthnRequests.clientDataJson(create, challenge, WebAuthnRequests.apkKeyHashOrigin(certificate), info.packageName)
        return PasskeyPlan(site, Passkeys.sha256(data), data)
    }

    /**
     * The page's origin when a browser on one of the lists vouches for it, null for an ordinary app. Android's check throws when a caller sets an origin
     * and is not on the list it is given, so the lists are tried one after the other and the caller is refused when none knows it.
     */
    private fun trustedOrigin(context: Context, info: CallingAppInfo): String? {
        for (name in LISTS) {
            val list = try {
                context.assets.open(name).use { String(it.readBytes(), Charsets.UTF_8) }
            } catch (e: java.io.IOException) {
                continue
            }
            try {
                return info.getOrigin(list)
            } catch (e: IllegalStateException) {
                // not on this list: try the next one
            }
        }
        throw PasskeyProblem(R.string.passkey_err_untrusted_browser)
    }
}
