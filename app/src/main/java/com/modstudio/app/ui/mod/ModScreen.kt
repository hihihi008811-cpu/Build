@file:OptIn(ExperimentalMaterial3Api::class)

package com.modstudio.app.ui.mod

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.InstallMobile
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.modstudio.app.data.apk.Workspace
import com.modstudio.app.data.modpack.ApplyReport
import com.modstudio.app.data.modpack.ModPreview
import com.modstudio.app.data.modpack.PatchStatus
import com.modstudio.app.data.stickwar.StickWarMods
import com.modstudio.app.ui.common.InfoRow
import com.modstudio.app.ui.common.ProgressCard
import com.modstudio.app.ui.common.SectionCard
import com.modstudio.app.ui.common.formatSize

@Composable
fun ModScreen(
    vm: ModViewModel,
    lab: PatchLabViewModel,
    snackbar: SnackbarHostState,
    onGoApk: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val ui by vm.ui.collectAsState()
    val ws by vm.workspace.collectAsState()
    val labUi by lab.ui.collectAsState()
    var tab by rememberSaveable { mutableIntStateOf(0) }

    LaunchedEffect(ui.message) {
        ui.message?.let {
            snackbar.showSnackbar(it)
            vm.consumeMessage()
        }
    }
    LaunchedEffect(labUi.message) {
        labUi.message?.let {
            snackbar.showSnackbar(it)
            lab.consumeMessage()
        }
    }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("Mod Center") },
            actions = {
                if (ws != null) IconButton(onClick = { vm.closeWorkspace() }) { Icon(Icons.Filled.Close, "Đóng APK") }
            },
        )
        TabRow(selectedTabIndex = tab) {
            Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Mod .zip") })
            Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Mod Stick War") })
        }
        if (tab == 0) ModTab(ui, ws, vm, onGoApk) else StickWarTab(labUi, ws, lab, onOpenSettings)
    }
}

// ═════════════════════════ Tab 1: quy trình từng bước ═════════════════════════

@Composable
private fun ModTab(ui: ModUiState, ws: Workspace?, vm: ModViewModel, onGoApk: () -> Unit) {
    val apkPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importPackage(uri)
    }
    val zipPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.inspectZip(uri)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item { StepsCard(ui, ws) }
        if (ui.busy) item { ProgressCard(ui.label, ui.progress, onCancel = { vm.cancel() }) }

        item { Step1Card(ui, ws, vm, onPick = { apkPicker.launch(arrayOf("*/*")) }, onGoApk = onGoApk) }

        if (ws != null) {
            item { Step2Card(ui, vm, onPick = { zipPicker.launch(arrayOf("*/*")) }) }
            val p = ui.preview
            if (p != null) item { PreviewCard(p, ui, vm) }
            val r = ui.report
            if (r != null) item { ReportCard(r) }
            item { ChangesCard(ui, vm) }
            item { BuildCard(ui, ws, vm) }
        }
    }
}

@Composable
private fun StepsCard(ui: ModUiState, ws: Workspace?) {
    val changed = (ui.diff?.total ?: 0) > 0 || ui.applied.isNotEmpty()
    SectionCard("Quy trình 4 bước") {
        StepLine(ws != null, "1. Mở APK gốc (đã trích từ CH Play)")
        StepLine(changed, "2. Áp dụng mod .zip hoặc tự chỉnh sửa")
        StepLine(ui.lastBuild != null, "3. Đóng gói + ký")
        StepLine(ui.installOk, "4. Cài đặt & chơi thử")
    }
}

@Composable
private fun StepLine(done: Boolean, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            if (done) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked,
            null,
            tint = if (done) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun Step1Card(ui: ModUiState, ws: Workspace?, vm: ModViewModel, onPick: () -> Unit, onGoApk: () -> Unit) {
    SectionCard("Bước 1 • APK gốc") {
        if (ws == null) {
            Text(
                "Dùng file APK/XAPK bạn đã trích từ bản CH Play (bằng app extractor). Mod Studio sẽ giải nén và giữ bản backup mọi file bạn sửa.",
                style = MaterialTheme.typography.bodySmall,
            )
            Button(onClick = onPick, enabled = !ui.busy, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Filled.UploadFile, null)
                Spacer(Modifier.width(8.dp))
                Text("Chọn file .apk / .xapk / .apks")
            }
            if (ui.recents.isNotEmpty()) {
                Text("Hoặc tiếp tục bản đã giải nén:", style = MaterialTheme.typography.labelLarge)
                ui.recents.take(5).forEach { r ->
                    val m = r.meta
                    Row(
                        Modifier.fillMaxWidth().clickable { vm.openRecent(r) }.padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Filled.Extension, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(m.appName.ifBlank { m.sourceName }, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${m.packageName} • v${m.versionName}", style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        } else {
            val m = ws.meta
            InfoRow("Ứng dụng", m.appName.ifBlank { "?" })
            InfoRow("Package", m.packageName)
            InfoRow("Phiên bản", "${m.versionName} (${m.versionCode})")
            InfoRow("Loại gói", m.kind.name)
            InfoRow("ABI", m.abis.joinToString().ifBlank { "không có lib native" })
            TextButton(onClick = onGoApk) { Text("Duyệt/sửa file thủ công ở tab APK") }
        }
    }
}

@Composable
private fun Step2Card(ui: ModUiState, vm: ModViewModel, onPick: () -> Unit) {
    SectionCard("Bước 2 • Áp dụng mod (.zip)") {
        Text(
            "Chọn file mod dạng .zip. Zip có modpack.json được áp dụng chính xác; zip thô của người khác sẽ được tự dò thư mục đích. " +
                "Bạn xem trước và chọn từng file trước khi ghi – mọi file bị thay đều có backup để hoàn tác.",
            style = MaterialTheme.typography.bodySmall,
        )
        Button(onClick = onPick, enabled = !ui.busy, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Filled.Extension, null)
            Spacer(Modifier.width(8.dp))
            Text("Chọn file mod (.zip)")
        }
        if (ui.applied.isNotEmpty()) {
            Text("Mod đã áp dụng:", style = MaterialTheme.typography.labelLarge)
            ui.applied.forEach { a ->
                Text(
                    "• ${a.name}${if (a.version.isNotBlank()) " v${a.version}" else ""} – ${a.files} file, ${a.patches} patch",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        Text(
            "Mẹo: mở file .zip từ trình quản lý file → \"Mở bằng Mod Studio\" để vào thẳng bước xem trước.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun PreviewCard(p: ModPreview, ui: ModUiState, vm: ModViewModel) {
    val m = p.manifest
    SectionCard("Xem trước: ${m?.name?.ifBlank { null } ?: p.displayName}") {
        if (m != null) {
            val sub = listOf(
                if (m.version.isNotBlank()) "v${m.version}" else "",
                if (m.author.isNotBlank()) "bởi ${m.author}" else "",
            ).filter { it.isNotBlank() }.joinToString(" • ")
            if (sub.isNotBlank()) Text(sub, style = MaterialTheme.typography.bodySmall)
            if (m.description.isNotBlank()) Text(m.description, style = MaterialTheme.typography.bodyMedium)
        } else {
            Text("Zip thô (không có modpack.json) – đường dẫn đích được tự dò.", style = MaterialTheme.typography.bodySmall)
        }

        p.warnings.forEach { w ->
            Row(verticalAlignment = Alignment.Top) {
                Icon(Icons.Filled.Warning, null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(w, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        }
        if (p.looksLikePackage) {
            Button(onClick = { vm.openPreviewAsPackage() }, modifier = Modifier.fillMaxWidth()) { Text("Mở như gói APK") }
        }

        if (p.files.isNotEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Tệp (${ui.selected.size}/${p.files.size})", style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                TextButton(onClick = { vm.selectAll(true) }) { Text("Chọn hết") }
                TextButton(onClick = { vm.selectAll(false) }) { Text("Bỏ chọn") }
            }
            p.files.take(MAX_ROWS).forEach { f ->
                Row(Modifier.fillMaxWidth().clickable { vm.toggle(f.target) }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = f.target in ui.selected, onCheckedChange = { vm.toggle(f.target) })
                    Column(Modifier.weight(1f)) {
                        Text(f.target, fontFamily = FontFamily.Monospace, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(
                            f.kind.label + if (f.size > 0) " • ${formatSize(f.size)}" else "",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            if (p.files.size > MAX_ROWS) {
                Text("… và ${p.files.size - MAX_ROWS} tệp khác (nút Chọn hết / Bỏ chọn áp dụng cho cả danh sách).", style = MaterialTheme.typography.bodySmall)
            }
        }

        if (p.patches.isNotEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(checked = ui.applyPatches, onCheckedChange = { vm.setApplyPatches(it) })
                Spacer(Modifier.width(8.dp))
                Text("Áp dụng ${p.patches.size} patch hex (đã kiểm chứng byte)", style = MaterialTheme.typography.bodyMedium)
            }
            ui.patchChecks.forEach { ch ->
                Text(
                    "• ${ch.patch.file} @0x%X → ${ch.status.label}".format(ch.offset) +
                        if (ch.detail.isNotBlank()) "\n  ${ch.detail}" else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = statusColor(ch.status),
                )
            }
        }

        val canApply = ui.selected.isNotEmpty() || (ui.applyPatches && ui.patchChecks.any { it.applicable })
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Button(onClick = { vm.applyPreview() }, enabled = canApply && !ui.busy, modifier = Modifier.weight(1f)) {
                Text("Áp dụng mod")
            }
            OutlinedButton(onClick = { vm.dismissPreview() }, enabled = !ui.busy) { Text("Huỷ") }
        }
    }
}

@Composable
private fun ReportCard(r: ApplyReport) {
    SectionCard("Kết quả áp dụng") {
        Text("Thay: ${r.replaced} • Thêm: ${r.added} • Xoá: ${r.deleted} • Patch OK: ${r.patchesApplied}")
        (r.patchProblems + r.errors).take(10).forEach {
            Text("• $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        if (r.patchProblems.size + r.errors.size > 10) {
            Text("… và ${r.patchProblems.size + r.errors.size - 10} vấn đề khác", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun ChangesCard(ui: ModUiState, vm: ModViewModel) {
    var name by rememberSaveable { mutableStateOf("") }
    var author by rememberSaveable { mutableStateOf("") }
    var version by rememberSaveable { mutableStateOf("1.0") }
    var desc by rememberSaveable { mutableStateOf("") }
    var confirm by remember { mutableStateOf(false) }
    val d = ui.diff

    SectionCard("Thay đổi của bạn & xuất mod .zip") {
        if (d == null) {
            Text("Đang tính…", style = MaterialTheme.typography.bodySmall)
        } else {
            Text("Đã sửa: ${d.modified.size} • Thêm: ${d.added.size} • Xoá: ${d.deleted.size}")
            (d.modified + d.added + d.deleted).take(6).forEach {
                Text("• $it", style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (d.total > 6) Text("… và ${d.total - 6} mục khác", style = MaterialTheme.typography.bodySmall)
        }
        if (d != null && d.total > 0) {
            OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Tên mod") })
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(author, { author = it }, Modifier.weight(1f), singleLine = true, label = { Text("Tác giả") })
                OutlinedTextField(version, { version = it }, Modifier.width(100.dp), singleLine = true, label = { Text("Bản") })
            }
            OutlinedTextField(desc, { desc = it }, Modifier.fillMaxWidth(), minLines = 2, label = { Text("Mô tả tính năng (tuỳ chọn)") })
            Button(
                onClick = { vm.exportPack(name, author, version, desc) },
                enabled = !ui.busy,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Filled.Download, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Xuất mod .zip để chia sẻ")
            }
            Text(
                "Patch hex trên file lớn (.so) được xuất dưới dạng công thức nhỏ thay vì cả file, nên mod nhẹ và dùng được cho bản game gần giống.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        ui.exported?.let { e ->
            Text("Đã lưu: ${e.file.name} (${formatSize(e.file.length())}) • ${e.files} file, ${e.patches} patch")
            OutlinedButton(onClick = { vm.shareExported() }) {
                Icon(Icons.Filled.Share, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Chia sẻ mod")
            }
        }
        if (d != null && d.total > 0) {
            TextButton(onClick = { confirm = true }, enabled = !ui.busy) {
                Icon(Icons.Filled.Restore, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Hoàn tác tất cả về bản gốc")
            }
        }
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Hoàn tác mọi thay đổi?") },
            text = { Text("Mọi file đã sửa sẽ trở về bản gốc và các file thêm mới sẽ bị xoá khỏi workspace.") },
            confirmButton = { TextButton(onClick = { confirm = false; vm.revertAll() }) { Text("Hoàn tác") } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Giữ lại") } },
        )
    }
}

@Composable
private fun BuildCard(ui: ModUiState, ws: Workspace, vm: ModViewModel) {
    SectionCard("Bước 3-4 • Đóng gói, ký & cài đặt") {
        Button(onClick = { vm.buildAndSign() }, enabled = !ui.busy, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Filled.Build, null, Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Đóng gói + Ký")
        }
        if (ui.validationErrors.isNotEmpty()) {
            Text("Lỗi cú pháp trong ${ui.validationErrors.size} file đã sửa:", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
            ui.validationErrors.take(6).forEach {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            TextButton(onClick = { vm.buildAndSign(force = true) }) { Text("Vẫn đóng gói") }
        }

        val b = ui.lastBuild
        if (b != null) {
            Text(b.name, fontWeight = FontWeight.Bold)
            Text(formatSize(b.file.length()), style = MaterialTheme.typography.bodySmall)

            val st = ui.installed
            if (st != null && st.installed && !st.sameSigner) {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            "Máy đang có bản ${st.versionName} cài từ nguồn khác (thường là CH Play). Bản mod được ký bằng khoá khác nên Android không cho cài đè.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                        )
                        Text(
                            "Gỡ bản gốc trước (tiến trình chưa đồng bộ lên đám mây có thể mất), rồi quay lại bấm Cài đặt.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { vm.uninstallOriginal() }) {
                                Icon(Icons.Filled.Delete, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Gỡ bản gốc")
                            }
                            OutlinedButton(onClick = { vm.recheckInstalled() }) { Text("Kiểm tra lại") }
                        }
                    }
                }
            } else if (st != null && st.installed && st.sameSigner) {
                Text("Đang có bản mod cùng khoá ký – cài đè sẽ giữ nguyên dữ liệu game.", style = MaterialTheme.typography.bodySmall)
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                FilledTonalButton(onClick = { vm.install() }, enabled = !ui.installing, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Filled.InstallMobile, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Cài đặt")
                }
                OutlinedButton(onClick = { vm.saveBuild() }, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Filled.Download, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Lưu")
                }
                OutlinedButton(onClick = { vm.shareBuild() }) { Icon(Icons.Filled.Share, "Chia sẻ") }
            }
            if (ui.installing) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("Đang chờ trình cài đặt của Android…", style = MaterialTheme.typography.bodySmall)
                }
            }
            ui.installMessage?.let {
                Text(it, color = if (ui.installOk) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                if (ui.installOk) {
                    TextButton(onClick = { vm.launchGame() }) {
                        Icon(Icons.Filled.PlayArrow, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Mở game")
                    }
                }
            }
            if (!b.isApk) {
                Text(
                    "Gói ${ws.meta.kind.name}: toàn bộ split đã được ký lại cùng một khoá. File OBB (nếu có) cần tự chép vào Android/obb.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun statusColor(s: PatchStatus): Color = when (s) {
    PatchStatus.READY, PatchStatus.RELOCATED -> MaterialTheme.colorScheme.primary
    PatchStatus.APPLIED, PatchStatus.ALREADY_APPLIED -> MaterialTheme.colorScheme.tertiary
    else -> MaterialTheme.colorScheme.error
}

// ═════════════════════════ Tab 2: Mod Stick War (app tự dò, Gemini đề xuất, byte khớp mới ghi) ═════════════════════════

@Composable
private fun StickWarTab(s: LabUiState, ws: Workspace?, lab: PatchLabViewModel, onOpenSettings: () -> Unit) {
    var custom by rememberSaveable { mutableStateOf("") }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (ws == null) {
            Text("Hãy mở APK gốc ở tab \"Mod .zip\" (Bước 1) trước.", color = MaterialTheme.colorScheme.error)
            return@Column
        }
        val working = s.scanning || s.busy

        SectionCard("Game đang mở") {
            InfoRow("Game", ws.meta.appName.ifBlank { ws.meta.packageName })
            InfoRow("Kiểu build", s.backend.label)
            if (s.isStickWar) {
                Text("Đã nhận ra Stick War: Legacy.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            } else {
                Text(
                    "Chưa nhận ra đây là Stick War: Legacy. Danh sách bên dưới viết cho game này, nhưng bạn vẫn có thể thử.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Text(
                "Bạn chỉ cần chọn tính năng. App tự dò file và vị trí liên quan, Gemini đề xuất, và chỉ ghi khi dữ liệu thật khớp 100% " +
                    "(sai là bị chặn). Có hiệu lực trong game hay không thì cần cài và chơi thử.",
                style = MaterialTheme.typography.bodySmall,
            )
            if (s.backend == com.modstudio.app.data.stickwar.UnityBackend.IL2CPP) {
                Text(
                    "Game build IL2CPP: nếu số liệu nằm trong mã máy (libil2cpp.so) thay vì file dữ liệu thì có thể báo không tìm thấy.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        if (!lab.hasKey) {
            Text("Chưa có Gemini API key.", color = MaterialTheme.colorScheme.error)
            TextButton(onClick = onOpenSettings) { Text("Mở Cài đặt") }
        }

        SectionCard("Chọn tính năng muốn mod") {
            StickWarMods.features.forEachIndexed { i, f ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(f.title, fontWeight = FontWeight.Medium)
                        Text(f.summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    FilledTonalButton(onClick = { lab.runFeature(f) }, enabled = !working && lab.hasKey) { Text("Mod") }
                }
                if (i < StickWarMods.features.lastIndex) HorizontalDivider()
            }
        }

        SectionCard("Yêu cầu khác") {
            OutlinedTextField(
                value = custom,
                onValueChange = { custom = it },
                modifier = Modifier.fillMaxWidth(),
                minLines = 2,
                label = { Text("Bạn muốn mod gì?") },
                placeholder = { Text("Vd: lính Giant đi nhanh hơn") },
            )
            Button(onClick = { lab.runCustom(custom) }, enabled = !working && lab.hasKey, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Filled.AutoAwesome, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Dò & hỏi Gemini (${lab.modelName})", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }

        if (s.scanning) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                Text("Đang dò file liên quan trong APK…", style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = { lab.cancel() }) { Text("Huỷ") }
            }
        }
        if (s.busy) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                Text("Gemini đang phân tích…", style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = { lab.cancel() }) { Text("Huỷ") }
            }
        }
        s.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }

        if (s.candidates.isNotEmpty()) {
            val spotCount = s.candidates.getOrNull(s.candidateIndex)?.spots?.size ?: 0
            SectionCard(s.feature?.title ?: "Yêu cầu của bạn") {
                Text("Đang thử: ${s.rel}", fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                Text(
                    "File ${s.candidateIndex + 1}/${s.candidates.size} • vị trí ${(s.spotIndex + 1).coerceAtMost(spotCount.coerceAtLeast(1))}/${spotCount.coerceAtLeast(1)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (s.summary.isNotBlank()) Text(s.summary)
                if (s.notes.isNotBlank()) Text(s.notes, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

                s.hexChecks.forEach { ch ->
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(ch.status.label, fontWeight = FontWeight.Bold, color = statusColor(ch.status))
                            Text(ch.patch.description.ifBlank { "Thay đổi dữ liệu trong file" }, style = MaterialTheme.typography.bodySmall)
                            if (ch.detail.isNotBlank()) {
                                Text(ch.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
                s.textRows.forEach { row ->
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            val ok = row.state == com.modstudio.app.data.modpack.EditState.OK
                            Text(
                                row.state?.label ?: "",
                                fontWeight = FontWeight.Bold,
                                color = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                            )
                            Text("Tìm:  ${row.edit.find.take(160)}", fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                            Text("Thay: ${row.edit.replace.take(160)}", fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                            if (row.edit.description.isNotBlank()) Text(row.edit.description, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }

                val n = if (s.mode == LabMode.HEX) {
                    s.hexChecks.count { it.applicable }
                } else {
                    s.textRows.count { it.state == com.modstudio.app.data.modpack.EditState.OK }
                }
                Button(onClick = { lab.apply() }, enabled = n > 0 && !working, modifier = Modifier.fillMaxWidth()) {
                    Text("Áp dụng $n thay đổi hợp lệ (có backup)")
                }
                if (lab.hasNextSpot(s)) {
                    OutlinedButton(onClick = { lab.tryNextSpot() }, enabled = !working, modifier = Modifier.fillMaxWidth()) {
                        Text("Thử vị trí / file khác")
                    }
                }
                Text(
                    "Sau khi áp dụng: quay lại tab \"Mod .zip\" → Đóng gói + Ký → Cài đặt để chơi thử.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private const val MAX_ROWS = 60
