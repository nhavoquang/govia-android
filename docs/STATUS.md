# GoVia Android status (update when it changes)

Last updated: 2026-12-08.

- M0 scaffold: on GitHub `main` (808fef7), CI green.
- M1 protocol (`core/watchproto`): written on the laptop session, golden tests vs real Swift output green there (commit a0d4792, LOCAL, not pushed: laptop needs a GitHub login). Cloud has a backup of an older M1 in /home/user/m1-cloud-backup (not used).
  Still to add on top of it: `WatchEvents.parse` (ack/started/reroute/arrived/ended, ids optional) and `withPlatform(cfg, pf, pv, fx)` for the iOS/Android declaration (see PLAN M6).
- M2 map + search (cloud, uncommitted): `core/search` (Photon/Nominatim, Google Maps links, favourites, recents; 23 JVM tests green) and `app` (MapLibre map, search UI, place card, share intent, locate cycle, Vietnam sea labels). The `app` part is unverified until CI builds it.
- Next: M3 routing + navigation (OSRM, route choice, HUD, voice, reroute, foreground service).
