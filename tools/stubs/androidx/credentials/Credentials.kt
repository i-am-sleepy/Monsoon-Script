// Signature-only stand-in for androidx.credentials (the part the passkey provider uses, E1.30.4), copied from the library's public API.
// Used only by tools/compile_check.sh, never part of the build. The real classes come from androidx.credentials:credentials.
package androidx.credentials

open class Credential

class PublicKeyCredential(val authenticationResponseJson: String) : Credential() {
    companion object {
        const val TYPE_PUBLIC_KEY_CREDENTIAL: String = "androidx.credentials.TYPE_PUBLIC_KEY_CREDENTIAL"
    }
}

class GetCredentialResponse(val credentials: List<Credential>) {
    constructor(credential: Credential) : this(listOf(credential))
    val credential: Credential get() = credentials.first()
}

abstract class CredentialOption

class GetPublicKeyCredentialOption : CredentialOption() {
    val requestJson: String = ""
    val clientDataHash: ByteArray? = null
}

abstract class CreateCredentialRequest

class CreatePublicKeyCredentialRequest : CreateCredentialRequest() {
    val requestJson: String = ""
    val clientDataHash: ByteArray? = null
}

abstract class CreateCredentialResponse

class CreatePublicKeyCredentialResponse(val registrationResponseJson: String) : CreateCredentialResponse()
