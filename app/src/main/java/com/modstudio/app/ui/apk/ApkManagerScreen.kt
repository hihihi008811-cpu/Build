@file:OptIn(ExperimentalMaterial3Api::class)

package com.modstudio.app.ui.apk

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.InstallMobile
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.modstudio.app.data.apk.BuildResult
import com.modstudio.app.data.apk.FileNode
import com.modstudio.app.data.apk.IMAGE_EXTS
import com.modstudio.app.data.apk.PackageKind
import com.modstudio.app.data.apk.Workspace
import com.modstudio.app.data.hex.HexPattern
import com.modstudio.app.data.preset.GamePreset
import com.modstudio.app.data.preset.HexSnippet
import com.modstudio.app.ui.common.InfoRow
import com.modstudio.app.ui.common.ProgressCard
import com.modstudio.app.ui.common.SectionCard
import com.modstudio.app.ui.common.copyText
import com.modstudio.app.ui.common.formatSize
import java.io.File

@Composable
fun ApkManagerScreen(
    vm: ApkManagerViewModel,
    snackbar: SnackbarHostState,
    onOpenFile: (File) -> Unit,
) {
    val ui by vm.ui.collectAsState()
    val ws by vm.workspace.collectAsState()
    val preset by vm.preset.collectAsState()
    var tab by rememberSaveable { mutableIntStateOf(0) }

    // SAF: chọn .apk / .xapk / .apks (mime của XAPK không ổn định nên cho phép mọi loại)
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importPackage(uri)
    }

    LaunchedEffect(ui.message) {
        ui.message?.let {
            snackbar.showSnackbar(it)
            vm.consumeMessage()
        }
    }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("APK Manager") },
            actions = {
                if (ws != null && tab == 0) {
                    IconButton(onClick = { vm.closeWorkspace() }) { Icon(Icons.Filled.Close, "Đóng workspace") }
                }
            },
        )
        TabRow(selectedTabIndex = tab) {
            Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Gói APK") })
            Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Preset") })
        }
        if (tab == 0) {
            PackageTab(ui, ws, vm, onPick = { picker.launch(arrayOf("*/*")) }, onOpenFile = onOpenFile)
        } else {
            PresetTab(preset, vm, onOpenFile)
        }
    }
}

// ═════════════════════════ Tab 1: Gói APK ═════════════════════════

@Composable
private fun PackageTab(
    ui: ApkUiState,
    ws: Workspace?,
    vm: ApkManagerViewModel,
    onPick: () -> Unit,
    onOpenFile: (File) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Button(onClick = onPick, enabled = !ui.busy, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Filled.UploadFile, null)
                Spacer(Modifier.width(8.dp))
                Text("Chọn file .apk / .xapk / .apks")
            }
        }
        if (ui.busy) item { ProgressCard(ui.progressLabel, ui.progress, onCancel = { vm.cancel() }) }

        if (ws == null) {
            item { Text("Workspace gần đây", style = MaterialTheme.typography.titleSmall) }
            if (ui.recents.isEmpty()) {
                item {
                    Text(
                        "Chưa có workspace nào. Chọn một gói để giải nén và bắt đầu mod.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(ui.recents, key = { it.root.path }) { r ->
                RecentCard(r, onOpen = { vm.openRecent(r) }, onDelete = { vm.deleteRecent(r) })
            }
        } else {
            item { PackageInfoCard(ws) }
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { vm.buildAndSign() },
                        enabled = !ui.busy,
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Filled.Build, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Đóng gói + Ký")
                    }
                    OutlinedButton(onClick = { vm.refresh() }, enabled = !ui.busy) {
                        Icon(Icons.Filled.Refresh, "Tải lại")
                    }
                }
            }
            if (ui.validationErrors.isNotEmpty()) {
                item { ValidationCard(ui.validationErrors, onForce = { vm.buildAndSign(force = true) }) }
            }
            ui.lastBuild?.let { b ->
                item { ResultCard(b, saved = ui.lastSavedUri != null, vm = vm) }
            }
            item { SearchBox(ui, vm) }
            item { PathBar(ui, ws, vm) }

            val list = ui.searchResults ?: ui.nodes
            if (list.isEmpty() && !ui.searching) {
                item { Text("Không có mục nào.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            items(list, key = { it.file.path }) { node ->
                FileRow(
                    node = node,
                    ws = ws,
                    showPath = ui.searchResults != null,
                    modified = node.file.path in ui.modified,
                    onClick = { if (node.isDir) vm.openDir(node.file) else onOpenFile(node.file) },
                    onEditor = { onOpenFile(node.file) },
                    onBookmark = { vm.addBookmark(node.file) },
                    onRestore = { vm.restoreFile(node.file) },
                )
            }
        }
    }
}

@Composable
private fun RecentCard(ws: Workspace, onOpen: () -> Unit, onDelete: () -> Unit) {
    val m = ws.meta
    Card(Modifier.fillMaxWidth().clickable(onClick = onOpen)) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(m.appName.ifBlank { m.sourceName }, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    "${m.packageName} • v${m.versionName} • ${m.kind}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = onDelete) { Icon(Icons.Filled.Delete, "Xoá workspace") }
        }
    }
}

@Composable
private fun PackageInfoCard(ws: Workspace) {
    val m = ws.meta
    SectionCard("Thông tin gói") {
        InfoRow("Tên ứng dụng", m.appName.ifBlank { "?" })
        InfoRow("Package", m.packageName)
        InfoRow("Phiên bản", "${m.versionName} (${m.versionCode})")
        InfoRow("Loại gói", m.kind.name)
        InfoRow("ABI", m.abis.joinToString().ifBlank { "không có lib native" })
        InfoRow("Dung lượng gốc", formatSize(m.sizeBytes))
        InfoRow("Nguồn", m.sourceName)
    }
}

@Composable
private fun ValidationCard(errors: List<String>, onForce: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                "Lỗi cú pháp trong ${errors.size} file đã sửa",
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            errors.take(10).forEach {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
            }
            if (errors.size > 10) Text("… và ${errors.size - 10} file khác", style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = onForce) { Text("Vẫn đóng gói") }
        }
    }
}

@Composable
private fun ResultCard(b: BuildResult, saved: Boolean, vm: ApkManagerViewModel) {
    SectionCard("Kết quả đóng gói") {
        Text(b.name, fontWeight = FontWeight.Bold)
        Text(
            formatSize(b.file.length()) + if (saved) " • đã lưu vào Download/ModStudio_Output" else "",
            style = MaterialTheme.typography.bodySmall,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { vm.export(ExportAction.SAVE) }, modifier = Modifier.weight(1f)) {
                Icon(Icons.Filled.Download, null, Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("Lưu")
            }
            OutlinedButton(onClick = { vm.export(ExportAction.SHARE) }, modifier = Modifier.weight(1f)) {
                Icon(Icons.Filled.Share, null, Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("Chia sẻ")
            }
            if (b.isApk) {
                FilledTonalButton(onClick = { vm.export(ExportAction.INSTALL) }, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Filled.InstallMobile, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Cài")
                }
            }
        }
        if (!b.isApk) {
            Text(
                "Gói XAPK/APKS: dùng tab Mod → Bước 3-4 để cài trực tiếp (cài đủ các split), hoặc chia sẻ file sang SAI / APKMirror Installer.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SearchBox(ui: ApkUiState, vm: ApkManagerViewModel) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedTextField(
            value = ui.query,
            onValueChange = { vm.setQuery(it) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("Tìm file theo tên") },
            leadingIcon = { Icon(Icons.Filled.Search, null) },
            trailingIcon = {
                if (ui.query.isNotEmpty()) {
                    IconButton(onClick = { vm.setQuery("") }) { Icon(Icons.Filled.Close, "Xoá") }
                }
            },
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = ui.imagesOnly,
                onClick = { vm.setImagesOnly(!ui.imagesOnly) },
                label = { Text("Chỉ ảnh (${IMAGE_EXTS.joinToString("/")})") },
            )
            if (ui.searching) Text("Đang tìm…", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun PathBar(ui: ApkUiState, ws: Workspace, vm: ApkManagerViewModel) {
    val dir = ui.dir
    val atRoot = dir == null || dir.path == ws.src.path
    val label = when {
        ui.searchResults != null -> "Kết quả tìm kiếm (${ui.searchResults.size})"
        dir == null || atRoot -> "/"
        else -> "/" + ws.rel(dir)
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { vm.up() }, enabled = !atRoot && ui.searchResults == null) {
            Icon(Icons.Filled.ArrowUpward, "Lên thư mục cha")
        }
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun FileRow(
    node: FileNode,
    ws: Workspace,
    showPath: Boolean,
    modified: Boolean,
    onClick: () -> Unit,
    onEditor: () -> Unit,
    onBookmark: () -> Unit,
    onRestore: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val ext = node.file.extension.lowercase()
    val icon = when {
        node.isDir -> Icons.Filled.Folder
        ext in IMAGE_EXTS -> Icons.Filled.Image
        else -> Icons.Filled.Description
    }
    val trailing: (@Composable () -> Unit)? = if (node.isDir) null else {
        {
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "Tuỳ chọn") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Mở trong Editor") }, onClick = { menu = false; onEditor() })
                    DropdownMenuItem(text = { Text("Thêm bookmark") }, onClick = { menu = false; onBookmark() })
                    if (modified) {
                        DropdownMenuItem(text = { Text("Khôi phục bản gốc") }, onClick = { menu = false; onRestore() })
                    }
                }
            }
        }
    }
    ListItem(
        modifier = Modifier.clickable(onClick = onClick),
        leadingContent = { Icon(icon, null) },
        headlineContent = { Text(node.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = {
            val sub = buildString {
                if (showPath) append(ws.rel(node.file)).append(" • ")
                if (!node.isDir) append(formatSize(node.size))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (sub.isNotBlank()) {
                    Text(sub, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                }
                if (modified) {
                    Spacer(Modifier.width(6.dp))
                    Text("ĐÃ SỬA", color = MaterialTheme.colorScheme.tertiary, style = MaterialTheme.typography.labelSmall)
                }
            }
        },
        trailingContent = trailing,
    )
}

// ═════════════════════════ Tab 2: Preset ═════════════════════════

@Composable
private fun PresetTab(preset: GamePreset, vm: ApkManagerViewModel, onOpenFile: (File) -> Unit) {
    val ctx = LocalContext.current
    // Giữ state cục bộ để con trỏ không nhảy khi PresetStore ghi lại (debounce 400 ms).
    var game by rememberSaveable { mutableStateOf(preset.game) }
    var notes by rememberSaveable { mutableStateOf(preset.notes) }
    var label by rememberSaveable { mutableStateOf("") }
    var hex by rememberSaveable { mutableStateOf("") }
    var note by rememberSaveable { mutableStateOf("") }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            SectionCard("Game / bản mod") {
                OutlinedTextField(
                    value = game,
                    onValueChange = { game = it; vm.setGame(it) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("Tên game") },
                )
            }
        }
        item {
            SectionCard("Bookmark file hay sửa") {
                if (preset.bookmarks.isEmpty()) {
                    Text(
                        "Chưa có. Ở tab Gói APK, bấm ⋮ trên một file → Thêm bookmark.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                preset.bookmarks.forEach { b ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Bookmark, null, tint = MaterialTheme.colorScheme.primary)
                        Column(
                            Modifier
                                .weight(1f)
                                .padding(start = 10.dp)
                                .clickable { vm.openBookmark(b.path, onOpenFile) },
                        ) {
                            Text(b.label, fontWeight = FontWeight.Medium)
                            Text(
                                b.path,
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        IconButton(onClick = { vm.removeBookmark(b.path) }) { Icon(Icons.Filled.Delete, "Xoá") }
                    }
                }
            }
        }
        item {
            SectionCard("Hex snippet thường dùng") {
                preset.snippets.forEachIndexed { i, s ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(s.label, fontWeight = FontWeight.Medium)
                            Text(s.hex, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                            if (s.note.isNotBlank()) Text(s.note, style = MaterialTheme.typography.bodySmall)
                        }
                        IconButton(onClick = {
                            ctx.copyText(s.label, s.hex)
                            vm.toast("Đã sao chép hex.")
                        }) { Icon(Icons.Filled.ContentCopy, "Sao chép") }
                        IconButton(onClick = { vm.removeSnippet(i) }) { Icon(Icons.Filled.Delete, "Xoá") }
                    }
                    if (i < preset.snippets.lastIndex) HorizontalDivider()
                }
                HorizontalDivider()
                Text("Thêm snippet", style = MaterialTheme.typography.labelLarge)
                OutlinedTextField(label, { label = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Nhãn") })
                OutlinedTextField(
                    hex, { hex = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("Hex (vd: 00 00 A0 E3 ?? FF)") },
                )
                OutlinedTextField(note, { note = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Ghi chú (tuỳ chọn)") })
                Button(onClick = {
                    if (HexPattern.parseHex(hex) == null) {
                        vm.toast("Chuỗi hex không hợp lệ.")
                    } else {
                        vm.addSnippet(HexSnippet(label.ifBlank { hex.trim() }, hex.trim(), note.trim()))
                        label = ""; hex = ""; note = ""
                    }
                }) { Text("Thêm") }
            }
        }
        item {
            SectionCard("Ghi chú phiên bản") {
                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it; vm.setNotes(it) },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 4,
                )
            }
        }
    }
}
