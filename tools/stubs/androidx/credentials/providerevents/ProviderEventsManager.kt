// Signature-only stand-in for androidx.credentials.providerevents (1.0.0-beta01), for tools/compile_check.sh only (never part of the build).
package androidx.credentials.providerevents

import android.content.Context
import androidx.credentials.providerevents.transfer.ImportCredentialsRequest
import androidx.credentials.providerevents.transfer.ProviderImportCredentialsResponse

class ProviderEventsManager {
    companion object {
        fun create(context: Context): ProviderEventsManager = ProviderEventsManager()
    }

    suspend fun importCredentials(context: Context, request: ImportCredentialsRequest): ProviderImportCredentialsResponse = throw NotImplementedError()
}
