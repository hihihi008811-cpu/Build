package com.modstudio.app.ui.mod

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.modstudio.app.AppContainer
import com.modstudio.app.data.apk.FileNode
import com.modstudio.app.data.apk.IMAGE_EXTS
import com.modstudio.app.data.apk.SyntaxValidator
import com.modstudio.app.data.apk.Workspace
import com.modstudio.app.data.hex.HexPattern
import com.modstudio.app.data.hex.hexDump
import com.modstudio.app.data.modpack.EditState
import com.modstudio.app.data.modpack.HexPatch
import com.modstudio.app.data.modpack.PatchCheck
import com.modstudio.app.data.modpack.PatchEngine
import com.modstudio.app.data.modpack.PatchStatus
import com.modstudio.app.data.modpack.TextEdit
import com.modstudio.app.data.modpack.TextEdits
import com.modstudio.app.data.stickwar.Candidate
import com.modstudio.app.data.stickwar.StickWarFeature
import com.modstudio.app.data.stickwar.StickWarMods
import com.modstudio.app.data.stickwar.UnityBackend
import com.modstudio.app.ui.common.friendly
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

enum class LabMode(val label: String) { HEX("Hex (.so / nhị phân)"), TEXT("Văn bản (JSON/XML)") }

val ARCHS = listOf("ARM64", "ARM32", "Thumb", "Chưa rõ")

data class EditRow(val edit: TextEdit, val state: EditState?)

data class LabUiState(
    val mode: LabMode = LabMode.HEX,
    val query: String = "",
    val results: List<FileNode> = emptyList(),
    val file: File? = null,
    val rel: String = "",
    val offset: String = "0x0",
    val window: String = "256",
    val arch: String = "ARM64",
    val request: String = "",
    val busy: Boolean = false,
    val summary: String = "",
    val notes: String = "",
    val error: String? = null,
    val hexChecks: List<PatchCheck> = emptyList(),
    val textRows: List<EditRow> = emptyList(),
    val message: String? = null,

    // ── Mod Stick War (tự dò file/vị trí, người dùng không cần nhập hex) ──
    val isStickWar: Boolean = false,
    val backend: UnityBackend = UnityBackend.UNKNOWN,
    val scanning: Boolean = false,
    val feature: StickWarFeature? = null,
    val candidates: List<Candidate> = emptyList(),
    val candidateIndex: Int = 0,
    val spotIndex: Int = 0,
)

class PatchLabViewModel(private val c: AppContainer) : ViewModel() {

    val workspace: StateFlow<Workspace?> = c.workspace.current

    private val _ui = MutableStateFlow(LabUiState())
    val ui: StateFlow<LabUiState> = _ui.asStateFlow()

    private var job: Job? = null
    private var searchJob: Job? = null

    init {
        // Đổi/đóng workspace -> bỏ file và kết quả cũ.
        viewModelScope.launch {
            c.workspace.current.collect { ws ->
                val sw = if (ws == null) false else withContext(Dispatchers.IO) { StickWarMods.isStickWar(ws) }
                val be = if (ws == null) UnityBackend.UNKNOWN else withContext(Dispatchers.IO) { StickWarMods.detectBackend(ws) }
                _ui.update { s ->
                    s.copy(
                        file = null, rel = "", results = emptyList(), query = "", hexChecks = emptyList(),
                        textRows = emptyList(), summary = "", notes = "", error = null,
                        isStickWar = sw, backend = be, scanning = false, feature = null,
                        candidates = emptyList(), candidateIndex = 0, spotIndex = 0,
                    )
                }
            }
        }
    }

    val hasKey: Boolean get() = c.keys.hasKey
    val modelName: String get() = c.keys.textModel

    // ═════════════════════════ Chọn file ═════════════════════════

    fun setMode(m: LabMode) {
        _ui.update { it.copy(mode = m, hexChecks = emptyList(), textRows = emptyList(), summary = "", notes = "", error = null) }
    }

    fun setQuery(q: String) {
        _ui.update { it.copy(query = q) }
        searchJob?.cancel()
        val ws = workspace.value
        if (ws == null || q.isBlank()) {
            _ui.update { it.copy(results = emptyList()) }
            return
        }
        searchJob = viewModelScope.launch {
            delay(300)
            val res = c.workspace.search(ws.src, q, null, limit = 60).filter { it.file.extension.lowercase() !in IMAGE_EXTS }
            _ui.update { it.copy(results = res.take(8)) }
        }
    }

    fun selectFile(n: FileNode) {
        val ws = workspace.value ?: return
        _ui.update {
            it.copy(
                file = n.file, rel = ws.rel(n.file), results = emptyList(), query = "",
                hexChecks = emptyList(), textRows = emptyList(), summary = "", notes = "", error = null,
            )
        }
    }

    fun setOffset(v: String) { _ui.update { it.copy(offset = v) } }
    fun setWindow(v: String) { _ui.update { it.copy(window = v.filter { ch -> ch.isDigit() }.take(4)) } }
    fun setArch(v: String) { _ui.update { it.copy(arch = v) } }
    fun setRequest(v: String) { _ui.update { it.copy(request = v) } }

    // ═════════════════════════ Mod Stick War: chọn tính năng -> app tự dò -> Gemini đề xuất ═════════════════════════

    fun runFeature(f: StickWarFeature) = startScan(f, f.request, f.keywords)

    fun runCustom(text: String) {
        if (text.isBlank()) { toast("Hãy mô tả bạn muốn mod điều gì."); return }
        startScan(null, text.trim(), StickWarMods.genericKeywords)
    }

    private fun startScan(f: StickWarFeature?, request: String, keywords: List<String>) {
        val ws = workspace.value
        val s = _ui.value
        when {
            s.busy || s.scanning -> return
            ws == null -> { toast("Hãy mở APK ở tab Mod .zip (Bước 1) trước."); return }
            !c.keys.hasKey -> { toast("Chưa nhập Gemini API key (tab Cài đặt)."); return }
        }
        val workspaceNow = ws ?: return
        job = viewModelScope.launch {
            _ui.update {
                it.copy(
                    scanning = true, feature = f, request = request, error = null,
                    hexChecks = emptyList(), textRows = emptyList(), summary = "", notes = "",
                    candidates = emptyList(), candidateIndex = 0, spotIndex = 0, file = null, rel = "",
                )
            }
            var found: List<Candidate> = emptyList()
            try {
                found = StickWarMods.findCandidates(workspaceNow, keywords)
                if (found.isEmpty()) {
                    _ui.update {
                        it.copy(error = "Không thấy file nào trong APK chứa dữ liệu liên quan đến yêu cầu này. " +
                            "Có thể game lưu dữ liệu ở dạng nén/mã hoá hoặc trong mã (libil2cpp.so) nên không dò được bằng cách này.")
                    }
                } else {
                    _ui.update { it.copy(candidates = found) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _ui.update { it.copy(error = e.friendly()) }
            } finally {
                _ui.update { it.copy(scanning = false) }
            }
            if (found.isNotEmpty()) useSpot(0, 0)
        }
    }

    /** Chọn file thứ [ci], vị trí thứ [si] trong file đó, rồi hỏi Gemini. */
    private fun useSpot(ci: Int, si: Int) {
        val cand = _ui.value.candidates.getOrNull(ci) ?: return
        val spot = cand.spots.getOrNull(si)
        val start = if (spot == null) 0L else ((spot - 160).coerceAtLeast(0L) / 16) * 16
        _ui.update {
            it.copy(
                mode = if (cand.text) LabMode.TEXT else LabMode.HEX,
                file = cand.file, rel = cand.rel, candidateIndex = ci, spotIndex = si,
                offset = "0x%X".format(start), window = "512", arch = StickWarMods.DATA_ARCH,
                hexChecks = emptyList(), textRows = emptyList(), summary = "", notes = "", error = null,
            )
        }
        ask()
    }

    /** Có vị trí/file khác để thử không (khi Gemini trả rỗng hoặc patch bị chặn). */
    fun hasNextSpot(s: LabUiState): Boolean {
        val cand = s.candidates.getOrNull(s.candidateIndex) ?: return false
        return nextSpotOf(s, cand) != null || s.candidateIndex + 1 < s.candidates.size
    }

    fun tryNextSpot() {
        val s = _ui.value
        if (s.busy || s.scanning) return
        val cand = s.candidates.getOrNull(s.candidateIndex) ?: return
        val si = nextSpotOf(s, cand)
        if (si != null) useSpot(s.candidateIndex, si)
        else if (s.candidateIndex + 1 < s.candidates.size) useSpot(s.candidateIndex + 1, 0)
    }

    /** File văn bản ngắn đã gửi nguyên cả file nên đổi vị trí vô nghĩa -> chỉ nhảy sang file khác. */
    private fun nextSpotOf(s: LabUiState, cand: Candidate): Int? {
        if (cand.text && cand.size <= TEXT_LIMIT) return null
        val n = s.spotIndex + 1
        return if (n < cand.spots.size) n else null
    }

    // ═════════════════════════ Hỏi Gemini ═════════════════════════

    fun ask() {
        val s = _ui.value
        val ws = workspace.value
        when {
            s.busy -> return
            ws == null -> { toast("Hãy mở APK ở tab Mod (Bước 1) trước."); return }
            s.file == null -> { toast("Chọn file cần vá."); return }
            s.request.isBlank() -> { toast("Hãy mô tả bạn muốn mod điều gì."); return }
            !c.keys.hasKey -> { toast("Chưa nhập Gemini API key (tab Cài đặt)."); return }
        }
        val file = s.file ?: return
        val workspaceNow = ws ?: return
        job = viewModelScope.launch {
            _ui.update { it.copy(busy = true, error = null, hexChecks = emptyList(), textRows = emptyList(), summary = "", notes = "") }
            try {
                if (s.mode == LabMode.HEX) askHex(workspaceNow, file, s) else askText(workspaceNow, file, s)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _ui.update { it.copy(error = e.friendly()) }
            } finally {
                _ui.update { it.copy(busy = false) }
            }
        }
    }

    fun cancel() { job?.cancel() }

    private suspend fun askHex(ws: Workspace, f: File, s: LabUiState) {
        val off = PatchEngine.parseOffset(s.offset) ?: throw IOException("Offset không hợp lệ (ví dụ 0x1A40).")
        val win = (s.window.toIntOrNull() ?: 256).coerceIn(32, 1024)
        val bytes = withContext(Dispatchers.IO) {
            RandomAccessFile(f, "r").use { raf ->
                if (off < 0 || off >= raf.length()) throw IOException("Offset nằm ngoài file (${raf.length()} byte).")
                val n = minOf(win.toLong(), raf.length() - off).toInt()
                val b = ByteArray(n)
                raf.seek(off)
                raf.readFully(b)
                b
            }
        }
        val req = if (s.arch == StickWarMods.DATA_ARCH) s.request + "\n\n" + StickWarMods.DATA_HINT else s.request
        val sug = c.gemini.hexPatches(req, s.rel, s.arch, hexDump(off, bytes))
        val end = off + bytes.size

        var dropped = 0
        val patches = ArrayList<HexPatch>()
        for (g in sug.patches) {
            val o = PatchEngine.parseOffset(g.offset)
            if (o == null) { dropped++; continue }
            val desc = listOf(g.description, if (g.risk.isNotBlank()) "Rủi ro: ${g.risk}" else "")
                .filter { it.isNotBlank() }.joinToString(" • ")
            patches += HexPatch(s.rel, o, g.expected, g.replacement, desc)
        }
        // Kiểm chứng với byte thật; patch nằm ngoài vùng dump đã gửi thì bị chặn (Gemini đang đoán mò).
        val checked = c.patches.verify(ws, patches).map { ch ->
            val len = HexPattern.parseHex(ch.patch.expected)?.size ?: 0
            if (ch.patch.offset < off || ch.patch.offset + len > end) {
                ch.copy(status = PatchStatus.INVALID, detail = "Nằm ngoài vùng hex dump đã gửi cho Gemini – bị chặn.")
            } else ch
        }
        val note = buildString {
            append(sug.notes)
            if (dropped > 0) append("\n($dropped patch bị bỏ vì offset không đọc được.)")
        }.trim()
        _ui.update { it.copy(hexChecks = checked, summary = sug.summary, notes = note) }
    }

    private suspend fun askText(ws: Workspace, f: File, s: LabUiState) {
        if (!c.workspace.isLikelyText(f)) throw IOException("File này không phải văn bản. Hãy dùng chế độ Hex.")
        val text = c.workspace.readText(f)
        val truncated = text.length > TEXT_LIMIT
        // File dài: gửi đoạn quanh vị trí từ khoá đang thử thay vì luôn cắt từ đầu file.
        val view = if (!truncated) text else {
            val spot = s.candidates.getOrNull(s.candidateIndex)?.spots?.getOrNull(s.spotIndex) ?: 0L
            val from = (spot.toInt() - TEXT_LIMIT / 2).coerceIn(0, text.length - 1)
            text.substring(from, minOf(text.length, from + TEXT_LIMIT))
        }
        val sug = c.gemini.textEdits(s.request, s.rel, view, truncated)
        val edits = sug.edits.map { TextEdit(it.find, it.replace, it.description) }
        val (_, checks) = TextEdits.applyAll(text, edits)
        _ui.update {
            it.copy(
                textRows = checks.map { ch -> EditRow(ch.edit, ch.state) },
                summary = sug.summary, notes = sug.notes,
            )
        }
    }

    // ═════════════════════════ Áp dụng ═════════════════════════

    fun apply() {
        val ws = workspace.value ?: return
        val s = _ui.value
        if (s.busy) return
        job = viewModelScope.launch {
            _ui.update { it.copy(busy = true, error = null) }
            try {
                if (s.mode == LabMode.HEX) applyHex(ws, s) else applyText(ws, s)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _ui.update { it.copy(error = e.friendly()) }
            } finally {
                _ui.update { it.copy(busy = false) }
            }
        }
    }

    private suspend fun applyHex(ws: Workspace, s: LabUiState) {
        if (s.hexChecks.none { it.applicable }) {
            toast("Không có patch hợp lệ để áp dụng.")
            return
        }
        val res = c.patches.apply(ws, s.hexChecks)
        _ui.update { it.copy(hexChecks = res) }
        val ok = res.count { it.status == PatchStatus.APPLIED }
        toast("Đã áp dụng $ok thay đổi (file gốc được backup). Quay lại tab Mod .zip → Đóng gói + Ký để cài và chơi thử.")
    }

    private suspend fun applyText(ws: Workspace, s: LabUiState) {
        val f = s.file ?: return
        val text = c.workspace.readText(f)
        val (newText, checks) = TextEdits.applyAll(text, s.textRows.map { it.edit })
        if (checks.none { it.state == EditState.OK }) {
            toast("Không có chỉnh sửa nào khớp để áp dụng.")
            return
        }
        val err = SyntaxValidator.validate(f.name, newText)
        if (err != null) {
            _ui.update { it.copy(error = "Không áp dụng vì kết quả sai cú pháp: $err") }
            return
        }
        c.workspace.writeText(ws, f, newText)
        _ui.update { it.copy(textRows = checks.map { ch -> EditRow(ch.edit, ch.state) }) }
        toast("Đã áp dụng ${checks.count { it.state == EditState.OK }} chỉnh sửa (file gốc được backup). Quay lại tab Mod .zip → Đóng gói + Ký để cài và chơi thử.")
    }

    // ═════════════════════════ Helper ═════════════════════════

    fun toast(msg: String) { _ui.update { it.copy(message = msg) } }
    fun consumeMessage() { _ui.update { it.copy(message = null) } }

    private companion object {
        const val TEXT_LIMIT = 60_000
    }
}
