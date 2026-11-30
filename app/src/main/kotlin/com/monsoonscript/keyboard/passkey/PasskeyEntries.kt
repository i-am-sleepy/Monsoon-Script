package com.monsoonscript.keyboard.passkey

import android.annotation.TargetApi
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.credentials.provider.AuthenticationAction
import androidx.credentials.provider.BeginCreateCredentialResponse
import androidx.credentials.provider.BeginGetCredentialRequest
import androidx.credentials.provider.BeginGetCredentialResponse
import androidx.credentials.provider.BeginGetPublicKeyCredentialOption
import androidx.credentials.provider.CreateEntry
import androidx.credentials.provider.PublicKeyCredentialEntry
import com.monsoonscript.keyboard.R
import com.monsoonscript.vault.IVault
import com.monsoonscript.vault.PasskeyItem
import com.monsoonscript.vault.WebAuthnRequests

/**
 * What the passkey sheet of Android shows for the vault (E1.30.4, D113): one row per matching passkey (title and user name only, never the key), an "Unlock"
 * row when the vault is locked and one "save here" row when a site makes a passkey. Every row opens [PasskeyActivity] through a PendingIntent that Android
 * fills in with the request.
 */
@TargetApi(34)
internal object PasskeyEntries {
    /** The passkeys the vault holds for the site of a sign-in request ([option] is null when the request is not for passkeys). */
    class Lookup(val option: BeginGetPublicKeyCredentialOption?, val items: List<PasskeyItem>)

    /** Runs on the vault thread with an open vault. A request that names no site finds nothing (a browser always names it). */
    fun find(v: IVault, request: BeginGetCredentialRequest): Lookup {
        val option = request.beginGetCredentialOptions.filterIsInstance<BeginGetPublicKeyCredentialOption>().firstOrNull() ?: return Lookup(null, emptyList())
        val parsed = WebAuthnRequests.parseGet(option.requestJson)
        val site = parsed?.rpId ?: return Lookup(option, emptyList())
        return Lookup(option, v.passkeysFor(site, parsed.allowIds))
    }

    fun response(context: Context, lookup: Lookup): BeginGetCredentialResponse {
        val option = lookup.option ?: return BeginGetCredentialResponse()
        val entries = lookup.items.mapIndexed { n, item ->
            val intent = Intent(context, PasskeyActivity::class.java).putExtra(PasskeyActivity.X_MODE, PasskeyActivity.MODE_GET).putExtra(PasskeyActivity.X_ENTRY, item.entryId)
            PublicKeyCredentialEntry.Builder(context, item.username.ifEmpty { item.title }, pending(context, REQUEST_GET + n, intent), option)
                .setDisplayName(item.title)
                .build()
        }
        return BeginGetCredentialResponse(credentialEntries = entries)
    }

    /** The vault is locked: one row that opens the unlock card and then hands the real list back to Android. */
    fun unlockResponse(context: Context): BeginGetCredentialResponse {
        val intent = Intent(context, PasskeyActivity::class.java).putExtra(PasskeyActivity.X_MODE, PasskeyActivity.MODE_UNLOCK)
        return BeginGetCredentialResponse(
            authenticationActions = listOf(AuthenticationAction(context.getString(R.string.passkey_unlock_title), pending(context, REQUEST_UNLOCK, intent))),
        )
    }

    fun createResponse(context: Context): BeginCreateCredentialResponse {
        val intent = Intent(context, PasskeyActivity::class.java).putExtra(PasskeyActivity.X_MODE, PasskeyActivity.MODE_CREATE)
        val entry = CreateEntry.Builder(context.getString(R.string.passkey_create_account), pending(context, REQUEST_CREATE, intent))
            .setDescription(context.getString(R.string.passkey_create_description))
            .build()
        return BeginCreateCredentialResponse(createEntries = listOf(entry))
    }

    /** Android adds the request to the intent, so the PendingIntent must be mutable; each row gets its own request code so they stay apart. */
    private fun pending(context: Context, code: Int, intent: Intent): PendingIntent =
        PendingIntent.getActivity(context, code, intent, PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private const val REQUEST_UNLOCK = 1
    private const val REQUEST_CREATE = 2
    private const val REQUEST_GET = 100
}
