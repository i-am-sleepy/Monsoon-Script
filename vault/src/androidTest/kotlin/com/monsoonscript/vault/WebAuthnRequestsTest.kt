package com.monsoonscript.vault

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Reading the WebAuthn request text of Android's Credential Manager (E1.30.4, D113). Pure Kotlin, so these also run on a plain JVM. */
class WebAuthnRequestsTest {
    @Test
    fun aSignInRequestIsRead() {
        val r = WebAuthnRequests.parseGet(
            """{"challenge":"dGVzdC1jaGFsbGVuZ2U","timeout":1800000,"rpId":"Example.COM","userVerification":"required",
                "allowCredentials":[{"type":"public-key","id":"AQID"},{"type":"public-key","id":"AQIDBA=="},{"type":"public-key","id":"***"}]}""",
        )!!
        assertEquals("example.com", r.rpId)
        assertEquals("dGVzdC1jaGFsbGVuZ2U", r.challenge)
        assertEquals(listOf("AQID", "AQIDBA"), r.allowIds) // padding is dropped, an id that is not base64 is left out
        assertEquals(WebAuthnRequests.UV_REQUIRED, r.userVerification)
    }

    @Test
    fun aSignInRequestWithoutSiteOrListIsStillRead() {
        val r = WebAuthnRequests.parseGet("""{"challenge":"AAAA"}""")!!
        assertNull(r.rpId)
        assertTrue(r.allowIds.isEmpty())
        assertEquals(WebAuthnRequests.UV_PREFERRED, r.userVerification)
        assertEquals(WebAuthnRequests.UV_DISCOURAGED, WebAuthnRequests.parseGet("""{"challenge":"AAAA","userVerification":"Discouraged"}""")!!.userVerification)
        assertEquals(WebAuthnRequests.UV_PREFERRED, WebAuthnRequests.parseGet("""{"challenge":"AAAA","userVerification":"whatever"}""")!!.userVerification)
    }

    @Test
    fun aMakePasskeyRequestIsRead() {
        val r = WebAuthnRequests.parseCreate(
            """{"challenge":"AQIDBA","rp":{"name":"Example","id":"example.com"},"user":{"id":"dXNlci0x","name":"jane","displayName":"Jane D"},
                "pubKeyCredParams":[{"type":"public-key","alg":-7},{"type":"public-key","alg":-257}],
                "excludeCredentials":[{"type":"public-key","id":"AQID"}],
                "authenticatorSelection":{"residentKey":"required","userVerification":"preferred"}}""",
        )!!
        assertEquals("example.com", r.rpId)
        assertEquals("Example", r.rpName)
        assertEquals("dXNlci0x", r.userId)
        assertEquals("jane", r.userName)
        assertEquals("Jane D", r.userDisplayName)
        assertEquals(listOf("AQID"), r.excludeIds)
        assertEquals(WebAuthnRequests.UV_PREFERRED, r.userVerification)
        assertTrue(r.supportsEs256)
    }

    @Test
    fun aSiteThatAcceptsOnlyOtherAlgorithmsIsNoticed() {
        val only = """{"challenge":"AAAA","rp":{"name":"X"},"user":{"id":"AAAA","name":"u"},"pubKeyCredParams":[{"type":"public-key","alg":-257}]}"""
        assertFalse(WebAuthnRequests.parseCreate(only)!!.supportsEs256)
        assertNull(WebAuthnRequests.parseCreate(only)!!.rpId)
        val none = """{"challenge":"AAAA","rp":{"name":"X"},"user":{"id":"AAAA","name":"u"}}"""
        assertTrue(WebAuthnRequests.parseCreate(none)!!.supportsEs256) // no list = anything goes
    }

    @Test
    fun unusableRequestsGiveNull() {
        for (bad in listOf("", "not json", "[]", "{}", """{"challenge":""}""", """{"challenge":"***"}""")) {
            assertNull(bad, WebAuthnRequests.parseGet(bad))
        }
        val base = """"challenge":"AAAA","rp":{"id":"a.example"},"user":{"id":"AAAA","name":"u"}"""
        assertNotNull(WebAuthnRequests.parseCreate("{$base}"))
        assertNull(WebAuthnRequests.parseCreate("""{"challenge":"AAAA","user":{"id":"AAAA"}}""")) // no rp
        assertNull(WebAuthnRequests.parseCreate("""{"challenge":"AAAA","rp":{"id":"a.example"}}""")) // no user
        assertNull(WebAuthnRequests.parseCreate("""{"challenge":"AAAA","rp":{"id":"a.example"},"user":{"id":"","name":"u"}}"""))
        assertNull(WebAuthnRequests.parseCreate("""{"rp":{"id":"a.example"},"user":{"id":"AAAA","name":"u"}}""")) // no challenge
    }

    @Test
    fun clientDataForAnAppHasTheShapeSitesExpect() {
        val json = String(WebAuthnRequests.clientDataJson(true, "AQIDBA", "android:apk-key-hash:xyz", "com.example.app"), Charsets.UTF_8)
        assertEquals("""{"type":"webauthn.create","challenge":"AQIDBA","origin":"android:apk-key-hash:xyz","androidPackageName":"com.example.app"}""", json)
        val get = MiniJson.parse(String(WebAuthnRequests.clientDataJson(false, "AQIDBA", "o\"x\\y", "p"), Charsets.UTF_8)) as Map<*, *>
        assertEquals("webauthn.get", get["type"])
        assertEquals("o\"x\\y", get["origin"]) // quoting survives a round trip
    }

    @Test
    fun theAppOriginIsTheHashOfTheSigningCertificate() {
        assertEquals("android:apk-key-hash:ungWv48Bz-pBQUDeXa4iI7ADYaOWF3qctBD_YfIAFa0", WebAuthnRequests.apkKeyHashOrigin("abc".toByteArray()))
    }

    @Test
    fun aSiteMayOnlyBeUsedFromItsOwnPages() {
        assertTrue(WebAuthnRequests.rpMatchesOrigin("example.com", "https://example.com"))
        assertTrue(WebAuthnRequests.rpMatchesOrigin("example.com", "https://Login.Example.com:8443"))
        assertTrue(WebAuthnRequests.rpMatchesOrigin("EXAMPLE.com", "https://a.b.example.com/path"))
        assertFalse(WebAuthnRequests.rpMatchesOrigin("example.com", "https://evilexample.com"))
        assertFalse(WebAuthnRequests.rpMatchesOrigin("example.com", "https://example.com.evil.org"))
        assertFalse(WebAuthnRequests.rpMatchesOrigin("login.example.com", "https://example.com")) // a page may not use a site BELOW it
        assertFalse(WebAuthnRequests.rpMatchesOrigin("example.com", "http://example.com")) // not secure
        assertTrue(WebAuthnRequests.rpMatchesOrigin("localhost", "http://localhost:3000")) // developers
        assertFalse(WebAuthnRequests.rpMatchesOrigin("", "https://example.com"))
        assertFalse(WebAuthnRequests.rpMatchesOrigin(".com", "https://example.com"))
        assertFalse(WebAuthnRequests.rpMatchesOrigin("example.com/x", "https://example.com"))
        assertFalse(WebAuthnRequests.rpMatchesOrigin("example.com", "android:apk-key-hash:xyz"))
        assertFalse(WebAuthnRequests.rpMatchesOrigin("example.com", "not a url"))
        assertEquals("example.com", WebAuthnRequests.hostOf("https://Example.com:444/x"))
        assertNull(WebAuthnRequests.hostOf("http://example.com"))
    }

    @Test
    fun aTrustedBrowserAnswerCarriesThePlaceholderAndAnAppAnswerItsClientData() {
        val p = Passkeys.generate()
        val pub = p.keyPair.public as java.security.interfaces.ECPublicKey
        val auth = Passkeys.authData("example.com", Passkeys.FLAG_UP, Passkeys.attestedData(p.credentialId, pub))
        val browser = MiniJson.parse(Passkeys.registrationJson(p.credentialId, pub, auth, Passkeys.PRIVILEGED_CLIENT_DATA)) as Map<*, *>
        assertEquals("<placeholder>", (browser["response"] as Map<*, *>)["clientDataJSON"])
        val app = MiniJson.parse(Passkeys.authenticationJson(p.credentialId, auth, ByteArray(8), null, "{}".toByteArray())) as Map<*, *>
        assertEquals(Passkeys.b64("{}".toByteArray()), (app["response"] as Map<*, *>)["clientDataJSON"])
    }
}
