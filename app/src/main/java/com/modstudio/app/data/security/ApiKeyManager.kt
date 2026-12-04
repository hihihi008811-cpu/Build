package com.modstudio.app.data.security

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

const val DEFAULT_TEXT_MODEL = "gemini-2.5-flash"
const val DEFAULT_IMAGE_MODEL = "gemini-2.5-flash-image"

data class KeystoreConfig(val storePass: String, val alias: String, val keyPass: String)

/**
 * Lưu API key, tên model và mật khẩu keystore bằng EncryptedSharedPreferences
 * (khoá AES-256 nằm trong Android Keystore). Không có key nào được hardcode.
 */
class ApiKeyManager(private val context: Context) {

    private val prefs: SharedPreferences = try {
        open()
    } catch (e: Exception) {
        // Keystore của máy đã đổi (restore/đổi khoá màn hình) -> file cũ không giải mã được.
        context.deleteSharedPreferences(FILE)
        open()
    }

    private fun open(): SharedPreferences {
        val master = MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        return EncryptedSharedPreferences.create(
            context, FILE, master,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }

    var apiKey: String
        get() = prefs.getString(K_API, "").orEmpty()
        set(v) = prefs.edit().putString(K_API, v.trim()).apply()

    val hasKey: Boolean get() = apiKey.isNotBlank()

    var textModel: String
        get() = prefs.getString(K_TEXT, null).orEmpty().ifBlank { DEFAULT_TEXT_MODEL }
        set(v) = prefs.edit().putString(K_TEXT, v.trim()).apply()

    var imageModel: String
        get() = prefs.getString(K_IMAGE, null).orEmpty().ifBlank { DEFAULT_IMAGE_MODEL }
        set(v) = prefs.edit().putString(K_IMAGE, v.trim()).apply()

    var keystoreConfig: KeystoreConfig?
        get() {
            val pass = prefs.getString(K_KS_PASS, null) ?: return null
            return KeystoreConfig(
                pass,
                prefs.getString(K_KS_ALIAS, "").orEmpty(),
                prefs.getString(K_KS_KEYPASS, "").orEmpty(),
            )
        }
        set(v) {
            val e = prefs.edit()
            if (v == null) {
                e.remove(K_KS_PASS).remove(K_KS_ALIAS).remove(K_KS_KEYPASS)
            } else {
                e.putString(K_KS_PASS, v.storePass).putString(K_KS_ALIAS, v.alias).putString(K_KS_KEYPASS, v.keyPass)
            }
            e.apply()
        }

    /** "AIza••••••abcd" – để hiển thị trong UI mà không lộ key. */
    fun masked(): String {
        val k = apiKey
        return if (k.length <= 8) "•".repeat(k.length) else k.take(4) + "••••••" + k.takeLast(4)
    }

    private companion object {
        const val FILE = "modstudio_secure"
        const val K_API = "gemini_api_key"
        const val K_TEXT = "model_text"
        const val K_IMAGE = "model_image"
        const val K_KS_PASS = "ks_store_pass"
        const val K_KS_ALIAS = "ks_alias"
        const val K_KS_KEYPASS = "ks_key_pass"
    }
}
