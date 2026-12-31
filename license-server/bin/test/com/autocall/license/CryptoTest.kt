package com.autocall.license

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.security.KeyPairGenerator
import java.security.Signature
import java.util.Base64

class CryptoTest {
    @Test
    fun `device public key fingerprint is stable and challenge signature verifies`() {
        val generator = KeyPairGenerator.getInstance("EC")
        generator.initialize(256)
        val pair = generator.generateKeyPair()
        val publicKeyBase64 = Base64.getEncoder().encodeToString(pair.public.encoded)
        val parsedPublicKey = Crypto.parseDevicePublicKey(publicKeyBase64)
        val nonce = ByteArray(32) { it.toByte() }

        val signatureBytes = Signature.getInstance("SHA256withECDSA").run {
            initSign(pair.private)
            update(nonce)
            sign()
        }
        val verified = Signature.getInstance("SHA256withECDSA").run {
            initVerify(parsedPublicKey)
            update(nonce)
            verify(signatureBytes)
        }
        val changedNonceVerified = Signature.getInstance("SHA256withECDSA").run {
            initVerify(parsedPublicKey)
            update(nonce + 1)
            verify(signatureBytes)
        }

        assertTrue(verified)
        assertFalse(changedNonceVerified)
        assertEquals(Crypto.deviceFingerprint(pair.public), Crypto.deviceFingerprint(parsedPublicKey))
    }

    @Test
    fun `license key digest is stable but secret pepper changes it`() {
        val key = "AC0123456789ABCDEF0123456789ABCDEF012345"

        assertEquals(Crypto.cardHash("p".repeat(32), key), Crypto.cardHash("p".repeat(32), key))
        assertNotEquals(Crypto.cardHash("p".repeat(32), key), Crypto.cardHash("q".repeat(32), key))
    }
}
