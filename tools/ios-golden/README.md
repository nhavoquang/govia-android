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
