# Copies the RouteSimulator class out of iOS RouteSimulator.swift, unchanged, into $Out\RouteSimulator.swift.
# The rest of the file is the SwiftUI panel, which does not build on Windows. SimShim.swift stands in for
# CoreLocation, Combine's @Published, the clock and Task.
param(
    [string]$Ios = 'D:\PROJECTS\govia-ios\GoVia',
    [Parameter(Mandatory = $true)][string]$Out
)
$ErrorActionPreference = 'Stop'
$utf8 = New-Object Text.UTF8Encoding($false)
$lines = [IO.File]::ReadAllLines("$Ios\RouteSimulator.swift", $utf8)
$s = [Array]::IndexOf($lines, '/// In-place route simulator for testing live `pos`, `vp`, `lbl`, `sl/nsl`, and off-route on Watch Fit 4 at a desk.')
$e = [Array]::IndexOf($lines, '/// Collapsible left-edge drawer for "Route Simulator (Test)" so it never covers the bottom bar.')
if ($s -lt 0 -or $e -lt 0) { throw 'RouteSimulator class not found' }
[IO.File]::WriteAllLines("$Out\RouteSimulator.swift", @('import Foundation', '') + $lines[$s..($e - 1)], $utf8)
Write-Output "extracted: RouteSimulator $($e - $s) lines"
