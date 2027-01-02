package io.github.pushinmail.mobile.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.pushinmail.mobile.data.secrets.AndroidKeystoreBridge
import io.github.pushinmail.mobile.data.secrets.BackgroundKeySpec
import io.github.pushinmail.mobile.data.secrets.KeyProtection
import io.github.pushinmail.mobile.data.secrets.SealedBytes
import io.github.pushinmail.mobile.data.secrets.SecretFailure
import io.github.pushinmail.mobile.data.secrets.SecretValue
import io.github.pushinmail.mobile.data.secrets.SecretVaultException
import io.github.pushinmail.mobile.data.storage.AlertRecord
import io.github.pushinmail.mobile.data.storage.AlertRepository
import io.github.pushinmail.mobile.data.storage.PushinMailDatabase
import io.github.pushinmail.mobile.data.storage.SourceEntity
import io.github.pushinmail.mobile.data.storage.SourceKind
import io.github.pushinmail.mobile.data.storage.openEncryptedDatabase
import io.github.pushinmail.mobile.domain.SenderIdentity
import java.security.KeyStore
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EncryptedStorageTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val spec = BackgroundKeySpec("synthetic.test.key")
    private val marker = "SYNTHETIC-PLAINTEXT-MARKER"

    @Before
    @After
    fun clean() {
        context.deleteDatabase(PushinMailDatabase.FILE_NAME)
        KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(spec.alias)
    }

    private fun key(fill: Byte) = SecretValue(ByteArray(32) { fill })

    @Test
    fun databaseFileIsUnreadableWithoutItsKey() = runTest {
        val database = openEncryptedDatabase(context, key(1))
        database.sources().save(SourceEntity("phone", SourceKind.ON_DEVICE, "gmail", marker, 1))
        AlertRepository(database).recordDelivered(
            AlertRecord(
                sourceId = "phone",
                alertId = "a",
                receivedAt = 1,
                sourceKind = "email",
                provider = "gmail",
                conversationId = "t",
                sender = SenderIdentity(address = "ann@example.com"),
                title = marker,
                bodyText = marker,
                triageSource = "rule",
                priority = 2,
                isUrgent = true
            ),
            maxBodyLength = 4000
        )
        val directory = checkNotNull(context.getDatabasePath(PushinMailDatabase.FILE_NAME).parentFile)
        val files = directory.listFiles { file -> file.name.startsWith(PushinMailDatabase.FILE_NAME) }.orEmpty()
        assertTrue(files.sumOf { it.length() } > 0)
        files.forEach { file ->
            val bytes = file.readBytes().toString(Charsets.ISO_8859_1)
            assertFalse(file.name, bytes.contains(marker) || bytes.contains("SQLite format 3"))
        }
        database.close()

        assertThrows(Exception::class.java) { openEncryptedDatabase(context, key(2)).openHelper.writableDatabase }
        val reopened = openEncryptedDatabase(context, key(1))
        assertEquals(marker, AlertRepository(reopened).find("phone", "a")?.bodyText)
        reopened.close()
    }

    @Test
    fun keystoreRoundTripsAndReportsMissingAndForeignData() {
        val bridge = AndroidKeystoreBridge()
        val aad = "scope".encodeToByteArray()
        val sealed = bridge.encrypt(spec, marker.encodeToByteArray(), aad)
        assertArrayEquals(marker.encodeToByteArray(), bridge.decrypt(spec, sealed, aad))
        assertNotEquals(KeyProtection.UNKNOWN, bridge.protectionOf(spec))

        fun failureOf(block: () -> Unit) = assertThrows(SecretVaultException::class.java) { block() }.failure
        assertEquals(SecretFailure.UNREADABLE, failureOf { bridge.decrypt(spec, sealed, "other".encodeToByteArray()) })
        val damaged = SealedBytes(sealed.iv, sealed.ciphertext.copyOf().also { it[0] = (it[0] + 1).toByte() })
        assertEquals(SecretFailure.UNREADABLE, failureOf { bridge.decrypt(spec, damaged, aad) })
        KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(spec.alias)
        assertEquals(SecretFailure.KEY_MISSING, failureOf { bridge.decrypt(spec, sealed, aad) })
    }
}
