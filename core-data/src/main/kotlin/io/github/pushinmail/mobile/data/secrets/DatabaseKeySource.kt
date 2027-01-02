package io.github.pushinmail.mobile.data.secrets

import java.security.SecureRandom

class DatabaseKeySource(
    private val vault: SecretVault,
    private val databaseExists: () -> Boolean,
    private val randomBytes: (Int) -> ByteArray = { size -> ByteArray(size).also(SecureRandom()::nextBytes) }
) {
    @Synchronized
    fun openKey(): SecretValue = when (val stored = vault.read(scope)) {
        is SecretRead.Found -> stored.value
        is SecretRead.Lost -> throw SecretVaultException(stored.failure)
        SecretRead.Missing -> {
            if (databaseExists()) throw SecretVaultException(SecretFailure.KEY_MISSING)
            SecretValue(randomBytes(KEY_BYTES)).also { vault.save(scope, it) }
        }
    }

    private companion object {
        const val KEY_BYTES = 32
        val scope = SecretScope(accountId = "pushinmail:app", name = "database-key")
    }
}
