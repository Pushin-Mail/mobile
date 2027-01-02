package io.github.pushinmail.mobile.data.secrets

import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.security.MessageDigest

interface SecretBlobStore {
    fun read(scope: SecretScope): ByteArray?

    fun write(scope: SecretScope, blob: ByteArray)

    fun delete(scope: SecretScope)

    fun deleteAccount(accountId: String)

    fun deleteEverything()
}

class FileSecretBlobStore(private val root: File) : SecretBlobStore {
    override fun read(scope: SecretScope): ByteArray? = try {
        Files.readAllBytes(fileFor(scope).toPath())
    } catch (_: NoSuchFileException) {
        null
    }

    override fun write(scope: SecretScope, blob: ByteArray) {
        val target = fileFor(scope)
        Files.createDirectories(checkNotNull(target.parentFile).toPath())
        val temporary = File.createTempFile("pending", null, target.parentFile)
        try {
            FileOutputStream(temporary).use { output ->
                output.write(blob)
                output.fd.sync()
            }
            Files.move(temporary.toPath(), target.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
        } finally {
            temporary.delete()
        }
    }

    override fun delete(scope: SecretScope) {
        Files.deleteIfExists(fileFor(scope).toPath())
    }

    override fun deleteAccount(accountId: String) = deleteDirectory(directoryFor(accountId))

    override fun deleteEverything() = deleteDirectory(root)

    private fun deleteDirectory(directory: File) {
        check(directory.deleteRecursively() || !directory.exists()) { "Could not delete stored secrets" }
    }

    private fun fileFor(scope: SecretScope) = directoryFor(scope.accountId).resolve(hashedName(scope.name))

    private fun directoryFor(accountId: String) = root.resolve(hashedName(accountId))

    private fun hashedName(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.encodeToByteArray()).toHexString()
}
