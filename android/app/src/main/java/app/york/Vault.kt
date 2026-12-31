package app.york

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Locks a secret with a key that lives in Android's Keystore and can't be copied off the phone. */
object Vault {
    private const val ALIAS = "york-model"
    private const val WAY = "AES/GCM/NoPadding"

    /** Replaced in tests, because the test computer has no Android Keystore. */
    internal var source: () -> SecretKey = ::fromKeystore

    private fun fromKeystore(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
        }.generateKey()
    }

    @Synchronized fun lock(plain: String): String {
        val cipher = Cipher.getInstance(WAY).apply { init(Cipher.ENCRYPT_MODE, source()) }
        return Base64.encodeToString(cipher.iv + cipher.doFinal(plain.toByteArray()), Base64.NO_WRAP)
    }

    /** Null if it was locked by a Keystore key that no longer exists, so the owner has to enter it again. */
    @Synchronized fun unlock(locked: String): String? = try {
        val bytes = Base64.decode(locked, Base64.NO_WRAP)
        val cipher = Cipher.getInstance(WAY).apply { init(Cipher.DECRYPT_MODE, source(), GCMParameterSpec(128, bytes, 0, 12)) }
        String(cipher.doFinal(bytes, 12, bytes.size - 12))
    } catch (_: Exception) { null }
}
