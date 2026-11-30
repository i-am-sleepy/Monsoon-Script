package com.monsoonscript.vault

import java.security.KeyPairGenerator
import java.security.Signature
import java.security.interfaces.ECPublicKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The passkey (WebAuthn authenticator) maths (E1.30, D112). Pure Kotlin on the Java crypto classes, so these also run on a plain JVM. */
class PasskeysTest {
    private fun hex(b: ByteArray?) = b?.joinToString("") { "%02x".format(it) }

    private fun same(expected: ByteArray, actual: ByteArray?) = assertEquals(hex(expected), hex(actual))

    private fun verify(algorithm: String, key: java.security.PublicKey, signature: ByteArray, vararg parts: ByteArray): Boolean {
        val s = Signature.getInstance(algorithm)
        s.initVerify(key)
        for (p in parts) s.update(p)
        return s.verify(signature)
    }

    @Test
    fun base64urlRoundTripsAndAcceptsPaddingAndPlainBase64() {
        val data = byteArrayOf(-5, 62, 63, -1, 0, 1, 2)
        val text = Passkeys.b64(data)
        assertTrue(text, !text.contains('+') && !text.contains('/') && !text.contains('='))
        same(data, Passkeys.unb64(text))
        same(data, Passkeys.unb64(text + "=="))
        same(data, Passkeys.unb64(java.util.Base64.getEncoder().encodeToString(data)))
        assertNull(Passkeys.unb64("not base64 !!"))
    }

    private fun coordinate(v: java.math.BigInteger): ByteArray {
        val raw = v.toByteArray().let { if (it.size > 32) it.copyOfRange(it.size - 32, it.size) else it }
        return ByteArray(32 - raw.size) + raw
    }

    @Test
    fun theCoseKeyHasTheFixedWebAuthnShape() {
        val p = Passkeys.generate()
        val pub = p.keyPair.public as ECPublicKey
        val cose = Passkeys.coseKey(pub)
        assertEquals(77, cose.size)
        assertEquals("a5010203262001215820", hex(cose.copyOfRange(0, 10)))
        same(coordinate(pub.w.affineX), cose.copyOfRange(10, 42))
        assertEquals("225820", hex(cose.copyOfRange(42, 45)))
        same(coordinate(pub.w.affineY), cose.copyOfRange(45, 77))
    }

    @Test
    fun theAuthenticatorDataHasTheRightLayout() {
        val p = Passkeys.generate()
        val pub = p.keyPair.public as ECPublicKey
        val flags = Passkeys.FLAG_UP or Passkeys.FLAG_UV or Passkeys.FLAG_BE or Passkeys.FLAG_BS or Passkeys.FLAG_AT
        val data = Passkeys.authData("example.com", flags, Passkeys.attestedData(p.credentialId, pub))
        same(Passkeys.rpIdHash("example.com"), data.copyOfRange(0, 32))
        assertEquals(0x5d, data[32].toInt() and 0xff)
        same(ByteArray(4), data.copyOfRange(33, 37))
        same(ByteArray(16), data.copyOfRange(37, 53)) // no AAGUID
        assertEquals(16, ((data[53].toInt() and 0xff) shl 8) or (data[54].toInt() and 0xff))
        same(p.credentialId, data.copyOfRange(55, 71))
        same(Passkeys.coseKey(pub), data.copyOfRange(71, data.size))
        val plain = Passkeys.authData("example.com", Passkeys.FLAG_UP or Passkeys.FLAG_UV)
        assertEquals(37, plain.size)
    }

    @Test
    fun theAttestationObjectSaysNoneAndCarriesTheAuthData() {
        val auth = ByteArray(40) { it.toByte() }
        val obj = Passkeys.attestationObject(auth)
        // map(3), "fmt": "none", "attStmt": {}, "authData": bytes(40)
        val start = "a3" + "63666d74" + "646e6f6e65" + "6761747453746d74" + "a0" + "686175746844617461" + "5828"
        assertEquals(start, hex(obj)!!.substring(0, start.length))
        same(auth, obj.copyOfRange(obj.size - 40, obj.size))
        assertEquals(start.length / 2 + 40, obj.size)
    }

    @Test
    fun anAssertionSignatureVerifiesWithThePublicKey() {
        val p = Passkeys.generate()
        val auth = Passkeys.authData("example.com", Passkeys.FLAG_UP or Passkeys.FLAG_UV)
        val hash = Passkeys.sha256("client data".toByteArray())
        val sig = Passkeys.sign(p.keyPair.private, auth, hash)
        assertTrue(verify("SHA256withECDSA", p.keyPair.public, sig, auth, hash))
        assertTrue(!verify("SHA256withECDSA", p.keyPair.public, sig, auth, Passkeys.sha256("other".toByteArray())))
    }

    @Test
    fun theStoredPemReadsBackToTheSameKeyForEcAndRsa() {
        val p = Passkeys.generate()
        val pem = Passkeys.pemOf(p.keyPair.private)
        assertTrue(pem.startsWith("-----BEGIN PRIVATE KEY-----\n") && pem.trimEnd().endsWith("-----END PRIVATE KEY-----"))
        val back = Passkeys.privateKeyOf(pem.toCharArray())
        assertNotNull(back)
        val auth = ByteArray(37)
        val hash = Passkeys.sha256(byteArrayOf(1))
        assertTrue(verify("SHA256withECDSA", p.keyPair.public, Passkeys.sign(back!!, auth, hash), auth, hash))

        val rsa = KeyPairGenerator.getInstance("RSA").also { it.initialize(2048) }.generateKeyPair()
        val rsaBack = Passkeys.privateKeyOf(Passkeys.pemOf(rsa.private).toCharArray())
        assertNotNull(rsaBack)
        assertTrue(verify("SHA256withRSA", rsa.public, Passkeys.sign(rsaBack!!, auth, hash), auth, hash))
        assertNull(Passkeys.privateKeyOf("-----BEGIN PRIVATE KEY-----\nnot a key\n-----END PRIVATE KEY-----".toCharArray()))
        assertNull(Passkeys.privateKeyOf("".toCharArray()))
    }

    @Test
    fun theJsonAnswersHaveTheFieldsCredentialManagerExpects() {
        val p = Passkeys.generate()
        val pub = p.keyPair.public as ECPublicKey
        val auth = Passkeys.authData("example.com", 0x5d, Passkeys.attestedData(p.credentialId, pub))
        val client = "{\"type\":\"webauthn.create\"}".toByteArray()
        val reg = MiniJson.parse(Passkeys.registrationJson(p.credentialId, pub, auth, client)) as Map<*, *>
        assertEquals(Passkeys.b64(p.credentialId), reg["id"])
        assertEquals(reg["id"], reg["rawId"])
        assertEquals("public-key", reg["type"])
        val resp = reg["response"] as Map<*, *>
        assertEquals(Passkeys.b64(client), resp["clientDataJSON"])
        assertEquals(Passkeys.b64(Passkeys.attestationObject(auth)), resp["attestationObject"])
        assertEquals(-7L, resp["publicKeyAlgorithm"])
        assertEquals(Passkeys.b64(pub.encoded), resp["publicKey"])
        assertEquals(Passkeys.b64(auth), resp["authenticatorData"])
        assertTrue(reg.containsKey("clientExtensionResults"))
        // a browser sends its own client data: then none is part of the answer
        val browser = MiniJson.parse(Passkeys.registrationJson(p.credentialId, pub, auth, null)) as Map<*, *>
        assertTrue(!(browser["response"] as Map<*, *>).containsKey("clientDataJSON"))

        val handle = byteArrayOf(9, 8, 7)
        val get = MiniJson.parse(Passkeys.authenticationJson(p.credentialId, auth, byteArrayOf(1, 2), handle, client)) as Map<*, *>
        val gr = get["response"] as Map<*, *>
        assertEquals(Passkeys.b64(handle), gr["userHandle"])
        assertEquals(Passkeys.b64(byteArrayOf(1, 2)), gr["signature"])
        val noHandle = MiniJson.parse(Passkeys.authenticationJson(p.credentialId, auth, byteArrayOf(1), null, null)) as Map<*, *>
        assertTrue(!(noHandle["response"] as Map<*, *>).containsKey("userHandle"))
    }
}
