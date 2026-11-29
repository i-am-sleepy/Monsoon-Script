// Signature-only stand-in, see ProviderEventsManager.kt.
package androidx.credentials.providerevents.transfer

class ImportCredentialsRequest(val credentialTypes: Set<String>, val knownExtensions: Set<String>)

class ImportCredentialsResponse(val responseJson: String)

class ProviderImportCredentialsResponse(val response: ImportCredentialsResponse)
