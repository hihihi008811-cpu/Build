package com.modstudio.app.ui.settings

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.modstudio.app.AppContainer
import com.modstudio.app.data.security.KeystoreConfig
import com.modstudio.app.ui.common.attempt
import com.modstudio.app.ui.common.friendly
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

enum class TestKind { TEXT, IMAGE }

data class SettingsUi(
    val masked: String = "",
    val hasKey: Boolean = false,
    val textModel: String = "",
    val imageModel: String = "",
    val testing: Set<TestKind> = emptySet(),
    /** true = thành công. */
    val results: Map<TestKind, Pair<Boolean, String>> = emptyMap(),
    val signerInfo: String = "Đang kiểm tra…",
    val message: String? = null,
)

/** Gợi ý – người dùng vẫn gõ được tên model bất kỳ rồi bấm "Kiểm tra" để xác nhận key + model. */
val SUGGESTED_TEXT_MODELS = listOf("gemini-2.5-flash", "gemini-2.5-pro", "gemini-2.5-flash-lite")
val SUGGESTED_IMAGE_MODELS = listOf("gemini-2.5-flash-image", "imagen-4.0-generate-001")

class SettingsViewModel(private val c: AppContainer) : ViewModel() {

    private val _ui = MutableStateFlow(
        SettingsUi(
            masked = c.keys.masked(),
            hasKey = c.keys.hasKey,
            textModel = c.keys.textModel,
            imageModel = c.keys.imageModel,
        ),
    )
    val ui: StateFlow<SettingsUi> = _ui.asStateFlow()

    // ───────────── API key ─────────────

    fun saveKey(input: String) {
        if (input.isBlank()) {
            toast("Hãy dán API key trước.")
            return
        }
        c.keys.apiKey = input
        refreshKey()
        toast("Đã lưu API key (mã hoá bằng Android Keystore).")
    }

    fun clearKey() {
        c.keys.apiKey = ""
        refreshKey()
        toast("Đã xoá API key.")
    }

    private fun refreshKey() {
        _ui.update { it.copy(masked = c.keys.masked(), hasKey = c.keys.hasKey) }
    }

    // ───────────── Model ─────────────

    fun setTextModel(v: String) { _ui.update { it.copy(textModel = v) } }
    fun setImageModel(v: String) { _ui.update { it.copy(imageModel = v) } }

    fun saveModels() {
        persistModels()
        toast("Đã lưu model.")
    }

    private fun persistModels() {
        val s = _ui.value
        c.keys.textModel = s.textModel
        c.keys.imageModel = s.imageModel
        // Đọc lại để hiển thị đúng giá trị mặc định nếu ô để trống.
        _ui.update { it.copy(textModel = c.keys.textModel, imageModel = c.keys.imageModel) }
    }

    /** GET /models/{model}: không tốn quota sinh nội dung, xác nhận được cả key lẫn tên model. */
    fun test(kind: TestKind) {
        persistModels()
        val model = if (kind == TestKind.TEXT) c.keys.textModel else c.keys.imageModel
        viewModelScope.launch {
            _ui.update { it.copy(testing = it.testing + kind) }
            val r = attempt { c.gemini.testModel(model) }
            val res = r.fold(
                onSuccess = { msg -> true to msg },
                onFailure = { e -> false to e.friendly() },
            )
            _ui.update { it.copy(testing = it.testing - kind, results = it.results + (kind to res)) }
        }
    }

    // ───────────── Keystore ký APK ─────────────

    fun refreshSigner() {
        viewModelScope.launch {
            val r = attempt { withContext(Dispatchers.IO) { c.signer.loadCredentials() } }
            val info = r.fold(
                onSuccess = { cr -> "${cr.label} • SHA-256 ${cr.fingerprint}" },
                onFailure = { e -> "Lỗi keystore: ${e.friendly()}" },
            )
            _ui.update { it.copy(signerInfo = info) }
        }
    }

    fun importKeystore(uri: Uri, storePass: String, alias: String, keyPass: String) {
        if (storePass.isBlank()) {
            toast("Nhập mật khẩu keystore trước khi chọn file.")
            return
        }
        viewModelScope.launch {
            val r = attempt {
                withContext(Dispatchers.IO) {
                    val input = c.context.contentResolver.openInputStream(uri)
                        ?: throw IOException("Không mở được keystore đã chọn")
                    input.use { i -> c.signer.userKeystoreFile.outputStream().use { o -> i.copyTo(o) } }
                    c.keys.keystoreConfig = KeystoreConfig(storePass, alias.trim(), keyPass)
                    c.signer.loadCredentials() // kiểm tra mật khẩu/alias ngay
                }
            }
            r.onSuccess { cr ->
                toast("Đã nạp keystore. SHA-256 ${cr.fingerprint}")
                _ui.update { it.copy(signerInfo = "${cr.label} • SHA-256 ${cr.fingerprint}") }
            }.onFailure { e ->
                // Hoàn tác để không để lại cấu hình hỏng làm hỏng lần ký sau.
                c.keys.keystoreConfig = null
                c.signer.userKeystoreFile.delete()
                toast("Nạp keystore thất bại: ${e.friendly()}")
                refreshSigner()
            }
        }
    }

    fun resetToDebugKeystore() {
        c.keys.keystoreConfig = null
        c.signer.userKeystoreFile.delete()
        toast("Đã chuyển về keystore debug tích hợp.")
        refreshSigner()
    }

    fun toast(msg: String) { _ui.update { it.copy(message = msg) } }
    fun consumeMessage() { _ui.update { it.copy(message = null) } }
}
