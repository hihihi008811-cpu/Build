package com.modstudio.app.data.stickwar

import com.modstudio.app.data.apk.Workspace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile

/*
 * MOD STICK WAR: LEGACY (bản thường từ CH Play)
 *
 * Người dùng chỉ chọn "tính năng muốn mod". App tự làm 3 việc mà trước đây phải làm tay bằng hex:
 *   1. Dò trong APK xem file nào có chứa từ khoá liên quan (gold, cost, damage…).
 *   2. Ghi nhớ vài vị trí xuất hiện từ khoá đó trong file.
 *   3. Gửi vùng dữ liệu quanh vị trí cho Gemini; Gemini chỉ được đề xuất, còn việc GHI chỉ xảy ra khi
 *      byte/đoạn text thật trong file khớp 100% với phần Gemini nói đang có (PatchEngine / TextEdits).
 *
 * LƯU Ý TRUNG THỰC: app không biết trước cấu trúc dữ liệu của từng phiên bản game. Vì vậy mọi thứ ở đây là
 * "dò theo từ khoá + kiểm chứng byte", không phải bảng offset cố định. Có hiệu lực trong game hay không
 * thì phải cài và chơi thử.
 */

data class StickWarFeature(
    val id: String,
    val title: String,
    val summary: String,
    /** Câu yêu cầu gửi cho Gemini. */
    val request: String,
    /** Từ khoá (>= 3 ký tự, không phân biệt hoa/thường) để dò file và vị trí. */
    val keywords: List<String>,
)

enum class UnityBackend(val label: String) {
    IL2CPP("Unity IL2CPP (mã nằm trong libil2cpp.so)"),
    MONO("Unity Mono (mã nằm trong Assembly-CSharp.dll)"),
    UNKNOWN("Chưa nhận ra kiểu build"),
}

/**
 * Một file ứng viên có chứa từ khoá.
 * @param text   true nếu là file văn bản (sửa bằng cặp tìm→thay, an toàn hơn)
 * @param spots  vài vị trí (offset byte) xuất hiện từ khoá, đã giãn cách nhau, theo thứ tự trong file
 */
data class Candidate(
    val file: File,
    val rel: String,
    val size: Long,
    val text: Boolean,
    val score: Int,
    val spots: List<Long>,
)

object StickWarMods {

    /** Package của Stick War: Legacy trên CH Play là com.maxgames.stickwarlegacy – chỉ cần chứa "stickwar". */
    private val PACKAGE_HINTS = listOf("stickwar", "stick_war")

    fun isStickWar(ws: Workspace): Boolean {
        val pkg = ws.meta.packageName.lowercase()
        val name = ws.meta.appName.lowercase().replace(" ", "")
        return PACKAGE_HINTS.any { pkg.contains(it) } || name.contains("stickwar")
    }

    val features: List<StickWarFeature> = listOf(
        StickWarFeature(
            id = "gold_start",
            title = "Vàng khởi đầu lớn",
            summary = "Mỗi trận bắt đầu với rất nhiều vàng.",
            request = "Tăng lượng VÀNG khởi đầu mỗi trận lên rất lớn (ví dụ 99999) nếu dữ liệu có giá trị vàng khởi đầu.",
            keywords = listOf("startgold", "startinggold", "gold", "money"),
        ),
        StickWarFeature(
            id = "mana",
            title = "Mana nhiều & hồi nhanh",
            summary = "Magikill thoải mái dùng phép.",
            request = "Tăng MANA khởi đầu/tối đa hoặc tốc độ hồi mana nếu dữ liệu có các giá trị này.",
            keywords = listOf("mana", "magic", "spellpower"),
        ),
        StickWarFeature(
            id = "unit_cost",
            title = "Lính rẻ",
            summary = "Giá huấn luyện lính thấp (hoặc 0).",
            request = "Giảm GIÁ huấn luyện các loại lính xuống rất thấp (hoặc 0) nếu dữ liệu có giá của lính.",
            keywords = listOf("cost", "price", "train", "recruit"),
        ),
        StickWarFeature(
            id = "population",
            title = "Dân số quân lớn hơn",
            summary = "Giới hạn số lính cùng lúc cao hơn.",
            request = "Tăng GIỚI HẠN DÂN SỐ quân (số lính tối đa cùng lúc) nếu dữ liệu có giá trị này.",
            keywords = listOf("population", "maxunits", "supply", "armysize"),
        ),
        StickWarFeature(
            id = "health",
            title = "Lính trâu hơn",
            summary = "Máu của lính nhiều hơn.",
            request = "Tăng MÁU (health) của lính phe người chơi lên gấp đôi hoặc hơn nếu dữ liệu có giá trị máu của từng loại lính.",
            keywords = listOf("health", "hitpoints", "maxhp", "life"),
        ),
        StickWarFeature(
            id = "damage",
            title = "Sát thương cao",
            summary = "Lính đánh đau hơn.",
            request = "Tăng SÁT THƯƠNG (damage) của lính phe người chơi lên gấp đôi hoặc hơn nếu dữ liệu có giá trị sát thương.",
            keywords = listOf("damage", "attack", "dmg"),
        ),
        StickWarFeature(
            id = "miner",
            title = "Đào vàng nhanh",
            summary = "Miner đào được nhiều vàng hơn mỗi lượt.",
            request = "Tăng lượng vàng Miner đào mỗi lượt hoặc tốc độ đào vàng nếu dữ liệu có giá trị này.",
            keywords = listOf("miner", "mining", "goldrate", "goldpertrip"),
        ),
        StickWarFeature(
            id = "statue",
            title = "Tượng thần bền hơn",
            summary = "Tượng nhà chính nhiều máu hơn.",
            request = "Tăng MÁU của tượng thần (statue/base) phe người chơi nếu dữ liệu có giá trị này.",
            keywords = listOf("statue", "basehealth", "base"),
        ),
    )

    /** Từ khoá chung cho ô "yêu cầu khác" (người dùng tự mô tả). */
    val genericKeywords = listOf("gold", "mana", "cost", "damage", "health", "population", "miner", "speed")

    /** Dặn Gemini rằng vùng hex là dữ liệu chứ không phải mã máy. */
    const val DATA_ARCH = "Dữ liệu (không phải mã máy)"
    const val DATA_HINT =
        "LƯU Ý: vùng hex này là dữ liệu cấu hình/serialize của game Unity, KHÔNG phải mã máy. " +
            "Chuỗi chữ trong dump là tên khoá; giá trị số (int32 hoặc float, little-endian) thường nằm ngay trước hoặc sau tên khoá. " +
            "Chỉ đổi số bạn chắc chắn là giá trị cần sửa, giữ nguyên độ dài. " +
            "Nếu không chắc số nào là giá trị đó, trả patches rỗng và nói rõ trong notes."

    // ═════════════════════════ Nhận diện kiểu build Unity ═════════════════════════

    fun detectBackend(ws: Workspace): UnityBackend {
        val metadata = File(ws.src, "assets/bin/Data/Managed/Metadata/global-metadata.dat").isFile
        val lib = File(ws.src, "lib")
        val il2cppLib = lib.isDirectory && lib.walkTopDown().maxDepth(2).any { it.isFile && it.name == "libil2cpp.so" }
        if (metadata || il2cppLib) return UnityBackend.IL2CPP
        if (File(ws.src, "assets/bin/Data/Managed/Assembly-CSharp.dll").isFile) return UnityBackend.MONO
        return UnityBackend.UNKNOWN
    }

    // ═════════════════════════ Dò file + vị trí ═════════════════════════

    /**
     * Duyệt `src/` và trả về tối đa [maxResults] file chứa từ khoá, tốt nhất trước.
     * Bỏ qua mã máy (.so/.dex/.dll), ảnh, âm thanh và metadata IL2CPP vì vá những thứ đó theo từ khoá là vô nghĩa.
     */
    suspend fun findCandidates(ws: Workspace, keywords: List<String>, maxResults: Int = 6): List<Candidate> =
        withContext(Dispatchers.IO) {
            val kws = keywords.map { it.trim().lowercase() }
                .filter { it.length >= 3 && it.all { ch -> ch.code < 128 } }
                .distinct()
                .map { it.toByteArray(Charsets.US_ASCII) }
            if (kws.isEmpty()) return@withContext emptyList()

            val found = ArrayList<Candidate>()
            var seen = 0
            var budget = MAX_TOTAL_BYTES
            for (f in ws.src.walkTopDown()) {
                ensureActive()
                if (!f.isFile) continue
                val rel = ws.rel(f)
                if (skip(rel, f)) continue
                if (++seen > MAX_FILES) break
                budget -= f.length()
                if (budget < 0) break

                val hits = scanFile(f, kws) { isActive }
                val contentScore = hits.counts.sumOf { minOf(it, 5) }
                if (contentScore == 0) continue
                val lowerRel = rel.lowercase()
                val nameBonus = kws.count { lowerRel.contains(String(it, Charsets.US_ASCII)) } * 8
                val isText = looksText(f)
                found += Candidate(
                    file = f, rel = rel, size = f.length(), text = isText,
                    score = contentScore + nameBonus + (if (isText) 4 else 0),
                    spots = hits.spots,
                )
            }
            found.sortedWith(compareByDescending<Candidate> { it.score }.thenBy { it.size }).take(maxResults)
        }

    private fun skip(rel: String, f: File): Boolean {
        val lower = rel.lowercase()
        if (lower.startsWith("meta-inf/") || lower.startsWith("res/") || lower.startsWith("lib/")) return true
        if (lower.endsWith(".ms_tmp") || lower == "androidmanifest.xml") return true
        if (lower.endsWith("global-metadata.dat")) return true
        if (f.extension.lowercase() in SKIP_EXT) return true
        val len = f.length()
        return len == 0L || len > MAX_FILE_BYTES
    }

    private fun looksText(f: File): Boolean = runCatching {
        f.inputStream().use { i ->
            val b = ByteArray(4096)
            val n = i.read(b).coerceAtLeast(0)
            n > 0 && (0 until n).none { b[it] == 0.toByte() }
        }
    }.getOrDefault(false)

    private class Hits(val counts: IntArray, val spots: List<Long>)

    /** Quét 1 lượt theo khối 1 MB (có phần chồng lấn), không phân biệt hoa/thường ASCII, nhiều từ khoá cùng lúc. */
    private fun scanFile(f: File, kws: List<ByteArray>, active: () -> Boolean): Hits {
        val counts = IntArray(kws.size)
        val spots = ArrayList<Long>()
        val firstBytes = BooleanArray(256)
        for (k in kws) firstBytes[k[0].toInt() and 0xFF] = true
        val maxLen = kws.maxOf { it.size }
        val chunk = 1 shl 20
        try {
            RandomAccessFile(f, "r").use { raf ->
                val len = raf.length()
                val buf = ByteArray(chunk + maxLen - 1)
                var pos = 0L
                while (pos < len && active()) {
                    val n = minOf(buf.size.toLong(), len - pos).toInt()
                    raf.seek(pos)
                    raf.readFully(buf, 0, n)
                    val limit = minOf(chunk, n)
                    var i = 0
                    while (i < limit) {
                        var b = buf[i].toInt() and 0xFF
                        if (b in 65..90) b += 32
                        if (firstBytes[b]) {
                            for (ki in kws.indices) {
                                val k = kws[ki]
                                if (i + k.size > n) continue
                                var j = 0
                                while (j < k.size) {
                                    var c = buf[i + j].toInt() and 0xFF
                                    if (c in 65..90) c += 32
                                    if (c != (k[j].toInt() and 0xFF)) break
                                    j++
                                }
                                if (j == k.size) {
                                    counts[ki]++
                                    val at = pos + i
                                    if (spots.size < MAX_SPOTS && (spots.isEmpty() || at - spots[spots.size - 1] > SPOT_GAP)) spots += at
                                }
                            }
                        }
                        i++
                    }
                    pos += chunk
                }
            }
        } catch (e: java.io.IOException) {
            // File đọc lỗi giữa chừng: dùng phần đã quét được.
        }
        return Hits(counts, spots)
    }

    private const val MAX_FILES = 4000
    private const val MAX_FILE_BYTES = 256L * 1024 * 1024
    private const val MAX_TOTAL_BYTES = 800L * 1024 * 1024
    private const val MAX_SPOTS = 10
    private const val SPOT_GAP = 512L

    private val SKIP_EXT = setOf(
        "so", "dex", "arsc", "dll", "png", "webp", "jpg", "jpeg", "gif", "ogg", "mp3", "wav", "mp4",
        "ttf", "otf", "ktx", "pvr", "kotlin_module", "version",
    )
}
