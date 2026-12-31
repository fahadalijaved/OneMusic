package com.fahadali.onemusic.engine.store

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.IOException
import java.security.KeyStore
import java.security.KeyStoreException
import java.security.NoSuchAlgorithmException
import java.security.ProviderException
import java.security.cert.CertificateException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypts a store's bytes with a key that never leaves Android's keystore: AES-256 in GCM mode, a fresh 12-byte IV for every write
 * stored in front of the ciphertext, and [associatedData] (the file's name) bound in, so bytes moved under another name do not
 * decode. The key needs no screen unlock, so playback can sign requests with the phone locked.
 *
 * The key is made the first time a file is written, never on the main thread: the store calls [encode] and [decode] on its IO
 * dispatcher. [decode] never makes a key: bytes written under a key that is gone (a restore to a new phone) throw, and the store
 * moves them aside and reads as signed out. A keystore that fails to answer (keystore2 not up yet when a headset button starts the
 * app early in boot) is [JsonFileStore.Codec.Unavailable] instead: the file is left for the next run.
 *
 * Android only: JVM tests give the store a stand-in codec.
 */
class KeystoreCodec(
    associatedData: String,
    private val alias: String = ALIAS,
) : JsonFileStore.Codec {

    private val aad = associatedData.toByteArray(Charsets.UTF_8)
    private val lock = Any()

    override fun encode(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key(create = true))
        cipher.updateAAD(aad)
        val iv = cipher.iv
        if (iv.size != IV_BYTES) throw IOException("unexpected IV length ${iv.size}")
        return iv + cipher.doFinal(plain)
    }

    override fun decode(stored: ByteArray): ByteArray {
        if (stored.size < IV_BYTES + TAG_BITS / 8) throw IOException("too short to be ours")
        val key = unlessUnavailable { key(create = false) } ?: throw IOException("no key")
        val cipher = Cipher.getInstance(TRANSFORMATION)
        unlessUnavailable { cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, stored, 0, IV_BYTES)) }
        cipher.updateAAD(aad)
        return cipher.doFinal(stored, IV_BYTES, stored.size - IV_BYTES)
    }

    /**
     * [block], with the keystore failing to answer turned into [JsonFileStore.Codec.Unavailable]. A key that is there but unusable
     * (unrecoverable, permanently invalidated) is an answer, and passes through as it is.
     */
    private inline fun <T> unlessUnavailable(block: () -> T): T = try {
        block()
    } catch (e: KeyStoreException) {
        throw JsonFileStore.Codec.Unavailable("keystore not ready", e)
    } catch (e: ProviderException) {
        throw JsonFileStore.Codec.Unavailable("keystore not ready", e)
    } catch (e: NoSuchAlgorithmException) {
        throw JsonFileStore.Codec.Unavailable("keystore not ready", e)
    } catch (e: CertificateException) {
        throw JsonFileStore.Codec.Unavailable("keystore not ready", e)
    } catch (e: IOException) {
        throw JsonFileStore.Codec.Unavailable("keystore not ready", e)
    }

    private fun key(create: Boolean): SecretKey? = synchronized(lock) {
        val keystore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (keystore.getKey(alias, null) as? SecretKey)?.let { return it }
        if (!create) return null
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(KEY_BITS)
                .setRandomizedEncryptionRequired(true)
                .setUserAuthenticationRequired(false)
                .build(),
        )
        generator.generateKey()
    }

    companion object {
        const val ALIAS = "onemusic_secrets_v1"
        private const val KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val KEY_BITS = 256
        private const val IV_BYTES = 12
        private const val TAG_BITS = 128
    }
}
