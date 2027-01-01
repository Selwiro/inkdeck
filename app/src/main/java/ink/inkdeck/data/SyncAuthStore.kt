package ink.inkdeck.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** AnkiWeb 登录后拿到的 host key 与端点；不包含密码。 */
interface SyncAuthStorage {
    fun load(): SyncAuthConfig?
    fun save(auth: SyncAuthConfig)
    fun clear()
}

data class SyncAuthConfig(
    val hkey: String,
    val endpoint: String? = null,
    val username: String? = null,
)

/**
 * 加密保存 AnkiWeb host key。密钥由 Android Keystore 生成且不可导出，
 * SharedPreferences 里只有 IV + 密文；登出时清除密文。allowBackup=false 已阻止系统备份。
 * 不保存用户名/密码。
 */
class SyncAuthStore(
    context: Context,
    preferencesName: String = "inkdeck_sync_auth",
) : SyncAuthStorage {
    private val prefs = context.applicationContext
        .getSharedPreferences(preferencesName, Context.MODE_PRIVATE)

    override fun load(): SyncAuthConfig? {
        val payload = prefs.getString(KEY_PAYLOAD, null) ?: return null
        return try {
            val plain = decrypt(payload)
            val parts = plain.split("\n", limit = 3)
            val hkey = parts.getOrNull(0).orEmpty()
            if (hkey.isBlank()) {
                clear()
                null
            } else {
                SyncAuthConfig(
                    hkey = hkey,
                    endpoint = parts.getOrNull(1)?.takeIf { it.isNotBlank() },
                    username = parts.getOrNull(2)?.takeIf { it.isNotBlank() },
                )
            }
        } catch (_: Exception) {
            // Keystore 密钥失效/数据损坏：要求重新登录。
            clear()
            null
        }
    }

    override fun save(auth: SyncAuthConfig) {
        prefs.edit {
            putString(
                KEY_PAYLOAD,
                encrypt(auth.hkey + "\n" + auth.endpoint.orEmpty() + "\n" + auth.username.orEmpty()),
            )
        }
    }

    override fun clear() {
        prefs.edit { remove(KEY_PAYLOAD) }
    }

    private fun secretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setUserAuthenticationRequired(false)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    private fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val ciphertext = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + ":" +
            Base64.encodeToString(ciphertext, Base64.NO_WRAP)
    }

    private fun decrypt(payload: String): String {
        val parts = payload.split(":", limit = 2)
        require(parts.size == 2) { "bad payload" }
        val iv = Base64.decode(parts[0], Base64.NO_WRAP)
        val ciphertext = Base64.decode(parts[1], Base64.NO_WRAP)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, iv))
        return String(cipher.doFinal(ciphertext), Charsets.UTF_8)
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val ALIAS = "inkdeck_sync_auth_key"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val KEY_PAYLOAD = "payload"
    }
}
