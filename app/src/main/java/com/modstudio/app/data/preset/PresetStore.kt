package com.modstudio.app.data.preset

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

@Serializable data class Bookmark(val label: String, val path: String)
@Serializable data class HexSnippet(val label: String, val hex: String, val note: String = "")
@Serializable
data class GamePreset(
    val game: String,
    val bookmarks: List<Bookmark> = emptyList(),
    val snippets: List<HexSnippet> = emptyList(),
    val notes: String = "",
)

private fun defaultPreset() = GamePreset(
    game = "Stick War: Legacy",
    snippets = listOf(
        HexSnippet("ARM32: return 0", "00 00 A0 E3 1E FF 2F E1", "MOV R0,#0 ; BX LR – đặt ở đầu hàm để hàm trả về 0/false"),
        HexSnippet("ARM32: return 1", "01 00 A0 E3 1E FF 2F E1", "MOV R0,#1 ; BX LR"),
        HexSnippet("ARM64: return 0", "00 00 80 D2 C0 03 5F D6", "MOV X0,#0 ; RET"),
        HexSnippet("ARM64: return 1", "20 00 80 D2 C0 03 5F D6", "MOV X0,#1 ; RET"),
    ),
    notes = "Ghi chú phiên bản mod, offset đã kiểm chứng, lỗi gặp phải…",
)

/** Bookmark file hay sửa, hex snippet thường dùng và ghi chú phiên bản. Lưu JSON trong filesDir. */
class PresetStore(context: Context) {
    private val file = File(context.filesDir, "presets.json")
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true; encodeDefaults = true }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var saveJob: Job? = null

    private val _preset = MutableStateFlow(load())
    val preset: StateFlow<GamePreset> = _preset.asStateFlow()

    private fun load(): GamePreset =
        runCatching { json.decodeFromString<GamePreset>(file.readText()) }.getOrElse { defaultPreset() }

    fun update(transform: (GamePreset) -> GamePreset) {
        _preset.update(transform)
        saveJob?.cancel()
        saveJob = scope.launch {
            delay(400) // gom nhiều lần gõ phím thành 1 lần ghi
            file.writeText(json.encodeToString(_preset.value))
        }
    }

    fun setGame(name: String) = update { it.copy(game = name) }
    fun setNotes(text: String) = update { it.copy(notes = text) }

    fun addBookmark(label: String, path: String) = update { p ->
        if (p.bookmarks.any { it.path == path }) p else p.copy(bookmarks = p.bookmarks + Bookmark(label, path))
    }

    fun removeBookmark(path: String) = update { p -> p.copy(bookmarks = p.bookmarks.filterNot { it.path == path }) }
    fun addSnippet(s: HexSnippet) = update { it.copy(snippets = it.snippets + s) }
    fun removeSnippet(index: Int) = update { p -> p.copy(snippets = p.snippets.filterIndexed { i, _ -> i != index }) }
}
