package com.monsoonscript.keyboard.vault

import android.app.Activity
import androidx.credentials.providerevents.ProviderEventsManager
import androidx.credentials.providerevents.exception.ImportCredentialsCancellationException
import androidx.credentials.providerevents.exception.ImportCredentialsException
import androidx.credentials.providerevents.exception.ImportCredentialsNoExportOptionException
import androidx.credentials.providerevents.transfer.ImportCredentialsRequest
import com.monsoonscript.vault.CxfImport
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine

/**
 * E1.29 (D111): the only place that touches Android's credential transfer library (androidx.credentials.providerevents, beta). The Import screen calls
 * [start]; Android shows its own window listing the apps that can hand over their logins (for example Google Password Manager), the owner confirms there, and
 * the other app's data comes back as one text in the Credential Exchange Format. It is kept in memory only and goes straight to the vault process (a pipe, see
 * VaultImportActivity), where [CxfImport] reads it with the same rules as the CSV import. If this library ever changes or disappears, only this file changes.
 *
 * The library call is a suspend function; it is started with the plain Kotlin standard library (no coroutines dependency of our own) and the answer is
 * brought back to the main thread.
 */
internal object CredentialTransfer {
    sealed class Outcome {
        /** The other app's data (CXF JSON). Holds passwords: never log it, never save it, drop it as soon as it is handed over. */
        class Data(val json: String) : Outcome()

        /** The owner closed Android's window. */
        object Cancelled : Outcome()

        /** No app on this phone offers its logins for the kinds we ask for. */
        object NoExporter : Outcome()

        class Failed(val error: Throwable) : Outcome()
    }

    /** Opens Android's transfer window; [done] is called once on the main thread. */
    fun start(activity: Activity, done: (Outcome) -> Unit) {
        val request = ImportCredentialsRequest(CxfImport.REQUESTED_TYPES, emptySet())
        val block: suspend () -> Outcome = {
            try {
                val response = ProviderEventsManager.create(activity).importCredentials(activity, request)
                Outcome.Data(response.response.responseJson)
            } catch (e: ImportCredentialsCancellationException) {
                Outcome.Cancelled
            } catch (e: ImportCredentialsNoExportOptionException) {
                Outcome.NoExporter
            } catch (e: ImportCredentialsException) {
                Outcome.Failed(e)
            }
        }
        block.startCoroutine(
            Continuation<Outcome>(EmptyCoroutineContext) { result ->
                val outcome = result.getOrElse { Outcome.Failed(it) }
                activity.runOnUiThread { done(outcome) }
            },
        )
    }
}
