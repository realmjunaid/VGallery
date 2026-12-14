package com.vgallery.app.data.telegram

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Protects the Telegram credentials at rest: the api_hash and the TDLib database key are
 * encrypted with an AES-GCM key that lives in the Android Keystore and never leaves it, so a
 * copy of the app's DataStore file is useless on another device.
 *
 * The envelope is `base64(iv):base64(ciphertext)`. Every operation is best-effort: a device
 * whose Keystore entry was invalidated (restore, lock reset) gets `null` instead of a crash,
 * and the caller asks for the credentials again.
 */
@Singleton
class TelegramSecretCipher @Inject constructor() {

    fun encrypt(plainText: String): String? = runCatching {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val encrypted = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
        "${Base64.encodeToString(cipher.iv, Base64.NO_WRAP)}:" +
            Base64.encodeToString(encrypted, Base64.NO_WRAP)
    }.getOrNull()

    fun decrypt(envelope: String): String? = runCatching {
        val (ivPart, dataPart) = envelope.split(':', limit = 2).takeIf { it.size == 2 }
            ?: return@runCatching null
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(
            Cipher.DECRYPT_MODE,
            secretKey(),
            GCMParameterSpec(TAG_BITS, Base64.decode(ivPart, Base64.NO_WRAP)),
        )
        val plain = cipher.doFinal(Base64.decode(dataPart, Base64.NO_WRAP))
        String(plain, Charsets.UTF_8)
    }.getOrNull()

    /** The Keystore key, created on first use. */
    private fun secretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "vgallery_telegram_secrets"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val TAG_BITS = 128
    }
}
