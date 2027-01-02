package io.github.pushinmail.mobile.connectors.push

import io.github.pushinmail.mobile.domain.AeadCipher
import io.github.pushinmail.mobile.domain.COMPANION_TAG_BYTES
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

object AesGcmCipher : AeadCipher {
    override fun seal(key: ByteArray, iv: ByteArray, aad: ByteArray, plaintext: ByteArray): ByteArray =
        start(Cipher.ENCRYPT_MODE, key, iv, aad).doFinal(plaintext)

    override fun open(key: ByteArray, iv: ByteArray, aad: ByteArray, sealed: ByteArray): ByteArray? = try {
        start(Cipher.DECRYPT_MODE, key, iv, aad).doFinal(sealed)
    } catch (_: AEADBadTagException) {
        null
    }

    private fun start(mode: Int, key: ByteArray, iv: ByteArray, aad: ByteArray): Cipher =
        Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(COMPANION_TAG_BYTES * 8, iv))
            updateAAD(aad)
        }
}
