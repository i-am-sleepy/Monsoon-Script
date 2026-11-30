package com.monsoonscript.vault

import java.io.ByteArrayOutputStream
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64

/**
 * E1.30 (D113): the WebAuthn / FIDO2 "authenticator" maths for passkeys, in pure Kotlin so it can be tested on a plain JVM against the Java crypto classes.
 * It runs only inside the vault process (it holds the private key). Keys are ES256 (ECDSA P-256), the algorithm every site accepts; keys of an imported
 * entry may also be RSA. Stored the way KeePassXC and KeePassDX store them (PKCS#8 PEM, credential id and user handle as base64url), so the entries open
 * there too. No attestation is given ("none"), the credential id is 16 random bytes and there is no signature counter (0), like KeePassXC.
 */
object Passkeys {
    const val ALG_ES256 = -7
    const val FLAG_UP = 0x01
    const val FLAG_UV = 0x04
    const val FLAG_BE = 0x08
    const val FLAG_BS = 0x10
    const val FLAG_AT = 0x40

    private val random = SecureRandom()

    // ---------------------------------------------------------------------------------------------------------------------------------- base64url

    fun b64(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    /** Reads base64url (or plain base64), with or without padding; null when it is not base64. */
    fun unb64(text: String): ByteArray? = try {
        Base64.getUrlDecoder().decode(text.trim().replace('+', '-').replace('/', '_'))
    } catch (e: IllegalArgumentException) {
        null
    }

    // ---------------------------------------------------------------------------------------------------------------------------------- keys

    class NewPasskey(val credentialId: ByteArray, val keyPair: KeyPair)

    fun generate(): NewPasskey {
        val generator = KeyPairGenerator.getInstance("EC")
        generator.initialize(ECGenParameterSpec("secp256r1"), random)
        return NewPasskey(ByteArray(16).also { random.nextBytes(it) }, generator.generateKeyPair())
    }

    /** PKCS#8 as a PEM text, the way KeePassXC keeps it in KPEX_PASSKEY_PRIVATE_KEY_PEM. */
    fun pemOf(key: PrivateKey): String = pemOfPkcs8(key.encoded)

    /** The same PEM text from the DER bytes of a PKCS#8 key (what the credential transfer carries). */
    fun pemOfPkcs8(der: ByteArray): String =
        "-----BEGIN PRIVATE KEY-----\n" + Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(der) + "\n-----END PRIVATE KEY-----\n"

    /** The private key of a stored PEM (EC or RSA), or null when it cannot be read. */
    fun privateKeyOf(pem: CharArray): PrivateKey? {
        val body = String(pem).lineSequence().filter { !it.startsWith("-----") }.joinToString("").filter { !it.isWhitespace() }
        val der = try {
            Base64.getMimeDecoder().decode(body)
        } catch (e: IllegalArgumentException) {
            return null
        }
        for (algorithm in listOf("EC", "RSA")) {
            try {
                return KeyFactory.getInstance(algorithm).generatePrivate(PKCS8EncodedKeySpec(der))
            } catch (e: Exception) {
                // try the next kind
            }
        }
        return null
    }

    // ---------------------------------------------------------------------------------------------------------------------------------- CBOR (only what WebAuthn needs)

    private fun head(out: ByteArrayOutputStream, major: Int, value: Long) {
        val m = major shl 5
        when {
            value < 24 -> out.write(m or value.toInt())
            value < 256 -> { out.write(m or 24); out.write(value.toInt()) }
            value < 65536 -> { out.write(m or 25); out.write((value shr 8).toInt()); out.write(value.toInt()) }
            else -> { out.write(m or 26); for (s in intArrayOf(24, 16, 8, 0)) out.write((value shr s).toInt()) }
        }
    }

    private fun int(out: ByteArrayOutputStream, v: Int) = if (v >= 0) head(out, 0, v.toLong()) else head(out, 1, (-1 - v).toLong())
    private fun bytes(out: ByteArrayOutputStream, b: ByteArray) { head(out, 2, b.size.toLong()); out.write(b) }
    private fun text(out: ByteArrayOutputStream, t: String) { val b = t.toByteArray(Charsets.UTF_8); head(out, 3, b.size.toLong()); out.write(b) }

    /** The 32-byte big-endian form of a P-256 coordinate. */
    private fun fixed32(v: java.math.BigInteger): ByteArray {
        val raw = v.toByteArray().let { if (it.size > 1 && it[0] == 0.toByte()) it.copyOfRange(1, it.size) else it }
        return ByteArray(32).also { System.arraycopy(raw, 0, it, 32 - raw.size, raw.size) }
    }

    /** The public key as a COSE_Key (EC2, ES256, P-256), as WebAuthn wants it inside the attested credential data. */
    fun coseKey(key: ECPublicKey): ByteArray {
        val out = ByteArrayOutputStream()
        head(out, 5, 5)
        int(out, 1); int(out, 2)   // kty: EC2
        int(out, 3); int(out, ALG_ES256)
        int(out, -1); int(out, 1)  // crv: P-256
        int(out, -2); bytes(out, fixed32(key.w.affineX))
        int(out, -3); bytes(out, fixed32(key.w.affineY))
        return out.toByteArray()
    }

    // ---------------------------------------------------------------------------------------------------------------------------------- authenticator data

    fun rpIdHash(rpId: String): ByteArray = MessageDigest.getInstance("SHA-256").digest(rpId.toByteArray(Charsets.UTF_8))

    /** `rpIdHash | flags | counter(4)` and, when [attested] is given, the attested credential data after it (set the AT flag then). */
    fun authData(rpId: String, flags: Int, attested: ByteArray? = null): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(rpIdHash(rpId))
        out.write(flags)
        out.write(ByteArray(4)) // signature counter: 0, as KeePassXC
        if (attested != null) out.write(attested)
        return out.toByteArray()
    }

    /** `aaguid(16, zeros) | credentialId length(2) | credentialId | COSE key`. */
    fun attestedData(credentialId: ByteArray, key: ECPublicKey): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(ByteArray(16))
        out.write(credentialId.size shr 8)
        out.write(credentialId.size and 0xff)
        out.write(credentialId)
        out.write(coseKey(key))
        return out.toByteArray()
    }

    /** The attestation object with no attestation statement (`fmt: none`). */
    fun attestationObject(authData: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        head(out, 5, 3)
        text(out, "fmt"); text(out, "none")
        text(out, "attStmt"); head(out, 5, 0)
        text(out, "authData"); bytes(out, authData)
        return out.toByteArray()
    }

    /** The assertion signature (DER) over `authData | clientDataHash`. */
    fun sign(key: PrivateKey, authData: ByteArray, clientDataHash: ByteArray): ByteArray {
        val signature = Signature.getInstance(if (key.algorithm == "RSA") "SHA256withRSA" else "SHA256withECDSA")
        signature.initSign(key)
        signature.update(authData)
        signature.update(clientDataHash)
        return signature.sign()
    }

    fun sha256(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)

    // ---------------------------------------------------------------------------------------------------------------------------------- the JSON answers

    private fun q(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

    /**
     * Given as the client data when a trusted browser brings its own (Android then hands the passkey service only the HASH of it): the answer carries this text
     * in place of the client data and the browser swaps in the real one. It is not valid JSON, so it can never be mistaken for real client data.
     */
    val PRIVILEGED_CLIENT_DATA: ByteArray = "<placeholder>".toByteArray(Charsets.UTF_8)

    private fun clientPart(clientDataJson: ByteArray?) = when {
        clientDataJson == null -> ""
        clientDataJson.contentEquals(PRIVILEGED_CLIENT_DATA) -> "\"clientDataJSON\":\"<placeholder>\","
        else -> "\"clientDataJSON\":${q(b64(clientDataJson))},"
    }

    /**
     * The `registrationResponseJson` Credential Manager hands back to the app or the browser for a new passkey. [clientDataJson] is only given for an
     * ordinary app (a browser sends its own and only the hash is known here).
     */
    fun registrationJson(credentialId: ByteArray, key: ECPublicKey, authData: ByteArray, clientDataJson: ByteArray?): String {
        val id = q(b64(credentialId))
        return "{\"id\":$id,\"rawId\":$id,\"type\":\"public-key\",\"authenticatorAttachment\":\"platform\"," +
            "\"response\":{${clientPart(clientDataJson)}\"attestationObject\":${q(b64(attestationObject(authData)))}," +
            "\"transports\":[\"internal\",\"hybrid\"],\"publicKeyAlgorithm\":$ALG_ES256,\"publicKey\":${q(b64(key.encoded))},\"authenticatorData\":${q(b64(authData))}}," +
            "\"clientExtensionResults\":{}}"
    }

    /** The `authenticationResponseJson` for a sign-in. */
    fun authenticationJson(credentialId: ByteArray, authData: ByteArray, signature: ByteArray, userHandle: ByteArray?, clientDataJson: ByteArray?): String {
        val id = q(b64(credentialId))
        return "{\"id\":$id,\"rawId\":$id,\"type\":\"public-key\",\"authenticatorAttachment\":\"platform\"," +
            "\"response\":{${clientPart(clientDataJson)}\"authenticatorData\":${q(b64(authData))},\"signature\":${q(b64(signature))}" +
            (if (userHandle != null) ",\"userHandle\":${q(b64(userHandle))}" else "") + "}," +
            "\"clientExtensionResults\":{}}"
    }
}
