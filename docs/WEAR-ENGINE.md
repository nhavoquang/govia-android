# Wear Engine (M5) — what is written, what is left

Written (JVM-tested, `watch/wear`): `WearEngineTransport` (port of iOS HuaweiWatchLink: connect = auth → find watch →
ping (wait while code 201) → register receiver; sequential send + 1 retry; fingerprint-variant retry on 206/216;
route core = messages up to `{"t":"end"`, extras failures counted; live cfg > pos > vp, dropped when busy),
`WearStatus` (code → Vietnamese/English text), `WearConfig` (fingerprint variants), `WearBridge` (SDK-agnostic interface).
- `authorize()` (user reads and accepts Huawei Health's consent page) has its own limit, 120 s; every other call 8 s.
  A connect started while another is waiting joins it instead of opening the consent page twice.
- When a send finds that another fingerprint variant works, the receiver is registered again with that variant
  (once, in the background, never while a send is in flight; the bridge keeps a single receiver).

App, flavor `huawei`: Huawei maven repo (content-filtered to com.huawei) in settings.gradle.kts,
`huaweiImplementation("com.huawei.hms:wearengine:5.0.1.302")`, `HuaweiWearBridge` (auth checkPermission/requestPermission,
bondedDevices, ping, send via SendCallback, registerReceiver), `<queries>` for com.huawei.health,
manifest `<meta-data android:name="com.huawei.hms.client.appid" android:value="120170551" />`.
The bridge compiles: CI runs 4 and 5 of "Android Local" are green.

Watch side: `supportLists` in config.json lists the Android peer; done in watch build 1000087, which runs well on the
real watch with the iPhone.

Left:
1. Huawei must approve Wear Engine for app 120170551.
2. Register the SHA-256 of both signing keys with Huawei: 3C:08:1B:19… (local .jks / upload key) and DB:60:8F:FB…
   (Play App Signing).
3. CI secret `WATCH_FINGERPRINT` (required for the huawei flavor): the watch app's public signing key, raw EC point as
   130 hex digits starting with 04. The same value for local and Play builds (watch debug and release certs share one key).
4. First test on a real Android phone with HUAWEI Health installed (and HMS Core on non-Huawei phones): still UNVERIFIED.
   If requestPermission needs an Activity, pass one in.
