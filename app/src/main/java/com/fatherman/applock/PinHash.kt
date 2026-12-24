package com.fatherman.applock

import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** The PIN itself is never saved, only a scrambled form that a typed PIN can be checked against. */
object PinHash {
    fun make(pin: String): String {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        return hex(salt) + ":" + hex(scramble(pin, salt))
    }

    fun matches(pin: String, saved: String): Boolean {
        val parts = saved.split(":")
        if (parts.size != 2) return false
        return MessageDigest.isEqual(scramble(pin, unhex(parts[0])), unhex(parts[1]))
    }

    private fun scramble(pin: String, salt: ByteArray): ByteArray =
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(PBEKeySpec(pin.toCharArray(), salt, 20_000, 256)).encoded

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    private fun unhex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}
