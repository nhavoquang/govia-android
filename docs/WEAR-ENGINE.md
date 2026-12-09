# Wear Engine (M5) — what is written, what is left

Written (JVM-tested, `watch/wear`): `WearEngineTransport` (port of iOS HuaweiWatchLink: connect = auth → find watch →
ping (wait while code 201) → register receiver; sequential send + 1 retry; fingerprint-variant retry on 206/216;
route core = messages up to `{"t":"end"`, extras failures counted; live cfg > pos > vp, dropped when busy),
`WearStatus` (code → Vietnamese/English text), `WearConfig` (fingerprint variants), `WearBridge` (SDK-agnostic interface).
App: flavor `huawei` uses it; `HuaweiWearBridge` is an EMPTY adapter (`sdkAvailable=false`).

Left, after Huawei approves app 120170551 (needs release/debug build signed with the registered keystore, SHA-256 D2:71:18…):
1. settings.gradle.kts: add `maven("https://developer.huawei.com/repo/")`; app: `"huaweiImplementation"("com.huawei.hms:wearengine:<ver from Huawei docs>")`.
2. Fill `HuaweiWearBridge` (HiWear.getAuthClient / getDeviceClient / getP2pClient; each Task callback → suspendCancellableCoroutine returning the result code; `P2pClient.setPeerPkgName("com.nhavo.govia")`, `setPeerFingerPrint(fp)`; `Message.Builder().setPayload(text.toByteArray())`).
3. CI secret `WATCH_FINGERPRINT` (watch app signing fingerprint) → env of the huawei build; signing config from secrets, never in repo.
4. Watch repo (M6): accept the Android peer (phone_config.js + config.json supportLists: `com.nhavo.govia.android` + SHA-256), resubmit AppGallery.
5. Test with HUAWEI Health installed (and HMS Core on non-Huawei phones).
