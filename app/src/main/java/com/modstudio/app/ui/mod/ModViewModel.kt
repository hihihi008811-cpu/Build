package com.modstudio.app.ui.mod

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.modstudio.app.AppContainer
import com.modstudio.app.data.apk.BuildResult
import com.modstudio.app.data.apk.InstalledState
import com.modstudio.app.data.apk.Workspace
import com.modstudio.app.data.export.OutputExporter
import com.modstudio.app.data.modpack.AppliedMod
import com.modstudio.app.data.modpack.ApplyReport
import com.modstudio.app.data.modpack.ExportResult
import com.modstudio.app.data.modpack.ModPreview
import com.modstudio.app.data.modpack.PackInfo
import com.modstudio.app.data.modpack.PatchCheck
import com.modstudio.app.data.modpack.WorkspaceDiff
import com.modstudio.app.ui.common.attempt
import com.modstudio.app.ui.common.formatSize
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

data class ModUiState(
    val busy: Boolean = false,
    val label: String = "",
    val progress: Float = 0f,
    val recents: List<Workspace> = emptyList(),

    // Bước 2: mod .zip
    val preview: ModPreview? = null,
    val selected: Set<String> = emptySet(),
    val applyPatches: Boolean = true,
    val patchChecks: List<PatchCheck> = emptyList(),
    val report: ApplyReport? = null,
    val diff: WorkspaceDiff? = null,
    val applied: List<AppliedMod> = emptyList(),

    // Xuất mod
    val exported: ExportResult? = null,
    val exportedUri: Uri? = null,

    // Bước 3-4: đóng gói + cài
    val validationErrors: List<String> = emptyList(),
    val lastBuild: BuildResult? = null,
    val savedUri: Uri? = null,
    val installed: InstalledState? = null,
    val installing: Boolean = false,
    val installMessage: String? = null,
    val installOk: Boolean = false,

    val message: String? = null,
)

class ModViewModel(private val c: AppContainer) : ViewModel() {

    val workspace: StateFlow<Workspace?> = c.workspace.current

    private val _ui = MutableStateFlow(ModUiState())
    val ui: StateFlow<ModUiState> = _ui.asStateFlow()

    private var job: Job? = null
    private var pendingZip: Uri? = null

    init {
        viewModelScope.launch { refreshRecents() }
        viewModelScope.launch {
            c.workspace.current.collect { ws ->
                _ui.update {
                    it.copy(
                        preview = null, selected = emptySet(), patchChecks = emptyList(), report = null,
                        diff = null, applied = emptyList(), exported = null, exportedUri = null,
                        validationErrors = emptyList(), lastBuild = null, savedUri = null,
                        installed = null, installing = false, installMessage = null, installOk = false,
                    )
                }
                if (ws != null) {
                    refreshState(ws)
                    val z = pendingZip
                    if (z != null) {
                        pendingZip = null
                        inspectZip(z)
                    }
                }
            }
        }
        viewModelScope.launch {
            c.installer.events.collect { e ->
                _ui.update { it.copy(installing = false, installMessage = e.message, installOk = e.success) }
                if (e.success) workspace.value?.let { ws -> refreshInstalled(ws) }
            }
        }
    }

    // ═════════════════════════ Bước 1: APK gốc ═════════════════════════

    fun importPackage(uri: Uri) {
        if (_ui.value.busy) return
        job = viewModelScope.launch {
            begin("Đang chuẩn bị…")
            try {
                c.workspace.import(uri) { l, p -> _ui.update { it.copy(label = l, progress = p) } }
                refreshRecents()
                toast("Đã giải nén xong. Bước tiếp theo: chọn file mod (.zip).")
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

    /** File được mở từ app khác: .apk/.xapk/.apks -> làm APK gốc, .zip -> xem trước như một mod. */
    fun handleIncoming(uri: Uri) {
        val name = c.modpacks.displayName(uri).lowercase()
        when {
            name.endsWith(".apk") || name.endsWith(".xapk") || name.endsWith(".apks") -> importPackage(uri)
            name.endsWith(".zip") -> {
                if (workspace.value == null) {
                    pendingZip = uri
                    toast("Đã nhận file mod. Hãy chọn APK gốc ở Bước 1, app sẽ tự xem trước mod.")
                } else {
                    inspectZip(uri)
                }
            }
            else -> toast("Mod Studio chưa hỗ trợ loại file này: $name")
        }
    }

    fun cancel() { job?.cancel() }

    suspend fun refreshRecents() {
        val r = c.workspace.recents()
        _ui.update { it.copy(recents = r) }
    }

    fun openRecent(ws: Workspace) = c.workspace.open(ws)

    fun closeWorkspace() {
        c.workspace.close()
        viewModelScope.launch { refreshRecents() }
    }

    // ═════════════════════════ Bước 2: mod .zip ═════════════════════════

    fun inspectZip(uri: Uri) {
        val ws = workspace.value
        if (ws == null) {
            pendingZip = uri
            toast("Hãy chọn APK gốc ở Bước 1 trước.")
            return
        }
        if (_ui.value.busy) return
        job = viewModelScope.launch {
            begin("Đang đọc file mod…")
            try {
                val p = c.modpacks.inspect(uri, ws)
                val checks = if (p.patches.isNotEmpty()) c.patches.verify(ws, p.patches) else emptyList()
                _ui.update {
                    it.copy(
                        preview = p, selected = p.files.map { f -> f.target }.toSet(),
                        patchChecks = checks, report = null,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                toast("Không đọc được mod: ${e.friendly()}")
            } finally {
                _ui.update { it.copy(busy = false) }
            }
        }
    }

    fun toggle(target: String) {
        _ui.update { s -> s.copy(selected = if (target in s.selected) s.selected - target else s.selected + target) }
    }

    fun selectAll(all: Boolean) {
        _ui.update { s -> s.copy(selected = if (all) s.preview?.files?.map { it.target }?.toSet().orEmpty() else emptySet()) }
    }

    fun setApplyPatches(v: Boolean) { _ui.update { it.copy(applyPatches = v) } }

    fun dismissPreview() {
        _ui.value.preview?.pack?.delete()
        _ui.update { it.copy(preview = null, selected = emptySet(), patchChecks = emptyList()) }
    }

    /** Zip thực ra là một gói APK/XAPK -> chuyển sang luồng mở APK. */
    fun openPreviewAsPackage() {
        val p = _ui.value.preview ?: return
        dismissPreview()
        importPackage(p.sourceUri)
    }

    fun applyPreview() {
        val ws = workspace.value ?: return
        val p = _ui.value.preview ?: return
        if (_ui.value.busy) return
        val sel = _ui.value.selected
        val withPatches = _ui.value.applyPatches
        job = viewModelScope.launch {
            begin("Đang áp dụng mod…")
            try {
                val r = c.modpacks.apply(ws, p, sel, withPatches) { prog -> _ui.update { it.copy(progress = prog) } }
                p.pack.delete()
                _ui.update {
                    it.copy(
                        report = r, preview = null, selected = emptySet(), patchChecks = emptyList(),
                        lastBuild = null, savedUri = null, installMessage = null, installOk = false,
                    )
                }
                refreshState(ws)
                toast("Đã áp dụng: ${r.replaced} thay, ${r.added} thêm, ${r.deleted} xoá, ${r.patchesApplied} patch. Giờ hãy đóng gói & ký (Bước 3).")
            } catch (e: CancellationException) {
                toast("Đã huỷ – một số file có thể đã được ghi; dùng \"Hoàn tác tất cả\" nếu cần.")
                throw e
            } catch (e: Throwable) {
                toast("Lỗi áp dụng mod: ${e.friendly()}")
            } finally {
                _ui.update { it.copy(busy = false) }
            }
        }
    }

    // ═════════════════════════ Thay đổi của bạn / xuất / hoàn tác ═════════════════════════

    fun refreshDiff() {
        val ws = workspace.value ?: return
        viewModelScope.launch { refreshState(ws) }
    }

    private suspend fun refreshState(ws: Workspace) {
        val d = c.modpacks.diff(ws)
        val a = withContext(Dispatchers.IO) { c.modpacks.applied(ws) }
        _ui.update { it.copy(diff = d, applied = a) }
    }

    fun exportPack(name: String, author: String, version: String, description: String) {
        val ws = workspace.value ?: return
        if (_ui.value.busy) return
        job = viewModelScope.launch {
            begin("Đang tạo mod .zip…")
            try {
                val r = c.modpacks.export(ws, PackInfo(name, author, version, description)) { l, p ->
                    _ui.update { it.copy(label = l, progress = p) }
                }
                val uri = c.exporter.saveToDownloads(r.file, r.file.name, "application/zip", "${OutputExporter.ROOT}/Mods")
                _ui.update { it.copy(exported = r, exportedUri = uri) }
                toast("Đã lưu mod: Download/${OutputExporter.ROOT}/Mods/${r.file.name}")
            } catch (e: CancellationException) {
                toast("Đã huỷ.")
                throw e
            } catch (e: Throwable) {
                toast("Không xuất được mod: ${e.friendly()}")
            } finally {
                _ui.update { it.copy(busy = false) }
            }
        }
    }

    fun shareExported() {
        val u = _ui.value.exportedUri ?: return
        attempt { c.exporter.share(u, "application/zip") }.onFailure { e -> toast("Không chia sẻ được: ${e.friendly()}") }
    }

    fun revertAll() {
        val ws = workspace.value ?: return
        if (_ui.value.busy) return
        job = viewModelScope.launch {
            begin("Đang hoàn tác…")
            try {
                val n = c.modpacks.revertAll(ws)
                _ui.update { it.copy(report = null, lastBuild = null, savedUri = null, exported = null, exportedUri = null) }
                refreshState(ws)
                toast("Đã hoàn tác $n mục về bản gốc.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                toast("Lỗi hoàn tác: ${e.friendly()}")
            } finally {
                _ui.update { it.copy(busy = false) }
            }
        }
    }

    // ═════════════════════════ Bước 3: đóng gói + ký ═════════════════════════

    fun buildAndSign(force: Boolean = false) {
        val ws = workspace.value ?: return
        if (_ui.value.busy) return
        job = viewModelScope.launch {
            begin("Kiểm tra cú pháp…")
            _ui.update { it.copy(lastBuild = null, savedUri = null, installMessage = null, installOk = false) }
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
                val r = c.workspace.buildSigned(ws) { l, p -> _ui.update { it.copy(label = l, progress = p) } }
                _ui.update { it.copy(lastBuild = r) }
                refreshInstalled(ws)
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

    private suspend fun refreshInstalled(ws: Workspace) {
        val st = attempt { c.installer.stateOf(ws.meta.packageName) }.getOrNull()
        _ui.update { it.copy(installed = st) }
    }

    private suspend fun ensureSaved(): Uri? {
        val r = _ui.value.lastBuild ?: return null
        _ui.value.savedUri?.let { return it }
        val uri = attempt { c.exporter.saveToDownloads(r.file, r.name, r.mime) }
            .onFailure { e -> toast("Không lưu được: ${e.friendly()}") }
            .getOrNull()
        if (uri != null) _ui.update { it.copy(savedUri = uri) }
        return uri
    }

    fun saveBuild() {
        val r = _ui.value.lastBuild ?: return
        viewModelScope.launch {
            if (ensureSaved() != null) toast("Đã lưu: Download/${OutputExporter.ROOT}/${r.name}")
        }
    }

    fun shareBuild() {
        val r = _ui.value.lastBuild ?: return
        viewModelScope.launch {
            val uri = ensureSaved() ?: return@launch
            attempt { c.exporter.share(uri, r.mime) }.onFailure { e -> toast("Không chia sẻ được: ${e.friendly()}") }
        }
    }

    // ═════════════════════════ Bước 4: cài đặt ═════════════════════════

    fun install() {
        val r = _ui.value.lastBuild ?: return
        if (_ui.value.installing) return
        _ui.update { it.copy(installing = true, installMessage = null, installOk = false) }
        viewModelScope.launch {
            attempt { c.installer.install(r.file, bundle = !r.isApk) }.onFailure { e ->
                _ui.update { it.copy(installing = false) }
                toast("Không mở được trình cài đặt: ${e.friendly()}")
            }
        }
    }

    fun uninstallOriginal() {
        val ws = workspace.value ?: return
        attempt { c.installer.requestUninstall(ws.meta.packageName) }
            .onFailure { e -> toast("Không mở được màn hình gỡ: ${e.friendly()}") }
    }

    fun recheckInstalled() {
        val ws = workspace.value ?: return
        viewModelScope.launch { refreshInstalled(ws) }
    }

    fun launchGame() {
        val ws = workspace.value ?: return
        if (!c.installer.launch(ws.meta.packageName)) toast("Không tìm thấy game để mở.")
    }

    // ═════════════════════════ Helper ═════════════════════════

    private fun begin(label: String) {
        _ui.update { it.copy(busy = true, progress = 0f, label = label) }
    }

    fun toast(msg: String) { _ui.update { it.copy(message = msg) } }
    fun consumeMessage() { _ui.update { it.copy(message = null) } }
}
