# GoVia Android – handoff (2026-12-16)

Read this first in a new session. Owner rules: see `CLAUDE.md` (Vietnamese, short; no commit/push until NhaVo says "commit").

## State
- `main` = ae3b9e9 (2D Vector road detail raised). Play: Internal testing, versionCode 4 (922a4ba). The road-detail change needs a new build (versionCode 5) to reach Play.
- Phone ↔ watch link WORKS (2026-12-16): Local APK and the Play internal-test app both connect to the watch `.bin`.

## Identities (Huawei Wear Engine)
| Item | Value |
|---|---|
| Package / AGC App ID | `com.nhavo.govia.android` / 120170551 (Wear Engine approved, DEVICE_MANAGER) |
| Local APK + upload key | `3C:08:1B:19:…:63:49:78` (`D:\keys\govia-android-release.jks`, alias `govia`) |
| Google Play signing key (in use) | `2A:4E:3A:74:94:1E:77:09:38:B6:D3:2D:E1:F2:95:67:04:68:88:6A:F1:E5:FD:BA:09:DB:3A:1B:0E:BF:F1:A9` |
| Old Play key (replaced, unused) | `DB:60:8F:FB:…:0F:9C:F4` |
| Watch fingerprint (secret `WATCH_FINGERPRINT`) | 130 hex, starts `04b8bf1f`; same value as iOS `WE_WATCH_FINGERPRINT_DEBUG`; fits debug `.bin` and AppGallery `.app` (same key `govia.p12`) |

- All three SHA-256 are in AGC (Project settings > General information > Android app).
- The watch must list the phone key too: watch `config.json` supportLists + `phone_config.js` PEERS hold 3C08 and 2A4E (watch 4ce4c82 / 1000093).
- If Play ever changes the signing key again ("Thay đổi khoá"), add the new SHA-256 to AGC AND to the watch, then rebuild the watch.

## Builds (GitHub Actions, manual)
- "Android Local": APK signed 3C08 (`govia-local-apk` artifact).
- "Android Release": AAB signed with the upload key; Play re-signs with 2A4E.
- Secrets: `GOVIA_KEYSTORE_BASE64`, `GOVIA_KEYSTORE_PASSWORD`, `GOVIA_KEY_ALIAS`, `GOVIA_KEY_PASSWORD`, `WATCH_FINGERPRINT`.
- To check which key a Play build really uses: Play Console > App bundle explorer > version > Downloads > "Signed, universal APK", read its v2/v3 signer.

## Errors seen
- 8 `SCOPE_UNAUTHORIZED`: the installed app's SHA-256 is not in AGC (this was the 2026-12-16 Play problem: Play used 2A4E, AGC only had DB60).
- 206: phone/watch package or fingerprint mismatch.
- Never tell the user to clear Huawei Health data: re-pairing wipes the sideloaded watch app.

## Next
1. Test Play app ↔ watch 1000093 both ways (2D HD pictures, settings from the watch).
2. Build versionCode 5 with the road-detail change; test 2D Vector "Nhẹ" on a Fit 4 (watch draws max ~140 segments per road class, 80 on round).
3. Older status notes: `docs/STATUS.md`, `docs/WEAR-ENGINE.md`.

## Added from the laptop (2026-12-16)
- **Missing:** when the 2D Vector map is zoomed far out, the watch (since 1000090) sends `look` with `c` = `[x, y, radius]`. `WatchEvents.kt` accepts exactly 2 numbers and drops the message, so no roads show around the route. Do as iOS: read the third number, load the main roads within that radius, answer with a `vp` that has `"f":1`. The iOS reference is govia-ios 468bb93 (`RoadsService.mainRoads`, `WatchPacker.farRoadsMessage`).
- Out of date: `docs/WEAR-ENGINE.md` and `android-release.yml` still name DB60 as the Play key, and the first also says the link is untested; `CLAUDE.md` still names the removed `android-ci.yml`.
- The golden files of ae3b9e9 were made from the Kotlin port itself, not compared with Swift.
- Offline maps by province (port of govia-ios 3481bee), uncommitted 2026-12-16: core `core/routing/.../packs` (PackCatalog, VietnamProvinces + `resources/govia/provinces.json`, PackStore, TarFile; `PackStoreTest`), app `OfflinePackManager`, `ValhallaEngine.maps` (packs with `use_connectivity` off), `OfflinePlacesStore` (pack place files), Settings > "Tải bản đồ theo tỉnh, thành phố" screen. Old region maps stay under "Gói miền đã tải trước đây". Offline street / alley / house-number search ported too (core `OfflineAddresses`, `AddressQuery`, `OfflinePlaces.search`; `OfflineAddressesTest` uses sqlite-jdbc).
- No record yet of a test purchase of `com.nhavo.govia.pro.lifetime`.
