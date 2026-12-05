# Hướng dẫn mod Stick War: Legacy bằng Mod Studio (v0.2)

> Mod chỉnh sửa file của game cho mục đích cá nhân/offline. Không liên kết với nhà phát hành.
> Đừng đăng lại asset gốc của game; hãy ủng hộ bản chính thức.

## Quy trình 4 bước (tab **Mod**)

1. **APK gốc** – chọn file `.apk/.xapk/.apks` bạn đã trích từ bản CH Play bằng app extractor. Mod Studio giải nén vào workspace.
2. **Mod .zip** – bấm *Chọn file mod (.zip)*, xem trước danh sách, bỏ tick file không muốn, bấm *Áp dụng mod*.
   Mẹo: ở trình quản lý file, mở `.zip` → **Mở bằng Mod Studio** để vào thẳng bước xem trước.
3. **Đóng gói + Ký** – app tự kiểm tra cú pháp JSON/XML các file đã sửa, zipalign và ký v1/v2/v3.
4. **Cài đặt** – cài thẳng bằng PackageInstaller (cả XAPK/APKS có nhiều split).

### Vì sao phải gỡ bản CH Play?
Bản mod được ký bằng khoá của bạn, khác khoá của nhà phát hành nên Android không cho cài đè. Mod Studio tự phát hiện
và hiện nút **Gỡ bản gốc**. Tiến trình chưa đồng bộ đám mây có thể mất khi gỡ. Lần sau bản mod cài đè bản mod (cùng khoá) sẽ giữ dữ liệu.
Nếu Play Protect chặn, tạm tắt "Quét ứng dụng" rồi cài lại.

## Tự làm mod và chia sẻ
Sửa file ở tab **APK/Editor** hoặc dùng **Patch Lab**, rồi ở tab **Mod → Thay đổi của bạn** nhập tên/tác giả và bấm
**Xuất mod .zip**. File lưu ở `Download/ModStudio_Output/Mods/`. Đặc tả: [MODPACK_FORMAT.md](MODPACK_FORMAT.md).

## Gemini cho ảnh (tab **Studio**)
* **Preset Stick War**: chọn đơn vị (Swordwrath, Archidon, Spearton, Magikill, Giant, Miner) + phong cách (giáp vàng, băng, dung nham…),
  bấm *Soạn prompt skin*. Sprite được yêu cầu vẽ trên **nền magenta phẳng**.
* **Xoá nền magenta → trong suốt** ngay trong app (có làm mềm viền, khử viền hồng).
* **Chỉnh sửa ảnh**: chọn sprite gốc *Từ asset APK*, Gemini đổi màu/giáp nhưng giữ dáng.
* **Thay vào asset** với công tắc **Khoá viền gốc**: lấy màu từ ảnh mới nhưng giữ nguyên kênh alpha của sprite cũ → khớp khung hình, không lệch hitbox.
  Nếu tỉ lệ ảnh mới khác asset, app cảnh báo vì ảnh sẽ bị méo.
* Thumbnail 16:9 / Shorts 9:16 theo chủ đề Stick War.
* **Model**: dòng Imagen đã bị Google ngừng; dùng model `gemini-…-image` (mặc định `gemini-2.5-flash-image`).
  Bản mới hơn có thể có – nhập tên model ở *Cài đặt* và bấm *Kiểm tra* để biết key của bạn có dùng được không.

## Gemini cho code – **Patch Lab** (tab Mod → Patch Lab)
* **Hex**: chọn file `.so`/nhị phân, nhập offset + số byte (tối đa 1024), mô tả yêu cầu. App gửi hex dump cho Gemini
  (kèm bảng mã lệnh ARM64/ARM32/Thumb đã kiểm chứng) và nhận về JSON patch có cấu trúc.
  **Mỗi patch được đối chiếu với byte thật trong file**; patch ngoài vùng dump, sai độ dài, hay byte không khớp đều bị chặn.
* **Văn bản (JSON/XML)**: Gemini không viết lại cả file mà trả các cặp *tìm → thay*; mỗi `find` phải khớp **đúng 1 chỗ**,
  kết quả phải qua kiểm tra cú pháp mới được ghi.
* Patch đã áp dụng được nhớ lại để *Xuất mod .zip* chỉ chứa công thức nhỏ thay vì cả file `.so`.
* Chọn model văn bản mạnh hơn ở *Cài đặt* nếu muốn kết quả tốt hơn; luôn chơi thử trước khi chia sẻ mod.

## Giới hạn hiện tại
* Chưa có trình dịch/sửa smali hay `classes.dex`; mod DEX/IL2CPP phức tạp cần công cụ ngoài.
* File OBB trong XAPK không tự chép vào `Android/obb` (Android 11+ chặn).
* Game có kiểm tra toàn vẹn/anti-tamper có thể từ chối chạy bản đã sửa.
* Bản dựng này **chưa được biên dịch/chạy thử** trong môi trường tạo ra nó – hãy build bằng GitHub Actions và báo lỗi nếu có.
