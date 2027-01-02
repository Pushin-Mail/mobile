package io.github.pushinmail.mobile.data.secrets

data class SecretScope(val accountId: String, val name: String) {
    init {
        require(accountId.isNotBlank() && name.isNotBlank()) { "A secret needs an account and a name" }
    }
}

class SecretValue(private val bytes: ByteArray) {
    fun reveal(): ByteArray = bytes.copyOf()

    fun revealText(): String = bytes.decodeToString()

    override fun toString(): String = "SecretValue([redacted])"

    override fun equals(other: Any?): Boolean = other is SecretValue && bytes.contentEquals(other.bytes)

    override fun hashCode(): Int = 0

    companion object {
        fun ofText(text: String): SecretValue = SecretValue(text.encodeToByteArray())
    }
}

enum class SecretFailure(val needsReconnect: Boolean) {
    KEY_MISSING(true),
    KEY_INVALIDATED(true),
    UNREADABLE(true),
    KEYSTORE_UNAVAILABLE(false)
}

class SecretVaultException(val failure: SecretFailure, cause: Throwable? = null) :
    Exception("Secret vault failure: $failure", cause)

sealed interface SecretRead {
    data class Found(val value: SecretValue) : SecretRead
    data object Missing : SecretRead
    data class Lost(val failure: SecretFailure) : SecretRead
}

interface SecretVault {
    fun save(scope: SecretScope, value: SecretValue)

    fun read(scope: SecretScope): SecretRead

    fun delete(scope: SecretScope)

    fun deleteAccount(accountId: String)

    fun deleteEverything()
}
