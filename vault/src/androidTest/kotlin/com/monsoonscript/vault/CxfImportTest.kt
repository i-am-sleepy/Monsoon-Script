package com.monsoonscript.vault

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Reading the credential transfer (CXF JSON) of another password manager (E1.29, D111). Pure Kotlin, so these also run on a plain JVM. */
class CxfImportTest {
    private fun doc(items: String, extra: String = "\"exporterDisplayName\": \"Example Manager\", \"version\": {\"major\": 1, \"minor\": 0}") =
        "{ $extra, \"timestamp\": 1705228800, \"accounts\": [ { \"id\": \"a\", \"username\": \"jane\", \"email\": \"j@example.com\", \"items\": [ $items ] } ] }"

    private val github = """
        { "id": "i1", "title": "GitHub", "subtitle": "Work account", "scope": { "urls": ["https://github.com/login", "https://gist.github.com"], "androidApps": [] },
          "credentials": [
            { "type": "basic-auth", "username": { "fieldType": "string", "value": "jane_smith" }, "password": { "fieldType": "concealed-string", "value": "p\u00e4ss \"1\"" } },
            { "type": "totp", "secret": "JBSW Y3DP-EHPK3PXP", "period": 30, "digits": 6, "algorithm": "sha256", "issuer": "GitHub" },
            { "type": "note", "content": { "fieldType": "string", "value": "backup codes in the drawer" } }
          ] }
    """.trimIndent()

    @Test
    fun aLoginWithPasswordCodeAndNote() {
        val p = CxfImport.parse(doc(github))
        assertNull(p.problem)
        assertEquals("Example Manager", p.format)
        assertEquals(1, p.logins.size)
        val l = p.logins[0]
        assertEquals("GitHub", l.title)
        assertEquals("https://github.com/login", l.url)
        assertEquals("jane_smith", l.username)
        assertEquals("p\u00e4ss \"1\"", l.password)
        assertEquals("Work account\n\nbackup codes in the drawer\n\nOther addresses: https://gist.github.com", l.notes)
        assertTrue(l.otp, l.otp.startsWith("otpauth://totp/GitHub:jane_smith?secret=JBSWY3DPEHPK3PXP&issuer=GitHub&algorithm=SHA256&digits=6&period=30"))
        assertEquals(0, p.passkeys)
    }

    @Test
    fun androidAppsComeAlongAndTheTitleFallsBack() {
        val item = """{ "title": "", "scope": { "urls": [], "androidApps": [ { "bundleId": "com.example.shop", "name": "Example Shop" }, { "bundleId": "com.example.shop" }, { "bundleId": "com.example.two" } ] },
            "credentials": [ { "type": "basic-auth", "username": { "value": "me" }, "password": { "value": "pw" } } ] }"""
        val l = CxfImport.parse(doc(item)).logins.single()
        assertEquals("Example Shop", l.title)
        assertEquals("", l.url)
        assertEquals(listOf("com.example.shop", "com.example.two"), l.apps)
    }

    @Test
    fun theTitleCanComeFromTheAddressOrTheUser() {
        val web = """{ "scope": { "urls": ["https://www.example.org/a"] }, "credentials": [ { "type": "basic-auth", "username": "u", "password": "p" } ] }"""
        val bare = """{ "credentials": [ { "type": "basic-auth", "username": "only-user", "password": "p" } ] }"""
        val p = CxfImport.parse(doc("$web, $bare"))
        assertEquals("example.org", p.logins[0].title)
        assertEquals("only-user", p.logins[1].title)
        assertEquals("u", p.logins[0].username) // plain strings are accepted as well as editable fields
    }

    @Test
    fun aGeneratedPasswordFillsAnEmptyPasswordAndStandsAloneToo() {
        val one = """{ "title": "A", "scope": { "urls": ["https://a.example"] }, "credentials": [
            { "type": "basic-auth", "username": { "value": "u" } }, { "type": "generated-password", "password": "gen1" } ] }"""
        val two = """{ "title": "B", "scope": { "urls": ["https://b.example"] }, "credentials": [ { "type": "generated-password", "password": "gen2" } ] }"""
        val p = CxfImport.parse(doc("$one, $two"))
        assertEquals(2, p.logins.size)
        assertEquals("gen1", p.logins[0].password)
        assertEquals("u", p.logins[0].username)
        assertEquals("gen2", p.logins[1].password)
        assertEquals("", p.logins[1].username)
    }

    @Test
    fun aCodeWithoutAPasswordIsStillALogin() {
        val item = """{ "title": "Codes only", "credentials": [ { "type": "totp", "secret": "JBSWY3DPEHPK3PXP" } ] }"""
        val p = CxfImport.parse(doc(item))
        val l = p.logins.single()
        assertEquals("", l.password)
        assertTrue(l.otp.startsWith("otpauth://totp/Codes%20only?secret=JBSWY3DPEHPK3PXP&algorithm=SHA1&digits=6&period=30"))
    }

    @Test
    fun otherItemsAreCountedAndPasskeysToo() {
        val note = """{ "title": "Alarm", "credentials": [ { "type": "note", "content": { "value": "1234" } } ] }"""
        val card = """{ "title": "Card", "credentials": [ { "type": "credit-card", "number": { "value": "4111" } } ] }"""
        val noPass = """{ "title": "Empty", "credentials": [ { "type": "basic-auth", "username": { "value": "x" } } ] }"""
        val passkey = """{ "title": "webauthn.io", "credentials": [ { "type": "passkey", "credentialId": "AQID", "rpId": "webauthn.io", "username": "u", "key": "AAAA" } ] }"""
        val both = """{ "title": "Both", "scope": { "urls": ["https://both.example"] }, "credentials": [
            { "type": "basic-auth", "username": { "value": "b" }, "password": { "value": "pw" } }, { "type": "passkey", "rpId": "both.example" } ] }"""
        val p = CxfImport.parse(doc("$note, $card, $noPass, $passkey, $both"))
        assertNull(p.problem)
        assertEquals(1, p.logins.size)
        assertEquals("Both", p.logins[0].title)
        assertEquals(2, p.notLogins)
        assertEquals(1, p.noPassword)
        assertEquals(2, p.passkeys)
    }

    private fun passkeyJson(
        rpId: String = "passkeys.example", credentialId: String = Passkeys.b64(byteArrayOf(9, 8, 7)), handle: String = Passkeys.b64(byteArrayOf(1, 2)),
        key: String = Passkeys.b64(Passkeys.generate().keyPair.private.encoded), user: String = "pat", type: String = "passkey",
    ) = """{ "type": "$type", "credentialId": "$credentialId", "rpId": "$rpId", "username": "$user", "userDisplayName": "Pat D", "userHandle": "$handle", "key": "$key" }"""

    @Test
    fun aPasskeyIsReadWithItsKeyAndTheIdsAreMadeCanonical() {
        val key = Passkeys.generate().keyPair.private
        val padded = Passkeys.b64(byteArrayOf(9, 8, 7, 6)) + "==" // base64url with padding is accepted and written without
        val item = """{ "title": "Passkeys demo", "subtitle": "pat", "scope": { "androidApps": [ { "bundleId": "com.example.pk" } ] }, "credentials": [ ${passkeyJson("Passkeys.Example", padded, key = Passkeys.b64(key.encoded))} ] }"""
        val p = CxfImport.parse(doc(item))
        assertNull(p.problem)
        assertEquals(1, p.passkeys)
        assertTrue(p.logins.isEmpty())
        val k = p.passkeyItems.single()
        assertEquals("Passkeys demo", k.title)
        assertEquals("passkeys.example", k.rpId)
        assertEquals("pat", k.username)
        assertEquals(Passkeys.b64(byteArrayOf(9, 8, 7, 6)), k.credentialId)
        assertEquals(Passkeys.b64(byteArrayOf(1, 2)), k.userHandle)
        assertEquals(listOf("com.example.pk"), k.apps)
        assertTrue(k.privateKeyPem.startsWith("-----BEGIN PRIVATE KEY-----\n"))
        assertEquals(key.encoded.toList(), Passkeys.privateKeyOf(k.privateKeyPem.toCharArray())!!.encoded.toList())
    }

    @Test
    fun aPasskeyBesideALoginIsAnExtraItemAndAnOlderTypeNameWorks() {
        val item = """{ "title": "Both", "scope": { "urls": ["https://both.example"] }, "credentials": [
            { "type": "basic-auth", "username": "pat", "password": "pw" }, ${passkeyJson("both.example", type = "public-key", user = "")} ] }"""
        val p = CxfImport.parse(doc(item))
        assertEquals(1, p.logins.size)
        assertEquals(1, p.passkeyItems.size)
        assertEquals("Pat D", p.passkeyItems[0].username) // the display name stands in for a missing user name
        assertEquals(1, p.passkeys)
        assertEquals(0, p.noPassword)
    }

    @Test
    fun passkeysThatCannotBeUsedAreCountedButNotKept() {
        val bad = listOf(
            passkeyJson(rpId = ""), passkeyJson(credentialId = ""), passkeyJson(handle = ""), passkeyJson(key = ""), passkeyJson(key = "AAAA"),
            passkeyJson(credentialId = "***not base64***"),
        )
        for (one in bad) {
            val p = CxfImport.parse(doc("""{ "title": "P", "credentials": [ $one ] }"""))
            assertEquals(one, 1, p.passkeys)
            assertTrue(one, p.passkeyItems.isEmpty())
            assertNotNull(one, p.problem)
        }
        val mixed = CxfImport.parse(doc("""{ "title": "P", "credentials": [ ${passkeyJson(key = "AAAA")}, ${passkeyJson()} ] }"""))
        assertNull(mixed.problem)
        assertEquals(2, mixed.passkeys)
        assertEquals(1, mixed.passkeyItems.size)
    }

    @Test
    fun severalAccountsAreAllRead() {
        val text = """{ "version": {"major": 1}, "accounts": [
            { "items": [ { "title": "One", "scope": { "urls": ["https://one.example"] }, "credentials": [ { "type": "basic-auth", "username": "a", "password": "1" } ] } ] },
            { "items": [ { "title": "Two", "scope": { "urls": ["https://two.example"] }, "credentials": [ { "type": "basic-auth", "username": "b", "password": "2" } ] } ] } ] }"""
        val p = CxfImport.parse(text)
        assertEquals(listOf("One", "Two"), p.logins.map { it.title })
        assertEquals("Credential transfer", p.format)
    }

    @Test
    fun anUnusableTransferComesBackWithASentence() {
        assertNotNull(CxfImport.parse("not json").problem)
        assertNotNull(CxfImport.parse("[1,2]").problem)
        assertNotNull(CxfImport.parse("{\"version\": {\"major\": 1}}").problem)
        assertNotNull(CxfImport.parse("{\"version\": {\"major\": 2}, \"accounts\": []}").problem)
        assertNotNull(CxfImport.parse(doc("")).problem) // no logins at all
        assertNotNull(CxfImport.parse("{\"accounts\": [ { \"items\": [ ").problem)
        val onlyPasskeys = CxfImport.parse(doc("""{ "title": "P", "credentials": [ { "type": "passkey" } ] }"""))
        assertEquals(1, onlyPasskeys.passkeys)
        assertTrue(onlyPasskeys.problem!!.contains("passkeys"))
    }

    @Test
    fun theJsonReaderHandlesEscapesNumbersAndNesting() {
        val v = MiniJson.parse("""{"a": [1, -2, 3.5, 1e2, true, false, null, "x\n\u0041\ud83d\ude00"], "b": {}, "c": []}""") as Map<*, *>
        val a = v["a"] as List<*>
        assertEquals(1L, a[0])
        assertEquals(-2L, a[1])
        assertEquals(3.5, a[2])
        assertEquals(100.0, a[3])
        assertEquals(true, a[4])
        assertEquals(false, a[5])
        assertNull(a[6])
        assertEquals("x\nA\uD83D\uDE00", a[7])
        assertTrue((v["b"] as Map<*, *>).isEmpty())
        assertTrue((v["c"] as List<*>).isEmpty())
        assertEquals("x", MiniJson.parse("\uFEFF \"x\" "))
    }

    @Test
    fun theJsonReaderRefusesBrokenAndTooDeepData() {
        for (bad in listOf("", "{", "[1,]", "{\"a\" 1}", "{\"a\":1,}", "\"open", "tru", "1 2", "{\"a\":\"\\q\"}", "\"\\u12\"")) {
            var failed = false
            try {
                MiniJson.parse(bad)
            } catch (e: MiniJson.JsonException) {
                failed = true
            }
            assertTrue("should refuse: $bad", failed)
        }
        val deep = "[".repeat(200) + "]".repeat(200)
        var failed = false
        try {
            MiniJson.parse(deep)
        } catch (e: MiniJson.JsonException) {
            failed = true
        }
        assertTrue(failed)
    }
}
