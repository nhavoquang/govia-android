# Copies the live watch stream logic of iOS NavModel.swift (streamWatchLocation, resetOffRouteState, angleDiffDeg,
# the reroute classification at the end of prepare(), the revert when a reroute fails), unchanged, into the
# LiveShim.swift template and writes $Out\LiveModel.swift. Blocks are found by their first line and the line
# after them, so the script fails loudly if iOS moves them.
param(
    [string]$Ios = 'D:\PROJECTS\govia-ios\GoVia',
    [Parameter(Mandatory = $true)][string]$Out
)
$ErrorActionPreference = 'Stop'
$utf8 = New-Object Text.UTF8Encoding($false)

function Get-Block([string[]]$lines, [string]$first, [string]$beforeStart) {
    $s = [Array]::IndexOf($lines, $first)
    if ($s -lt 0) { throw "start not found: $first" }
    $e = -1
    for ($i = $s + 1; $i -lt $lines.Count; $i++) { if ($lines[$i].StartsWith($beforeStart)) { $e = $i; break } }
    if ($e -lt 0) { throw "end not found: $beforeStart" }
    return $lines[$s..($e - 1)]
}

$nm = [IO.File]::ReadAllLines("$Ios\NavModel.swift", $utf8)
$reset = Get-Block $nm '    private func resetOffRouteState() {' '    /// Periodic 0.55 s heartbeat'
$stream = Get-Block $nm '    func streamWatchLocation(_ location: CLLocation, force: Bool = false) {' '    /// Updates live iPhone HUD metrics'
$angle = Get-Block $nm '    private static func angleDiffDeg(_ a: Double, _ b: Double) -> Double {' '    func clear() {'
$classify = Get-Block $nm '        if isReroute, pendingRerouteClassification, let newRoute = watchRoute {' '        if (thenSend || sendWhenMapReady) && watchRoute != nil {'
$fail = Get-Block $nm '                    if offState == 2 { offState = 1 }' '                    sendStatus = L("Ch'

$shim = [IO.File]::ReadAllText("$PSScriptRoot\LiveShim.swift", $utf8)
$shim = $shim.Replace('    // @@RESET@@', ($reset -join "`n")).Replace('    // @@STREAM@@', ($stream -join "`n")).Replace('    // @@ANGLE@@', ($angle -join "`n"))
$shim = $shim.Replace('        // @@CLASSIFY@@', ($classify -join "`n")).Replace('        // @@FAIL@@', ($fail -join "`n"))
[IO.File]::WriteAllText("$Out\LiveModel.swift", $shim, $utf8)
Write-Output "extracted: reset $($reset.Count), stream $($stream.Count), angle $($angle.Count), classify $($classify.Count), fail $($fail.Count) lines"
