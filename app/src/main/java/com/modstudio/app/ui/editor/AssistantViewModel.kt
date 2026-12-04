package com.modstudio.app.ui.editor

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.modstudio.app.AppContainer
import com.modstudio.app.data.remote.ChatTurn
import com.modstudio.app.data.remote.Prompts
import com.modstudio.app.ui.common.friendly
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ChatMsg(val role: String, val text: String, val error: Boolean = false) // role: "user" | "model"

data class AssistantUi(val msgs: List<ChatMsg> = emptyList(), val sending: Boolean = false)

data class QuickCmd(val label: String, val prompt: String)

val TEXT_CMDS = listOf(
    QuickCmd("Giải thích file", "Giải thích ngắn gọn cấu trúc và các trường quan trọng của nội dung này."),
    QuickCmd(
        "Tìm giá trị cần sửa",
        "Liệt kê các key/trường liên quan đến tiền/vàng, máu, sát thương, mở khoá… thật sự có trong nội dung. Không bịa thêm.",
    ),
    QuickCmd(
        "Tăng vàng/tiền",
        "Đề xuất chỉnh sửa để tăng mạnh giá trị tiền/vàng khởi đầu. Giữ nguyên cấu trúc và thứ tự key, " +
            "trả về phần đã sửa trong một khối ```.",
    ),
    QuickCmd("Sửa lỗi cú pháp", "Tìm lỗi cú pháp trong nội dung và trả về bản đã sửa trong một khối ```."),
    QuickCmd("Rủi ro khi sửa", "Sửa nội dung này có rủi ro gì (checksum, kiểu dữ liệu, giới hạn giá trị, anti-tamper)?"),
)

val HEX_CMDS = listOf(
    QuickCmd(
        "Phân tích đoạn hex",
        "Phân tích đoạn hex này: có thể là dữ liệu hay mã máy? Nếu là mã máy hãy nêu kiến trúc khả dĩ (ARM32/Thumb/ARM64).",
    ),
    QuickCmd("Giải mã lệnh ASM", "Giải mã đoạn hex thành các lệnh assembly và giải thích từng lệnh."),
    QuickCmd(
        "Patch return true/false",
        "Đề xuất chuỗi byte để hàm tại offset đang chọn luôn trả về true/false. Nêu rõ kiến trúc giả định và rủi ro. " +
            "Chỉ đặt chuỗi hex cuối cùng trong một khối ```.",
    ),
    QuickCmd(
        "Cách dò giá trị",
        "Hướng dẫn cách dò một giá trị (int/float, little-endian) trong file này bằng tính năng tìm hex của app.",
    ),
)

private val FENCE = Regex("```[A-Za-z0-9_+-]*[ \\t]*\\r?\\n([\\s\\S]*?)```")

/** Lấy nội dung khối ``` đầu tiên (Prompts.CODE_SYSTEM yêu cầu đúng một khối). */
fun extractCodeBlock(text: String): String? =
    FENCE.find(text)?.groupValues?.get(1)?.trimEnd('\n', '\r')?.takeIf { it.isNotBlank() }

class AssistantViewModel(private val c: AppContainer) : ViewModel() {

    private val _ui = MutableStateFlow(AssistantUi())
    val ui: StateFlow<AssistantUi> = _ui.asStateFlow()
    private var job: Job? = null

    val hasKey: Boolean get() = c.keys.hasKey
    val modelName: String get() = c.keys.textModel

    /**
     * Tiết kiệm token: ngữ cảnh (file/hex) chỉ gắn vào lượt *mới nhất*. Các lượt cũ chỉ giữ câu hỏi + trả lời,
     * và lịch sử bị giới hạn [MAX_HISTORY_TURNS] lượt -> chi phí mỗi lượt không tăng theo cấp số nhân.
     */
    fun send(question: String, context: String) {
        val q = question.trim()
        if (q.isEmpty() || _ui.value.sending) return
        val history = pairs(_ui.value.msgs)
        _ui.update { it.copy(msgs = it.msgs + ChatMsg("user", q), sending = true) }
        job = viewModelScope.launch {
            try {
                val last = ChatTurn("user", if (context.isBlank()) q else "$context\n\nYÊU CẦU: $q")
                val reply = c.gemini.chat(history + last, system = Prompts.CODE_SYSTEM)
                _ui.update { it.copy(msgs = it.msgs + ChatMsg("model", reply)) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _ui.update { it.copy(msgs = it.msgs + ChatMsg("model", e.friendly(), error = true)) }
            } finally {
                _ui.update { it.copy(sending = false) }
            }
        }
    }

    fun cancel() { job?.cancel() }

    fun clear() {
        job?.cancel()
        _ui.value = AssistantUi()
    }

    /** Chỉ giữ các cặp (user → model hợp lệ) để Gemini luôn nhận lượt xen kẽ đúng thứ tự. */
    private fun pairs(msgs: List<ChatMsg>): List<ChatTurn> {
        val out = ArrayList<ChatTurn>()
        var i = 0
        while (i < msgs.size - 1) {
            val a = msgs[i]
            val b = msgs[i + 1]
            if (a.role == "user" && b.role == "model" && !b.error) {
                out += ChatTurn("user", a.text)
                out += ChatTurn("model", b.text)
                i += 2
            } else {
                i++
            }
        }
        return out.takeLast(MAX_HISTORY_TURNS)
    }

    private companion object {
        const val MAX_HISTORY_TURNS = 8 // 4 cặp hỏi–đáp
    }
}
