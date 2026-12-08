# GoVia Android status (update when it changes)

Last updated: 2026-12-08.

- M0 scaffold: on GitHub `main` (808fef7), CI green. Build flavors `fake` (default) / `huawei` (empty until M5) added 2026-12-08 (laptop, not pushed yet); CI builds `assembleFakeDebug` + `assembleHuaweiDebug`.
- M1 protocol (`core/watchproto`): golden tests vs real iOS Swift output green on the laptop with Kotlin 2.2.10 (16 tests). Also `WatchConfig.withPlatform` (`cfg.pf`/`pv`, see PLAN M6) and `WatchEvents.parse` in `watch/api` (ack/started/reroute/arrived/ended, ids optional; 5 tests). Laptop working tree, not committed/pushed yet.
- M2 map + search: on GitHub `main` (fee5e34, 044bcb8, df5d752): `core/search` (21 JVM tests green) and `app` (MapLibre map, search UI, place card, share intent, locate cycle, Vietnam sea labels). The phone map is light "liberty" only, same as iOS (no dark phone map on iOS). The `app` part is verified only by CI.
- M3a routing (`core/routing`): port of iOS `RoutingService` (OSRM routes, heading fallback, alternatives + detour filter, vias, roundabout direction, Vietnam ETA). Golden test vs the real Swift output on 7 real OSRM answers, bit-exact; 8 tests green on the laptop. Laptop, not pushed yet.
- Next: M3b `core/nav` (on-route tracking, off-route/reroute gate, phone guidance, route simulator), then M3c app (route choice, HUD, voice, foreground service).