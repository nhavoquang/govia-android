# Wear Engine (M5) — what is written, what is left

Written (JVM-tested, `watch/wear`): `WearEngineTransport` (port of iOS HuaweiWatchLink: connect = auth → find watch →
ping (wait while code 201) → register receiver; sequential send + 1 retry; fingerprint-variant retry on 206/216;
route core = messages up to `{"t":"end"`, extras failures counted; live cfg > pos > vp, dropped when busy),
`WearStatus` (code → Vietnamese/English text), `WearConfig` (fingerprint variants), `WearBridge` (SDK-agnostic interface).
App: flavor `huawei` uses it; `HuaweiWearBridge` is an EMPTY adapter (`sdkAvailable=false`).

DONE 2026-12-15 (UNVERIFIED, not compiled: cloud has no Android SDK, Huawei maven blocked): Huawei maven repo (content-filtered to
com.huawei.hms) in settings.gradle.kts, `huaweiImplementation("com.huawei.hms:wearengine:5.0.1.302")`, `HuaweiWearBridge` filled in
(auth checkPermission/requestPermission, bondedDevices, ping, send via SendCallback, registerReceiver), `<queries>` for com.huawei.health.

Left:
1. Huawei must approve app 120170551; build signed with a registered cert (SHA-256 3C:08:1B:19… local .jks, DB:60:8F:FB… Play).
2. CI secret `WATCH_FINGERPRINT` (watch app public key) → env of the huawei build.
3. Watch repo: `supportLists` in config.json lists the Android peer too (done for 1000088).
4. Test with HUAWEI Health installed (and HMS Core on non-Huawei phones). If requestPermission needs an Activity, pass one in.
