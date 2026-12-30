package org.tinyvoca.voicecreator

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** The Kaggle API key, encrypted with a key that never leaves the phone's Android Keystore. */
class KaggleKey(context: Context) {
    private val prefs = context.getSharedPreferences("kaggle", Context.MODE_PRIVATE)

    val isSet: Boolean get() = get() != null

    /** null when there is none, or when it can't be read any more. */
    fun get(): String? = runCatching {
        val (iv, data) = prefs.getString("key", null)!!.split(' ').map { Base64.decode(it, Base64.NO_WRAP) }
        val cipher = Cipher.getInstance(CIPHER).apply { init(Cipher.DECRYPT_MODE, secret(), GCMParameterSpec(128, iv)) }
        String(cipher.doFinal(data))
    }.getOrNull()

    /** An empty text removes the key. */
    fun set(text: String) {
        val key = text.trim()
        if (key.isEmpty()) return prefs.edit().clear().apply()
        val cipher = Cipher.getInstance(CIPHER).apply { init(Cipher.ENCRYPT_MODE, secret()) }
        prefs.edit().putString("key", listOf(cipher.iv, cipher.doFinal(key.toByteArray())).joinToString(" ") { Base64.encodeToString(it, Base64.NO_WRAP) }).apply()
    }

    private fun secret(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(NAME, null) as? SecretKey)?.let { return it }
        val spec = KeyGenParameterSpec.Builder(NAME, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply { init(spec) }.generateKey()
    }

    private companion object {
        const val NAME = "kaggle"
        const val CIPHER = "AES/GCM/NoPadding"
    }
}
