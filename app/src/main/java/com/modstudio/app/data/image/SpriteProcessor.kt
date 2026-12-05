package com.modstudio.app.data.image

import android.graphics.Bitmap
import kotlin.math.sqrt

/**
 * Gemini trả ảnh không có kênh alpha. Với sprite game ta cần nền trong suốt và đúng hình dáng gốc,
 * nên xử lý hậu kỳ tại máy:
 *  - [chromaKey]: bảo Gemini vẽ nền magenta #FF00FF rồi xoá màu đó thành trong suốt (có làm mềm viền).
 *  - [lockAlpha]: lấy màu từ ảnh mới nhưng giữ NGUYÊN kênh alpha (viền/silhouette) của sprite gốc,
 *    nên nhân vật mới khớp khung hình cũ, game không bị lệch hitbox/animation.
 *
 * Xử lý theo dải 128 hàng để không phải cấp phát mảng pixel cho cả ảnh lớn.
 */
object SpriteProcessor {

    const val KEY_MAGENTA: Int = 0xFFFF00FF.toInt()
    private const val BAND = 128
    private const val MAX_PIXELS = 8192L * 8192L

    fun chromaKey(src: Bitmap, key: Int = KEY_MAGENTA, tolerance: Int = 90): Bitmap {
        require(src.width.toLong() * src.height <= MAX_PIXELS) { "Ảnh quá lớn để xử lý trên máy" }
        val w = src.width
        val h = src.height
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val kr = (key shr 16) and 0xFF
        val kg = (key shr 8) and 0xFF
        val kb = key and 0xFF
        val soft = tolerance * 1.7f
        val buf = IntArray(w * BAND)
        var y = 0
        while (y < h) {
            val rows = minOf(BAND, h - y)
            src.getPixels(buf, 0, w, 0, y, w, rows)
            for (i in 0 until w * rows) {
                val p = buf[i]
                var r = (p shr 16) and 0xFF
                var g = (p shr 8) and 0xFF
                var b = p and 0xFF
                var a = (p ushr 24) and 0xFF
                val dr = r - kr
                val dg = g - kg
                val db = b - kb
                val d = sqrt((dr * dr + dg * dg + db * db).toFloat())
                if (d <= tolerance) {
                    a = 0
                } else if (d < soft) {
                    // vùng chuyển tiếp: nửa trong suốt + khử viền hồng
                    val t = (d - tolerance) / (soft - tolerance)
                    a = (a * t).toInt().coerceIn(0, 255)
                    val spill = (minOf(r, b) - g).coerceAtLeast(0)
                    r = (r - spill).coerceIn(0, 255)
                    b = (b - spill).coerceIn(0, 255)
                }
                buf[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
            }
            out.setPixels(buf, 0, w, 0, y, w, rows)
            y += rows
        }
        return out
    }

    /** Kết quả có kích thước = `original`; RGB lấy từ `fresh` (co giãn nếu khác cỡ), alpha lấy từ `original`. */
    fun lockAlpha(fresh: Bitmap, original: Bitmap): Bitmap {
        val w = original.width
        val h = original.height
        require(w.toLong() * h <= MAX_PIXELS) { "Ảnh quá lớn để xử lý trên máy" }
        val scaled = if (fresh.width == w && fresh.height == h) fresh else Bitmap.createScaledBitmap(fresh, w, h, true)
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val a = IntArray(w * BAND)
        val n = IntArray(w * BAND)
        var y = 0
        while (y < h) {
            val rows = minOf(BAND, h - y)
            original.getPixels(a, 0, w, 0, y, w, rows)
            scaled.getPixels(n, 0, w, 0, y, w, rows)
            for (i in 0 until w * rows) {
                a[i] = (a[i] and 0xFF000000.toInt()) or (n[i] and 0x00FFFFFF)
            }
            out.setPixels(a, 0, w, 0, y, w, rows)
            y += rows
        }
        if (scaled !== fresh) scaled.recycle()
        return out
    }

    /** Tỉ lệ khung hình khác nhau quá `tol` (mặc định 8%) -> ảnh sẽ bị méo khi ép về kích thước gốc. */
    fun aspectDiffers(aw: Int, ah: Int, bw: Int, bh: Int, tol: Float = 0.08f): Boolean {
        if (ah == 0 || bh == 0) return false
        val a = aw.toFloat() / ah
        val b = bw.toFloat() / bh
        return kotlin.math.abs(a - b) / maxOf(a, b) > tol
    }
}
