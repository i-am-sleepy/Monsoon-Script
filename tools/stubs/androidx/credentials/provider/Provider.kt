// Signature-only stand-in for androidx.credentials.provider (the part the passkey provider uses, E1.30.4), copied from the library's public API.
// Used only by tools/compile_check.sh, never part of the build, see ../Credentials.kt.
package androidx.credentials.provider

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.SigningInfo
import android.os.Bundle
import android.os.CancellationSignal
import android.os.IBinder
import android.os.OutcomeReceiver
import androidx.credentials.CreateCredentialRequest
import androidx.credentials.CreateCredentialResponse
import androidx.credentials.CredentialOption
import androidx.credentials.GetCredentialResponse
import androidx.credentials.exceptions.ClearCredentialException
import androidx.credentials.exceptions.CreateCredentialException
import androidx.credentials.exceptions.GetCredentialException

abstract class CredentialProviderService : android.app.Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    abstract fun onBeginGetCredentialRequest(
        request: BeginGetCredentialRequest,
        cancellationSignal: CancellationSignal,
        callback: OutcomeReceiver<BeginGetCredentialResponse, GetCredentialException>,
    )

    abstract fun onBeginCreateCredentialRequest(
        request: BeginCreateCredentialRequest,
        cancellationSignal: CancellationSignal,
        callback: OutcomeReceiver<BeginCreateCredentialResponse, CreateCredentialException>,
    )

    abstract fun onClearCredentialStateRequest(
        request: ProviderClearCredentialStateRequest,
        cancellationSignal: CancellationSignal,
        callback: OutcomeReceiver<Void?, ClearCredentialException>,
    )
}

class CallingAppInfo {
    val packageName: String = ""
    val signingInfo: SigningInfo get() = throw NotImplementedError()
    fun getOrigin(privilegedAllowlist: String): String? = null
}

abstract class BeginGetCredentialOption {
    val id: String = ""
    val type: String = ""
    val candidateQueryData: Bundle = Bundle()
}

class BeginGetPublicKeyCredentialOption : BeginGetCredentialOption() {
    val requestJson: String = ""
    val clientDataHash: ByteArray? = null
}

class BeginGetCredentialRequest {
    val beginGetCredentialOptions: List<BeginGetCredentialOption> = emptyList()
    val callingAppInfo: CallingAppInfo? = null
}

abstract class BeginCreateCredentialRequest {
    val type: String = ""
    val callingAppInfo: CallingAppInfo? = null
}

class BeginCreatePublicKeyCredentialRequest : BeginCreateCredentialRequest() {
    val requestJson: String = ""
    val clientDataHash: ByteArray? = null
}

abstract class CredentialEntry

class PublicKeyCredentialEntry : CredentialEntry() {
    class Builder(context: Context, username: CharSequence, pendingIntent: PendingIntent, beginGetPublicKeyCredentialOption: BeginGetPublicKeyCredentialOption) {
        fun setDisplayName(displayName: CharSequence?): Builder = this
        fun build(): PublicKeyCredentialEntry = PublicKeyCredentialEntry()
    }
}

class AuthenticationAction(val title: CharSequence, val pendingIntent: PendingIntent)

class Action

class RemoteEntry

class CreateEntry {
    class Builder(accountName: CharSequence, pendingIntent: PendingIntent) {
        fun setDescription(description: CharSequence?): Builder = this
        fun build(): CreateEntry = CreateEntry()
    }
}

class BeginGetCredentialResponse(
    val credentialEntries: List<CredentialEntry> = listOf(),
    val actions: List<Action> = listOf(),
    val authenticationActions: List<AuthenticationAction> = listOf(),
    val remoteEntry: RemoteEntry? = null,
)

class BeginCreateCredentialResponse(val createEntries: List<CreateEntry> = listOf(), val remoteEntry: RemoteEntry? = null)

class ProviderGetCredentialRequest {
    val credentialOptions: List<CredentialOption> = emptyList()
    val callingAppInfo: CallingAppInfo get() = throw NotImplementedError()
}

class ProviderCreateCredentialRequest {
    val callingRequest: CreateCredentialRequest get() = throw NotImplementedError()
    val callingAppInfo: CallingAppInfo get() = throw NotImplementedError()
}

class ProviderClearCredentialStateRequest {
    val callingAppInfo: CallingAppInfo get() = throw NotImplementedError()
}

class PendingIntentHandler {
    companion object {
        @JvmStatic fun retrieveProviderCreateCredentialRequest(intent: Intent): ProviderCreateCredentialRequest? = null

        @JvmStatic fun retrieveBeginGetCredentialRequest(intent: Intent): BeginGetCredentialRequest? = null

        @JvmStatic fun retrieveProviderGetCredentialRequest(intent: Intent): ProviderGetCredentialRequest? = null

        @JvmStatic fun setGetCredentialResponse(intent: Intent, response: GetCredentialResponse) {}

        @JvmStatic fun setCreateCredentialResponse(intent: Intent, response: CreateCredentialResponse) {}

        @JvmStatic fun setBeginGetCredentialResponse(intent: Intent, response: BeginGetCredentialResponse) {}

        @JvmStatic fun setGetCredentialException(intent: Intent, exception: GetCredentialException) {}

        @JvmStatic fun setCreateCredentialException(intent: Intent, exception: CreateCredentialException) {}
    }
}
