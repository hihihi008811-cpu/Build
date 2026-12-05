@file:OptIn(ExperimentalMaterial3Api::class)

package com.modstudio.app.ui.editor

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.modstudio.app.data.preset.HexSnippet
import com.modstudio.app.ui.common.formatSize

@Composable
fun EditorScreen(
    vm: EditorViewModel,
    assistant: AssistantViewModel,
    snackbar: SnackbarHostState,
    onOpenSettings: () -> Unit,
    onGoApk: () -> Unit,
) {
    val ui by vm.ui.collectAsState()
    val preset by vm.preset.collectAsState()
    var showAi by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(ui.message) {
        ui.message?.let {
            snackbar.showSnackbar(it)
            vm.consumeMessage()
        }
    }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = {
                Text(
                    if (ui.file == null) "Editor" else ui.rel,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleMedium,
                )
            },
            actions = {
                if (ui.file != null) {
                    if (ui.aiUndo != null) {
                        IconButton(onClick = { vm.undoAi() }) { Icon(Icons.Filled.Replay, "Hoàn tác thay đổi từ AI") }
                    }
                    if (ui.mode == EditMode.TEXT) {
                        IconButton(onClick = { vm.saveText() }, enabled = ui.dirty) { Icon(Icons.Filled.Save, "Lưu") }
                    }
                    if (ui.modified) {
                        IconButton(onClick = { vm.restoreOriginal() }) { Icon(Icons.Filled.Restore, "Khôi phục bản gốc") }
                    }
                    IconButton(onClick = { showAi = true }) { Icon(Icons.Filled.AutoAwesome, "Trợ lý Gemini") }
                }
            },
        )

        if (ui.file == null) {
            EmptyEditor(onGoApk)
        } else {
            ModeSelector(ui, onSelect = { vm.setMode(it) })
            if (ui.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            when (ui.mode) {
                EditMode.TEXT -> TextPane(ui, vm, Modifier.weight(1f))
                EditMode.HEX -> HexPane(ui.hex, preset.snippets, vm, Modifier.weight(1f))
                EditMode.IMAGE -> ImagePane(ui, vm, Modifier.weight(1f))
            }
        }
    }

    if (showAi && ui.file != null) {
        val aiCtx = remember(ui.text, ui.mode, ui.hex.selected, ui.hex.bytes, ui.hex.page, ui.syntaxError, ui.image) {
            vm.aiContext(ui)
        }
        AssistantSheet(
            vm = assistant,
            mode = ui.mode,
            aiCtx = aiCtx,
            canApply = ui.mode != EditMode.IMAGE,
            onApply = { code -> vm.applyAi(code) },
            onOpenSettings = { showAi = false; onOpenSettings() },
            onDismiss = { showAi = false },
        )
    }
}

@Composable
private fun EmptyEditor(onGoApk: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Chưa mở file nào", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.padding(4.dp))
        Text(
            "Vào tab APK, giải nén một gói rồi chạm vào file muốn sửa.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.padding(8.dp))
        Button(onClick = onGoApk) { Text("Tới tab APK") }
    }
}

@Composable
private fun ModeSelector(ui: EditorUiState, onSelect: (EditMode) -> Unit) {
    // Hex chỉ hiện khi file không phải văn bản (mở file nhị phân thủ công); file text thì ẩn cho đỡ rối.
    val modes = EditMode.entries.filter { it != EditMode.HEX || !ui.textAllowed }
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
        modes.forEachIndexed { i, m ->
            val enabled = when (m) {
                EditMode.TEXT -> ui.textAllowed
                EditMode.HEX -> true
                EditMode.IMAGE -> ui.isImage
            }
            SegmentedButton(
                selected = ui.mode == m,
                onClick = { onSelect(m) },
                enabled = enabled,
                shape = SegmentedButtonDefaults.itemShape(index = i, count = modes.size),
                label = { Text(m.label) },
            )
        }
    }
}

// ═════════════════════════ Text / Code ═════════════════════════

@Composable
private fun TextPane(ui: EditorUiState, vm: EditorViewModel, modifier: Modifier) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (ui.checkable) {
            val err = ui.syntaxError
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (err != null) {
                    Icon(Icons.Filled.Warning, null, tint = MaterialTheme.colorScheme.error)
                    Text(err, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                } else {
                    Icon(Icons.Filled.CheckCircle, null, tint = MaterialTheme.colorScheme.primary)
                    Text("Cú pháp hợp lệ", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        OutlinedTextField(
            value = ui.text,
            onValueChange = { vm.onTextChange(it) },
            modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 8.dp),
            textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 16.sp),
        )
        Text(
            "${ui.text.text.length} ký tự" + if (ui.dirty) " • chưa lưu" else "",
            style = MaterialTheme.typography.labelSmall,
            color = if (ui.dirty) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 2.dp),
        )
    }
}

// ═════════════════════════ Hex ═════════════════════════

@Composable
private fun HexPane(hex: HexUi, snippets: List<HexSnippet>, vm: EditorViewModel, modifier: Modifier) {
    var gotoText by rememberSaveable { mutableStateOf("") }
    var query by rememberSaveable { mutableStateOf("") }
    var ascii by rememberSaveable { mutableStateOf(false) }
    var patchOff by rememberSaveable { mutableStateOf("") }
    var patchBytes by rememberSaveable { mutableStateOf("") }
    var snipMenu by remember { mutableStateOf(false) }

    // Chạm vào một dòng hex -> điền offset vào ô Patch.
    LaunchedEffect(hex.selected) { if (hex.selected >= 0) patchOff = "%X".format(hex.selected) }
    // Chuỗi hex do AI đề xuất.
    LaunchedEffect(hex.draft) {
        hex.draft?.let {
            patchBytes = it
            vm.consumeDraft()
        }
    }

    if (!hex.ready) {
        Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { Text("Đang mở file…") }
        return
    }

    Column(modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        // Điều hướng trang + nhảy tới offset
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            IconButton(onClick = { vm.hexPrev() }, enabled = hex.page > 0) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Trang trước")
            }
            Text(
                "${hex.page + 1}/${hex.pageCount} • ${formatSize(hex.length)}",
                style = MaterialTheme.typography.bodySmall,
            )
            IconButton(onClick = { vm.hexNext() }, enabled = hex.page < hex.pageCount - 1) {
                Icon(Icons.AutoMirrored.Filled.ArrowForward, "Trang sau")
            }
            OutlinedTextField(
                value = gotoText,
                onValueChange = { gotoText = it },
                modifier = Modifier.weight(1f),
                singleLine = true,
                placeholder = { Text("Tới offset (hex)") },
                textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp),
            )
            TextButton(onClick = { vm.hexGoto(gotoText) }) { Text("Đi") }
        }

        // Tìm kiếm
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.weight(1f),
                singleLine = true,
                placeholder = { Text(if (ascii) "Chuỗi ASCII" else "Hex, ?? = bất kỳ") },
                textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp),
            )
            FilterChip(selected = ascii, onClick = { ascii = !ascii }, label = { Text("ASCII") })
            IconButton(onClick = { vm.hexFind(query, ascii) }, enabled = !hex.searching) {
                Icon(Icons.Filled.Search, "Tìm")
            }
        }
        if (hex.searching) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                LinearProgressIndicator(progress = { hex.searchProgress }, modifier = Modifier.weight(1f))
                TextButton(onClick = { vm.hexCancelSearch() }) { Text("Dừng") }
            }
        }
        if (hex.results.isNotEmpty()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(hex.results.take(100)) { off ->
                    AssistChip(
                        onClick = { vm.hexGoto("%X".format(off)) },
                        label = { Text("%X".format(off), fontFamily = FontFamily.Monospace) },
                    )
                }
            }
        }

        // Lưới hex (cuộn ngang vì dòng rộng ~78 ký tự)
        Box(Modifier.weight(1f).fillMaxWidth().horizontalScroll(rememberScrollState())) {
            val base = hex.page.toLong() * hex.pageSize
            val rows = (hex.bytes.size + 15) / 16
            LazyColumn {
                items(rows) { r ->
                    HexRow(base, hex.bytes, r, hex.pendingInPage, hex.selected) { vm.hexSelect(it) }
                }
            }
        }

        // Bảng Patch
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = patchOff,
                        onValueChange = { patchOff = it },
                        modifier = Modifier.width(120.dp),
                        singleLine = true,
                        label = { Text("Offset") },
                        textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp),
                    )
                    OutlinedTextField(
                        value = patchBytes,
                        onValueChange = { patchBytes = it },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        label = { Text("Byte mới (?? = giữ nguyên)") },
                        textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp),
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = { vm.hexPatch(patchOff, patchBytes) }) { Text("Áp dụng") }
                    Box {
                        OutlinedButton(onClick = { snipMenu = true }) {
                            Text("Snippet")
                            Icon(Icons.Filled.ArrowDropDown, null)
                        }
                        DropdownMenu(expanded = snipMenu, onDismissRequest = { snipMenu = false }) {
                            if (snippets.isEmpty()) DropdownMenuItem(text = { Text("Chưa có snippet") }, onClick = { snipMenu = false })
                            snippets.forEach { s ->
                                DropdownMenuItem(
                                    text = { Text(s.label) },
                                    onClick = { patchBytes = s.hex; snipMenu = false },
                                )
                            }
                        }
                    }
                    Text(
                        "Chưa ghi: ${hex.pendingTotal} byte",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (hex.pendingTotal > 0) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = { vm.hexUndo() }, enabled = hex.pendingTotal > 0) { Text("Hoàn tác") }
                    OutlinedButton(onClick = { vm.hexDiscard() }, enabled = hex.pendingTotal > 0) { Text("Huỷ hết") }
                    FilledTonalButton(onClick = { vm.hexCommit() }, enabled = hex.pendingTotal > 0) { Text("Ghi vào file") }
                }
            }
        }
    }
}

@Composable
private fun HexRow(
    base: Long,
    bytes: ByteArray,
    row: Int,
    pending: Set<Long>,
    selected: Long,
    onClick: (Long) -> Unit,
) {
    val start = row * 16
    val n = minOf(16, bytes.size - start)
    val rowOffset = base + start
    val cs = MaterialTheme.colorScheme
    val text = remember(bytes, pending, selected, row, cs) {
        buildAnnotatedString {
            withStyle(SpanStyle(color = cs.outline)) { append("%08X  ".format(rowOffset)) }
            for (j in 0 until 16) {
                if (j < n) {
                    val off = rowOffset + j
                    val style = when {
                        off == selected -> SpanStyle(
                            background = cs.primaryContainer, color = cs.onPrimaryContainer, fontWeight = FontWeight.Bold,
                        )
                        off in pending -> SpanStyle(color = cs.tertiary, fontWeight = FontWeight.Bold)
                        else -> SpanStyle()
                    }
                    withStyle(style) { append("%02X".format(bytes[start + j])) }
                    append(" ")
                } else {
                    append("   ")
                }
            }
            append(" |")
            for (j in 0 until n) {
                val v = bytes[start + j].toInt() and 0xFF
                append(if (v in 32..126) v.toChar() else '.')
            }
            append("|")
        }
    }
    Text(
        text = text,
        fontFamily = FontFamily.Monospace,
        fontSize = 11.sp,
        softWrap = false,
        maxLines = 1,
        modifier = Modifier.clickable { onClick(rowOffset) }.padding(vertical = 1.dp),
    )
}

// ═════════════════════════ Ảnh asset ═════════════════════════

@Composable
private fun ImagePane(ui: EditorUiState, vm: EditorViewModel, modifier: Modifier) {
    val file = ui.file ?: return
    val generated by vm.lastGenerated.collectAsState()
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) vm.replaceImageFromUri(uri)
    }

    Column(
        modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Card(Modifier.fillMaxWidth()) {
            key(ui.image.version) {
                AsyncImage(
                    model = file,
                    contentDescription = ui.rel,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 340.dp).alpha(if (ui.image.busy) 0.4f else 1f),
                )
            }
        }
        Text(
            "${ui.image.width}×${ui.image.height} px • ${formatSize(file.length())}",
            style = MaterialTheme.typography.bodyMedium,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(checked = ui.image.keepSize, onCheckedChange = { vm.setKeepSize(it) })
            Spacer(Modifier.width(10.dp))
            Column {
                Text("Giữ đúng kích thước gốc")
                Text(
                    "Tự co/giãn ảnh mới về ${ui.image.width}×${ui.image.height}; định dạng theo đuôi .${file.extension}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Button(onClick = { pick.launch("image/*") }, enabled = !ui.image.busy, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Filled.PhotoLibrary, null)
            Spacer(Modifier.width(8.dp))
            Text("Thay bằng ảnh từ máy")
        }
        FilledTonalButton(
            onClick = { vm.replaceImageWithGenerated() },
            enabled = generated != null && !ui.image.busy,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(Icons.Filled.AutoAwesome, null)
            Spacer(Modifier.width(8.dp))
            Text(
                generated?.let { "Thay bằng ảnh Gemini vừa tạo (${formatSize(it.bytes.size.toLong())})" }
                    ?: "Chưa có ảnh Gemini (tạo ở tab Studio)",
            )
        }
        if (ui.modified) {
            OutlinedButton(onClick = { vm.restoreOriginal() }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Filled.Restore, null)
                Spacer(Modifier.width(8.dp))
                Text("Khôi phục ảnh gốc")
            }
        }
    }
}
