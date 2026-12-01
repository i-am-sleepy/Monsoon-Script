package com.monsoonscript.keyboard.vault

import android.app.Activity
import androidx.credentials.providerevents.ProviderEventsManager
import androidx.credentials.providerevents.exception.ImportCredentialsCancellationException
import androidx.credentials.providerevents.exception.ImportCredentialsException
import androidx.credentials.providerevents.exception.ImportCredentialsNoExportOptionException
import androidx.credentials.providerevents.exception.ImportCredentialsProviderConfigurationException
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

        /** Google Play services (which brings Android's transfer window) is missing or too old on this phone. */
        object Unavailable : Outcome()

        class Failed(val error: Throwable) : Outcome()
    }

    /**
     * What Android's own documentation asks for, and what Google Password Manager is known to hand over. Some exporters register only the kinds they have, and a
     * request for kinds they lack can find no match, so when the full request finds no app, it is asked again with these two.
     */
    private val BASIC_TYPES: Set<String> = linkedSetOf("basic-auth", "passkey")

    private suspend fun ask(activity: Activity, types: Set<String>): Outcome = try {
        val response = ProviderEventsManager.create(activity).importCredentials(activity, ImportCredentialsRequest(types, emptySet()))
        Outcome.Data(response.response.responseJson)
    } catch (e: ImportCredentialsCancellationException) {
        Outcome.Cancelled
    } catch (e: ImportCredentialsNoExportOptionException) {
        Outcome.NoExporter
    } catch (e: ImportCredentialsProviderConfigurationException) {
        Outcome.Unavailable
    } catch (e: ImportCredentialsException) {
        Outcome.Failed(e)
    }

    /** Opens Android's transfer window; [done] is called once on the main thread. */
    fun start(activity: Activity, done: (Outcome) -> Unit) {
        val block: suspend () -> Outcome = {
            val first = ask(activity, CxfImport.REQUESTED_TYPES)
            if (first is Outcome.NoExporter) ask(activity, BASIC_TYPES) else first
        }
        block.startCoroutine(
            Continuation<Outcome>(EmptyCoroutineContext) { result ->
                val outcome = result.getOrElse { Outcome.Failed(it) }
                activity.runOnUiThread { done(outcome) }
            },
        )
    }
}
