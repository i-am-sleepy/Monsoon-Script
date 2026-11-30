// Signature-only stand-in for androidx.credentials.exceptions, see ../Credentials.kt.
package androidx.credentials.exceptions

abstract class GetCredentialException : Exception()

class GetCredentialUnknownException(errorMessage: CharSequence? = null) : GetCredentialException()

abstract class CreateCredentialException : Exception()

class CreateCredentialUnknownException(errorMessage: CharSequence? = null) : CreateCredentialException()

abstract class ClearCredentialException : Exception()
