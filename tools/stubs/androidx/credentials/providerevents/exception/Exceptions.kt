// Signature-only stand-in, see ProviderEventsManager.kt.
package androidx.credentials.providerevents.exception

open class ImportCredentialsException : Exception()

class ImportCredentialsCancellationException : ImportCredentialsException()

class ImportCredentialsNoExportOptionException : ImportCredentialsException()

class ImportCredentialsProviderConfigurationException : ImportCredentialsException()
