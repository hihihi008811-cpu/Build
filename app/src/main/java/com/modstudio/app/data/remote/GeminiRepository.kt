package com.modstudio.app.data.remote

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import com.modstudio.app.data.security.ApiKeyManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import kotlin.coroutines.coroutineContext

class GeminiException(val code: Int, message: String) : Exception(message)

data class ChatTurn(val role: String, val text: String) // role: "user" | "model"

enum class AspectRatio(val label: String, val value: String) {
    WIDE("16:9", "16:9"), TALL("9:16", "9:16"), SQUARE("1:1", "1:1")
}

class GeneratedImage(val bytes: ByteArray, val mime: String) {
    val extension: String
        get() = when {
            mime.contains("jpeg") -> "jpg"
            mime.contains("webp") -> "webp"
            else -> "png"
        }

    fun toBitmap(): Bitmap? = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
}

@Serializable
data class GeminiHexPatch(
    val offset: String = "",
    val expected: String = "",
    val replacement: String = "",
    val description: String = "",
    val risk: String = "",
)

@Serializable
data class HexPatchSuggestion(
    val summary: String = "",
    val patches: List<GeminiHexPatch> = emptyList(),
    val notes: String = "",
)

@Serializable
data class GeminiTextEdit(val find: String = "", val replace: String = "", val description: String = "")

@Serializable
data class TextEditSuggestion(
    val summary: String = "",
    val edits: List<GeminiTextEdit> = emptyList(),
    val notes: String = "",
)

@Serializable
data class YoutubePack(
    val titles: List<String> = emptyList(),
    val description: String = "",
    val hashtags: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
)

/** Gọi trực tiếp REST `generativelanguage.googleapis.com/v1beta`. API key đi qua header, không nằm trên URL. */
class GeminiRepository(private val client: OkHttpClient, private val keys: ApiKeyManager) {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    // ───────────────────────── Text / Code chat ─────────────────────────

    suspend fun chat(
        turns: List<ChatTurn>,
        system: String? = null,
        model: String = keys.textModel,
        temperature: Double = 0.3,
    ): String {
        val body = textBody(system, turns, buildJsonObject { put("temperature", temperature) })
        val r = post("$BASE/models/${model.trim()}:generateContent", body)
        return r.collectText().ifBlank { throw GeminiException(0, r.emptyReason()) }
    }

    // ───────────────────────── Ảnh: tạo mới / chỉnh sửa ─────────────────────────

    /**
     * - Model `imagen*`: dùng `:predict` (chỉ text-to-image).
     * - Còn lại (gemini-*-image*): `:generateContent` + responseModalities, hỗ trợ ảnh gốc để chỉnh sửa.
     */
    suspend fun generateImage(
        prompt: String,
        aspect: AspectRatio,
        source: ByteArray? = null,
        sourceMime: String = "image/png",
        model: String = keys.imageModel,
    ): GeneratedImage {
        val m = model.trim()
        if (m.startsWith("imagen", ignoreCase = true)) {
            // Google đã ngừng dòng Imagen (2026) -> chỉ còn gemini-*-image. Giữ nhánh cũ để ai còn quyền truy cập vẫn dùng được.
            if (source != null) throw GeminiException(0, "Imagen không hỗ trợ chỉnh sửa ảnh và đã bị Google ngừng. Hãy chọn model gemini-…-image trong Cài đặt.")
            return try {
                imagen(m, prompt, aspect)
            } catch (e: GeminiException) {
                if (e.code == 404 || e.code == 403) {
                    throw GeminiException(e.code, "Model Imagen không còn khả dụng. Vào Cài đặt đổi model ảnh sang gemini-2.5-flash-image (hoặc bản mới hơn) rồi bấm Kiểm tra.")
                }
                throw e
            }
        }
        return try {
            geminiImage(m, prompt, aspect, source, sourceMime, listOf("IMAGE"))
        } catch (e: GeminiException) {
            // Một số model chỉ nhận ["TEXT","IMAGE"] -> thử lại.
            if (e.code == 400 && e.message.orEmpty().contains("modalit", ignoreCase = true)) {
                geminiImage(m, prompt, aspect, source, sourceMime, listOf("TEXT", "IMAGE"))
            } else throw e
        }
    }

    private suspend fun geminiImage(
        model: String, prompt: String, aspect: AspectRatio,
        source: ByteArray?, sourceMime: String, modalities: List<String>,
    ): GeneratedImage {
        val body = buildJsonObject {
            putJsonArray("contents") {
                addJsonObject {
                    put("role", "user")
                    putJsonArray("parts") {
                        addJsonObject { put("text", prompt) }
                        if (source != null) addJsonObject {
                            putJsonObject("inlineData") {
                                put("mimeType", sourceMime)
                                put("data", Base64.encodeToString(source, Base64.NO_WRAP))
                            }
                        }
                    }
                }
            }
            putJsonObject("generationConfig") {
                putJsonArray("responseModalities") { modalities.forEach { add(it) } }
                putJsonObject("imageConfig") { put("aspectRatio", aspect.value) }
            }
        }
        val r = post("$BASE/models/$model:generateContent", body)
        for (p in r.parts()) {
            val inline = (p["inlineData"] ?: p["inline_data"]) as? JsonObject ?: continue
            val data = inline["data"].str() ?: continue
            val mime = (inline["mimeType"] ?: inline["mime_type"]).str() ?: "image/png"
            return GeneratedImage(Base64.decode(data, Base64.DEFAULT), mime)
        }
        val text = r.collectText()
        throw GeminiException(0, if (text.isNotBlank()) "Model trả về văn bản thay vì ảnh: ${text.take(300)}" else r.emptyReason())
    }

    private suspend fun imagen(model: String, prompt: String, aspect: AspectRatio): GeneratedImage {
        val body = buildJsonObject {
            putJsonArray("instances") { addJsonObject { put("prompt", prompt) } }
            putJsonObject("parameters") {
                put("sampleCount", 1)
                put("aspectRatio", aspect.value)
            }
        }
        val r = post("$BASE/models/$model:predict", body)
        val pred = (r["predictions"] as? JsonArray)?.firstOrNull() as? JsonObject
        val data = pred?.get("bytesBase64Encoded").str()
            ?: throw GeminiException(0, "Imagen không trả về ảnh (có thể bị bộ lọc an toàn chặn).")
        return GeneratedImage(Base64.decode(data, Base64.DEFAULT), pred?.get("mimeType").str() ?: "image/png")
    }

    // ───────────────────────── Nội dung YouTube (JSON có schema) ─────────────────────────

    suspend fun youtubePack(game: String, mod: String, shorts: Boolean, lang: String): YoutubePack {
        fun strArray() = buildJsonObject {
            put("type", "ARRAY")
            putJsonObject("items") { put("type", "STRING") }
        }

        val schema = buildJsonObject {
            put("type", "OBJECT")
            putJsonObject("properties") {
                put("titles", strArray())
                putJsonObject("description") { put("type", "STRING") }
                put("hashtags", strArray())
                put("tags", strArray())
            }
            putJsonArray("required") { add("titles"); add("description"); add("hashtags"); add("tags") }
        }
        val config = buildJsonObject {
            put("temperature", 0.9)
            put("responseMimeType", "application/json")
            put("responseSchema", schema)
        }
        val body = textBody(null, listOf(ChatTurn("user", Prompts.youtube(game, mod, shorts, lang))), config)
        val r = post("$BASE/models/${keys.textModel.trim()}:generateContent", body)
        val text = r.collectText().ifBlank { throw GeminiException(0, r.emptyReason()) }
        return try {
            json.decodeFromString<YoutubePack>(text.removeCodeFence())
        } catch (e: Exception) {
            throw GeminiException(0, "Không đọc được JSON Gemini trả về, hãy thử lại. (${e.message?.take(120)})")
        }
    }

    // ───────────────────────── Code có cấu trúc: patch hex / sửa văn bản (để app kiểm chứng) ─────────────────────────

    private fun strS() = buildJsonObject { put("type", "STRING") }

    private fun arrS(items: JsonObject) = buildJsonObject {
        put("type", "ARRAY")
        put("items", items)
    }

    private fun objS(vararg props: Pair<String, JsonObject>, required: List<String>) = buildJsonObject {
        put("type", "OBJECT")
        put("properties", buildJsonObject { props.forEach { (k, v) -> put(k, v) } })
        put("required", buildJsonArray { required.forEach { add(it) } })
    }

    private suspend fun <T> structured(
        system: String,
        user: String,
        schema: JsonObject,
        serializer: kotlinx.serialization.KSerializer<T>,
    ): T {
        val config = buildJsonObject {
            put("temperature", 0.15)           // code: ưu tiên chính xác, không sáng tạo
            put("maxOutputTokens", 8192)
            put("responseMimeType", "application/json")
            put("responseSchema", schema)
        }
        val body = textBody(system, listOf(ChatTurn("user", user)), config)
        val r = post("$BASE/models/${keys.textModel.trim()}:generateContent", body)
        val text = r.collectText().ifBlank { throw GeminiException(0, r.emptyReason()) }
        return try {
            json.decodeFromString(serializer, text.removeCodeFence())
        } catch (e: Exception) {
            throw GeminiException(0, "Gemini trả JSON không đọc được (có thể bị cắt do quá dài). Thử rút gọn vùng dữ liệu. (${e.message?.take(100)})")
        }
    }

    /** Gemini đề xuất patch hex từ một cửa sổ hex dump; app sẽ đối chiếu `expected` với file thật trước khi ghi. */
    suspend fun hexPatches(request: String, fileName: String, arch: String, dump: String): HexPatchSuggestion {
        val patch = objS(
            "offset" to strS(), "expected" to strS(), "replacement" to strS(),
            "description" to strS(), "risk" to strS(),
            required = listOf("offset", "expected", "replacement", "description"),
        )
        val schema = objS(
            "summary" to strS(), "patches" to arrS(patch), "notes" to strS(),
            required = listOf("summary", "patches"),
        )
        val user = "File: $fileName\nKiến trúc: $arch\nYÊU CẦU: ${request.trim()}\n\nHEX DUMP (offset tuyệt đối | 16 byte/dòng):\n$dump"
        return structured(StickWar.HEX_PATCH_SYSTEM, user, schema, HexPatchSuggestion.serializer())
    }

    /** Gemini đề xuất các cặp tìm→thay cho file văn bản; app đảm bảo mỗi `find` khớp đúng 1 chỗ. */
    suspend fun textEdits(request: String, fileName: String, content: String, truncated: Boolean): TextEditSuggestion {
        val edit = objS("find" to strS(), "replace" to strS(), "description" to strS(), required = listOf("find", "replace"))
        val schema = objS("summary" to strS(), "edits" to arrS(edit), "notes" to strS(), required = listOf("summary", "edits"))
        val note = if (truncated) "\n(LƯU Ý: nội dung bên dưới đã bị cắt bớt vì quá dài; chỉ sửa những đoạn bạn nhìn thấy.)" else ""
        val user = "File: $fileName$note\nYÊU CẦU: ${request.trim()}\n\nNỘI DUNG:\n$content"
        return structured(StickWar.TEXT_EDIT_SYSTEM, user, schema, TextEditSuggestion.serializer())
    }

    // ───────────────────────── Test kết nối (không tốn quota sinh nội dung) ─────────────────────────

    /** GET /models/{model}: kiểm tra key hợp lệ + model tồn tại + model hỗ trợ phương thức nào. */
    suspend fun testModel(model: String): String {
        val key = requireKey()
        val req = Request.Builder().url("$BASE/models/${model.trim()}").header("x-goog-api-key", key).get().build()
        val r = execute(req)
        val methods = (r["supportedGenerationMethods"] as? JsonArray)?.mapNotNull { it.str() }.orEmpty()
        val name = r["displayName"].str() ?: model
        return "✔ $name • hỗ trợ: ${methods.joinToString().ifBlank { "không rõ" }}"
    }

    // ───────────────────────── HTTP ─────────────────────────

    private fun requireKey(): String =
        keys.apiKey.ifBlank { throw GeminiException(401, "Chưa nhập Gemini API key. Vào Cài đặt để dán key của bạn.") }

    private suspend fun post(url: String, body: JsonObject): JsonObject {
        val req = Request.Builder().url(url)
            .header("x-goog-api-key", requireKey())
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
        return execute(req)
    }

    private suspend fun execute(req: Request): JsonObject = withContext(Dispatchers.IO) {
        val call = client.newCall(req)
        val handle = coroutineContext[Job]!!.invokeOnCompletion { if (it != null) call.cancel() }
        try {
            call.execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                val root = runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull()
                if (!resp.isSuccessful) {
                    val msg = ((root?.get("error") as? JsonObject)?.get("message")).str() ?: text.take(300)
                    throw GeminiException(resp.code, friendly(resp.code, msg))
                }
                root ?: throw GeminiException(resp.code, "Phản hồi không phải JSON hợp lệ.")
            }
        } finally {
            handle.dispose()
        }
    }

    private fun friendly(code: Int, msg: String): String = when (code) {
        400 -> if (msg.contains("API key", true)) "API key không hợp lệ – kiểm tra lại trong Cài đặt. ($msg)" else "Yêu cầu không hợp lệ: $msg"
        401, 403 -> "Không có quyền truy cập (key sai/hết hạn, hoặc model cần bật thanh toán): $msg"
        404 -> "Không tìm thấy model/endpoint – kiểm tra tên model trong Cài đặt: $msg"
        429 -> "Vượt hạn mức (rate limit/quota). Đợi một lát hoặc kiểm tra gói API: $msg"
        in 500..599 -> "Máy chủ Gemini đang lỗi ($code), thử lại sau: $msg"
        else -> "Lỗi $code: $msg"
    }

    // ───────────────────────── JSON helpers ─────────────────────────

    private fun textBody(system: String?, turns: List<ChatTurn>, config: JsonObject?) = buildJsonObject {
        if (system != null) putJsonObject("systemInstruction") {
            putJsonArray("parts") { addJsonObject { put("text", system) } }
        }
        putJsonArray("contents") {
            turns.forEach { t ->
                addJsonObject {
                    put("role", t.role)
                    putJsonArray("parts") { addJsonObject { put("text", t.text) } }
                }
            }
        }
        if (config != null) put("generationConfig", config)
    }

    private fun JsonElement?.str(): String? = (this as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.parts(): List<JsonObject> =
        ((((this["candidates"] as? JsonArray)?.firstOrNull() as? JsonObject)
            ?.get("content") as? JsonObject)
            ?.get("parts") as? JsonArray)
            ?.mapNotNull { it as? JsonObject }.orEmpty()

    private fun JsonObject.collectText(): String =
        parts().filter { it["thought"].str() != "true" }.mapNotNull { it["text"].str() }.joinToString("")

    private fun JsonObject.emptyReason(): String {
        val block = ((this["promptFeedback"] as? JsonObject)?.get("blockReason")).str()
        val finish = (((this["candidates"] as? JsonArray)?.firstOrNull() as? JsonObject)?.get("finishReason")).str()
        return when {
            block != null -> "Prompt bị bộ lọc an toàn chặn ($block). Hãy diễn đạt lại."
            finish != null && finish != "STOP" -> "Model dừng với lý do: $finish."
            else -> "Model không trả về nội dung."
        }
    }

    private fun String.removeCodeFence(): String =
        trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()

    private companion object {
        const val BASE = "https://generativelanguage.googleapis.com/v1beta"
    }
}
