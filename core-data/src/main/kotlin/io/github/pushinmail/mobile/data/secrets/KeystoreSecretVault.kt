package io.github.pushinmail.mobile.data.secrets

class KeystoreSecretVault(
    private val keystore: KeystoreBridge,
    private val blobs: SecretBlobStore,
    private val keySpec: BackgroundKeySpec = BackgroundKeys.secrets
) : SecretVault {
    override fun save(scope: SecretScope, value: SecretValue) {
        val sealed = keystore.encrypt(keySpec, value.reveal(), associatedData(scope))
        blobs.write(scope, encodeBlob(sealed))
    }

    override fun read(scope: SecretScope): SecretRead {
        val blob = blobs.read(scope) ?: return SecretRead.Missing
        val sealed = decodeBlob(blob) ?: return SecretRead.Lost(SecretFailure.UNREADABLE)
        return try {
            SecretRead.Found(SecretValue(keystore.decrypt(keySpec, sealed, associatedData(scope))))
        } catch (error: SecretVaultException) {
            SecretRead.Lost(error.failure)
        }
    }

    override fun delete(scope: SecretScope) = blobs.delete(scope)

    override fun deleteAccount(accountId: String) = blobs.deleteAccount(accountId)

    override fun deleteEverything() {
        blobs.deleteEverything()
        BackgroundKeys.all.forEach(keystore::deleteKey)
    }

    private fun associatedData(scope: SecretScope): ByteArray =
        "v1:${scope.accountId.length}:${scope.accountId}:${scope.name}".encodeToByteArray()

    private fun encodeBlob(sealed: SealedBytes): ByteArray =
        byteArrayOf(BLOB_VERSION, sealed.iv.size.toByte()) + sealed.iv + sealed.ciphertext

    private fun decodeBlob(blob: ByteArray): SealedBytes? {
        if (blob.size < 2 || blob[0] != BLOB_VERSION) return null
        val ivEnd = 2 + blob[1].toInt()
        if (blob[1] <= 0 || blob.size <= ivEnd) return null
        return SealedBytes(blob.copyOfRange(2, ivEnd), blob.copyOfRange(ivEnd, blob.size))
    }

    private companion object {
        const val BLOB_VERSION: Byte = 1
    }
}
