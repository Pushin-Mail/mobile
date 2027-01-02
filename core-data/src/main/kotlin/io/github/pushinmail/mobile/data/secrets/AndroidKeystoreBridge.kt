package io.github.pushinmail.mobile.data.secrets

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import java.security.UnrecoverableKeyException
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec

fun keyGenParameters(spec: BackgroundKeySpec): KeyGenParameterSpec =
    KeyGenParameterSpec.Builder(spec.alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
        .setKeySize(256)
        .setUserAuthenticationRequired(spec.userAuthenticationRequired)
        .apply { if (Build.VERSION.SDK_INT >= 28) setUnlockedDeviceRequired(spec.unlockedDeviceRequired) }
        .build()

class AndroidKeystoreBridge : KeystoreBridge {
    private val keyCreation = Any()

    override fun encrypt(spec: BackgroundKeySpec, plaintext: ByteArray, associatedData: ByteArray): SealedBytes =
        translatingFailures {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, findOrCreateKey(spec))
            cipher.updateAAD(associatedData)
            SealedBytes(cipher.iv, cipher.doFinal(plaintext))
        }

    override fun decrypt(spec: BackgroundKeySpec, sealed: SealedBytes, associatedData: ByteArray): ByteArray =
        translatingFailures {
            val key = findKey(spec) ?: throw SecretVaultException(SecretFailure.KEY_MISSING)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, sealed.iv))
            cipher.updateAAD(associatedData)
            cipher.doFinal(sealed.ciphertext)
        }

    override fun protectionOf(spec: BackgroundKeySpec): KeyProtection = translatingFailures {
        val key = findOrCreateKey(spec)
        val info = SecretKeyFactory.getInstance(key.algorithm, PROVIDER).getKeySpec(key, KeyInfo::class.java) as KeyInfo
        if (Build.VERSION.SDK_INT >= 31) protectionFromLevel(info.securityLevel) else protectionFromLegacyFlag(info)
    }

    override fun deleteKey(spec: BackgroundKeySpec) = translatingFailures {
        KeyStore.getInstance(PROVIDER).apply { load(null) }.deleteEntry(spec.alias)
    }

    private fun protectionFromLevel(level: Int): KeyProtection = when (level) {
        KeyProperties.SECURITY_LEVEL_STRONGBOX,
        KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT,
        KeyProperties.SECURITY_LEVEL_UNKNOWN_SECURE -> KeyProtection.HARDWARE
        KeyProperties.SECURITY_LEVEL_SOFTWARE -> KeyProtection.SOFTWARE
        else -> KeyProtection.UNKNOWN
    }

    @Suppress("DEPRECATION")
    private fun protectionFromLegacyFlag(info: KeyInfo): KeyProtection =
        if (info.isInsideSecureHardware) KeyProtection.HARDWARE else KeyProtection.SOFTWARE

    private fun findOrCreateKey(spec: BackgroundKeySpec): SecretKey = synchronized(keyCreation) {
        findKey(spec) ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER)
            .apply { init(keyGenParameters(spec)) }
            .generateKey()
    }

    private fun findKey(spec: BackgroundKeySpec): SecretKey? =
        KeyStore.getInstance(PROVIDER).apply { load(null) }.getKey(spec.alias, null) as SecretKey?

    private fun <T> translatingFailures(block: () -> T): T = try {
        block()
    } catch (error: KeyPermanentlyInvalidatedException) {
        throw SecretVaultException(SecretFailure.KEY_INVALIDATED, error)
    } catch (error: UnrecoverableKeyException) {
        throw SecretVaultException(SecretFailure.KEY_INVALIDATED, error)
    } catch (error: AEADBadTagException) {
        throw SecretVaultException(SecretFailure.UNREADABLE, error)
    } catch (error: GeneralSecurityException) {
        throw SecretVaultException(SecretFailure.KEYSTORE_UNAVAILABLE, error)
    } catch (error: ProviderException) {
        throw SecretVaultException(SecretFailure.KEYSTORE_UNAVAILABLE, error)
    }

    private companion object {
        const val PROVIDER = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val TAG_BITS = 128
    }
}
