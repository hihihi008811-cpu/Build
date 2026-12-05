# Định dạng mod `.zip` của Mod Studio

Mod Studio đọc **hai loại** file mod `.zip`:

## 1. Mod có `modpack.json` (khuyên dùng – do Mod Studio xuất)

```
MyMod_v1.0.zip
├─ modpack.json
├─ README.txt                     (tuỳ chọn)
└─ files/                         các file sẽ ghi đè/thêm vào APK, giữ nguyên đường dẫn
   └─ assets/....
```

`modpack.json`:

```json
{
  "format": 1,
  "name": "Vàng vô hạn",
  "author": "tên bạn",
  "version": "1.0",
  "description": "Mô tả tính năng thật sự có trong mod",
  "game": "Stick War: Legacy",
  "packageName": "com.xxx.game",
  "gameVersionName": "1.2.3",
  "gameVersionCode": 123,
  "files": [
    { "path": "assets/config.json", "action": "replace", "sha256": "…" },
    { "path": "assets/new_skin.png", "action": "add" },
    { "path": "assets/old.bin", "action": "delete" }
  ],
  "patches": [
    {
      "file": "lib/arm64-v8a/libgame.so",
      "offset": 1234567,
      "expected":    "FD 7B BF A9",
      "replacement": "00 00 80 D2",
      "description": "Hàm X luôn trả về 0"
    }
  ]
}
```

* `action`: `replace` | `add` | `delete`. Mod Studio tự quyết định replace/add dựa trên việc file đã có hay chưa.
* `patches` là **patch hex có kiểm chứng**: chỉ được ghi khi các byte hiện có tại `offset` đúng bằng `expected`
  (cho phép `??` làm wildcard; `??` trong `replacement` nghĩa là giữ nguyên byte đó). Nếu offset lệch vì khác phiên bản game
  nhưng chuỗi `expected` (≥ 6 byte cố định) chỉ xuất hiện đúng **một** chỗ trong file, app tự định vị lại; còn không thì
  patch bị chặn và báo "Byte không khớp" – không bao giờ ghi bừa.
* Patch trên file lớn (`.so`, `.dat` > 256 KB) được xuất dưới dạng công thức nhỏ thay vì chép cả file.

## 2. Zip "thô" (không có `modpack.json`)

Mod do người khác làm thường chỉ là một thư mục file. Mod Studio tự dò xem zip phải đặt ở đâu trong APK:
thử bỏ 0–3 thư mục bao ngoài và chọn mức khớp nhiều file đang có trong APK nhất. Bạn luôn được xem danh sách
(Thay thế / Thêm mới), bỏ tick từng file, và thấy cảnh báo trước khi ghi.

## An toàn

* Chặn zip-slip (`..`, đường dẫn tuyệt đối). Bỏ qua `META-INF` chữ ký, `__MACOSX`, `.DS_Store`.
* Mọi file bị thay/xoá đều được backup một lần ở `backup/` của workspace → có "Hoàn tác tất cả".
* Cảnh báo khi mod ghi đè `AndroidManifest.xml`, `resources.arsc`, `classes*.dex`, khác package/phiên bản/ABI.
