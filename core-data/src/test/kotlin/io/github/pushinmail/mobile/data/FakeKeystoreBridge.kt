package io.github.pushinmail.mobile.data

import io.github.pushinmail.mobile.data.secrets.BackgroundKeySpec
import io.github.pushinmail.mobile.data.secrets.KeyProtection
import io.github.pushinmail.mobile.data.secrets.KeystoreBridge
import io.github.pushinmail.mobile.data.secrets.SealedBytes
import io.github.pushinmail.mobile.data.secrets.SecretFailure
import io.github.pushinmail.mobile.data.secrets.SecretVaultException
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class FakeKeystoreBridge : KeystoreBridge {
    private val keys = mutableMapOf<String, ByteArray>()
    val usedSpecs = mutableListOf<BackgroundKeySpec>()
    var failure: SecretFailure? = null
    var keysAreInvalidated = false

    fun loseKeys() = keys.clear()

    override fun encrypt(spec: BackgroundKeySpec, plaintext: ByteArray, associatedData: ByteArray): SealedBytes {
        record(spec)
        val iv = random(12)
        val key = keys.getOrPut(spec.alias) { random(32) }
        return SealedBytes(iv, cipher(Cipher.ENCRYPT_MODE, key, iv, associatedData).doFinal(plaintext))
    }

    override fun decrypt(spec: BackgroundKeySpec, sealed: SealedBytes, associatedData: ByteArray): ByteArray {
        record(spec)
        val key = keys[spec.alias] ?: throw SecretVaultException(SecretFailure.KEY_MISSING)
        return try {
            cipher(Cipher.DECRYPT_MODE, key, sealed.iv, associatedData).doFinal(sealed.ciphertext)
        } catch (error: AEADBadTagException) {
            throw SecretVaultException(SecretFailure.UNREADABLE, error)
        }
    }

    override fun protectionOf(spec: BackgroundKeySpec): KeyProtection = KeyProtection.SOFTWARE

    override fun deleteKey(spec: BackgroundKeySpec) {
        keys.remove(spec.alias)
        keysAreInvalidated = false
    }

    private fun record(spec: BackgroundKeySpec) {
        usedSpecs += spec
        if (keysAreInvalidated) throw SecretVaultException(SecretFailure.KEY_INVALIDATED)
        failure?.let { throw SecretVaultException(it) }
    }

    private fun random(size: Int) = ByteArray(size).also(SecureRandom()::nextBytes)

    private fun cipher(mode: Int, key: ByteArray, iv: ByteArray, associatedData: ByteArray): Cipher =
        Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
            updateAAD(associatedData)
        }
}
