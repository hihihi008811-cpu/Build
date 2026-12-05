@file:OptIn(ExperimentalMaterial3Api::class)

package com.modstudio.app.ui.studio

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.modstudio.app.data.apk.FileNode
import com.modstudio.app.data.remote.AspectRatio
import com.modstudio.app.data.remote.Prompts
import com.modstudio.app.data.remote.StickWar
import com.modstudio.app.data.remote.YoutubePack
import com.modstudio.app.ui.common.SectionCard
import com.modstudio.app.ui.common.copyText
import com.modstudio.app.ui.common.formatSize

@Composable
fun GeminiStudioScreen(
    vm: StudioViewModel,
    snackbar: SnackbarHostState,
    onOpenSettings: () -> Unit,
) {
    val message by vm.message.collectAsState()
    var tab by rememberSaveable { mutableIntStateOf(0) }

    LaunchedEffect(message) {
        message?.let {
            snackbar.showSnackbar(it)
            vm.consumeMessage()
        }
    }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(title = { Text("Gemini Studio") })
        TabRow(selectedTabIndex = tab) {
            Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Tạo ảnh") })
            Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("YouTube") })
        }
        if (tab == 0) ImageTab(vm) else YoutubeTab(vm)
    }
}

// ═════════════════════════ Tab 1: Ảnh ═════════════════════════

@Composable
private fun ImageTab(vm: StudioViewModel) {
    val s by vm.img.collectAsState()
    val ws by vm.workspace.collectAsState()
    var showAssets by remember { mutableStateOf(false) }
    var pickSource by remember { mutableStateOf(false) } // true: chọn asset làm ảnh gốc; false: chọn asset để thay thế

    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) vm.loadSourceFromUri(uri)
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            ImgMode.entries.forEachIndexed { i, m ->
                SegmentedButton(
                    selected = s.mode == m,
                    onClick = { vm.setMode(m) },
                    shape = SegmentedButtonDefaults.itemShape(index = i, count = ImgMode.entries.size),
                    label = { Text(m.label) },
                )
            }
        }

        // Mẫu prompt (thumbnail / shorts / icon)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Prompts.templates.forEach { t ->
                FilterChip(selected = false, onClick = { vm.applyTemplate(t) }, label = { Text(t.title) })
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AspectRatio.entries.forEach { a ->
                FilterChip(selected = s.aspect == a, onClick = { vm.setAspect(a) }, label = { Text(a.label) })
            }
        }

        SectionCard("Preset Stick War") {
            Text("Đơn vị", style = MaterialTheme.typography.labelLarge)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StickWar.units.forEach { u ->
                    FilterChip(selected = s.troopId == u.id, onClick = { vm.setTroop(u.id) }, label = { Text(u.label) })
                }
            }
            Text("Phong cách", style = MaterialTheme.typography.labelLarge)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StickWar.styles.forEach { st ->
                    FilterChip(selected = s.styleId == st.id, onClick = { vm.setStyle(st.id) }, label = { Text(st.label) })
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = { vm.composeSkinPrompt() }) { Text("Soạn prompt skin") }
                OutlinedButton(onClick = { vm.composeThumbnailPrompt(false) }) { Text("Thumbnail 16:9") }
                OutlinedButton(onClick = { vm.composeThumbnailPrompt(true) }) { Text("Shorts 9:16") }
            }
            Text(
                "Skin: ở chế độ \"Chỉnh sửa ảnh\" chọn sprite gốc từ asset APK để Gemini đổi màu/giáp nhưng giữ nguyên dáng; sau đó thay lại vào asset với \"Khoá viền gốc\".",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (s.mode == ImgMode.EDIT) {
            SectionCard("Ảnh gốc cần chỉnh sửa") {
                val src = s.source
                if (src != null) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Image(
                            bitmap = remember(src) { src.preview.asImageBitmap() },
                            contentDescription = src.label,
                            modifier = Modifier.size(84.dp),
                            contentScale = ContentScale.Crop,
                        )
                        Column(Modifier.weight(1f)) {
                            Text(src.label, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(
                                "${src.preview.width}×${src.preview.height} • gửi ${formatSize(src.bytes.size.toLong())}",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        IconButton(onClick = { vm.clearSource() }) { Icon(Icons.Filled.Close, "Bỏ ảnh gốc") }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { gallery.launch("image/*") }) {
                        Icon(Icons.Filled.PhotoLibrary, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Từ máy")
                    }
                    OutlinedButton(
                        onClick = { pickSource = true; showAssets = true },
                        enabled = ws != null,
                    ) {
                        Icon(Icons.Filled.Folder, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Từ asset APK")
                    }
                }
                Text(
                    "Ảnh gốc được thu nhỏ tối đa 1024 px trước khi gửi để tiết kiệm băng thông/token.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        OutlinedTextField(
            value = s.prompt,
            onValueChange = { vm.setPrompt(it) },
            modifier = Modifier.fillMaxWidth(),
            minLines = 3,
            label = { Text(if (s.mode == ImgMode.EDIT) "Mô tả cách chỉnh sửa" else "Prompt tạo ảnh") },
        )

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = { vm.generate() }, enabled = !s.busy) {
                Icon(Icons.Filled.AutoAwesome, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (s.mode == ImgMode.EDIT) "Chỉnh sửa ảnh" else "Tạo ảnh")
            }
            if (s.busy) {
                CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                TextButton(onClick = { vm.cancelImage() }) { Text("Huỷ") }
            }
        }

        s.error?.let {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        }

        val bmp = s.bitmap
        val res = s.result
        if (bmp != null && res != null) {
            SectionCard("Kết quả") {
                Image(
                    bitmap = remember(bmp) { bmp.asImageBitmap() },
                    contentDescription = "Ảnh Gemini",
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(bmp.width.toFloat() / bmp.height.coerceAtLeast(1))
                        .heightIn(max = 420.dp),
                    contentScale = ContentScale.Fit,
                )
                Text(
                    "${bmp.width}×${bmp.height} • ${formatSize(res.bytes.size.toLong())} • ${res.mime}",
                    style = MaterialTheme.typography.bodySmall,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { vm.saveImage(share = false) }, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Filled.Download, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Lưu")
                    }
                    OutlinedButton(onClick = { vm.saveImage(share = true) }, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Filled.Share, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Chia sẻ")
                    }
                }
                OutlinedButton(onClick = { vm.removeBackground() }, enabled = !s.busy, modifier = Modifier.fillMaxWidth()) {
                    Text("Xoá nền magenta → trong suốt (cho sprite)")
                }
                FilledTonalButton(
                    onClick = { pickSource = false; showAssets = true },
                    enabled = ws != null,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (ws != null) "Thay vào asset trong APK đang mở" else "Mở một APK ở tab APK để thay asset") }
                TextButton(onClick = { vm.useResultAsSource() }) { Text("Dùng ảnh này để chỉnh sửa tiếp") }
            }
        }
    }

    if (showAssets) {
        AssetPickerDialog(
            vm = vm,
            replaceMode = !pickSource,
            onDismiss = { showAssets = false },
            onPick = { file, keepSize, lockAlpha ->
                showAssets = false
                if (pickSource) vm.loadSourceFromAsset(file) else vm.replaceAsset(file, keepSize, lockAlpha)
            },
        )
    }
}

/** Danh sách ảnh asset trong workspace đang mở (có tìm kiếm + ảnh thu nhỏ). */
@Composable
private fun AssetPickerDialog(
    vm: StudioViewModel,
    replaceMode: Boolean,
    onDismiss: () -> Unit,
    onPick: (java.io.File, Boolean, Boolean) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var keepSize by remember { mutableStateOf(true) }
    var lockAlpha by remember { mutableStateOf(true) }
    var results by remember { mutableStateOf<List<FileNode>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }

    LaunchedEffect(query) {
        loading = true
        results = vm.searchAssets(query)
        loading = false
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (replaceMode) "Chọn asset để thay thế" else "Chọn asset làm ảnh gốc") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Lọc theo tên") },
                )
                if (replaceMode) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(checked = keepSize, onCheckedChange = { keepSize = it })
                        Spacer(Modifier.width(8.dp))
                        Text("Giữ đúng kích thước gốc", style = MaterialTheme.typography.bodyMedium)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(checked = lockAlpha, onCheckedChange = { lockAlpha = it })
                        Spacer(Modifier.width(8.dp))
                        Text("Khoá viền gốc (giữ độ trong suốt của sprite)", style = MaterialTheme.typography.bodyMedium)
                    }
                }
                if (loading) Text("Đang tìm…", style = MaterialTheme.typography.bodySmall)
                LazyColumn(Modifier.heightIn(max = 340.dp)) {
                    items(results, key = { it.file.path }) { n ->
                        ListItem(
                            modifier = Modifier.clickable { onPick(n.file, keepSize, lockAlpha) },
                            leadingContent = {
                                AsyncImage(
                                    model = n.file,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.size(44.dp),
                                )
                            },
                            headlineContent = { Text(n.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            supportingContent = {
                                Text(vm.relPath(n.file) + " • " + formatSize(n.size), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            },
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Đóng") } },
    )
}

// ═════════════════════════ Tab 2: YouTube ═════════════════════════

@Composable
private fun YoutubeTab(vm: StudioViewModel) {
    val s by vm.yt.collectAsState()
    val ctx = LocalContext.current
    fun copy(label: String, text: String) {
        ctx.copyText(label, text)
        vm.toast("Đã sao chép $label.")
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        OutlinedTextField(
            value = s.game,
            onValueChange = { vm.setGame(it) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("Tên game") },
            placeholder = { Text("Ví dụ: Stick War: Legacy") },
        )
        OutlinedTextField(
            value = s.mod,
            onValueChange = { vm.setMod(it) },
            modifier = Modifier.fillMaxWidth(),
            minLines = 3,
            label = { Text("Bản mod / tính năng") },
            placeholder = { Text("Chỉ ghi tính năng có thật, ví dụ: vàng vô hạn, mở khoá toàn bộ quân…") },
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Switch(checked = s.shorts, onCheckedChange = { vm.setShorts(it) })
            Text(if (s.shorts) "YouTube Shorts" else "Video dài", Modifier.weight(1f))
            FilterChip(selected = s.lang == "Tiếng Việt", onClick = { vm.setLang("Tiếng Việt") }, label = { Text("VI") })
            FilterChip(selected = s.lang == "English", onClick = { vm.setLang("English") }, label = { Text("EN") })
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = { vm.generatePack() }, enabled = !s.busy) {
                Icon(Icons.Filled.AutoAwesome, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Tạo tiêu đề / mô tả / hashtag")
            }
            if (s.busy) {
                CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                TextButton(onClick = { vm.cancelPack() }) { Text("Huỷ") }
            }
        }
        s.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }

        s.pack?.let { p -> PackResult(p, ::copy) }
    }
}

@Composable
private fun PackResult(p: YoutubePack, copy: (label: String, text: String) -> Unit) {
    FilledTonalButton(onClick = { copy("toàn bộ nội dung", p.allText()) }, modifier = Modifier.fillMaxWidth()) {
        Icon(Icons.Filled.ContentCopy, null, Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text("Sao chép tất cả")
    }

    SectionCard("Tiêu đề (${p.titles.size})") {
        p.titles.forEachIndexed { i, t ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(t, style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "${t.length} ký tự" + if (t.length > 70) " • quá 70, nên rút gọn" else "",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (t.length > 70) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = { copy("tiêu đề ${i + 1}", t) }) { Icon(Icons.Filled.ContentCopy, "Sao chép tiêu đề") }
            }
        }
    }

    SectionCard("Mô tả") {
        Text(p.description, style = MaterialTheme.typography.bodyMedium)
        OutlinedButton(onClick = { copy("mô tả", p.description) }) { Text("Sao chép mô tả") }
    }

    SectionCard("Hashtag") {
        Text(p.hashtagLine(), style = MaterialTheme.typography.bodyMedium)
        OutlinedButton(onClick = { copy("hashtag", p.hashtagLine()) }) { Text("Sao chép hashtag") }
    }

    SectionCard("Tags (ô Tags của YouTube)") {
        Text(p.tagLine(), style = MaterialTheme.typography.bodyMedium)
        OutlinedButton(onClick = { copy("tags", p.tagLine()) }) { Text("Sao chép tags") }
    }
}
