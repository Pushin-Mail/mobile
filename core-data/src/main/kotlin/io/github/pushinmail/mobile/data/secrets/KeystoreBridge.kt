package io.github.pushinmail.mobile.data.secrets

data class BackgroundKeySpec(
    val alias: String,
    val userAuthenticationRequired: Boolean = false,
    val unlockedDeviceRequired: Boolean = false
)

enum class KeyProtection { HARDWARE, SOFTWARE, UNKNOWN }

class SealedBytes(val iv: ByteArray, val ciphertext: ByteArray)

interface KeystoreBridge {
    fun encrypt(spec: BackgroundKeySpec, plaintext: ByteArray, associatedData: ByteArray): SealedBytes

    fun decrypt(spec: BackgroundKeySpec, sealed: SealedBytes, associatedData: ByteArray): ByteArray

    fun protectionOf(spec: BackgroundKeySpec): KeyProtection

    fun deleteKey(spec: BackgroundKeySpec)
}

object BackgroundKeys {
    val secrets = BackgroundKeySpec(alias = "pushinmail.secrets.v1")
    val all = listOf(secrets)
}
