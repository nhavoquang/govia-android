# GoVia Android: plan (2026-12-08)

Mục tiêu: app điện thoại Android làm đúng việc của app iPhone (tìm đường, dẫn đường, gửi lộ trình sang Watch Fit 4). Đồng hồ giữ nguyên, chỉ thêm 1 dòng chấp nhận gói Android (xem M6).
Đặc tả = code iOS `govia-ios` (build 50, commit d02126e) + `docs/watch-protocol.md` + `docs/liteos-streaming-architecture.md`.

## 1. Stack
- Kotlin, Jetpack Compose (Material 3, chỉnh theo Theme.swift: 1 màu teal), minSdk 24 (Play tự động bảo vệ cần; Wear Engine cần 23), target/compile 35.
- Bản đồ: MapLibre Native Android (`org.maplibre.gl:android-sdk`, bọc AndroidView) + tile OpenFreeMap, giống iOS.
- Mạng: OkHttp + kotlinx.serialization; Coroutines/Flow; DI thủ công (không Hilt, app nhỏ).
- Lưu cài đặt: DataStore. Vị trí: FusedLocation nếu có GMS, fallback `LocationManager` (máy Huawei không có GMS).
- GPS nền khi dẫn đường: Foreground Service loại `location` (thay WatchKeepAlive + Live Activity).
- Giọng nói: Android TextToSpeech (vi/en).
- Wear Engine: `com.huawei.hms:wearengine` từ maven developer.huawei.com (chỉ ở module `watch-huawei`).

## 2. Cấu trúc module
```
govia-android/
  app/            UI Compose, điều hướng màn hình, Foreground Service
  core/model/     Place, Route, Turn, WatchSettings (thuần Kotlin)
  core/search/    Photon/Nominatim, link Google Maps, Nhà/Công ty/Yêu thích, gần đây (M2)
  core/routing/   OSRM (tuyến, tuyến thay thế, via, ETA Việt Nam); sau: Overpass + vector tile -> roads/water
  core/nav/       theo dõi vị trí trên tuyến, lệch tuyến/reroute, nhắc rẽ + câu nói, HUD, giả lập tuyến
  core/watchproto/ WatchPacker port: start/turns/route/end/roads/pos/vp/cfg, mã hoá z (varint 64 ký tự)
  watch/api/      interface WatchTransport
  watch/fake/     FakeWatchTransport: log tin nhắn + giả lập ack/started/reroute/arrived
  watch/huawei/   HuaweiWatchTransport (Wear Engine) - CHỈ làm sau khi Huawei duyệt
```
`core/*` là Kotlin thuần, test JVM chạy được trên cloud/CI, không cần emulator.

WatchTransport (giống `WatchLink` iOS):
```kotlin
interface WatchTransport {
  val state: StateFlow<LinkState>          // NoHealth, NoDevice, NeedAuth, Connected, Error(code)
  suspend fun send(msgs: List<String>): SendReport   // route, có thứ tự, thử lại
  fun sendLive(msg: String): Boolean        // pos/vp: bận thì bỏ, không chặn
  val incoming: Flow<WatchEvent>            // ack, started, reroute, arrived, ended
}
```
Build flavor: `fake` (mặc định, emulator) và `huawei` (cần key). Màn Cài đặt có nút "Giả lập đồng hồ" trong bản fake để xem xem trước màn đồng hồ (port WatchPreviewView).

## 3. Màn hình / tính năng port từ iOS
Làm ngay (không cần key):
1. Tab bar nổi: Bản đồ / Đồng hồ / Cài đặt (ContentView).
2. Bản đồ: style OpenFreeMap "liberty" như iOS (iOS không có bản đồ tối trên điện thoại; sáng/tối là `cfg.th` của đồng hồ), nút định vị (follow -> heading -> bắc), nhãn Hoàng Sa / Trường Sa (VietnamSeaLabels).
3. Tìm kiếm + gợi ý (Photon, Nominatim; không có Apple search), Nhà / Công ty / Yêu thích.
4. Mở link Google Maps: Share sang GoVia (intent-filter SEND text) = GoViaShare + SharedLink.
5. Chọn tuyến: OSRM alternatives (tuyến Apple Maps của iOS bỏ, Android không có).
6. Dẫn đường trên điện thoại: HUD (NavHudOverlay), giọng nói, thông báo 300 m / 60 m / lệch tuyến / đến nơi (PhoneGuidance), reroute.
7. Giả lập tuyến (RouteSimulator) để test trên bàn / emulator.
8. Tab Đồng hồ + Cài đặt đồng hồ: WatchSettings, vị trí đồng hồ, HUD layout, góc cổ tay (gửi `cfg`).
9. Onboarding + Privacy (link govia-web.vercel.app/privacy), vi/en trong app.
10. Notification khi dẫn đường (thay Live Activity).

Để sau v1 Android (lớn, không chặn đồng hồ): bản đồ/định tuyến offline Valhalla (iOS có), GoVia Pro / trả phí (cần chọn Huawei IAP hay Google Play Billing).

Cần key (sau khi Huawei duyệt): HuaweiWatchTransport, ký APK release bằng `govia-android-release.jks`, App ID 120170551.

## 4. Milestone
- **M0 Scaffold (0,5 ngày)**: repo `govia-android` (riêng tư, chờ NhaVo đồng ý tạo), Gradle + 2 flavor, GitHub Actions build APK + test (Linux, rẻ). Flavor `fake` (mặc định) / `huawei` (trống tới M5) thêm 08/12.
- **M1 Giao thức (2 ngày)**: port WatchPacker + test golden: so từng byte với tin nhắn iOS (test vector từ WatchProtocolTests + log `WATCHMSG`). Đây là phần quan trọng nhất: đồng hồ crash nếu JSON sai.
  - Đã làm (08/12): module `core/watchproto` (WatchPacker, WatchConfig `cfg`, pos/vp/reroute). Test golden so với output của chính `WatchPacker.swift` iOS (d02126e) chạy bằng Swift trên Windows: `tools/ios-golden`. Test xanh trên laptop (Kotlin 2.2.10). Bổ sung: `WatchConfig.withPlatform` (`cfg.pf`/`pv`, xem M6) và `WatchEvents.parse` trong `watch/api` (ack/started/reroute/arrived/ended, id có thể thiếu như iOS).
- **M2 Bản đồ + tìm kiếm (2 ngày)**: màn Bản đồ, tìm kiếm, yêu thích, share link.
  - Đã làm (08/12, cloud): `core/search` + UI `app`. Phần `app` chỉ CI kiểm được.
- **M3 Định tuyến + dẫn đường (3 ngày)**: OSRM, chọn tuyến, HUD, giọng nói, reroute, Foreground Service, giả lập tuyến. Chia nhỏ:
  - M3a `core/routing` (08/12, laptop): port `RoutingService.swift` (OSRM, heading rồi bỏ heading, alternatives + lọc đường vòng, via, hướng vòng xuyến, ETA Việt Nam). Test golden so từng bit với output Swift iOS trên 7 câu trả lời OSRM thật (HCM, HN, ĐN): `tools/ios-golden/routing`.
  - M3b `core/nav` (08/12, laptop): GuidanceTracker (300 m / 60 m / lệch tuyến / đến nơi, chữ vi/en), VoicePrompts (câu nói TTS), RerouteGate, ActiveTrip, PhoneHud (số liệu HUD + cảnh báo camera/đèn/trường), RouteSimulator, NavText. Golden so với code Swift iOS gốc trên 3 tuyến thật (3389 dòng): `tools/ios-golden/nav`.
  - M3c `app`: màn chọn tuyến, vẽ tuyến, HUD, giọng nói TTS, Foreground Service + thông báo.
- **M4 Đồng hồ (fake) + Cài đặt (2 ngày)**: tab Đồng hồ, cài đặt, xem trước, luồng gửi tuyến + pos/vp qua FakeWatchTransport.
- **M5 Wear Engine (sau khi duyệt, 2 ngày)**: HuaweiWatchTransport (P2P tới `com.nhavo.govia`, nhận ack/reroute), cấp quyền qua Huawei Health, ký release.
- **M6 Đồng hồ nhận Android**: sửa `phone_config.js` + `config.json` của đồng hồ để chấp nhận thêm `com.nhavo.govia.android` + SHA-256; gộp vào lần nộp AppGallery tới. Thêm mục Android vào trang privacy.
  - Bắt buộc: đồng hồ hiện cố định peer iOS (`phone_config.js`), tin nhận về không cho biết app nào gửi, nên điện thoại phải tự khai báo (ví dụ `cfg.pf`) để đồng hồ trả ack/reroute đúng app.
  - Có nên tách 2 mode iOS/Android (ví dụ Android gửi tuyến bằng FILE, iOS không gửi file được) thì quyết sau khi test thật với máy Android (NhaVo, 08/12). Trước đó đo khoảng cách giữa các gói `pos` trên iOS làm mốc.
- **M7 Phát hành**: AppGallery (máy Huawei có sẵn Health) trước, Google Play sau.

## 5. Rủi ro
1. **Không có điện thoại Android thật**: emulator chạy UI, bản đồ, GPS giả được, nhưng KHÔNG ghép được đồng hồ qua Bluetooth. Test Wear Engine thật bắt buộc cần mượn 1 máy Android (tốt nhất máy Huawei/Honor có Health; máy khác cần thêm HMS Core).
2. **Laptop yếu**: Android Studio + emulator nặng. Đề xuất: code + test JVM trên cloud, CI build APK; laptop chỉ chạy emulator để xem UI (hoặc xem ảnh chụp màn hình từ CI).
3. **Huawei duyệt chậm hoặc trả về**: M0-M4 không phụ thuộc; chỉ M5 phải chờ.
4. **Giao thức lệch với iOS**: giảm bằng test golden byte-by-byte ở M1.
5. **Đồng hồ chỉ nhận 1 peer**: phải nộp lại AppGallery (M6), mà đồng hồ còn đang review: nên đưa thay đổi này vào bản đồng hồ kế tiếp.
6. **Wear Engine Android khác iOS**: không có bug "nil fingerprint" như iOS, nhưng vẫn phải giữ kỷ luật 1 kênh (không ping/đăng ký/gửi đồng thời).
