package com.modstudio.app.data.hex

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import java.util.TreeMap

/** Mẫu tìm kiếm: bytes + mask (false = wildcard `??`). */
class HexPattern(val bytes: ByteArray, val mask: BooleanArray) {
    val size: Int get() = bytes.size

    companion object {
        /** "00 00 A0 E3 ?? FF", "0x0000A0E3", "00,00,A0" ... -> null nếu sai định dạng. */
        fun parseHex(input: String): HexPattern? {
            val clean = input.replace("0x", "", ignoreCase = true).filter { !it.isWhitespace() && it != ',' }
            if (clean.isEmpty() || clean.length % 2 != 0) return null
            val n = clean.length / 2
            val bytes = ByteArray(n)
            val mask = BooleanArray(n)
            for (i in 0 until n) {
                val pair = clean.substring(2 * i, 2 * i + 2)
                if (pair == "??" || pair == "**") continue
                val v = pair.toIntOrNull(16) ?: return null
                bytes[i] = v.toByte()
                mask[i] = true
            }
            return HexPattern(bytes, mask)
        }

        fun ascii(text: String, utf16: Boolean = false): HexPattern? {
            if (text.isEmpty()) return null
            val b = if (utf16) text.toByteArray(Charsets.UTF_16LE) else text.toByteArray(Charsets.UTF_8)
            return HexPattern(b, BooleanArray(b.size) { true })
        }
    }
}

/**
 * Đọc/ghi file nhị phân theo trang bằng RandomAccessFile – không bao giờ nạp cả file vào RAM.
 * Sửa đổi được giữ trong `pending` (có undo) và chỉ ghi xuống đĩa khi [commit].
 * Đây là *patcher*: kích thước file không đổi (không chèn/xoá byte).
 */
class HexEditorEngine(val file: File, val pageSize: Int = 4096) : Closeable {

    private val raf = RandomAccessFile(file, "rw")
    val length: Long = raf.length()
    val pageCount: Int get() = ((length + pageSize - 1) / pageSize).toInt().coerceAtLeast(1)

    private val pending = TreeMap<Long, Byte>()
    private val undo = ArrayDeque<Pair<Long, Byte?>>()
    val pendingCount: Int @Synchronized get() = pending.size

    @Synchronized
    fun readPage(page: Int): ByteArray = read(page.toLong() * pageSize, pageSize)

    /** Đọc `len` byte từ `offset`, đã áp các sửa đổi chưa ghi. */
    @Synchronized
    fun read(offset: Long, len: Int): ByteArray {
        if (offset < 0 || offset >= length) return ByteArray(0)
        val n = minOf(len.toLong(), length - offset).toInt()
        val buf = ByteArray(n)
        raf.seek(offset)
        raf.readFully(buf)
        if (pending.isNotEmpty()) {
            for ((k, v) in pending.subMap(offset, offset + n)) buf[(k - offset).toInt()] = v
        }
        return buf
    }

    @Synchronized
    fun isPending(offset: Long): Boolean = pending.containsKey(offset)

    @Synchronized
    fun poke(offset: Long, value: Byte) {
        require(offset in 0 until length) { "Offset ngoài phạm vi file" }
        raf.seek(offset)
        val original = raf.readByte()
        undo.addLast(offset to pending[offset])
        if (value == original) pending.remove(offset) else pending[offset] = value
    }

    /** Ghi chuỗi byte; byte có mask=false (wildcard) được giữ nguyên. Trả về số byte đã đặt. */
    @Synchronized
    fun patch(offset: Long, pattern: HexPattern): Int {
        require(offset >= 0 && offset + pattern.size <= length) { "Vượt quá cuối file (${length} byte)" }
        var n = 0
        for (i in 0 until pattern.size) if (pattern.mask[i]) { poke(offset + i, pattern.bytes[i]); n++ }
        return n
    }

    @Synchronized
    fun undoLast(): Boolean {
        val (offset, prev) = undo.removeLastOrNull() ?: return false
        if (prev == null) pending.remove(offset) else pending[offset] = prev
        return true
    }

    @Synchronized
    fun discard() { pending.clear(); undo.clear() }

    /** Ghi các sửa đổi xuống đĩa, gom byte liên tiếp thành từng đoạn. @return số byte đã ghi. */
    @Synchronized
    fun commit(): Int {
        val total = pending.size
        var runStart = -1L
        var next = -1L
        val run = ByteArrayOutputStream()
        fun flush() {
            if (runStart >= 0) {
                raf.seek(runStart)
                raf.write(run.toByteArray())
                run.reset()
                runStart = -1L
            }
        }
        for ((offset, v) in pending) {
            if (offset != next) { flush(); runStart = offset }
            run.write(v.toInt())
            next = offset + 1
        }
        flush()
        raf.fd.sync()
        pending.clear(); undo.clear()
        return total
    }

    /**
     * Tìm tất cả vị trí khớp (tối đa `limit`), quét theo khối 1 MB có phần chồng lấn
     * nên khớp nằm giữa 2 khối không bị sót. Phù hợp file hàng trăm MB.
     */
    fun findAll(
        p: HexPattern,
        limit: Int = 500,
        isActive: () -> Boolean = { true },
        onProgress: (Float) -> Unit = {},
    ): List<Long> {
        if (p.size == 0) return emptyList()
        val result = ArrayList<Long>()
        val chunk = 1 shl 20
        var pos = 0L
        while (pos < length && result.size < limit && isActive()) {
            val data = read(pos, chunk + p.size - 1)
            var i = 0
            val last = data.size - p.size
            while (i <= last && result.size < limit) {
                if (matches(data, i, p)) result += pos + i
                i++
            }
            pos += chunk
            onProgress((pos.toFloat() / length).coerceAtMost(1f))
        }
        return result
    }

    private fun matches(data: ByteArray, at: Int, p: HexPattern): Boolean {
        for (j in 0 until p.size) if (p.mask[j] && data[at + j] != p.bytes[j]) return false
        return true
    }

    @Synchronized
    override fun close() { raf.close() }
}

/** `00000010  7F 45 4C 46 …  |.ELF…|` – dùng cho hiển thị và làm ngữ cảnh gửi AI. */
fun hexDump(start: Long, bytes: ByteArray): String = buildString {
    var i = 0
    while (i < bytes.size) {
        val n = minOf(16, bytes.size - i)
        append("%08X  ".format(start + i))
        for (j in 0 until 16) append(if (j < n) "%02X ".format(bytes[i + j]) else "   ")
        append(" |")
        for (j in 0 until n) {
            val b = bytes[i + j].toInt() and 0xFF
            append(if (b in 32..126) b.toChar() else '.')
        }
        append("|\n")
        i += 16
    }
}
