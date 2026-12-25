# Bàn giao dự án TV m3u8

Bản bàn giao cập nhật theo mã ứng dụng tại commit `c0184a7` trên nhánh `master`. TV m3u8 là ứng dụng IPTV ưu tiên Android TV và Google TV, hỗ trợ cả điện thoại và máy tính bảng Android.

## Mở dự án và build

- Thư mục dự án trên máy này là `C:\Users\sky86\Documents\Codex\2026-10-30\vi\outputs\M3UPlayer`.
- Repo là [thanhthovn/M3UPlayer](https://github.com/thanhthovn/M3UPlayer). Nhánh làm việc là `master`.
- Tên app **TV m3u8**, mã gói `vn.thanhtho.tvm3u8`, phiên bản cấu hình `1.0`, mã phiên bản `1`.
- Dự án dùng JDK 17, Gradle Wrapper 9.6.0, Android Gradle Plugin 8.7.3, Kotlin 2.0.21 và Media3 1.5.1. SDK biên dịch và SDK đích là 35, Android tối thiểu API 23.

Mở thư mục dự án trong Android Studio, dùng JDK 17 và cài Android SDK 35. Có thể chạy lệnh sau từ PowerShell trong thư mục dự án.

```powershell
.\gradlew.bat :app:compileDebugKotlin
.\gradlew.bat :app:assembleDebug
adb install -r .\app\build\outputs\apk\debug\app-debug.apk
```

Lệnh đầu biên dịch Kotlin. Lệnh thứ hai tạo APK debug. Lệnh cuối cài APK lên thiết bị đã kết nối ADB. Để tạo APK release có thể cài được, dùng **Build → Generate Signed Bundle / APK** trong Android Studio và chọn **APK**. Khi phát hành bản cập nhật, dùng lại khóa ký của bản đang cài và tăng `versionCode` theo quy trình phát hành.

Để gỡ app qua ADB, dùng `adb uninstall vn.thanhtho.tvm3u8`. Lệnh này gỡ cả dữ liệu đã lưu của app trên thiết bị.

## Cách app hoạt động

### Playlist và màn hình chính

- App dùng một URL playlist chính. Khi chưa có URL riêng, app dùng `https://raw.githubusercontent.com/thanhthovn/iOSPremium/refs/heads/main/TVThanhTho.m3u`. Ô nhập URL luôn bắt đầu bằng `https://`. Chỉ khi tải và phân tích thành công, URL mới mới thay URL đã lưu.
- App hiện ngay danh sách đã lưu nếu cache khớp URL, rồi kiểm tra hạn cập nhật khi mở. Có các chu kỳ **1, 3, 7, 30 ngày**, mặc định **1 ngày**. App lưu danh sách đã phân tích và thời điểm cập nhật trong SharedPreferences. Khi cập nhật lỗi, app giữ danh sách cũ. Chu kỳ này được kiểm tra khi mở app hoặc đổi chu kỳ trong Cài đặt.
- Nút **☰** xuất hiện khi có danh sách kênh khả dụng. Các nhóm lấy từ `group-title`. Bộ lọc áp dụng cho lưới chính, danh sách trong trình phát và phím CH+/CH−. Nhập số bằng remote dùng vị trí của kênh trong toàn bộ playlist.
- Nút **↻** tải lại playlist chính. Nếu đang dùng playlist tạm, bấm nút này sẽ quay về nguồn chính. Giữ **OK** trên nút khoảng 0,6 giây hoặc chạm giữ để mở bảng nhập URL M3U tạm hay URL M3U8 phát trực tiếp. Dữ liệu tạm tồn tại trong phiên và tách khỏi URL, cache của playlist chính.
- Nút **⚽** tải lại playlist đang mở rồi phát kênh cuối của danh sách vừa tải, kể cả khi đang lọc nhóm. App chỉ tự phát sau khi tải thành công. Nếu gặp lỗi phát cuối cùng, app báo lỗi rồi quay về màn hình chính. Cập nhật thành công qua nút này chạy im lặng.

### Remote và trình phát

| Thao tác | Kết quả |
| --- | --- |
| Mở app | Mặc định trỏ vào kênh đầu. Cài đặt tự phát hoặc trỏ tới kênh số khác có thể ghi đè mặc định. |
| Bấm ngắn ← hoặc → trong lưới | Sang kênh trước hoặc sau, có thể chuyển sang hàng liền kề. Tiếng điều hướng theo cài đặt của thiết bị. |
| Giữ ← hoặc → trong lưới khoảng 0,6 giây | Giữ ← để lên Cài đặt. Giữ → để tới Thời tiết. Từ Thời tiết, bấm → để sang Cài đặt. Trên hàng menu, ←/→ đi qua các nút đang khả dụng. |
| OK khi đang phát | Mở danh sách kênh bên phải. OK trên một hàng sẽ phát kênh đó và đóng bảng. Khi phát một URL M3U8 tạm trực tiếp, bảng kênh bị ẩn. |
| Back khi đang phát | Dừng phát và về lưới chính. Khi phát URL M3U8 tạm, app khôi phục playlist chính. Với playlist M3U tạm, Back về lưới của playlist tạm. |
| CH+/CH− hoặc nhập số | CH+/CH− chuyển theo danh sách đang lọc. Nhập số chờ 3 giây sau chữ số đầu, 2 giây sau chữ số thứ hai và chuyển ngay khi nhận chữ số thứ ba. |
| Home hoặc đưa app ra nền | `onStop` dừng và giải phóng trình phát đang hoạt động. |

Player dùng một ExoPlayer và thay nguồn khi đổi kênh. Các luồng đi qua Media3, gồm HLS, DASH, RTSP, RTMP và các dạng video HTTP phù hợp. Khả năng phát còn phụ thuộc định dạng, codec và máy chủ. Nhãn độ phân giải và kbps ở giữa mép dưới tự ẩn sau khoảng 10 giây, tự hiện lại khi track đổi và được tô màu theo chất lượng: 1080p+ nền vàng/chữ đỏ/viền xanh lá; 720p nền xanh lá/chữ cam/viền tím; 480p nền xanh dương nhạt/chữ tím đậm/viền cam; thấp hơn nền xám/chữ vàng/viền đen. Số có dấu `~` là ước lượng tốc độ tải mạng, khác với bitrate khai báo của video.

### Giao diện và thời tiết

- **Cài đặt → GIAO DIỆN APPS** đổi trực tiếp giữa **MacOS** và **GreenArmy**. App lưu lựa chọn. MacOS dùng nền sáng, ô kênh chưa focus màu xám nhẹ và ô được chọn màu cam với viền xanh đậm. GreenArmy dùng nền xanh ô liu, các ô kênh chưa chọn có nền trong suốt; riêng từng hàng kênh trong player có nền xanh quân đội và hàng đang focus có nền xanh lá nhạt sáng, giữ viền xanh. Tên kênh ở GreenArmy có viền chữ xanh đậm.
- Màn hẹp hoặc màn dọc gom nút thành một hàng. Hàng dưới đặt ngày giờ cạnh thời tiết. Bố cục rộng ưu tiên TV và máy tính bảng ngang. App bố trí lại phần đầu khi nhận thay đổi cấu hình màn hình.
- Trên màn dọc/điện thoại, hộp Cài đặt và hộp Nhóm kênh dùng gần toàn bộ chiều ngang màn hình, chừa lề nhỏ; hộp Cài đặt tự phát cũng mở rộng tương tự. Trên TV dùng tỉ lệ dialog riêng để không chiếm quá nhiều diện tích.
- Trong GreenArmy, hàng đang focus ở danh sách player có nền xanh lá nhạt, viền xanh và tên kênh màu navy; lưới kênh chính cũng đổi tên kênh đang focus sang navy.
- Hộp Cài đặt tự phát cũng dùng gần toàn bộ chiều ngang trên màn dọc/điện thoại.
- Danh sách trong trình phát nằm sát bên phải, có nền chung trong suốt và khoảng cách nhỏ ở hai bên mỗi hàng. Bấm cả hàng để chọn kênh. Tên kênh tự xuống dòng.
- App tính ngày âm tại máy và hiển thị giờ Việt Nam. Bấm ô thời tiết để chọn tỉnh và xã/phường, mặc định là Phan Thiết, Lâm Đồng. App đọc dữ liệu vị trí từ `locations.json` và lấy thời tiết theo tọa độ từ Open-Meteo, làm mới khoảng 30 phút khi ứng dụng chạy.

## Tìm phần cần sửa trong mã

Màn hình và logic chính nằm trong [MainActivity.kt](app/src/main/java/vn/thanhtho/tvm3u8/MainActivity.kt). Tìm theo tên hàm thay vì dựa vào số dòng cũ.

| Phần | Điểm vào |
| --- | --- |
| Thanh trên, màn dọc và xoay màn hình | `buildHomeHeader`, `addCompactHomeStatus`, `rebuildHomeHeader` |
| Giao diện và hộp thoại | `AppPalette`, `showSettingsDialog`, `toggleAppearance`, `applyDialogTheme` |
| URL chính, nguồn tạm, cập nhật và nhóm | `loadSources`, `shouldRefreshPlaylist`, `loadPlaylist`, `parseM3u`, `showTemporaryLinkDialog`, `restoreMainPlaylistFromTemporary`, `visibleChannelIndices` |
| Danh sách và logo | `renderChannels`, `renderChannelBatch`, `loadLogo`. App tạo 24 ô và hàng kênh mỗi lượt, tải logo qua luồng riêng và giữ cache bitmap trong bộ nhớ. |
| Player và remote | `playChannel`, `showList`, `dispatchKeyEvent`, `moveHomeMenuFocus`, `focusHomeChannel`, `returnToHome`, `onStop` |
| Ngày giờ và thời tiết | `updateClock`, `lunarDate`, `loadPlaces`, `showLocationDialog`, `refreshWeather` |

[AndroidManifest.xml](app/src/main/AndroidManifest.xml) khai báo launcher cho TV và Android thường. Icon ứng dụng dùng lại ảnh WebP `app/src/main/res/mipmap-nodpi/m3utv_icon.webp`; banner WebP nằm trong `app/src/main/res/drawable-nodpi/`. Tài liệu bàn giao này ở gốc repo, ngoài các tài nguyên đóng gói vào APK.

## Kiểm tra trước bản phát hành tiếp theo

- Mã nguồn chưa có bộ test riêng. Ưu tiên kiểm tra trên TV thật với remote và một máy Android màn dọc. Chạy qua khởi động từ cache, điều hướng ngắn và dài, đổi hai giao diện nhiều lần, xoay máy và kiểm tra nhìn rõ chữ khi video phía dưới có nền sáng.
- Kiểm tra cập nhật nguồn chính và hai đường phát tạm với URL thành công, URL lỗi và playlist nhiều nhóm. Kiểm tra nút ⚽ khi playlist có thứ tự mới và khi kênh cuối lỗi. Kiểm tra Back, Home và lần mở lại app để xác nhận âm thanh đã dừng.
- Player hiện chấp nhận chứng chỉ và tên máy chủ TLS không hợp lệ trong đường phát. Đây là điểm cần xem lại khi chuẩn bị phát hành rộng. Playlist chính dùng đường tải riêng bằng `HttpURLConnection`.
- [README.md](README.md) còn mô tả cũ về Gradle, cài đặt khi mở app và nguồn cục bộ. Khi cần xác định hành vi hiện tại, xem mã nguồn và bản bàn giao này. Giữ [LICENSE](LICENSE), [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) và giấy phép trong app đồng bộ khi sửa phần mã dựa trên M3UAndroid.
- Chỉ đưa mã và tài liệu vào Git. Cache Gradle, `local.properties`, APK và khóa ký phục vụ theo máy hoặc quy trình phát hành. Repo từng bị từ chối push vì có JAR cache hơn 100 MB. Kiểm tra `git status` và `git diff --cached --stat` trước khi commit.
