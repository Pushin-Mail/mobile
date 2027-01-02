package io.github.pushinmail.mobile.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.pushinmail.mobile.data.secrets.BackgroundKeys
import io.github.pushinmail.mobile.data.secrets.DatabaseKeySource
import io.github.pushinmail.mobile.data.secrets.FileSecretBlobStore
import io.github.pushinmail.mobile.data.secrets.KeystoreSecretVault
import io.github.pushinmail.mobile.data.secrets.SecretFailure
import io.github.pushinmail.mobile.data.secrets.SecretRead
import io.github.pushinmail.mobile.data.secrets.SecretScope
import io.github.pushinmail.mobile.data.secrets.SecretValue
import io.github.pushinmail.mobile.data.secrets.SecretVaultException
import io.github.pushinmail.mobile.data.secrets.keyGenParameters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SecretVaultTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val keystore = FakeKeystoreBridge()
    private val vault by lazy { KeystoreSecretVault(keystore, FileSecretBlobStore(folder.root)) }
    private val token = SecretScope("account-1", "refresh-token")

    @Test
    fun `saves, reads and overwrites without writing plaintext`() {
        assertEquals(SecretRead.Missing, vault.read(token))
        vault.save(token, SecretValue.ofText("first-synthetic-token"))
        vault.save(token, SecretValue.ofText("second-synthetic-token"))

        assertEquals("second-synthetic-token", (vault.read(token) as SecretRead.Found).value.revealText())
        val stored = folder.root.walk().filter { it.isFile }.map { it.readBytes().decodeToString() }.toList()
        assertEquals(1, stored.size)
        assertFalse(stored.single().contains("synthetic-token"))
    }

    @Test
    fun `deleting an account leaves other accounts alone`() {
        val other = SecretScope("account-2", "refresh-token")
        listOf(token, SecretScope("account-1", "password"), other).forEach { vault.save(it, SecretValue.ofText("x")) }

        vault.deleteAccount("account-1")
        vault.deleteAccount("account-1")

        assertEquals(SecretRead.Missing, vault.read(token))
        assertEquals(SecretRead.Missing, vault.read(SecretScope("account-1", "password")))
        assertTrue(vault.read(other) is SecretRead.Found)
    }

    @Test
    fun `reports lost keys as reconnectable and a busy keystore as temporary`() {
        vault.save(token, SecretValue.ofText("x"))
        listOf(SecretFailure.KEY_INVALIDATED to true, SecretFailure.KEYSTORE_UNAVAILABLE to false).forEach { (failure, reconnect) ->
            keystore.failure = failure
            assertEquals(SecretRead.Lost(failure), vault.read(token))
            assertEquals(reconnect, failure.needsReconnect)
        }
        keystore.failure = null
        keystore.loseKeys()
        assertEquals(SecretRead.Lost(SecretFailure.KEY_MISSING), vault.read(token))
    }

    @Test
    fun `erasing everything replaces an invalidated key`() {
        vault.save(token, SecretValue.ofText("x"))
        keystore.keysAreInvalidated = true
        assertEquals(SecretRead.Lost(SecretFailure.KEY_INVALIDATED), vault.read(token))

        vault.deleteEverything()
        vault.save(token, SecretValue.ofText("y"))
        assertEquals("y", (vault.read(token) as SecretRead.Found).value.revealText())
    }

    @Test
    fun `a secret copied to another account or damaged on disk is unreadable`() {
        vault.save(token, SecretValue.ofText("x"))
        val original = folder.root.walk().single { it.isFile }
        vault.save(SecretScope("account-2", "refresh-token"), SecretValue.ofText("y"))
        val other = folder.root.walk().single { it.isFile && it != original }

        original.copyTo(other, overwrite = true)
        assertEquals(SecretRead.Lost(SecretFailure.UNREADABLE), vault.read(SecretScope("account-2", "refresh-token")))

        listOf(byteArrayOf(), byteArrayOf(1), byteArrayOf(1, 12, 3), byteArrayOf(9, 1, 1, 1)).forEach { damaged ->
            original.writeBytes(damaged)
            assertEquals(SecretRead.Lost(SecretFailure.UNREADABLE), vault.read(token))
        }
    }

    @Test
    fun `no background key needs the user or an unlocked device`() {
        BackgroundKeys.all.forEach { spec ->
            val parameters = keyGenParameters(spec)
            assertFalse(parameters.isUserAuthenticationRequired)
            assertFalse(parameters.isUnlockedDeviceRequired)
        }
    }

    @Test
    fun `creates the database key once and never replaces it while the database exists`() {
        var databaseExists = false
        val source = DatabaseKeySource(vault, { databaseExists })
        val key = source.openKey()
        databaseExists = true

        assertEquals(key, source.openKey())
        assertEquals(32, key.reveal().size)

        keystore.failure = SecretFailure.KEYSTORE_UNAVAILABLE
        assertEquals(
            SecretFailure.KEYSTORE_UNAVAILABLE,
            assertThrows(SecretVaultException::class.java) { source.openKey() }.failure
        )
        keystore.failure = null
        vault.deleteEverything()
        assertEquals(
            SecretFailure.KEY_MISSING,
            assertThrows(SecretVaultException::class.java) { source.openKey() }.failure
        )
        databaseExists = false
        assertNotEquals(key, source.openKey())
    }
}
