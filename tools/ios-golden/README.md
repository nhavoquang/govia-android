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