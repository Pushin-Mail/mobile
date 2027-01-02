package io.github.pushinmail.mobile.domain

import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

internal class JvmAesGcmCipher : AeadCipher {
    override fun seal(key: ByteArray, iv: ByteArray, aad: ByteArray, plaintext: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(COMPANION_TAG_BYTES * 8, iv))
        cipher.updateAAD(aad)
        return cipher.doFinal(plaintext)
    }

    override fun open(key: ByteArray, iv: ByteArray, aad: ByteArray, sealed: ByteArray): ByteArray? {
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(COMPANION_TAG_BYTES * 8, iv))
            cipher.updateAAD(aad)
            cipher.doFinal(sealed)
        } catch (_: AEADBadTagException) {
            null
        }
    }
}

internal class RecordingAeadCipher(private val delegate: AeadCipher) : AeadCipher {
    var sealCalls: Int = 0
        private set
    var openCalls: Int = 0
        private set

    override fun seal(key: ByteArray, iv: ByteArray, aad: ByteArray, plaintext: ByteArray): ByteArray {
        sealCalls++
        return delegate.seal(key, iv, aad, plaintext)
    }

    override fun open(key: ByteArray, iv: ByteArray, aad: ByteArray, sealed: ByteArray): ByteArray? {
        openCalls++
        return delegate.open(key, iv, aad, sealed)
    }
}
