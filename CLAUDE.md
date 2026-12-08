# GoVia Android (phone app)

Android companion for the GoVia watch app (watch repo `nhavoquang/govia`; iPhone twin `nhavoquang/govia-ios` = the spec). Plan: `docs/PLAN.md`. Project overview/status: `govia/docs/STATUS.md` in the watch repo.

Owner rules: reply in Vietnamese, short; **no commit/push unless NhaVo says "commit"**; one stage per session (M0..M7 in PLAN.md); no extra features.

- Stack: Kotlin, Compose, MapLibre, OSRM/Photon/Overpass (same endpoints as iOS). minSdk 23.
- `core/*`, `watch/api`, `watch/fake` are pure Kotlin/JVM (tests run anywhere). `app` needs the Android SDK.
- Cloud sandbox has NO Android SDK (dl.google.com blocked): compile/test only via GitHub Actions `android-ci.yml`. Say code is unverified until CI is green.
- Keystore `govia-android-release.jks`, passwords, Huawei secrets: never in the repo.
- Watch protocol: govia-ios `docs/watch-protocol.md` (messages <= 900 B, malformed JSON can crash the watch).
