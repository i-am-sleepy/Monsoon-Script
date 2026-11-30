package com.monsoonscript.vault

import java.net.URI

/**
 * E1.30.4 (D113): reads the WebAuthn request text that Android's Credential Manager hands to the passkey service (the `requestJson` of a "create" or "get"
 * request) and builds what an ordinary app needs besides it (the client data and its origin). Pure Kotlin like [Passkeys] and [CxfImport], so the rules are
 * tested on a plain JVM. Nothing here holds a key; the private key stays in the vault process.
 *
 * What is read is only what the keyboard needs: site (rpId), challenge, the ids the site accepts or already knows, the account, whether the site asks for the
 * owner to be verified, and whether it accepts ES256 (the only kind this keyboard makes).
 */
object WebAuthnRequests {
    /** A sign-in request. [rpId] is null when the site did not say (the caller then uses the host of the origin). [allowIds] are base64url ids; empty = any. */
    class GetRequest(val rpId: String?, val challenge: String, val allowIds: List<String>, val userVerification: String)

    /** A "make a passkey" request. [userId] and the ids are base64url. [supportsEs256]: false when the site lists algorithms and ES256 (-7) is not one. */
    class CreateRequest(
        val rpId: String?,
        val rpName: String,
        val userId: String,
        val userName: String,
        val userDisplayName: String,
        val challenge: String,
        val excludeIds: List<String>,
        val userVerification: String,
        val supportsEs256: Boolean,
    )

    const val UV_REQUIRED = "required"
    const val UV_PREFERRED = "preferred"
    const val UV_DISCOURAGED = "discouraged"

    fun parseGet(json: String): GetRequest? {
        val root = parse(json) ?: return null
        val challenge = root["challenge"].str().takeIf { it.isNotEmpty() && Passkeys.unb64(it) != null } ?: return null
        return GetRequest(
            rpId = root["rpId"].str().trim().lowercase().ifEmpty { null },
            challenge = challenge,
            allowIds = ids(root["allowCredentials"]),
            userVerification = verification(root["userVerification"].str()),
        )
    }

    fun parseCreate(json: String): CreateRequest? {
        val root = parse(json) ?: return null
        val challenge = root["challenge"].str().takeIf { it.isNotEmpty() && Passkeys.unb64(it) != null } ?: return null
        val rp = root["rp"].obj() ?: return null
        val user = root["user"].obj() ?: return null
        val userId = user["id"].str().takeIf { it.isNotEmpty() && Passkeys.unb64(it) != null } ?: return null
        val algorithms = (root["pubKeyCredParams"] as? List<*>).orEmpty().mapNotNull { (it.obj()?.get("alg") as? Number)?.toInt() }
        val selection = root["authenticatorSelection"].obj()
        return CreateRequest(
            rpId = rp["id"].str().trim().lowercase().ifEmpty { null },
            rpName = rp["name"].str().trim(),
            userId = userId,
            userName = user["name"].str().trim(),
            userDisplayName = user["displayName"].str().trim(),
            challenge = challenge,
            excludeIds = ids(root["excludeCredentials"]),
            userVerification = verification(selection?.get("userVerification").str().ifEmpty { root["userVerification"].str() }),
            supportsEs256 = algorithms.isEmpty() || Passkeys.ALG_ES256 in algorithms,
        )
    }

    /**
     * The client data an ordinary app needs (a browser brings its own and sends only the hash): the JSON the site checks, as Google's own FIDO2 for Android
     * writes it. [origin] is [apkKeyHashOrigin]. The hash of THESE bytes is what the passkey signs, and the bytes themselves go back to the site.
     */
    fun clientDataJson(create: Boolean, challenge: String, origin: String, androidPackage: String): ByteArray =
        ("{\"type\":" + q(if (create) "webauthn.create" else "webauthn.get") + ",\"challenge\":" + q(challenge) + ",\"origin\":" + q(origin) +
            ",\"androidPackageName\":" + q(androidPackage) + "}").toByteArray(Charsets.UTF_8)

    /** `android:apk-key-hash:` + the SHA-256 of the app's signing certificate (DER bytes) in base64url, the origin a site lists for its Android app. */
    fun apkKeyHashOrigin(certificate: ByteArray): String = "android:apk-key-hash:" + Passkeys.b64(Passkeys.sha256(certificate))

    /**
     * Whether a site's [rpId] may be used from a page at [origin] (a browser vouches for the origin): the page's host is the rpId or a part of it below it
     * ("login.example.com" may use "example.com"), the page is https (or http on localhost, for developers) and the rpId looks like a host name.
     */
    fun rpMatchesOrigin(rpId: String, origin: String): Boolean {
        val id = rpId.trim().lowercase()
        if (id.isEmpty() || id.startsWith(".") || id.endsWith(".") || id.any { it == '/' || it == ':' || it == '@' || it.isWhitespace() }) return false
        val uri = try {
            URI(origin.trim())
        } catch (e: java.net.URISyntaxException) {
            return false
        }
        val host = uri.host?.lowercase() ?: return false
        val scheme = uri.scheme?.lowercase()
        val secure = scheme == "https" || (scheme == "http" && (host == "localhost" || host.endsWith(".localhost")))
        return secure && (host == id || host.endsWith(".$id"))
    }

    /** The host of an https origin, for the default rpId when a request names none; null for anything else. */
    fun hostOf(origin: String): String? = try {
        URI(origin.trim()).takeIf { it.scheme?.lowercase() == "https" }?.host?.lowercase()
    } catch (e: java.net.URISyntaxException) {
        null
    }

    private fun verification(text: String): String = when (text.lowercase()) {
        UV_REQUIRED -> UV_REQUIRED
        UV_DISCOURAGED -> UV_DISCOURAGED
        else -> UV_PREFERRED
    }

    /** The ids of a `allowCredentials` / `excludeCredentials` list, in the one canonical base64url form the vault stores. */
    private fun ids(list: Any?): List<String> =
        (list as? List<*>).orEmpty().mapNotNull { Passkeys.unb64(it.obj()?.get("id").str())?.takeIf { b -> b.isNotEmpty() }?.let { b -> Passkeys.b64(b) } }

    private fun parse(json: String): Map<String, Any?>? = try {
        MiniJson.parse(json).obj()
    } catch (e: MiniJson.JsonException) {
        null
    }

    @Suppress("UNCHECKED_CAST")
    private fun Any?.obj(): Map<String, Any?>? = this as? Map<String, Any?>

    private fun Any?.str(): String = this as? String ?: ""

    private fun q(s: String): String {
        val out = StringBuilder("\"")
        for (c in s) {
            when {
                c == '"' -> out.append("\\\"")
                c == '\\' -> out.append("\\\\")
                c < ' ' -> out.append(String.format("\\u%04x", c.code))
                else -> out.append(c)
            }
        }
        return out.append('"').toString()
    }
}
