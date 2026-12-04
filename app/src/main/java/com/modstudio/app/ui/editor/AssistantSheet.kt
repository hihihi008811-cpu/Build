@file:OptIn(ExperimentalMaterial3Api::class)

package com.modstudio.app.ui.editor

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.modstudio.app.ui.common.copyText
import com.modstudio.app.ui.common.estimateTokens

@Composable
fun AssistantSheet(
    vm: AssistantViewModel,
    mode: EditMode,
    aiCtx: AiContext,
    canApply: Boolean,
    onApply: (String) -> String,
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    val ui by vm.ui.collectAsState()
    val ctx = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val listState = rememberLazyListState()
    var input by rememberSaveable { mutableStateOf("") }
    var withCtx by rememberSaveable { mutableStateOf(true) }
    var notice by remember { mutableStateOf<String?>(null) }
    val cmds = if (mode == EditMode.HEX) HEX_CMDS else TEXT_CMDS
    val hasKey = vm.hasKey

    LaunchedEffect(ui.msgs.size, ui.sending) {
        val count = ui.msgs.size + if (ui.sending) 1 else 0
        if (count > 0) listState.animateScrollToItem(count - 1)
    }

    fun send(q: String) {
        vm.send(q, if (withCtx) aiCtx.text else "")
        input = ""
        notice = null
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.92f)
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Tiêu đề
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Trợ lý Gemini", style = MaterialTheme.typography.titleMedium)
                    Text(vm.modelName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onClick = { vm.clear(); notice = null }) { Icon(Icons.Filled.Delete, "Xoá hội thoại") }
                IconButton(onClick = onDismiss) { Icon(Icons.Filled.Close, "Đóng") }
            }

            if (!hasKey) {
                Surface(color = MaterialTheme.colorScheme.errorContainer, shape = RoundedCornerShape(10.dp)) {
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "Chưa có Gemini API key.",
                            Modifier.weight(1f),
                            color = MaterialTheme.colorScheme.onErrorContainer,
                        )
                        TextButton(onClick = onOpenSettings) { Text("Mở Cài đặt") }
                    }
                }
            }

            // Ngữ cảnh gửi kèm + ước lượng token
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Gửi kèm: ${aiCtx.label}", style = MaterialTheme.typography.bodySmall)
                    Text(
                        if (withCtx) "≈ ${estimateTokens(aiCtx.text)} token ngữ cảnh mỗi lượt" else "Không gửi ngữ cảnh (tiết kiệm token)",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = withCtx, onCheckedChange = { withCtx = it }, enabled = aiCtx.text.isNotBlank())
            }

            // Lệnh nhanh
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                cmds.forEach { cmd ->
                    AssistChip(onClick = { send(cmd.prompt) }, label = { Text(cmd.label) }, enabled = !ui.sending && hasKey)
                }
            }

            notice?.let { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall) }

            // Hội thoại
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                itemsIndexed(ui.msgs) { _, m ->
                    Bubble(
                        m = m,
                        canApply = canApply,
                        onCopy = { ctx.copyText("Gemini", m.text); notice = "Đã sao chép." },
                        onCopyCode = { code -> ctx.copyText("Gemini code", code); notice = "Đã sao chép khối mã." },
                        onApply = { code -> notice = onApply(code) },
                    )
                }
                if (ui.sending) {
                    item {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            CircularProgressIndicator(Modifier.padding(4.dp), strokeWidth = 2.dp)
                            Text("Đang hỏi Gemini…")
                            TextButton(onClick = { vm.cancel() }) { Text("Huỷ") }
                        }
                    }
                }
            }

            // Ô nhập
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    modifier = Modifier.weight(1f),
                    placeholder = { Text("Hỏi về file/đoạn hex đang mở…") },
                    maxLines = 4,
                )
                IconButton(onClick = { send(input) }, enabled = input.isNotBlank() && !ui.sending && hasKey) {
                    Icon(Icons.AutoMirrored.Filled.Send, "Gửi")
                }
            }
        }
    }
}

@Composable
private fun Bubble(
    m: ChatMsg,
    canApply: Boolean,
    onCopy: () -> Unit,
    onCopyCode: (String) -> Unit,
    onApply: (String) -> Unit,
) {
    val isUser = m.role == "user"
    val code = remember(m.text, m.role) { if (isUser) null else extractCodeBlock(m.text) }
    val bg = when {
        m.error -> MaterialTheme.colorScheme.errorContainer
        isUser -> MaterialTheme.colorScheme.primaryContainer
        else -> MaterialTheme.colorScheme.surfaceVariant
    }
    Box(Modifier.fillMaxWidth(), contentAlignment = if (isUser) Alignment.CenterEnd else Alignment.CenterStart) {
        Surface(color = bg, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth(if (isUser) 0.85f else 1f)) {
            Column(Modifier.padding(10.dp)) {
                SelectionContainer { Text(m.text, style = MaterialTheme.typography.bodyMedium) }
                if (!isUser && !m.error) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = onCopy) { Text("Sao chép") }
                        if (code != null) {
                            TextButton(onClick = { onCopyCode(code) }) { Text("Sao chép mã") }
                            if (canApply) TextButton(onClick = { onApply(code) }) { Text("Áp dụng") }
                        }
                    }
                }
            }
        }
    }
}
