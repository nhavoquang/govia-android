# iOS golden vectors for `core/watchproto`

`core/watchproto/src/test/resources/golden/ios-watchpacker-<commit>.txt` is the exact output of the
**unmodified iOS `WatchPacker.swift`** for fixed fixtures. `WatchPackerGoldenTest` runs the same fixtures
through the Kotlin port and compares every line, so the Android app sends byte-identical messages.

Regenerate after `govia-ios` changes `WatchPacker.swift` or `WatchSettings.swift` (needs Swift for Windows):

```powershell
$w = "$env:TEMP\govia-golden"; New-Item -ItemType Directory -Force $w | Out-Null
Get-Content D:\PROJECTS\govia-ios\GoVia\WatchPacker.swift -Encoding utf8 | Where-Object { $_ -ne 'import CoreLocation' } | Set-Content "$w\WatchPacker.swift" -Encoding utf8
Copy-Item D:\PROJECTS\govia-android\tools\ios-golden\*.swift $w
cd $w; swiftc -O Shims.swift Cfg.swift WatchPacker.swift main.swift -o gen.exe; .\gen.exe > golden.txt
```

- `Shims.swift`: stand-ins for CoreLocation and the iOS model structs (only the fields the packer reads).
- `Cfg.swift`: the stored settings with iOS defaults + the `message` getter pasted verbatim from `WatchSettings.swift`.
  Re-paste it when that getter changes.
- `main.swift`: the fixtures and cases. `WatchPackerGoldenTest.kt` mirrors it; keep both in step.

Copy `golden.txt` to the resources folder under the new commit name and update the file name in the test.

## Routing (`core/routing`)

`core/routing/src/test/resources/golden/ios-routing-<commit>.txt` is the output of the **unmodified iOS
`RoutingService.swift`** (OSRM parsing, turn building, roundabout direction, ETA calibration, alternative filter,
request URLs) on the real OSRM answers in `core/routing/src/test/resources/osrm/` (fetched once from
routing.openstreetmap.de: Ho Chi Minh City, Hanoi, Da Nang, roundabouts, via points, a `NoSegment` error).
`RoutingGoldenTest` prints the same lines from the Kotlin port; doubles are compared by their bits.

```powershell
$w = "$env:TEMP\govia-routing-golden"; New-Item -ItemType Directory -Force $w | Out-Null
# Only change: CoreLocation is replaced by FoundationNetworking (URLSession lives there on Windows).
Get-Content D:\PROJECTS\govia-ios\GoVia\RoutingService.swift -Encoding utf8 | ForEach-Object { if ($_ -eq 'import CoreLocation') { '#if canImport(FoundationNetworking)'; 'import FoundationNetworking'; '#endif' } else { $_ } } | Set-Content "$w\RoutingService.swift" -Encoding utf8
Copy-Item D:\PROJECTS\govia-android\tools\ios-golden\routing\*.swift $w
cd $w; swiftc -O RoutingShims.swift RoutingService.swift main.swift -o rgen.exe
$o = "D:\PROJECTS\govia-android\core\routing\src\test\resources\osrm"
$names = (Get-ChildItem $o\*.json | ForEach-Object BaseName) -join ' '
cmd /c "rgen.exe `"$o`" $names > golden.txt"   # cmd keeps the UTF-8 bytes; convert CRLF to LF before copying
```

- `routing/RoutingShims.swift`: CoreLocation coordinate, `L()` (Vietnamese) and an offline router that is never installed.
- `routing/main.swift`: the cases. `RoutingGoldenTest.kt` mirrors it and its fixture list; keep both in step.
## Navigation (`core/nav`)

`core/nav/src/test/resources/golden/ios-nav-<commit>.txt` comes from the **unmodified iOS** `GuidanceTracker`
(PhoneGuidance.swift), the decision/phrase part of `VoiceGuidance`, `RerouteGate` and `NavModel.distanceText` /
`durationText`, run on fake drives along three real OSRM routes (wobble, an off-route excursion, jumps back,
inaccurate fixes). `nav/extract.ps1` copies those blocks out of the iOS files unchanged (the rest of each file
needs CoreLocation / notifications / speech, which do not build on Windows).

```powershell
$w = "$env:TEMP\govia-nav-golden"; New-Item -ItemType Directory -Force $w | Out-Null
# RoutingService.swift prepared as in the routing section above, then:
Copy-Item D:\PROJECTS\govia-android\tools\ios-golden\routing\RoutingShims.swift, D:\PROJECTS\govia-android\tools\ios-golden\nav\main.swift $w
& D:\PROJECTS\govia-android\tools\ios-golden\nav\extract.ps1 -Out $w
cd $w; swiftc -O RoutingShims.swift RoutingService.swift NavLogic.swift VoiceGuidance.swift main.swift -o navgen.exe
$o = "D:\PROJECTS\govia-android\core\routing\src\test\resources\osrm"
cmd /c "`"$w\navgen.exe`" `"$o`" hcm-danchu-roundabout hcm-benthanh-landmark81-alt hanoi-via2 > `"$w\golden.txt`""
```

Progress values (`p=`, `m=`, `r=`) pass through `cos`; math libraries differ in the last bit now and then, so
`NavGoldenTest` allows a few ulps there. Events, turns, texts and voice lines must match exactly.

## Live stream (`core/watchproto` `WatchLive`)

`core/watchproto/src/test/resources/golden/ios-live-d02126e.txt` is the output of the **unmodified iOS live
stream** of `NavModel.swift` (`streamWatchLocation`, `resetOffRouteState`, `angleDiffDeg`, the Case A / Case B
classification at the end of `prepare`, the revert of a failed reroute) driven by the steps in
`core/watchproto/src/test/resources/live/script.txt`. `WatchLiveGoldenTest` runs the same script through the
Kotlin port and compares every packet sent to the watch, every reroute started and the off-route state.
`live/extract.ps1` pastes those NavModel blocks into `live/LiveShim.swift` (a stand-in NavModel with a fake
clock, a queued `Task` and a recording watch link). `CLLocation.distance(from:)` is a haversine in the shim
and in Kotlin (Apple does not publish its formula).

```powershell
$w = "$env:TEMP\govia-live-golden"; New-Item -ItemType Directory -Force $w | Out-Null
$u = New-Object Text.UTF8Encoding($false)
[IO.File]::WriteAllLines("$w\WatchPacker.swift", ([IO.File]::ReadAllLines('D:\PROJECTS\govia-ios\GoVia\WatchPacker.swift', $u) | Where-Object { $_ -ne 'import CoreLocation' }), $u)
powershell -ExecutionPolicy Bypass -File D:\PROJECTS\govia-android\tools\ios-golden\live\extract.ps1 -Out $w
Copy-Item D:\PROJECTS\govia-android\tools\ios-golden\Shims.swift, D:\PROJECTS\govia-android\tools\ios-golden\Cfg.swift, D:\PROJECTS\govia-android\tools\ios-golden\live\main.swift $w
cd $w; swiftc -O Shims.swift Cfg.swift WatchPacker.swift LiveModel.swift main.swift -o livegen.exe
cmd /c "$w\livegen.exe D:\PROJECTS\govia-android\core\watchproto\src\test\resources\live\script.txt > $w\golden.txt"   # then CRLF -> LF
```

## Simulator (`core/nav` `RouteSimulator`)

`core/nav/src/test/resources/golden/ios-sim-d02126e.txt` is every fake fix the **unmodified iOS `RouteSimulator`
class** emits along the three OSRM routes (play, jump before the next turn, speed changes, off route for 5 s and
2 s, reset, speed 0, run past the end). `sim/extract.ps1` copies the class (not the SwiftUI panel); `sim/SimShim.swift`
stands in for CoreLocation, `@Published`, the clock and `Task` (each `Task.sleep` is one 0.5 s tick).
`SimGoldenTest` allows a few ulps in the numbers (`cos`/`sin`/`atan2` differ in the last bit between libraries).

```powershell
$w = "$env:TEMP\govia-sim-golden"; New-Item -ItemType Directory -Force $w | Out-Null
# RoutingService.swift prepared as in the routing section above, then:
powershell -ExecutionPolicy Bypass -File D:\PROJECTS\govia-android\tools\ios-golden\sim\extract.ps1 -Out $w
Copy-Item D:\PROJECTS\govia-android\tools\ios-golden\routing\RoutingShims.swift, D:\PROJECTS\govia-android\tools\ios-golden\sim\SimShim.swift, D:\PROJECTS\govia-android\tools\ios-golden\sim\main.swift $w
cd $w; swiftc -O RoutingShims.swift RoutingService.swift SimShim.swift RouteSimulator.swift main.swift -o simgen.exe
$o = "D:\PROJECTS\govia-android\core\routing\src\test\resources\osrm"
cmd /c "`"$w\simgen.exe`" `"$o`" hcm-danchu-roundabout hcm-benthanh-landmark81-alt hanoi-via2 > `"$w\golden.txt`""
```

## Clock zone (`core/watchproto` `ClockZone`)

`core/watchproto/src/test/resources/golden/ios-clockzone-d02126e.txt` is `ClockZone.clamp` and `fits` of the
**unmodified iOS `ClockZone` enum** (from `ClockPositionPicker.swift`) on a grid of wanted points for both face
shapes. `clock/extract.ps1` copies the enum; `clock/main.swift` prints the grid. `ClockZoneGoldenTest` compares.

```powershell
$w = "$env:TEMP\govia-clock-golden"; New-Item -ItemType Directory -Force $w | Out-Null
powershell -ExecutionPolicy Bypass -File D:\PROJECTS\govia-android\tools\ios-golden\clock\extract.ps1 -Out $w
Copy-Item D:\PROJECTS\govia-android\tools\ios-golden\clock\main.swift $w
cd $w; swiftc -O ClockZone.swift main.swift -o clockgen.exe
cmd /c "`"$w\clockgen.exe`" > `"$w\golden.txt`""
```

## Offline router (`core/routing` `ValhallaRouter`)

`core/routing/src/test/resources/golden/ios-valhalla-d02126e.txt` is the output of the **unmodified iOS
`ValhallaRouter.swift`** request builder and answer parser (maneuvers to turns, roundabout direction, lane-shift and
"continue" folding, polyline6) on real Valhalla answers in `core/routing/src/test/resources/valhalla/` (fetched once
from valhalla1.openstreetmap.de with iOS-shaped requests: motorbike and car, alternates, via points, heading) plus a
few odd answers and requests. `valhalla/extract.ps1` copies the static part of the class (the engine part needs the
C++ library). `ValhallaGoldenTest` compares routes by bits and requests as JSON.

```powershell
$w = "$env:TEMP\govia-valhalla-golden"; New-Item -ItemType Directory -Force $w | Out-Null
# RoutingService.swift prepared as in the routing section above, then:
powershell -ExecutionPolicy Bypass -File D:\PROJECTS\govia-android\tools\ios-golden\valhalla\extract.ps1 -Out $w
Copy-Item D:\PROJECTS\govia-android\tools\ios-golden\routing\RoutingShims.swift, D:\PROJECTS\govia-android\tools\ios-golden\valhalla\main.swift $w
cd $w; swiftc -O RoutingShims.swift RoutingService.swift ValhallaParse.swift main.swift -o vgen.exe
$o = "D:\PROJECTS\govia-android\core\routing\src\test\resources\valhalla"
$names = (Get-ChildItem $o\*.json | ForEach-Object BaseName) -join ' '
cmd /c "`"$w\vgen.exe`" `"$o`" $names > `"$w\golden.txt`""
```
