package com.modstudio.app.ui.editor

import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.modstudio.app.AppContainer
import com.modstudio.app.data.apk.IMAGE_EXTS
import com.modstudio.app.data.apk.SyntaxValidator
import com.modstudio.app.data.hex.HexEditorEngine
import com.modstudio.app.data.hex.HexPattern
import com.modstudio.app.data.hex.hexDump
import com.modstudio.app.data.preset.GamePreset
import com.modstudio.app.data.remote.GeneratedImage
import com.modstudio.app.ui.common.attempt
import com.modstudio.app.ui.common.friendly
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

enum class EditMode(val label: String) { TEXT("Text/Code"), HEX("Hex"), IMAGE("Ảnh") }

data class HexUi(
    val ready: Boolean = false,
    val page: Int = 0,
    val pageCount: Int = 1,
    val pageSize: Int = 4096,
    val length: Long = 0,
    val bytes: ByteArray = ByteArray(0),
    val pendingInPage: Set<Long> = emptySet(),
    val pendingTotal: Int = 0,
    val selected: Long = -1,
    val results: List<Long> = emptyList(),
    val searching: Boolean = false,
    val searchProgress: Float = 0f,
    /** Chuỗi hex do AI đề xuất, chờ HexPane đổ vào ô Patch. */
    val draft: String? = null,
)

data class ImageUi(
    val width: Int = 0,
    val height: Int = 0,
    val version: Int = 0,
    val keepSize: Boolean = true,
    val busy: Boolean = false,
)

data class EditorUiState(
    val file: File? = null,
    val rel: String = "",
    val mode: EditMode = EditMode.TEXT,
    val textAllowed: Boolean = true,
    val isImage: Boolean = false,
    val loading: Boolean = false,
    val text: TextFieldValue = TextFieldValue(""),
    val savedText: String = "",
    val syntaxError: String? = null,
    /** File đã bị sửa so với bản gốc (có backup trong workspace). */
    val modified: Boolean = false,
    val aiUndo: TextFieldValue? = null,
    val hex: HexUi = HexUi(),
    val image: ImageUi = ImageUi(),
    val message: String? = null,
) {
    val dirty: Boolean get() = text.text != savedText
    val checkable: Boolean get() = file?.extension?.lowercase() in setOf("json", "xml")
}

/** Ngữ cảnh gửi cho Gemini. Cắt ngắn có chủ đích để tiết kiệm token. */
data class AiContext(val label: String, val text: String)

class EditorViewModel(private val c: AppContainer) : ViewModel() {

    private val _ui = MutableStateFlow(EditorUiState())
    val ui: StateFlow<EditorUiState> = _ui.asStateFlow()

    val lastGenerated: StateFlow<GeneratedImage?> = c.lastGenerated
    val preset: StateFlow<GamePreset> = c.presets.preset

    private var engine: HexEditorEngine? = null
    private var validateJob: Job? = null
    private var searchJob: Job? = null

    init {
        // Workspace bị đóng/xoá/đổi -> bỏ file đang mở (tránh ghi vào đường dẫn không còn tồn tại).
        viewModelScope.launch {
            c.workspace.current.collect { ws ->
                val f = _ui.value.file
                if (f != null && (ws == null || !f.path.startsWith(ws.src.path))) reset()
            }
        }
    }

    // ═════════════════════════ Mở file / đổi chế độ ═════════════════════════

    fun open(file: File) {
        viewModelScope.launch {
            validateJob?.cancel()
            searchJob?.cancel()
            closeEngine()
            val isImg = file.extension.lowercase() in IMAGE_EXTS
            val textOk = !isImg && withContext(Dispatchers.IO) {
                file.length() <= MAX_TEXT_BYTES && c.workspace.isLikelyText(file)
            }
            val mode = when {
                isImg -> EditMode.IMAGE
                textOk -> EditMode.TEXT
                else -> EditMode.HEX
            }
            val rel = c.workspace.current.value?.rel(file) ?: file.name
            _ui.value = EditorUiState(
                file = file, rel = rel, mode = mode, textAllowed = textOk, isImage = isImg, loading = true,
            )
            refreshModified()
            when (mode) {
                EditMode.TEXT -> loadText(file)
                EditMode.HEX -> loadHex()
                EditMode.IMAGE -> loadImageInfo()
            }
        }
    }

    fun reset() {
        validateJob?.cancel()
        searchJob?.cancel()
        closeEngine()
        _ui.value = EditorUiState()
    }

    fun setMode(m: EditMode) {
        val s = _ui.value
        val f = s.file ?: return
        if (m == s.mode) return
        if (m == EditMode.TEXT && !s.textAllowed) {
            toast("File này không phải text (hoặc lớn hơn ${MAX_TEXT_BYTES shr 20} MB). Dùng chế độ Hex.")
            return
        }
        if (m == EditMode.IMAGE && !s.isImage) {
            toast("File này không phải ảnh.")
            return
        }
        if (s.mode == EditMode.TEXT && s.dirty) {
            toast("Hãy lưu (hoặc hoàn tác) thay đổi text trước khi đổi chế độ.")
            return
        }
        val pending = engine?.pendingCount ?: 0
        if (s.mode == EditMode.HEX && pending > 0) {
            toast("Còn $pending byte chưa ghi. Ghi hoặc huỷ trước khi đổi chế độ.")
            return
        }
        _ui.update { it.copy(mode = m, loading = true) }
        viewModelScope.launch {
            when (m) {
                EditMode.TEXT -> loadText(f)
                EditMode.HEX -> loadHex()
                EditMode.IMAGE -> loadImageInfo()
            }
        }
    }

    // ═════════════════════════ Text / Code ═════════════════════════

    private suspend fun loadText(f: File) {
        attempt { c.workspace.readText(f) }
            .onSuccess { t ->
                _ui.update {
                    it.copy(loading = false, text = TextFieldValue(t), savedText = t, syntaxError = null, aiUndo = null)
                }
                scheduleValidate(t)
            }
            .onFailure { e ->
                _ui.update { it.copy(loading = false) }
                toast("Không đọc được file: ${e.friendly()}")
            }
    }

    fun onTextChange(v: TextFieldValue) {
        val changed = v.text != _ui.value.text.text
        _ui.update { it.copy(text = v) }
        if (changed) scheduleValidate(v.text)
    }

    private fun scheduleValidate(text: String) {
        validateJob?.cancel()
        val name = _ui.value.file?.name ?: return
        validateJob = viewModelScope.launch {
            delay(400)
            val err = withContext(Dispatchers.Default) { SyntaxValidator.validate(name, text) }
            _ui.update { it.copy(syntaxError = err) }
        }
    }

    fun saveText() {
        val s = _ui.value
        val f = s.file
        val ws = c.workspace.current.value
        if (f == null || ws == null) {
            toast("Chưa mở workspace.")
            return
        }
        val content = s.text.text
        viewModelScope.launch {
            attempt { c.workspace.writeText(ws, f, content) }
                .onSuccess { _ ->
                    _ui.update { it.copy(savedText = content, modified = true) }
                    toast(if (s.syntaxError != null) "Đã lưu (⚠ cú pháp đang lỗi: ${s.syntaxError})" else "Đã lưu.")
                }
                .onFailure { e -> toast("Lưu lỗi: ${e.friendly()}") }
        }
    }

    fun restoreOriginal() {
        val f = _ui.value.file ?: return
        val ws = c.workspace.current.value ?: return
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) { c.workspace.restore(ws, f) }
            if (ok) {
                toast("Đã khôi phục bản gốc.")
                open(f)
            } else {
                toast("File này chưa bị sửa.")
            }
        }
    }

    // ═════════════════════════ Áp dụng kết quả AI ═════════════════════════

    /** Text: thay đoạn đang chọn (hoặc toàn bộ nếu không chọn). Hex: đổ vào ô Patch để người dùng kiểm tra. */
    fun applyAi(code: String): String = when (_ui.value.mode) {
        EditMode.TEXT -> {
            val tv = _ui.value.text
            val sel = tv.selection
            val replaced = !sel.collapsed
            val newText = if (replaced) tv.text.replaceRange(sel.min, sel.max, code) else code
            val caret = if (replaced) sel.min + code.length else code.length
            _ui.update { it.copy(aiUndo = tv, text = TextFieldValue(newText, TextRange(caret))) }
            scheduleValidate(newText)
            if (replaced) "Đã thay đoạn đang chọn. Bấm Lưu để ghi file." else "Đã thay toàn bộ nội dung. Bấm Lưu để ghi file."
        }
        EditMode.HEX -> {
            val clean = code.lineSequence().joinToString(" ") { it.trim() }.trim()
            _ui.update { it.copy(hex = it.hex.copy(draft = clean)) }
            "Đã điền vào ô Patch. Kiểm tra offset rồi bấm Áp dụng."
        }
        EditMode.IMAGE -> "Chế độ ảnh không có gì để áp dụng."
    }

    fun undoAi() {
        val u = _ui.value.aiUndo ?: return
        _ui.update { it.copy(text = u, aiUndo = null) }
        scheduleValidate(u.text)
    }

    fun consumeDraft() { _ui.update { it.copy(hex = it.hex.copy(draft = null)) } }

    /** Dựng ngữ cảnh gửi AI. Giới hạn cứng để mỗi lượt chỉ tốn vài nghìn token. */
    fun aiContext(s: EditorUiState): AiContext {
        if (s.file == null) return AiContext("Chưa mở file", "")
        return when (s.mode) {
            EditMode.TEXT -> {
                val tv = s.text
                val sel = if (tv.selection.collapsed) "" else tv.text.substring(tv.selection.min, tv.selection.max)
                if (sel.isNotBlank()) {
                    val body = sel.take(MAX_SELECTION_CHARS)
                    AiContext(
                        "Đoạn đang chọn (${body.length} ký tự)",
                        "File: ${s.rel}\nĐoạn đang chọn:\n```\n$body\n```",
                    )
                } else {
                    val body = tv.text.take(MAX_FILE_CHARS)
                    val cut = if (tv.text.length > body.length) ", đã cắt từ ${tv.text.length}" else ""
                    val err = s.syntaxError?.let { "\nLỗi cú pháp hiện tại: $it" }.orEmpty()
                    AiContext(
                        "Toàn file (${body.length} ký tự$cut)",
                        "File: ${s.rel}\nNội dung:\n```\n$body\n```$err",
                    )
                }
            }
            EditMode.HEX -> {
                val h = s.hex
                if (!h.ready || h.bytes.isEmpty()) {
                    AiContext("Hex chưa sẵn sàng", "")
                } else {
                    val base = h.page.toLong() * h.pageSize
                    val focus = if (h.selected in base until base + h.bytes.size) h.selected else base
                    val from = (((focus - base).toInt() / 16) * 16 - 64).coerceAtLeast(0)
                    val to = minOf(h.bytes.size, from + 256)
                    val dump = hexDump(base + from, h.bytes.copyOfRange(from, to))
                    AiContext(
                        "Hex 0x%X–0x%X (%d byte)".format(base + from, base + to - 1, to - from),
                        "File: ${s.rel} (${h.length} byte)\nHex quanh offset 0x%X:\n```\n%s```".format(focus, dump),
                    )
                }
            }
            EditMode.IMAGE -> AiContext(
                "Thông tin ảnh",
                "Ảnh asset ${s.rel}, kích thước ${s.image.width}x${s.image.height}.",
            )
        }
    }

    // ═════════════════════════ Hex ═════════════════════════

    private suspend fun loadHex() {
        val f = _ui.value.file ?: return
        val result = attempt {
            withContext(Dispatchers.IO) {
                engine?.close()
                HexEditorEngine(f).also { engine = it }
            }
        }
        result.onFailure { e ->
            _ui.update { it.copy(loading = false) }
            toast("Không mở được file ở chế độ Hex: ${e.friendly()}")
        }
        if (result.isSuccess) showPage(0, -1)
    }

    private suspend fun showPage(page: Int, selected: Long) {
        val e = engine ?: return
        val p = page.coerceIn(0, e.pageCount - 1)
        val (bytes, pend) = withContext(Dispatchers.IO) {
            val b = e.readPage(p)
            val base = p.toLong() * e.pageSize
            val set = HashSet<Long>()
            if (e.pendingCount > 0) for (i in b.indices) if (e.isPending(base + i)) set += base + i
            b to set
        }
        _ui.update {
            it.copy(
                loading = false,
                hex = it.hex.copy(
                    ready = true, page = p, pageCount = e.pageCount, pageSize = e.pageSize,
                    length = e.length, bytes = bytes, pendingInPage = pend,
                    pendingTotal = e.pendingCount, selected = selected,
                ),
            )
        }
    }

    private fun refreshPage() {
        val h = _ui.value.hex
        viewModelScope.launch { showPage(h.page, h.selected) }
    }

    fun hexPrev() {
        val h = _ui.value.hex
        if (h.page > 0) viewModelScope.launch { showPage(h.page - 1, h.selected) }
    }

    fun hexNext() {
        val h = _ui.value.hex
        if (h.page < h.pageCount - 1) viewModelScope.launch { showPage(h.page + 1, h.selected) }
    }

    fun hexSelect(offset: Long) { _ui.update { it.copy(hex = it.hex.copy(selected = offset)) } }

    fun hexGoto(offsetHex: String) {
        val h = _ui.value.hex
        val off = parseOffset(offsetHex)
        if (off == null || off < 0 || off >= h.length) {
            toast("Offset không hợp lệ (0 – ${"%X".format(maxOf(0L, h.length - 1))}).")
            return
        }
        viewModelScope.launch { showPage((off / h.pageSize).toInt(), off) }
    }

    fun hexPatch(offsetHex: String, bytesHex: String) {
        val e = engine ?: return
        val off = parseOffset(offsetHex)
        if (off == null) {
            toast("Offset không hợp lệ.")
            return
        }
        val pat = HexPattern.parseHex(bytesHex)
        if (pat == null) {
            toast("Chuỗi hex không hợp lệ (vd: 00 00 A0 E3, dùng ?? để giữ nguyên byte).")
            return
        }
        viewModelScope.launch {
            val r = attempt { withContext(Dispatchers.IO) { e.patch(off, pat) } }
            r.onSuccess { n ->
                toast("Đã đặt $n byte (chưa ghi xuống file).")
                showPage((off / e.pageSize).toInt(), off)
            }.onFailure { err -> toast(err.friendly()) }
        }
    }

    fun hexUndo() {
        val e = engine ?: return
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) { e.undoLast() }
            if (!ok) toast("Không còn thao tác để hoàn tác.")
            refreshPage()
        }
    }

    fun hexDiscard() {
        val e = engine ?: return
        viewModelScope.launch {
            withContext(Dispatchers.IO) { e.discard() }
            toast("Đã huỷ mọi thay đổi chưa ghi.")
            refreshPage()
        }
    }

    fun hexCommit() {
        val e = engine ?: return
        val f = _ui.value.file
        val ws = c.workspace.current.value
        if (f == null || ws == null) {
            toast("Chưa mở workspace.")
            return
        }
        viewModelScope.launch {
            val r = attempt {
                c.workspace.prepareBinaryWrite(ws, f) // backup bản gốc trước khi ghi
                withContext(Dispatchers.IO) { e.commit() }
            }
            r.onSuccess { n ->
                refreshModified()
                toast("Đã ghi $n byte vào ${f.name} (có backup bản gốc).")
            }.onFailure { err -> toast("Ghi lỗi: ${err.friendly()}") }
            refreshPage()
        }
    }

    fun hexFind(query: String, ascii: Boolean) {
        val e = engine ?: return
        val pat = if (ascii) HexPattern.ascii(query.trim()) else HexPattern.parseHex(query)
        if (pat == null) {
            toast(if (ascii) "Nhập chuỗi cần tìm." else "Chuỗi hex không hợp lệ (vd: 00 00 A0 E3 ?? FF).")
            return
        }
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            _ui.update { it.copy(hex = it.hex.copy(searching = true, searchProgress = 0f, results = emptyList())) }
            try {
                val res = withContext(Dispatchers.IO) {
                    val scope = this
                    e.findAll(pat, FIND_LIMIT, { scope.isActive }) { p ->
                        _ui.update { s -> s.copy(hex = s.hex.copy(searchProgress = p)) }
                    }
                }
                _ui.update { it.copy(hex = it.hex.copy(results = res)) }
                toast(
                    if (res.isEmpty()) "Không tìm thấy."
                    else "Tìm thấy ${res.size}${if (res.size >= FIND_LIMIT) "+" else ""} vị trí.",
                )
            } finally {
                _ui.update { it.copy(hex = it.hex.copy(searching = false)) }
            }
        }
    }

    fun hexCancelSearch() { searchJob?.cancel() }

    private fun parseOffset(s: String): Long? =
        s.trim().removePrefix("0x").removePrefix("0X").toLongOrNull(16)

    // ═════════════════════════ Ảnh asset ═════════════════════════

    private suspend fun loadImageInfo() {
        val f = _ui.value.file ?: return
        val (w, h) = withContext(Dispatchers.IO) {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(f.path, o)
            o.outWidth to o.outHeight
        }
        _ui.update { it.copy(loading = false, image = it.image.copy(width = w, height = h)) }
    }

    fun setKeepSize(v: Boolean) { _ui.update { it.copy(image = it.image.copy(keepSize = v)) } }

    fun replaceImageFromUri(uri: Uri) {
        viewModelScope.launch {
            val bytes = attempt {
                withContext(Dispatchers.IO) {
                    c.context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: throw IOException("Không mở được ảnh đã chọn")
                }
            }
            bytes.onSuccess { replaceImageBytes(it) }.onFailure { e -> toast(e.friendly()) }
        }
    }

    fun replaceImageWithGenerated() {
        val g = c.lastGenerated.value
        if (g == null) {
            toast("Chưa có ảnh Gemini nào. Tạo ảnh ở tab Studio trước.")
            return
        }
        viewModelScope.launch { replaceImageBytes(g.bytes) }
    }

    private suspend fun replaceImageBytes(bytes: ByteArray) {
        val s = _ui.value
        val f = s.file
        val ws = c.workspace.current.value
        if (f == null || ws == null) {
            toast("Chưa mở workspace.")
            return
        }
        _ui.update { it.copy(image = it.image.copy(busy = true)) }
        val r = attempt { c.workspace.replaceImage(ws, f, bytes, s.image.keepSize) }
        _ui.update { it.copy(image = it.image.copy(busy = false)) }
        r.onSuccess { _ ->
            _ui.update { it.copy(image = it.image.copy(version = it.image.version + 1)) }
            loadImageInfo()
            refreshModified()
            toast("Đã thay ảnh (có backup). Nhớ đóng gói lại ở tab APK.")
        }.onFailure { e -> toast("Thay ảnh lỗi: ${e.friendly()}") }
    }

    // ═════════════════════════ Helper ═════════════════════════

    private suspend fun refreshModified() {
        val f = _ui.value.file ?: return
        val ws = c.workspace.current.value ?: return
        val m = withContext(Dispatchers.IO) { c.workspace.isModified(ws, f) }
        _ui.update { it.copy(modified = m) }
    }

    private fun closeEngine() {
        engine?.let { runCatching { it.close() } }
        engine = null
    }

    fun toast(msg: String) { _ui.update { it.copy(message = msg) } }
    fun consumeMessage() { _ui.update { it.copy(message = null) } }

    override fun onCleared() {
        closeEngine()
        super.onCleared()
    }

    private companion object {
        const val MAX_TEXT_BYTES = 1L shl 20   // 1 MB: TextField mượt, file lớn hơn dùng Hex
        const val MAX_FILE_CHARS = 8_000       // ≈ 2K token
        const val MAX_SELECTION_CHARS = 12_000 // ≈ 3K token
        const val FIND_LIMIT = 300
    }
}
