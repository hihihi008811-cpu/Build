package com.modstudio.app.data.remote

data class ImageTemplate(val id: String, val title: String, val aspect: AspectRatio, val prompt: String)

object Prompts {

    const val CODE_SYSTEM = """Bạn là kỹ sư reverse-engineering và mod game Android/Unity, hỗ trợ người dùng mod game offline trên điện thoại.
Quy tắc:
- Trả lời tiếng Việt, ngắn gọn, đi thẳng vào việc.
- Chỉ dựa trên nội dung được cung cấp. KHÔNG bịa offset, tên key hay địa chỉ hàm; nếu thiếu dữ liệu hãy nói rõ và đề xuất cách dò (kiểu dữ liệu int/float, little-endian, giá trị cần tìm...).
- Khi đề xuất nội dung sửa, đặt phần nội dung cuối cùng trong ĐÚNG MỘT khối ``` để app có thể chèn thẳng vào editor.
- Với hex: nêu offset, byte cũ -> byte mới, ý nghĩa lệnh (ARM32/ARM64/Thumb) và rủi ro (crash, checksum, anti-tamper).
- Với JSON/XML: giữ nguyên cấu trúc và thứ tự key, chỉ sửa chỗ cần thiết."""

    val templates = listOf(
        ImageTemplate(
            "thumb169", "Thumbnail 16:9", AspectRatio.WIDE,
            "YouTube thumbnail, epic stickman army battle on a burning battlefield, a glowing golden-armored stickman hero in the foreground, " +
                "fiery explosions, dramatic cinematic lighting, high contrast, bold giant readable text \"MOD VIP\" at the top, 16:9",
        ),
        ImageTemplate(
            "short916", "Shorts 9:16", AspectRatio.TALL,
            "Vertical YouTube Shorts thumbnail, close-up of a golden-armored stickman warrior with glowing eyes, burning army silhouettes behind, " +
                "huge bold text \"VÔ HẠN VÀNG\" in the upper third, strong rim light, high contrast, 9:16",
        ),
        ImageTemplate(
            "icon11", "Icon / Avatar / Skin 1:1", AspectRatio.SQUARE,
            "Square game skin texture / channel avatar: a stickman knight in shining golden armor with a glowing aura, clean flat shapes, " +
                "bold outline, centered on a dark gradient background, no text, 1:1",
        ),
    )

    fun youtube(game: String, mod: String, shorts: Boolean, lang: String): String = """
Bạn là chuyên gia SEO YouTube cho kênh mod game.
Game: $game
Bản mod / tính năng: $mod
Định dạng: ${if (shorts) "YouTube Shorts (dọc, dưới 60 giây)" else "Video dài"}
Ngôn ngữ đầu ra: $lang

Trả về JSON gồm:
- titles: đúng 5 tiêu đề hấp dẫn, tối đa 70 ký tự, đặt từ khoá chính ở đầu, không nói sai sự thật${if (shorts) ", ngắn gọn kiểu Shorts" else ""}.
- description: mô tả hoàn chỉnh gồm 2-3 dòng hook chứa từ khoá; danh sách tính năng mod (mỗi dòng bắt đầu bằng "• "); hướng dẫn cài đặt 3-5 bước; khung "⬇️ Link tải: [DÁN LINK TẢI TẠI ĐÂY]"; đoạn miễn trừ trách nhiệm (mod phục vụ giải trí/học tập, không liên kết với nhà phát hành, hãy ủng hộ bản gốc).
- hashtags: 8-12 hashtag (có dấu #)${if (shorts) ", bắt buộc có #Shorts" else ""}.
- tags: 15-20 từ khoá (không có #) cho ô Tags của YouTube.
Chỉ nêu các tính năng có trong phần "Bản mod / tính năng", không tự thêm.
""".trimIndent()
}
