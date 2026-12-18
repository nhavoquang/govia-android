# GoVia Android – handoff (2026-12-18)

Read this first in a new session. Owner rules: see `CLAUDE.md` (Vietnamese, short; **no commit/push until NhaVo says "commit"**; no Android SDK on local Windows PC — all Android builds/tests run on GitHub Actions).

## State
- `main` = `107c178`. Play Console: Internal testing (`versionCode 26+` verified connecting to FIT 4 & GT 5 Pro).
- Companion repos at parity:
  - Watch (`FitNav`): `1.0.0 (1000112)` (`873c826`) — 3-slot 2D HD + rotation-invariant slot retention + Flash `.bin` cleanup + fast mid-trip route-switch reopen + 2D Vector Level A (`rv`).
  - iOS (`govia-ios`): `a23dcdf` (`1.0.7`) — CloudKit broadcast push (`ok-tier-0`), same 2D HD & 2D Vector Level A protocol.
- Key changes shipped since `2026-12-16`:
  - `9956606`: `cfg` identifies app variant (`"pf": 1` local key, `2` Play key).
  - `a705205` / `60e6949` / `914fca5` / `3387bf8`: 2D HD upgraded to 1.5× hi-res with rivers/parks/railways/road casings, 15° heading snaps + hysteresis, world-anchored route-safe street labels, **32-px (64-byte) RGB565 row-stride alignment** (fixes GT 5 Pro GPU diagonal striping), and `backRoom = 72px`.
  - `a205cde`: 2D Vector Level A — packs 1-stroke waterways and railways in `vp` `"rv"` field for Watch `1000109+`.
  - `13e164f` / `107c178`: **Zero-server broadcast announcements** (Private GitHub repo → Cloudflare Workers Static Assets + AndroidX `WorkManager` + `BigPictureStyle` banner + Compose `AnnouncementSheet`).

## Free Broadcast Announcements (Zero-Server, Zero-Firebase)
Designed to keep 0 third-party tracking SDKs (no extra Play Store Data Safety disclosures) and work on 100% of Android devices (including non-GMS Huawei phones).

### Infrastructure
- **Private GitHub repo**: `https://github.com/nhavoquang/govia-android-announcements` (local copy `D:\PROJECTS\govia-android-announcements`).
- **Cloudflare Workers Static Assets** (`wrangler.jsonc` with `assets.directory = "."`, `workers_dev = true`, `preview_urls = false`, `.assetsignore` hiding `.git`, `.wrangler`, `wrangler.jsonc`, `README.md`; `_headers` sets 60s cache on JSON and 7d cache on `/banners/*`).
- **Live URLs (verified HTTP 200)**:
  - Feed JSON: `https://govia-android-announcements.voquangnhaute.workers.dev/govia-announcements.json`
  - Banners: `https://govia-android-announcements.voquangnhaute.workers.dev/banners/<file>.jpg`

### Android Implementation
- Dependencies: `androidx.work:work-runtime-ktx:2.10.0` + existing `kotlinx-serialization-json`.
- `app/src/main/kotlin/com/nhavo/govia/android/notify/AnnouncementFeedParser.kt`: pure-Kotlin parser supporting single object, array, or `{"announcements": [...]}`; bilingual `title`/`body` + `title_en`/`body_en`; HTTPS-only `imageUrl`/`actionUrl`; channel (`all`/`beta`), `seenIds`, and optional `minVersionCode`/`maxVersionCode` filters. Tested by `AnnouncementFeedParserTest.kt`.
- `app/src/main/kotlin/com/nhavo/govia/android/notify/AnnouncementManager.kt`:
  - `AnnouncementWorker` (`CoroutineWorker`) scheduled every 6h (`NetworkType.CONNECTED`) + throttled foreground check (30 min).
  - Reads saved `Prefs(app).language` even when woken in a fresh background process.
  - Downloads and disk-caches (`cacheDir/announcements/`) downsampled Bitmaps (max 1080 px, <= 3 MB) so tapping the notification opens the sheet with instant 0 ms image display.
  - Posts `NotificationCompat.BigPictureStyle` on dedicated channel `govia-announcements`.
- `app/src/main/kotlin/com/nhavo/govia/android/ui/AnnouncementSheet.kt`: Material 3 `ModalBottomSheet` (16:9 hero banner, badge, title, body, optional action link, "Got it").
- `MainActivity.kt` & `RootScreen.kt`: handles `ACTION_OPEN_ANNOUNCEMENT` intent on cold start (`onCreate`) and warm tap (`onNewIntent`); calls `AnnouncementManager.startIfReady(context)` after onboarding.
- `SettingsScreen.kt`:
  - User opt-out toggle **Thông báo cập nhật GoVia** in **Quyền & Thông báo** (requests `POST_NOTIFICATIONS` on Android 13+ when enabled).
  - Diagnostics card (**Chẩn đoán Thông báo**) inside `ConnectionLogDialog` (tap *Phiên bản* 3 times): shows live feed URL, channel mode, status, last check time, **Nhận kênh Beta (test)** toggle, **Kiểm tra ngay**, **Test banner**, and **Xoá lịch sử tin đã xem**.

### Channel Rules (`beta` vs `all`) & Publishing
- Unlike iOS TestFlight (`sandboxReceipt`), Google Play Internal/Closed Testing and Production ship the exact same Release binary (`BuildConfig.DEBUG == false`).
- Therefore `betaChannel` defaults to `false` on Release builds (`true` on Debug). On the owner's phone, turn on **Nhận kênh Beta (test)** once inside Settings → tap *Phiên bản* 3 times.
- To send an announcement: edit `govia-announcements.json` on GitHub with a **new unique `id`**, test with `"channel": "beta"` first, then commit a new `id` with `"channel": "all"` (~20s Cloudflare auto-deploy). Use `"minVersionCode"` / `"maxVersionCode"` to target specific builds.

## Identities (Huawei Wear Engine)
| Item | Value |
|---|---|
| Package / AGC App ID | `com.nhavo.govia.android` / `120170551` (Wear Engine approved, `DEVICE_MANAGER`) |
| Local APK + upload key | `3C:08:1B:19:…:63:49:78` (`D:\keys\govia-android-release.jks`, alias `govia`) |
| Google Play signing key (in use) | `2A:4E:3A:74:94:1E:77:09:38:B6:D3:2D:E1:F2:95:67:04:68:88:6A:F1:E5:FD:BA:09:DB:3A:1B:0E:BF:F1:A9` |
| Old Play key (replaced, unused) | `DB:60:8F:FB:…:0F:9C:F4` |
| Watch fingerprint (secret `WATCH_FINGERPRINT`) | 130 hex, starts `04b8bf1f`; same value as iOS `WE_WATCH_FINGERPRINT_DEBUG`; fits debug `.bin` and AppGallery `.app` (`govia.p12`) |

- All three SHA-256 are in AGC (Project settings > General information > Android app).
- Watch `config.json` `supportLists` + `phone_config.js` `PEERS` hold both `3C08` and `2A4E`.
- Never tell the user to clear Huawei Health data: re-pairing wipes the sideloaded watch app.

## Builds (GitHub Actions, manual)
- "Android Local": APK signed `3C08` (`govia-local-apk` artifact).
- "Android Release": AAB signed with upload key; Play re-signs with `2A4E`.
- Secrets: `GOVIA_KEYSTORE_BASE64`, `GOVIA_KEYSTORE_PASSWORD`, `GOVIA_KEY_ALIAS`, `GOVIA_KEY_PASSWORD`, `WATCH_FINGERPRINT`.
- To verify which key a Play build uses: Play Console > App bundle explorer > version > Downloads > "Signed, universal APK", inspect v2/v3 signer.

## Errors seen
- `8` `SCOPE_UNAUTHORIZED`: installed app SHA-256 missing in AGC.
- `206`: phone/watch package or fingerprint mismatch (or BLE queue drop).

## Next
1. Verify latest CI build (`107c178+`) on Android: test **Chẩn đoán Thông báo → bật Beta → Kiểm tra ngay** → confirm `BigPictureStyle` banner + tap opens `AnnouncementSheet`.
2. Promote AAB from Internal Testing → **Closed Testing** on Google Play (requires **12 opted-in testers for 14 consecutive days** on personal Play accounts) before applying for Production.
3. Complete a license-tester purchase check of `com.nhavo.govia.pro.lifetime`.
4. Still pending from earlier laptop note (verify if still needed): `WatchEvents.kt` 3-element `look` (`[x, y, radius]`) for far zoom-out 2D Vector main roads (`"f": 1`, iOS reference `govia-ios 468bb93`).
5. Older notes: `docs/STATUS.md`, `docs/WEAR-ENGINE.md` (note: some old docs still mention `DB60` / `android-ci.yml`).
