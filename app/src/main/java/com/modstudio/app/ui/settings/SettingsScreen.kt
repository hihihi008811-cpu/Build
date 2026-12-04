@file:OptIn(ExperimentalMaterial3Api::class)

package com.modstudio.app.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.modstudio.app.ui.common.SectionCard

@Composable
fun SettingsScreen(vm: SettingsViewModel, snackbar: SnackbarHostState) {
    val ui by vm.ui.collectAsState()
    val uriHandler = LocalUriHandler.current

    // Không dùng rememberSaveable cho key/mật khẩu: tránh để bí mật rơi vào saved-instance-state.
    var keyInput by remember { mutableStateOf("") }
    var showKey by remember { mutableStateOf(false) }
    var ksPass by remember { mutableStateOf("") }
    var ksAlias by remember { mutableStateOf("") }
    var ksKeyPass by remember { mutableStateOf("") }

    val ksPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importKeystore(uri, ksPass, ksAlias, ksKeyPass)
    }

    LaunchedEffect(Unit) { vm.refreshSigner() }
    LaunchedEffect(ui.message) {
        ui.message?.let {
            snackbar.showSnackbar(it)
            vm.consumeMessage()
        }
    }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(title = { Text("Cài đặt") })
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // ───── API key ─────
            SectionCard("Gemini API key") {
                Text(
                    if (ui.hasKey) "Đang dùng: ${ui.masked}" else "Chưa có key.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (ui.hasKey) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                )
                OutlinedTextField(
                    value = keyInput,
                    onValueChange = { keyInput = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("Dán API key mới") },
                    visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    trailingIcon = {
                        IconButton(onClick = { showKey = !showKey }) {
                            Icon(if (showKey) Icons.Filled.VisibilityOff else Icons.Filled.Visibility, "Hiện/ẩn key")
                        }
                    },
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { vm.saveKey(keyInput); keyInput = "" }, enabled = keyInput.isNotBlank()) { Text("Lưu key") }
                    OutlinedButton(onClick = { vm.clearKey() }, enabled = ui.hasKey) { Text("Xoá key") }
                }
                TextButton(onClick = { uriHandler.openUri("https://aistudio.google.com/apikey") }) {
                    Text("Lấy key miễn phí tại Google AI Studio")
                }
                Text(
                    "Key được mã hoá (AES-256) bằng Android Keystore và chỉ gửi trong header tới generativelanguage.googleapis.com.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // ───── Model theo tác vụ ─────
            SectionCard("Model theo tác vụ") {
                ModelField(
                    title = "Văn bản · Trợ lý Code/Hex · Nội dung YouTube",
                    value = ui.textModel,
                    options = SUGGESTED_TEXT_MODELS,
                    testing = TestKind.TEXT in ui.testing,
                    result = ui.results[TestKind.TEXT],
                    onChange = { vm.setTextModel(it) },
                    onTest = { vm.test(TestKind.TEXT) },
                )
                ModelField(
                    title = "Tạo & chỉnh sửa ảnh",
                    value = ui.imageModel,
                    options = SUGGESTED_IMAGE_MODELS,
                    testing = TestKind.IMAGE in ui.testing,
                    result = ui.results[TestKind.IMAGE],
                    onChange = { vm.setImageModel(it) },
                    onTest = { vm.test(TestKind.IMAGE) },
                )
                Button(onClick = { vm.saveModels() }) { Text("Lưu model") }
                Text(
                    "Danh sách chỉ là gợi ý: gõ tên model bất kỳ rồi bấm Kiểm tra. Model imagen* chỉ tạo ảnh mới, " +
                        "muốn chỉnh sửa ảnh hãy dùng model gemini-…-image.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // ───── Keystore ─────
            SectionCard("Keystore ký APK") {
                Text(ui.signerInfo, style = MaterialTheme.typography.bodyMedium)
                Text(
                    "Mặc định ký bằng keystore debug tự sinh. Dùng keystore riêng nếu muốn bản mod cập nhật đè được lên nhau.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = ksPass,
                    onValueChange = { ksPass = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("Mật khẩu keystore") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                )
                OutlinedTextField(
                    value = ksAlias,
                    onValueChange = { ksAlias = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("Alias (để trống = khoá đầu tiên)") },
                )
                OutlinedTextField(
                    value = ksKeyPass,
                    onValueChange = { ksKeyPass = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("Mật khẩu khoá (để trống = giống keystore)") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { ksPicker.launch(arrayOf("*/*")) }) { Text("Chọn keystore…") }
                    OutlinedButton(onClick = { vm.resetToDebugKeystore() }) { Text("Dùng keystore debug") }
                }
            }
        }
    }
}

@Composable
private fun ModelField(
    title: String,
    value: String,
    options: List<String>,
    testing: Boolean,
    result: Pair<Boolean, String>?,
    onChange: (String) -> Unit,
    onTest: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.labelLarge)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f)) {
                OutlinedTextField(
                    value = value,
                    onValueChange = onChange,
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    trailingIcon = {
                        IconButton(onClick = { open = true }) { Icon(Icons.Filled.ArrowDropDown, "Chọn gợi ý") }
                    },
                )
                DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                    options.forEach { m ->
                        DropdownMenuItem(text = { Text(m) }, onClick = { onChange(m); open = false })
                    }
                }
            }
            OutlinedButton(onClick = onTest, enabled = !testing) {
                if (testing) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(6.dp))
                }
                Text("Kiểm tra")
            }
        }
        result?.let { (ok, msg) ->
            Text(
                msg,
                style = MaterialTheme.typography.bodySmall,
                color = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            )
        }
    }
}
