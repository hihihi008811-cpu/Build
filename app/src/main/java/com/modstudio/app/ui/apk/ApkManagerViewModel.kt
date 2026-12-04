package com.modstudio.app.ui.apk

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.modstudio.app.AppContainer
import com.modstudio.app.data.apk.BuildResult
import com.modstudio.app.data.apk.FileNode
import com.modstudio.app.data.apk.IMAGE_EXTS
import com.modstudio.app.data.apk.Workspace
import com.modstudio.app.data.export.OutputExporter
import com.modstudio.app.data.preset.GamePreset
import com.modstudio.app.data.preset.HexSnippet
import com.modstudio.app.ui.common.attempt
import com.modstudio.app.ui.common.formatSize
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

data class ApkUiState(
    val busy: Boolean = false,
    val progressLabel: String = "",
    val progress: Float = 0f,
    val recents: List<Workspace> = emptyList(),
    val dir: File? = null,
    val nodes: List<FileNode> = emptyList(),
    /** Đường dẫn tuyệt đối của các file đã bị sửa (có bản backup). */
    val modified: Set<String> = emptySet(),
    val query: String = "",
    val imagesOnly: Boolean = false,
    val searching: Boolean = false,
    val searchResults: List<FileNode>? = null,
    val validationErrors: List<String> = emptyList(),
    val lastBuild: BuildResult? = null,
    val lastSavedUri: Uri? = null,
    val message: String? = null,
)

enum class ExportAction { SAVE, SHARE, INSTALL }

class ApkManagerViewModel(private val c: AppContainer) : ViewModel() {

    val workspace: StateFlow<Workspace?> = c.workspace.current
    val preset: StateFlow<GamePreset> = c.presets.preset

    private val _ui = MutableStateFlow(ApkUiState())
    val ui: StateFlow<ApkUiState> = _ui.asStateFlow()

    private var job: Job? = null
    private var searchJob: Job? = null

    init {
        viewModelScope.launch { refreshRecents() }
        viewModelScope.launch {
            c.workspace.current.collect { ws ->
                _ui.update {
                    it.copy(
                        dir = null, nodes = emptyList(), query = "", searchResults = null,
                        lastBuild = null, lastSavedUri = null, validationErrors = emptyList(),
                    )
                }
                if (ws != null) loadDir(ws.src)
            }
        }
    }

    // ───────────── Import ─────────────

    fun importPackage(uri: Uri) {
        if (_ui.value.busy) return
        job = viewModelScope.launch {
            begin("Đang chuẩn bị…")
            try {
                c.workspace.import(uri) { label, p -> _ui.update { it.copy(progressLabel = label, progress = p) } }
                refreshRecents()
                toast("Đã giải nén xong.")
            } catch (e: CancellationException) {
                toast("Đã huỷ.")
                throw e
            } catch (e: Throwable) {
                toast("Lỗi giải nén: ${e.friendly()}")
            } finally {
                _ui.update { it.copy(busy = false) }
            }
        }
    }

    fun cancel() { job?.cancel() }

    // ───────────── Workspace đã lưu ─────────────

    suspend fun refreshRecents() {
        val r = c.workspace.recents()
        _ui.update { it.copy(recents = r) }
    }

    fun openRecent(ws: Workspace) = c.workspace.open(ws)

    fun deleteRecent(ws: Workspace) {
        viewModelScope.launch {
            c.workspace.delete(ws)
            refreshRecents()
        }
    }

    fun closeWorkspace() {
        c.workspace.close()
        viewModelScope.launch { refreshRecents() }
    }

    // ───────────── Duyệt cây / tìm kiếm ─────────────

    private suspend fun loadDir(dir: File) {
        val ws = workspace.value ?: return
        val nodes = c.workspace.list(dir)
        val mod = modifiedOf(ws, nodes)
        _ui.update { it.copy(dir = dir, nodes = nodes, modified = mod) }
    }

    private suspend fun modifiedOf(ws: Workspace, nodes: List<FileNode>): Set<String> =
        withContext(Dispatchers.IO) {
            nodes.filter { !it.isDir && c.workspace.isModified(ws, it.file) }.map { it.file.path }.toSet()
        }

    fun openDir(dir: File) { viewModelScope.launch { loadDir(dir) } }

    fun up() {
        val ws = workspace.value ?: return
        val d = _ui.value.dir ?: return
        if (d.path != ws.src.path) d.parentFile?.let { openDir(it) }
    }

    fun refresh() {
        _ui.value.dir?.let { openDir(it) }
        runSearch()
    }

    fun setQuery(q: String) {
        _ui.update { it.copy(query = q) }
        runSearch()
    }

    fun setImagesOnly(v: Boolean) {
        _ui.update { it.copy(imagesOnly = v) }
        runSearch()
    }

    private fun runSearch() {
        searchJob?.cancel()
        val ws = workspace.value ?: return
        val s = _ui.value
        if (s.query.isBlank() && !s.imagesOnly) {
            _ui.update { it.copy(searchResults = null, searching = false) }
            return
        }
        searchJob = viewModelScope.launch {
            delay(300) // debounce khi đang gõ
            _ui.update { it.copy(searching = true) }
            val res = c.workspace.search(ws.src, s.query, if (s.imagesOnly) IMAGE_EXTS else null)
            val mod = modifiedOf(ws, res)
            _ui.update { it.copy(searchResults = res, searching = false, modified = it.modified + mod) }
        }
    }

    // ───────────── Thao tác trên file ─────────────

    fun restoreFile(f: File) {
        val ws = workspace.value ?: return
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) { c.workspace.restore(ws, f) }
            toast(if (ok) "Đã khôi phục bản gốc: ${f.name}" else "File này chưa bị sửa.")
            refresh()
        }
    }

    fun addBookmark(f: File) {
        val ws = workspace.value ?: return
        c.presets.addBookmark(f.name, ws.rel(f))
        toast("Đã thêm bookmark: ${f.name}")
    }

    fun openBookmark(path: String, onOpen: (File) -> Unit) {
        val ws = workspace.value
        val f = ws?.let { File(it.src, path) }
        if (f != null && f.isFile) onOpen(f) else toast("File không có trong workspace đang mở.")
    }

    // ───────────── Đóng gói + ký + xuất ─────────────

    fun buildAndSign(force: Boolean = false) {
        val ws = workspace.value ?: return
        if (_ui.value.busy) return
        job = viewModelScope.launch {
            begin("Kiểm tra cú pháp…")
            _ui.update { it.copy(lastBuild = null, lastSavedUri = null) }
            try {
                if (force) {
                    _ui.update { it.copy(validationErrors = emptyList()) }
                } else {
                    val errs = c.workspace.validateAll(ws)
                    _ui.update { it.copy(validationErrors = errs) }
                    if (errs.isNotEmpty()) {
                        toast("Có ${errs.size} file JSON/XML lỗi cú pháp. Sửa lại hoặc chọn \"Vẫn đóng gói\".")
                        return@launch
                    }
                }
                val r = c.workspace.buildSigned(ws) { l, p -> _ui.update { it.copy(progressLabel = l, progress = p) } }
                _ui.update { it.copy(lastBuild = r) }
                toast("Đã đóng gói & ký: ${r.name} (${formatSize(r.file.length())})")
            } catch (e: CancellationException) {
                toast("Đã huỷ.")
                throw e
            } catch (e: Throwable) {
                toast("Lỗi đóng gói/ký: ${e.friendly()}")
            } finally {
                _ui.update { it.copy(busy = false) }
            }
        }
    }

    /** Lưu vào Download/ModStudio_Output (một lần cho mỗi bản build), rồi lưu / chia sẻ / cài đặt. */
    fun export(action: ExportAction) {
        val r = _ui.value.lastBuild ?: return
        viewModelScope.launch {
            val uri = _ui.value.lastSavedUri
                ?: attempt { c.exporter.saveToDownloads(r.file, r.name, r.mime) }
                    .onFailure { e -> toast("Không lưu được: ${e.friendly()}") }
                    .getOrNull()
                ?: return@launch
            _ui.update { it.copy(lastSavedUri = uri) }
            when (action) {
                ExportAction.SAVE -> toast("Đã lưu: Download/${OutputExporter.ROOT}/${r.name}")
                ExportAction.SHARE -> attempt { c.exporter.share(uri, r.mime) }
                    .onFailure { e -> toast("Không chia sẻ được: ${e.friendly()}") }
                ExportAction.INSTALL -> attempt { c.exporter.install(uri) }
                    .onFailure { e -> toast("Không mở được trình cài đặt: ${e.friendly()}") }
            }
        }
    }

    // ───────────── Preset (bọc PresetStore) ─────────────

    fun setGame(v: String) = c.presets.setGame(v)
    fun setNotes(v: String) = c.presets.setNotes(v)
    fun addSnippet(s: HexSnippet) = c.presets.addSnippet(s)
    fun removeSnippet(i: Int) = c.presets.removeSnippet(i)
    fun removeBookmark(path: String) = c.presets.removeBookmark(path)

    // ───────────── Helper ─────────────

    private fun begin(label: String) {
        _ui.update { it.copy(busy = true, progress = 0f, progressLabel = label) }
    }

    fun toast(msg: String) { _ui.update { it.copy(message = msg) } }
    fun consumeMessage() { _ui.update { it.copy(message = null) } }
}
