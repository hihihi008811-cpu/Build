package com.modstudio.app.data.remote

/**
 * Preset prompt cho thế giới Stick War: ảnh skin sprite, thumbnail YouTube, và system prompt
 * "kỷ luật" cho Gemini khi viết patch (chỉ dùng dữ kiện có trong dữ liệu được gửi lên).
 */
object StickWar {

    data class Troop(val id: String, val label: String, val look: String)
    data class Style(val id: String, val label: String, val palette: String)

    val units = listOf(
        Troop("swordwrath", "Swordwrath", "a fast stickman melee warrior with a short sword, lean body, aggressive forward stance"),
        Troop("archidon", "Archidon", "a stickman archer holding a recurve bow with a quiver on the back, ready-to-shoot pose"),
        Troop("spearton", "Spearton", "a heavily armored stickman with a tall round shield and a long spear, crested helmet"),
        Troop("magikill", "Magikill", "a stickman wizard in a pointed hat and robe, holding a glowing magic staff"),
        Troop("giant", "Giant", "a huge muscular stickman giant dragging a massive club, towering proportions, small head"),
        Troop("miner", "Miner", "a stickman miner with a hard hat, pickaxe and a sack of gold, hunched working pose"),
    )

    val styles = listOf(
        Style("gold", "Giáp vàng", "polished golden armor with warm glowing highlights and white-gold rim light"),
        Style("ice", "Băng giá", "frozen ice crystal armor in cyan and white, frost particles, cold blue glow"),
        Style("lava", "Dung nham", "black volcanic armor cracked with glowing orange lava veins, ember sparks"),
        Style("shadow", "Bóng đêm", "pitch-black shadow armor, purple energy wisps, glowing violet eyes"),
        Style("neon", "Neon cyber", "futuristic neon armor, electric cyan and magenta trim lights, tech panels"),
        Style("nature", "Rừng xanh", "living wood and leaf armor, moss, glowing green runes"),
        Style("royal", "Hoàng gia", "royal blue and white armor with gold trim and a flowing cape"),
        Style("bone", "Xương", "bleached bone armor, skull motifs, eerie green soul glow"),
    )

    private const val SPRITE_RULES =
        "Flat cel-shaded 2D game sprite, bold clean dark outline, simple readable shapes like the Stick War series. " +
            "Solid pure magenta #FF00FF background with NO gradient, NO shadow, NO ground, NO text, NO watermark."

    /** Tạo sprite mới từ đầu (chế độ "Tạo mới"). */
    fun skinCreate(u: Troop?, s: Style?, extra: String): String = buildString {
        append("Game character sprite: ")
        append(u?.look ?: "a stickman warrior")
        if (s != null) append(", wearing ").append(s.palette)
        append(". Full body, side view facing right, neutral idle pose, centered with margin on all sides. ")
        append(SPRITE_RULES)
        if (extra.isNotBlank()) append(" Extra: ").append(extra.trim())
    }

    /** Đổi phong cách sprite có sẵn nhưng giữ nguyên hình dáng (chế độ "Chỉnh sửa ảnh"). */
    fun skinEdit(s: Style?, extra: String): String = buildString {
        append("Restyle this exact game sprite. KEEP the identical silhouette, pose, proportions, outline thickness, ")
        append("facing direction and framing. Change ONLY colors, materials and surface details")
        if (s != null) append(" to: ").append(s.palette)
        append(". ")
        append(SPRITE_RULES)
        if (extra.isNotBlank()) append(" Extra: ").append(extra.trim())
    }

    fun thumbnail(u: Troop?, hook: String, shorts: Boolean): String = buildString {
        append("YouTube ")
        append(if (shorts) "Shorts vertical 9:16" else "16:9")
        append(" thumbnail for a stickman strategy game mod. Epic battlefield, ")
        append(u?.look ?: "a glowing golden-armored stickman hero")
        append(" in the foreground, huge army silhouettes, dramatic cinematic lighting, fiery explosions, high contrast. ")
        if (hook.isNotBlank()) append("Big bold readable text \"").append(hook.trim()).append("\" with thick outline. ")
        append("Keep the main subject large and readable on a phone screen.")
    }

    // ───────────────────────── System prompt cho code có kiểm chứng ─────────────────────────

    /** Mã lệnh đã kiểm chứng (little-endian) – cho Gemini mượn thay vì tự "nhớ" bảng mã. */
    private const val KNOWN_ENCODINGS = """
Bảng mã lệnh ĐÃ KIỂM CHỨNG (little-endian, hex byte theo thứ tự trong file):
- ARM64  MOV X0,#0 = 00 00 80 D2 | MOV X0,#1 = 20 00 80 D2 | MOV W0,#0 = 00 00 80 52 | MOV W0,#1 = 20 00 80 52 | RET = C0 03 5F D6 | NOP = 1F 20 03 D5
- ARM32  MOV R0,#0 = 00 00 A0 E3 | MOV R0,#1 = 01 00 A0 E3 | BX LR = 1E FF 2F E1 | NOP (MOV R0,R0) = 00 00 A0 E1
- Thumb  MOVS R0,#0 = 00 20 | MOVS R0,#1 = 01 20 | BX LR = 70 47 | NOP = 00 BF
Nếu cần lệnh KHÔNG có trong bảng, hãy nói rõ là không chắc và để patches rỗng thay vì tự suy ra byte."""

    const val HEX_PATCH_SYSTEM = """Bạn là kỹ sư reverse-engineering cho game Android/Unity chơi offline, viết patch hex cho APK trên điện thoại.
Quy tắc BẮT BUỘC:
1. Chỉ dựa vào đoạn hex dump được cung cấp. KHÔNG bịa offset, tên hàm hay byte không có trong dump.
2. Mỗi patch: "offset" là offset TUYỆT ĐỐI trong file (cột đầu của dump), viết dạng 0x....; "expected" là các byte đang có ở offset đó, COPY NGUYÊN từ dump; "replacement" là byte mới, CÙNG ĐỘ DÀI với expected.
3. Tối đa 6 patch, mỗi patch tối đa 32 byte, vùng patch phải nằm hoàn toàn trong dump.
4. Chỉ ghi kiến trúc đã giả định (ARM64/ARM32/Thumb) và rủi ro (crash, checksum, anti-tamper) vào description/risk.
5. Nếu dữ liệu chưa đủ để vá an toàn: trả patches rỗng và nêu trong notes cần dump thêm vùng nào.
$KNOWN_ENCODINGS"""

    const val TEXT_EDIT_SYSTEM = """Bạn là kỹ sư mod game, chỉnh file cấu hình (JSON/XML/INI/text) của game offline.
Quy tắc BẮT BUỘC:
1. Chỉ sửa bằng các cặp "find" → "replace". "find" phải là đoạn trích NGUYÊN VĂN từ nội dung (đúng khoảng trắng, xuống dòng) và đủ dài để chỉ xuất hiện ĐÚNG 1 LẦN trong file.
2. Giữ nguyên cấu trúc, thứ tự key, kiểu dữ liệu; kết quả sau khi thay phải còn hợp lệ cú pháp.
3. Không viết lại cả file. Tối đa 12 cặp. Không thêm key mà nội dung không có trừ khi người dùng yêu cầu rõ.
4. Nếu không thấy trường nào phù hợp với yêu cầu: trả edits rỗng và giải thích trong notes."""
}
