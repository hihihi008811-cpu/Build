package com.modstudio.app.data.modpack

import com.modstudio.app.data.apk.ApkWorkspaceManager
import com.modstudio.app.data.apk.Workspace
import com.modstudio.app.data.hex.HexEditorEngine
import com.modstudio.app.data.hex.HexPattern
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.RandomAccessFile

/**
 * Một bản vá hex CÓ KIỂM CHỨNG: chỉ được ghi khi các byte hiện có tại `offset` đúng bằng `expected`.
 * Nhờ vậy cùng một "công thức" dùng được cho mod dạng .zip, và Gemini không thể bắt app ghi bừa
 * lên vị trí nó đoán sai.
 *
 * @param file        đường dẫn tương đối trong APK, vd "lib/arm64-v8a/libgame.so"
 * @param expected    hex các byte phải đang có ở offset (cho phép `??` làm wildcard)
 * @param replacement hex byte mới, cùng độ dài với `expected` (`??` = giữ nguyên byte đó)
 */
@Serializable
data class HexPatch(
    val file: String,
    val offset: Long,
    val expected: String,
    val replacement: String,
    val description: String = "",
)

enum class PatchStatus(val label: String) {
    READY("Sẵn sàng"),
    RELOCATED("Đã dò lại vị trí"),
    ALREADY_APPLIED("Đã áp dụng từ trước"),
    APPLIED("Đã áp dụng"),
    MISMATCH("Byte không khớp"),
    FILE_MISSING("Không có file"),
    OUT_OF_RANGE("Ngoài phạm vi file"),
    INVALID("Không hợp lệ"),
}

/** Kết quả kiểm chứng một patch; `offset` là vị trí sẽ ghi thật (có thể khác patch.offset nếu RELOCATED). */
data class PatchCheck(
    val patch: HexPatch,
    val status: PatchStatus,
    val offset: Long,
    val detail: String = "",
) {
    val applicable: Boolean get() = status == PatchStatus.READY || status == PatchStatus.RELOCATED
}

@Serializable
data class TextEdit(val find: String, val replace: String, val description: String = "")

enum class EditState(val label: String) {
    OK("Khớp 1 vị trí"),
    NOT_FOUND("Không tìm thấy đoạn cần sửa"),
    AMBIGUOUS("Xuất hiện nhiều lần – không rõ sửa chỗ nào"),
    EMPTY("Đoạn cần tìm bị trống"),
}

data class TextEditCheck(val edit: TextEdit, val state: EditState)

/** Kiểm chứng + áp dụng sửa văn bản kiểu "tìm đúng 1 chỗ rồi thay" (không để AI viết lại cả file). */
object TextEdits {

    fun applyAll(text: String, edits: List<TextEdit>): Pair<String, List<TextEditCheck>> {
        var cur = text
        val checks = ArrayList<TextEditCheck>()
        for (e in edits) {
            if (e.find.isEmpty()) {
                checks += TextEditCheck(e, EditState.EMPTY)
                continue
            }
            // File CRLF nhưng AI trả LF -> thử thêm biến thể CRLF.
            val variants = listOf(e.find to e.replace, e.find.replace("\n", "\r\n") to e.replace.replace("\n", "\r\n"))
            var state = EditState.NOT_FOUND
            for ((f, r) in variants) {
                val n = count(cur, f)
                if (n == 1) {
                    val at = cur.indexOf(f)
                    cur = cur.substring(0, at) + r + cur.substring(at + f.length)
                    state = EditState.OK
                    break
                }
                if (n > 1) state = EditState.AMBIGUOUS
            }
            checks += TextEditCheck(e, state)
        }
        return cur to checks
    }

    /** Đếm tối đa 2 lần xuất hiện (chỉ cần biết 0 / 1 / nhiều). */
    private fun count(text: String, s: String): Int {
        var n = 0
        var i = text.indexOf(s)
        while (i >= 0 && n < 2) {
            n++
            i = text.indexOf(s, i + s.length)
        }
        return n
    }
}

class PatchEngine(private val workspace: ApkWorkspaceManager) {

    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = true }

    // ═════════════════════════ Đường dẫn ═════════════════════════

    /** Chuẩn hoá đường dẫn tương đối và chặn thoát khỏi `src/` (zip-slip). */
    fun resolve(ws: Workspace, rel: String): File? {
        val clean = rel.replace('\\', '/').trim().trimStart('/')
        if (clean.isEmpty() || clean.split('/').any { it == ".." }) return null
        val f = File(ws.src, clean).canonicalFile
        val root = ws.src.canonicalFile.path + File.separator
        return if (f.path.startsWith(root)) f else null
    }

    // ═════════════════════════ Kiểm chứng ═════════════════════════

    suspend fun verify(ws: Workspace, patches: List<HexPatch>): List<PatchCheck> =
        withContext(Dispatchers.IO) { patches.map { check(ws, it) } }

    private fun check(ws: Workspace, p: HexPatch): PatchCheck {
        val exp = HexPattern.parseHex(p.expected)
            ?: return PatchCheck(p, PatchStatus.INVALID, p.offset, "'expected' không phải chuỗi hex hợp lệ")
        val rep = HexPattern.parseHex(p.replacement)
            ?: return PatchCheck(p, PatchStatus.INVALID, p.offset, "'replacement' không phải chuỗi hex hợp lệ")
        if (exp.size != rep.size) {
            return PatchCheck(p, PatchStatus.INVALID, p.offset, "Độ dài khác nhau (${exp.size} ≠ ${rep.size} byte)")
        }
        if (exp.size == 0 || exp.size > MAX_PATCH) {
            return PatchCheck(p, PatchStatus.INVALID, p.offset, "Độ dài patch phải từ 1 đến $MAX_PATCH byte")
        }
        if (fixedCount(exp) == 0) {
            return PatchCheck(p, PatchStatus.INVALID, p.offset, "'expected' toàn wildcard nên không thể kiểm chứng")
        }
        val f = resolve(ws, p.file)?.takeIf { it.isFile }
            ?: return PatchCheck(p, PatchStatus.FILE_MISSING, p.offset, "Không có file ${p.file} trong APK đang mở")

        val len = f.length()
        if (p.offset >= 0 && p.offset + exp.size <= len) {
            val cur = RandomAccessFile(f, "r").use { readAt(it, p.offset, exp.size) }
            if (matches(cur, exp)) return PatchCheck(p, PatchStatus.READY, p.offset)
            if (matches(cur, rep)) return PatchCheck(p, PatchStatus.ALREADY_APPLIED, p.offset)
        }

        // Offset lệch (khác phiên bản game?) -> thử định vị lại bằng chính mẫu byte, chỉ nhận nếu duy nhất.
        if (fixedCount(exp) >= MIN_SIGNATURE) {
            val hits = HexEditorEngine(f).use { it.findAll(exp, limit = 3) }
            if (hits.size == 1) {
                return PatchCheck(
                    p, PatchStatus.RELOCATED, hits[0],
                    "Offset khai báo không khớp; mẫu byte chỉ có đúng 1 vị trí ở 0x%X".format(hits[0]),
                )
            }
            if (hits.size > 1) {
                return PatchCheck(p, PatchStatus.MISMATCH, p.offset, "Mẫu byte xuất hiện nhiều lần nên không thể tự định vị")
            }
        }
        if (p.offset < 0 || p.offset + exp.size > len) {
            return PatchCheck(p, PatchStatus.OUT_OF_RANGE, p.offset, "Offset 0x%X vượt quá kích thước file (%d byte)".format(p.offset, len))
        }
        val cur = RandomAccessFile(f, "r").use { readAt(it, p.offset, exp.size) }
        return PatchCheck(p, PatchStatus.MISMATCH, p.offset, "Thực tế: ${hex(cur)} • Mong đợi: ${p.expected.trim()}")
    }

    // ═════════════════════════ Áp dụng ═════════════════════════

    /** Chỉ ghi các patch `applicable`; mỗi file được backup một lần và kiểm tra lại ngay trước khi ghi. */
    suspend fun apply(ws: Workspace, checks: List<PatchCheck>): List<PatchCheck> = withContext(Dispatchers.IO) {
        val out = checks.toMutableList()
        val byFile = checks.withIndex().filter { it.value.applicable }.groupBy { it.value.patch.file }
        for ((rel, items) in byFile) {
            val f = resolve(ws, rel)?.takeIf { it.isFile }
            if (f == null) {
                for (it in items) out[it.index] = it.value.copy(status = PatchStatus.FILE_MISSING)
                continue
            }
            workspace.backupOnce(ws, f)
            RandomAccessFile(f, "rw").use { raf ->
                for (item in items) {
                    val c = item.value
                    val exp = HexPattern.parseHex(c.patch.expected) ?: continue
                    val rep = HexPattern.parseHex(c.patch.replacement) ?: continue
                    val cur = readAt(raf, c.offset, exp.size)
                    if (!matches(cur, exp)) {
                        out[item.index] = c.copy(status = PatchStatus.MISMATCH, detail = "File đã thay đổi trong lúc áp dụng")
                        continue
                    }
                    val buf = ByteArray(rep.size) { i -> if (rep.mask[i]) rep.bytes[i] else cur[i] }
                    raf.seek(c.offset)
                    raf.write(buf)
                    out[item.index] = c.copy(status = PatchStatus.APPLIED)
                }
                raf.fd.sync()
            }
        }
        recordApplied(ws, out.filter { it.status == PatchStatus.APPLIED })
        out
    }

    // ═════════════════════════ Nhật ký patch (để xuất vào mod .zip) ═════════════════════════

    private fun recipesFile(ws: Workspace) = File(ws.root, "recipes.json")

    fun loadRecipes(ws: Workspace): List<HexPatch> =
        runCatching { json.decodeFromString<List<HexPatch>>(recipesFile(ws).readText()) }.getOrDefault(emptyList())

    private fun recordApplied(ws: Workspace, applied: List<PatchCheck>) {
        if (applied.isEmpty()) return
        val all = loadRecipes(ws).toMutableList()
        for (c in applied) {
            val rel = c.patch.file.replace('\\', '/').trim().trimStart('/')
            all.removeAll { it.file == rel && it.offset == c.offset }
            all += c.patch.copy(file = rel, offset = c.offset)
        }
        recipesFile(ws).writeText(json.encodeToString(all))
    }

    fun clearRecipes(ws: Workspace) { recipesFile(ws).delete() }

    /**
     * File `current` có khác `backup` CHỈ ở những vùng mà [recipes] mô tả, và các vùng đó đang đúng
     * giá trị `replacement`? Nếu có thì mod chỉ cần chứa công thức (vài chục byte) thay vì cả file .so hàng chục MB.
     */
    fun coveredBy(backup: File, current: File, recipes: List<HexPatch>): Boolean {
        if (backup.length() != current.length()) return false
        val ranges = ArrayList<LongRange>()
        for (r in recipes) {
            val rep = HexPattern.parseHex(r.replacement) ?: return false
            ranges += r.offset until (r.offset + rep.size)
        }
        ranges.sortBy { it.first }

        // 1) mọi byte khác nhau phải nằm trong một vùng patch
        val a = ByteArray(BUF)
        val b = ByteArray(BUF)
        var pos = 0L
        var ri = 0
        backup.inputStream().buffered(BUF).use { ia ->
            current.inputStream().buffered(BUF).use { ib ->
                while (true) {
                    val na = ia.readNBytesCompat(a)
                    val nb = ib.readNBytesCompat(b)
                    if (na != nb) return false
                    if (na <= 0) break
                    for (i in 0 until na) {
                        if (a[i] != b[i]) {
                            val idx = pos + i
                            while (ri < ranges.size && ranges[ri].last < idx) ri++
                            if (ri >= ranges.size || idx < ranges[ri].first) return false
                        }
                    }
                    pos += na
                }
            }
        }
        // 2) mỗi vùng patch đang mang đúng giá trị replacement (không phải bản cũ/stale)
        RandomAccessFile(current, "r").use { raf ->
            for (r in recipes) {
                val rep = HexPattern.parseHex(r.replacement) ?: return false
                if (r.offset < 0 || r.offset + rep.size > raf.length()) return false
                if (!matches(readAt(raf, r.offset, rep.size), rep)) return false
            }
        }
        return true
    }

    // ═════════════════════════ Helpers ═════════════════════════

    private fun java.io.InputStream.readNBytesCompat(buf: ByteArray): Int {
        var total = 0
        while (total < buf.size) {
            val n = read(buf, total, buf.size - total)
            if (n < 0) break
            total += n
        }
        return total
    }

    private fun readAt(raf: RandomAccessFile, offset: Long, len: Int): ByteArray {
        val b = ByteArray(len)
        raf.seek(offset)
        raf.readFully(b)
        return b
    }

    private fun matches(data: ByteArray, p: HexPattern): Boolean {
        if (data.size < p.size) return false
        for (i in 0 until p.size) if (p.mask[i] && data[i] != p.bytes[i]) return false
        return true
    }

    private fun fixedCount(p: HexPattern): Int = p.mask.count { it }

    private fun hex(b: ByteArray): String = b.joinToString(" ") { "%02X".format(it) }

    companion object {
        const val MAX_PATCH = 64
        const val MIN_SIGNATURE = 6   // cần ít nhất 6 byte cố định thì mới tin việc dò lại vị trí
        private const val BUF = 64 * 1024

        /** "0x1A40" hoặc "1A40" (không tiền tố = hex, giống cột offset của hex editor). */
        fun parseOffset(s: String): Long? {
            val t = s.trim().removePrefix("0x").removePrefix("0X").replace("_", "")
            if (t.isEmpty()) return null
            return t.toLongOrNull(16)
        }
    }
}
