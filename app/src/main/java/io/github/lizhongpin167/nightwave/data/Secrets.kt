package io.github.lizhongpin167.nightwave.data

import androidx.core.content.edit
import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONObject

class Secrets(context: Context) {
    private val prefs = context.getSharedPreferences("encrypted-connections", Context.MODE_PRIVATE)
    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return (store.getKey("nightwave-connections", null) as? SecretKey) ?: KeyGenerator
            .getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
                init(KeyGenParameterSpec.Builder("nightwave-connections", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            }.generateKey()
    }
    fun save(id: String, password: String, privateKey: String = "", passphrase: String = "") =
        encrypt(id, JSONObject().put("password", password).put("privateKey", privateKey).put("passphrase", passphrase))

    fun saveMusicToken(id: String, token: String) = encrypt(id, JSONObject().put("musicToken", token))

    @Synchronized private fun encrypt(id: String, payload: JSONObject) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val plain = payload.toString()
        val data = cipher.iv + cipher.doFinal(plain.toByteArray())
        prefs.edit { putString(id, Base64.encodeToString(data, Base64.NO_WRAP)) }
    }
    @Synchronized fun read(id: String): JSONObject {
        val encoded = prefs.getString(id, null) ?: return JSONObject()
        val bytes = Base64.decode(encoded, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOfRange(0, 12))) }
        return JSONObject(String(cipher.doFinal(bytes.copyOfRange(12, bytes.size)), Charsets.UTF_8))
    }
    fun remove(id: String) { prefs.edit { remove(id) } }
}
