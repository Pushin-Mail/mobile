package io.github.pushinmail.mobile

import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.pushinmail.mobile.data.secrets.KeyProtection
import io.github.pushinmail.mobile.data.secrets.SecretFailure
import io.github.pushinmail.mobile.data.secrets.SecretRead
import io.github.pushinmail.mobile.data.secrets.SecretScope
import io.github.pushinmail.mobile.data.secrets.SecretValue
import io.github.pushinmail.mobile.data.secrets.SecretVault
import io.github.pushinmail.mobile.data.secrets.SecretVaultException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppContainerTest {
    private val erased = mutableListOf<String>()
    private var failure: Exception? = null

    private val vault = object : SecretVault {
        override fun save(scope: SecretScope, value: SecretValue) = Unit
        override fun read(scope: SecretScope): SecretRead = SecretRead.Missing
        override fun delete(scope: SecretScope) = Unit
        override fun deleteAccount(accountId: String) = Unit
        override fun deleteEverything() {
            erased += "secrets"
            failure = null
        }
    }

    private fun container(protection: () -> KeyProtection = { KeyProtection.HARDWARE }) = AppContainer(
        context = testContext(),
        vault = vault,
        keyProtection = protection,
        openDatabase = { failure?.let { throw it } ?: inMemoryDatabase() },
        deleteDatabase = { erased += "database" },
        now = { TEST_NOW }
    )

    @Test
    fun `opens once and shares the database`() = runTest {
        val container = container()
        val first = container.open()
        assertNotNull(first)
        assertEquals(first, container.open())
        assertEquals(StorageState.Ready(checkNotNull(first)), container.storage.value)
    }

    @Test
    fun `a lost key erases data only when the user asks, database first`() = runTest {
        failure = SecretVaultException(SecretFailure.KEY_MISSING)
        val container = container()
        assertNull(container.open())
        assertEquals(StorageState.Failed(SecretFailure.KEY_MISSING), container.storage.value)
        assertEquals(emptyList<String>(), erased)

        container.eraseUnreadableData()
        assertEquals(listOf("database", "secrets"), erased)
        assertTrue(container.storage.value is StorageState.Ready)
    }

    @Test
    fun `a temporary failure is retried and never erases data`() = runTest {
        val container = container()
        listOf(SecretVaultException(SecretFailure.KEYSTORE_UNAVAILABLE), IllegalStateException("disk full")).forEach {
            failure = it
            assertNull(container.open())
            container.eraseUnreadableData()
        }
        assertEquals(emptyList<String>(), erased)
        failure = null
        assertNotNull(container.open())
    }

    @Test
    fun `only a known software keystore triggers the warning`() = runTest {
        assertTrue(container { KeyProtection.SOFTWARE }.hasSoftwareKeystore())
        listOf(KeyProtection.HARDWARE, KeyProtection.UNKNOWN).forEach { protection ->
            assertEquals(false, container { protection }.hasSoftwareKeystore())
        }
        assertEquals(false, container { throw SecretVaultException(SecretFailure.KEYSTORE_UNAVAILABLE) }.hasSoftwareKeystore())
    }
}
