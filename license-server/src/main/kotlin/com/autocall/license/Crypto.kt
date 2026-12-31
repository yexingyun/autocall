package com.autocall.license

import org.springframework.http.HttpStatus
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.PublicKey
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

object Crypto {
    fun sha256Hex(value: String): String = sha256Hex(value.toByteArray(Charsets.UTF_8))

    fun sha256Hex(value: ByteArray): String =
        MessageDigest.getInstance("SHA-256")
            .digest(value)
            .joinToString("") { "%02x".format(it) }

    fun parseDevicePublicKey(encoded: String): PublicKey {
        val bytes = try {
            Base64.getDecoder().decode(encoded)
        } catch (_: IllegalArgumentException) {
            throw ApiException("INVALID_DEVICE_KEY", HttpStatus.BAD_REQUEST, "The device public key is invalid.")
        }
        val key = try {
            KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(bytes))
        } catch (_: Exception) {
            throw ApiException("INVALID_DEVICE_KEY", HttpStatus.BAD_REQUEST, "The device public key is invalid.")
        }
        val ecKey = key as? java.security.interfaces.ECPublicKey
            ?: throw ApiException("INVALID_DEVICE_KEY", HttpStatus.BAD_REQUEST, "An EC device public key is required.")
        if (ecKey.params.order.bitLength() < 250) {
            throw ApiException("INVALID_DEVICE_KEY", HttpStatus.BAD_REQUEST, "The device key must use a secure elliptic curve.")
        }
        return key
    }

    fun deviceFingerprint(publicKey: PublicKey): String =
        sha256Hex(publicKey.encoded)

    fun cardHash(pepper: String, key: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(pepper.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        return mac.doFinal(key.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }
}
