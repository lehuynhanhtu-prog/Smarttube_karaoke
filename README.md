# 🎤 Karaoke TV (dùng SmartTube để phát)

App karaoke cho Android TV / TV box. App lo phần **chọn bài**; việc **phát video** được giao cho
[SmartTube](https://github.com/yuliskov/SmartTube), nên không bị quảng cáo chen ngang.

## Cách hoạt động

- Tìm bài trên YouTube ngay trên TV (tự thêm chữ "karaoke" vào từ khóa, tắt được).
- **Danh sách chờ**: chọn nhiều bài trên TV, rồi bấm **▶ Hát danh sách chờ** để gửi hết sang SmartTube.
- **Điện thoại làm remote**: TV hiện mã QR. Mọi người cùng wifi quét mã, tìm bài và bấm **Hát**:
  bài được đẩy thẳng vào **hàng chờ phát** của SmartTube, không cắt ngang bài đang hát.
- Yêu thích, lịch sử "Đã hát".

App gửi link YouTube sang SmartTube kèm cờ `add_to_queue`. Nếu trình phát của SmartTube đang mở,
bài được xếp vào hàng chờ; nếu chưa mở thì bài phát luôn.

## Cài đặt

1. Cài **SmartTube bản mới nhất** (bản beta, vì tính năng `add_to_queue` mới được thêm):
   https://github.com/yuliskov/SmartTube/releases
2. Tải `KaraokeTV.apk` ở mục **Releases → latest** của repo này và cài lên TV.
3. Mở **Karaoke TV**. Nếu thấy cảnh báo "Chưa có quyền Hiển thị trên ứng dụng khác", bấm **Cấp quyền**
   và bật quyền cho Karaoke TV. Quyền này cần để điện thoại thêm bài được khi SmartTube đang phát
   (Android 10 trở lên). Nếu TV không có màn hình cấp quyền, dùng máy tính có adb:

   ```
   adb shell appops set vn.karaoke.tv SYSTEM_ALERT_WINDOW allow
   ```

## Điều khiển trên TV

| Ở đâu | OK | Giữ OK |
|---|---|---|
| Tìm bài / Yêu thích | Thêm vào danh sách chờ | Hát ngay · Thêm/bỏ yêu thích |
| Danh sách chờ | Hát ngay · Lên/xuống · Xóa | (như OK) |
| Đã hát | Thêm lại vào danh sách chờ | Hát ngay |

Xóa hoặc đổi thứ tự bài **đã gửi** sang SmartTube: mở hộp thoại **Hàng chờ phát** trong trình phát SmartTube.

## Giới hạn

- App không đọc được hàng chờ thật bên trong SmartTube; "Đã hát" là danh sách các bài đã gửi.
- Tìm kiếm dùng thư viện NewPipeExtractor. Khi YouTube thay đổi, có thể cần cập nhật thư viện rồi build lại.
- Dùng cho gia đình, không phát hành công khai: chặn quảng cáo YouTube trái điều khoản của YouTube.

## Build

Mỗi lần đẩy code lên nhánh `main`, GitHub Actions tự build và cập nhật file APK ở Releases → `latest`.
Build tay: `./gradlew assembleRelease` (JDK 17, Android SDK 35).

APK được ký bằng `app/karaoke.keystore` (khóa riêng của app này) để bản mới cài đè được lên bản cũ.
