package com.modstudio.app.ui.studio

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.modstudio.app.AppContainer
import com.modstudio.app.data.apk.FileNode
import com.modstudio.app.data.apk.IMAGE_EXTS
import com.modstudio.app.data.apk.Workspace
import com.modstudio.app.data.export.OutputExporter
import com.modstudio.app.data.image.SpriteProcessor
import com.modstudio.app.data.remote.AspectRatio
import com.modstudio.app.data.remote.GeneratedImage
import com.modstudio.app.data.remote.ImageTemplate
import com.modstudio.app.data.remote.StickWar
import com.modstudio.app.data.remote.YoutubePack
import com.modstudio.app.ui.common.attempt
import com.modstudio.app.ui.common.friendly
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException

enum class ImgMode(val label: String) { CREATE("Tạo mới"), EDIT("Chỉnh sửa ảnh") }

class SourceImage(val bytes: ByteArray, val mime: String, val label: String, val preview: Bitmap)

data class ImageUiState(
    val mode: ImgMode = ImgMode.CREATE,
    val prompt: String = "",
    val aspect: AspectRatio = AspectRatio.WIDE,
    val source: SourceImage? = null,
    val busy: Boolean = false,
    val result: GeneratedImage? = null,
    val bitmap: Bitmap? = null,
    val error: String? = null,
    /** Preset Stick War đang chọn (id trong [StickWar.units] / [StickWar.styles]). */
    val troopId: String? = null,
    val styleId: String? = null,
)

data class YtUiState(
    val game: String = "",
    val mod: String = "",
    val shorts: Boolean = false,
    val lang: String = "Tiếng Việt",
    val busy: Boolean = false,
    val pack: YoutubePack? = null,
    val error: String? = null,
)

private fun fixTag(t: String): String {
    val s = t.trim()
    return if (s.startsWith("#")) s else "#" + s.replace(" ", "")
}

fun YoutubePack.hashtagLine(): String = hashtags.joinToString(" ") { fixTag(it) }

fun YoutubePack.tagLine(): String = tags.joinToString(", ") { it.trim().removePrefix("#") }

/** Toàn bộ nội dung theo thứ tự dán vào YouTube Studio. */
fun YoutubePack.allText(): String = buildString {
    appendLine("TIÊU ĐỀ (chọn 1):")
    titles.forEachIndexed { i, t -> appendLine("${i + 1}. $t") }
    appendLine()
    appendLine("MÔ TẢ:")
    appendLine(description)
    appendLine()
    appendLine("HASHTAG:")
    appendLine(hashtagLine())
    appendLine()
    appendLine("TAGS:")
    append(tagLine())
}

class StudioViewModel(private val c: AppContainer) : ViewModel() {

    val workspace: StateFlow<Workspace?> = c.workspace.current

    private val _img = MutableStateFlow(ImageUiState())
    val img: StateFlow<ImageUiState> = _img.asStateFlow()

    private val _yt = MutableStateFlow(YtUiState(game = c.presets.preset.value.game))
    val yt: StateFlow<YtUiState> = _yt.asStateFlow()

    private val _msg = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _msg.asStateFlow()

    private var imgJob: Job? = null
    private var ytJob: Job? = null

    // ═════════════════════════ Tab ảnh ═════════════════════════

    fun setMode(m: ImgMode) { _img.update { it.copy(mode = m) } }
    fun setPrompt(p: String) { _img.update { it.copy(prompt = p) } }
    fun setAspect(a: AspectRatio) { _img.update { it.copy(aspect = a) } }

    fun applyTemplate(t: ImageTemplate) {
        _img.update { it.copy(prompt = t.prompt, aspect = t.aspect, mode = ImgMode.CREATE) }
    }

    fun clearSource() { _img.update { it.copy(source = null) } }

    // ─── Preset Stick War ───

    fun setTroop(id: String?) { _img.update { it.copy(troopId = if (it.troopId == id) null else id) } }
    fun setStyle(id: String?) { _img.update { it.copy(styleId = if (it.styleId == id) null else id) } }

    /** Soạn prompt sprite: "Tạo mới" -> vẽ nhân vật mới; "Chỉnh sửa" -> đổi phong cách, giữ nguyên hình dáng. */
    fun composeSkinPrompt() {
        _img.update { s ->
            val troop = StickWar.units.firstOrNull { it.id == s.troopId }
            val style = StickWar.styles.firstOrNull { it.id == s.styleId }
            if (s.mode == ImgMode.EDIT) {
                s.copy(prompt = StickWar.skinEdit(style, ""))
            } else {
                s.copy(prompt = StickWar.skinCreate(troop, style, ""), aspect = AspectRatio.SQUARE)
            }
        }
    }

    fun composeThumbnailPrompt(shorts: Boolean) {
        _img.update { s ->
            val troop = StickWar.units.firstOrNull { it.id == s.troopId }
            s.copy(
                prompt = StickWar.thumbnail(troop, "", shorts),
                aspect = if (shorts) AspectRatio.TALL else AspectRatio.WIDE,
                mode = ImgMode.CREATE,
            )
        }
    }

    /** Xoá nền magenta Gemini vẽ ra -> PNG trong suốt (dùng cho sprite). */
    fun removeBackground() {
        val g = _img.value.result ?: return
        if (_img.value.busy) return
        viewModelScope.launch {
            _img.update { it.copy(busy = true) }
            try {
                val r = attempt {
                    withContext(Dispatchers.Default) {
                        val src = g.toBitmap() ?: throw IOException("Không giải mã được ảnh.")
                        val keyed = SpriteProcessor.chromaKey(src)
                        val out = ByteArrayOutputStream()
                        keyed.compress(Bitmap.CompressFormat.PNG, 100, out)
                        GeneratedImage(out.toByteArray(), "image/png") to keyed
                    }
                }
                r.onSuccess { (img, bmp) ->
                    c.lastGenerated.value = img
                    _img.update { it.copy(result = img, bitmap = bmp) }
                    toast("Đã xoá nền. Nếu còn viền hồng, hãy tạo lại với prompt nhấn mạnh nền magenta phẳng.")
                }.onFailure { e -> toast("Xoá nền lỗi: ${e.friendly()}") }
            } finally {
                _img.update { it.copy(busy = false) }
            }
        }
    }

    fun loadSourceFromUri(uri: Uri) {
        viewModelScope.launch {
            val r = attempt {
                val mime = c.context.contentResolver.getType(uri) ?: "image/png"
                val bytes = withContext(Dispatchers.IO) {
                    c.context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: throw IOException("Không mở được ảnh đã chọn")
                }
                prepareSource(bytes, mime, "Ảnh từ máy")
            }
            r.onSuccess { s -> _img.update { it.copy(source = s, mode = ImgMode.EDIT) } }
                .onFailure { e -> toast("Không nạp được ảnh: ${e.friendly()}") }
        }
    }

    fun loadSourceFromAsset(file: File) {
        viewModelScope.launch {
            val r = attempt {
                val bytes = withContext(Dispatchers.IO) { file.readBytes() }
                val mime = if (file.extension.equals("png", true)) "image/png" else "image/jpeg"
                prepareSource(bytes, mime, "Asset: ${file.name}")
            }
            r.onSuccess { s -> _img.update { it.copy(source = s, mode = ImgMode.EDIT) } }
                .onFailure { e -> toast("Không nạp được asset: ${e.friendly()}") }
        }
    }

    /** Dùng ảnh vừa tạo làm ảnh gốc để chỉnh sửa tiếp. */
    fun useResultAsSource() {
        val g = _img.value.result ?: return
        viewModelScope.launch {
            val r = attempt { prepareSource(g.bytes, g.mime, "Ảnh Gemini vừa tạo") }
            r.onSuccess { s -> _img.update { it.copy(source = s, mode = ImgMode.EDIT) } }
                .onFailure { e -> toast(e.friendly()) }
        }
    }

    /**
     * Thu nhỏ ảnh gốc về tối đa 1024 px cạnh dài trước khi gửi: giảm dung lượng upload và số token ảnh,
     * trong khi Gemini vẫn đủ chi tiết để chỉnh sửa.
     */
    private suspend fun prepareSource(bytes: ByteArray, mime: String, label: String): SourceImage =
        withContext(Dispatchers.Default) {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw IOException("File không phải ảnh hợp lệ")
            val longest = maxOf(bounds.outWidth, bounds.outHeight)
            var sample = 1
            while (longest / (sample * 2) >= MAX_SIDE) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                ?: throw IOException("Không giải mã được ảnh")
            val side = maxOf(bmp.width, bmp.height)
            val scaled = if (side > MAX_SIDE) {
                val k = MAX_SIDE.toFloat() / side
                Bitmap.createScaledBitmap(
                    bmp,
                    (bmp.width * k).toInt().coerceAtLeast(1),
                    (bmp.height * k).toInt().coerceAtLeast(1),
                    true,
                )
            } else bmp
            val png = mime.contains("png", ignoreCase = true)
            val out = ByteArrayOutputStream()
            scaled.compress(if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 92, out)
            SourceImage(out.toByteArray(), if (png) "image/png" else "image/jpeg", label, scaled)
        }

    fun generate() {
        val s = _img.value
        if (s.busy) return
        if (s.prompt.isBlank()) {
            toast("Nhập prompt trước.")
            return
        }
        if (s.mode == ImgMode.EDIT && s.source == null) {
            toast("Chọn ảnh gốc để chỉnh sửa.")
            return
        }
        imgJob = viewModelScope.launch {
            _img.update { it.copy(busy = true, error = null) }
            try {
                val src = if (s.mode == ImgMode.EDIT) s.source else null
                val g = c.gemini.generateImage(s.prompt.trim(), s.aspect, src?.bytes, src?.mime ?: "image/png")
                // Gemini trả Base64 -> GeminiRepository đã decode thành byte; ở đây decode tiếp thành Bitmap để hiển thị.
                val bmp = withContext(Dispatchers.Default) { g.toBitmap() }
                    ?: throw IOException("Không giải mã được ảnh Gemini trả về.")
                c.lastGenerated.value = g
                _img.update { it.copy(result = g, bitmap = bmp) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _img.update { it.copy(error = e.friendly()) }
            } finally {
                _img.update { it.copy(busy = false) }
            }
        }
    }

    fun cancelImage() { imgJob?.cancel() }

    fun saveImage(share: Boolean) {
        val g = _img.value.result ?: return
        viewModelScope.launch {
            attempt {
                c.exporter.saveBytes(
                    g.bytes, "gemini_${System.currentTimeMillis()}.${g.extension}", g.mime, "${OutputExporter.ROOT}/Images",
                )
            }.onSuccess { uri ->
                toast("Đã lưu vào Download/${OutputExporter.ROOT}/Images")
                if (share) attempt { c.exporter.share(uri, g.mime) }
            }.onFailure { e -> toast("Lưu lỗi: ${e.friendly()}") }
        }
    }

    // ─── Thay vào asset trong APK đang mở ───

    fun relPath(f: File): String = workspace.value?.rel(f) ?: f.name

    suspend fun searchAssets(query: String): List<FileNode> {
        val ws = workspace.value ?: return emptyList()
        return c.workspace.search(ws.src, query, IMAGE_EXTS)
    }

    fun replaceAsset(target: File, keepSize: Boolean, lockAlpha: Boolean) {
        val ws = workspace.value
        val g = _img.value.result
        if (ws == null || g == null) {
            toast("Cần mở một APK (tab Mod/APK) và có ảnh kết quả.")
            return
        }
        viewModelScope.launch {
            val warn = withContext(Dispatchers.IO) {
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(target.path, o)
                val b = _img.value.bitmap
                if (b != null && o.outWidth > 0 && SpriteProcessor.aspectDiffers(o.outWidth, o.outHeight, b.width, b.height)) {
                    " Lưu ý: tỉ lệ ảnh khác asset gốc nên hình có thể bị méo – hãy tạo ảnh đúng tỉ lệ."
                } else ""
            }
            attempt { c.workspace.replaceImage(ws, target, g.bytes, keepSize, lockAlpha) }
                .onSuccess { toast("Đã thay ${ws.rel(target)} (có backup). Nhớ đóng gói lại.$warn") }
                .onFailure { e -> toast("Thay asset lỗi: ${e.friendly()}") }
        }
    }

    // ═════════════════════════ Tab YouTube ═════════════════════════

    fun setGame(v: String) { _yt.update { it.copy(game = v) } }
    fun setMod(v: String) { _yt.update { it.copy(mod = v) } }
    fun setShorts(v: Boolean) { _yt.update { it.copy(shorts = v) } }
    fun setLang(v: String) { _yt.update { it.copy(lang = v) } }

    fun generatePack() {
        val s = _yt.value
        if (s.busy) return
        if (s.game.isBlank() || s.mod.isBlank()) {
            toast("Nhập tên game và tính năng của bản mod.")
            return
        }
        ytJob = viewModelScope.launch {
            _yt.update { it.copy(busy = true, error = null) }
            try {
                val p = c.gemini.youtubePack(s.game.trim(), s.mod.trim(), s.shorts, s.lang)
                c.presets.setGame(s.game.trim())
                _yt.update { it.copy(pack = p) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _yt.update { it.copy(error = e.friendly()) }
            } finally {
                _yt.update { it.copy(busy = false) }
            }
        }
    }

    fun cancelPack() { ytJob?.cancel() }

    fun toast(msg: String) { _msg.value = msg }
    fun consumeMessage() { _msg.value = null }

    private companion object {
        const val MAX_SIDE = 1024
    }
}
