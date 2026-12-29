package io.github.bobdallama.nirodirect

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Values encrypted with a key that stays inside Android's Keystore and cannot be copied off the phone. */
class SecureStore(context: Context, namespace: String = "secure") : Store {
    private val prefs = context.getSharedPreferences(namespace, Context.MODE_PRIVATE)
    private val settings = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    override val legacyConnectionActive get() = AccountConnection.of(settings) == AccountConnection.LEGACY
    override val connectionRevision get() = settings.getLong(AccountConnection.REVISION, 0)

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
            generateKey()
        }
    }

    // If a value can't be decrypted, for example after the Keystore was reset, it counts as missing and the person signs in again.
    override fun get(key: String): String? = prefs.getString(key, null)?.let { saved ->
        runCatching {
            val b = Base64.decode(saved, Base64.NO_WRAP)
            val c = Cipher.getInstance(MODE).apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, b, 0, IV)) }
            String(c.doFinal(b, IV, b.size - IV))
        }.getOrNull()
    }

    override fun set(key: String, value: String?) {
        if (value == null) { prefs.edit().remove(key).commit(); return }
        val c = Cipher.getInstance(MODE).apply { init(Cipher.ENCRYPT_MODE, key()) }
        prefs.edit().putString(key, Base64.encodeToString(c.iv + c.doFinal(value.toByteArray()), Base64.NO_WRAP)).commit()
    }

    override fun clear() { prefs.edit().clear().commit() }

    private companion object {
        const val ALIAS = "niro_direct"
        const val MODE = "AES/GCM/NoPadding"
        const val IV = 12
    }
}
