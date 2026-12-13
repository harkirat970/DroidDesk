package dev.androix.app.runtime

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** An opt-in credential for the chroot keyring only, separate from sudo. */
object KeyringVault {
    private const val ALIAS = "droiddesk.chroot.keyring.v1"
    private const val STORE = "AndroidKeyStore"
    private const val CIPHER = "AES/GCM/NoPadding"
    private fun prefs(context: Context) = context.getSharedPreferences("androix", Context.MODE_PRIVATE)
    private fun store() = KeyStore.getInstance(STORE).apply { load(null) }
    fun saved(context: Context) = prefs(context).contains(ALIAS)
    fun forget(context: Context) {
        prefs(context).edit().remove(ALIAS).apply()
        runCatching { store().deleteEntry(ALIAS) }
    }
    fun save(context: Context, password: String) {
        require(password.isNotEmpty() && password.length <= 512 && '\u0000' !in password)
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
        if (Build.VERSION.SDK_INT >= 28) spec.setUnlockedDeviceRequired(true)
        val key = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE).apply {
            init(spec.build())
        }.generateKey()
        val cipher = Cipher.getInstance(CIPHER).apply { init(Cipher.ENCRYPT_MODE, key) }
        val bytes = password.toByteArray()
        try {
            val encrypted = cipher.iv + cipher.doFinal(bytes)
            check(prefs(context).edit().putString(ALIAS, Base64.encodeToString(encrypted, Base64.NO_WRAP)).commit())
        } finally { bytes.fill(0) }
    }
    fun read(context: Context): ByteArray? {
        val encrypted = prefs(context).getString(ALIAS, null) ?: return null
        val data = Base64.decode(encrypted, Base64.NO_WRAP)
        val cipher = Cipher.getInstance(CIPHER)
        cipher.init(Cipher.DECRYPT_MODE, store().getKey(ALIAS, null) as SecretKey, GCMParameterSpec(128, data, 0, 12))
        return cipher.doFinal(data, 12, data.size - 12)
    }
}
