# Copies the pure navigation logic out of the iOS sources, unchanged, into $Out for the Swift golden generator.
# The iOS files also hold CoreLocation / notification / speech code that cannot build on Windows, so only these
# blocks are taken (found by their first and last lines, so the script fails loudly if iOS moves them).
param(
    [string]$Ios = 'D:\PROJECTS\govia-ios\GoVia',
    [Parameter(Mandatory = $true)][string]$Out
)
$ErrorActionPreference = 'Stop'
$utf8 = New-Object Text.UTF8Encoding($false)

function Get-Block([string[]]$lines, [string]$first, [string]$beforeLine) {
    $s = [Array]::IndexOf($lines, $first)
    if ($s -lt 0) { throw "start not found: $first" }
    $e = -1
    for ($i = $s + 1; $i -lt $lines.Count; $i++) { if ($lines[$i] -eq $beforeLine) { $e = $i; break } }
    if ($e -lt 0) { throw "end not found: $beforeLine" }
    return $lines[$s..($e - 1)]
}

$pg = [IO.File]::ReadAllLines("$Ios\PhoneGuidance.swift", $utf8)
$tracker = Get-Block $pg 'struct GuidanceTracker {' '/// Runs `GuidanceTracker` on live GPS (also with the screen locked) and posts the notifications.'

$nm = [IO.File]::ReadAllLines("$Ios\NavModel.swift", $utf8)
$texts = Get-Block $nm '    static func distanceText(_ meters: Double) -> String {' '/// Decides whether a reroute request starts a new route calculation.'
$gate = Get-Block $nm 'struct RerouteGate {' '/// The trip the watch is navigating, saved so a reroute can still be answered after iOS restarted the app.'

$vg = [IO.File]::ReadAllLines("$Ios\VoiceGuidance.swift", $utf8)
$state = Get-Block $vg '    private var announcedFar = Set<Int>()' '    var isEnabled: Bool {'
$reset = Get-Block $vg '    func reset() {' '    func stop() {'
$update = Get-Block $vg '    /// Evaluates current turn progress and speaks at ~300 m and ~60 m without repeating.' '    // MARK: - Speech Synthesis'
$phrases = Get-Block $vg '    // MARK: - Natural Turn Phrases' '}'

$navSwift = @('import Foundation', '') + $tracker + @('', 'enum NavModel {') + $texts + @('', '') + $gate
[IO.File]::WriteAllLines("$Out\NavLogic.swift", $navSwift, $utf8)

$shim = [IO.File]::ReadAllText("$PSScriptRoot\VoiceShim.swift", $utf8)
$shim = $shim.Replace('    // @@VOICE_STATE@@', (($state + $reset) -join "`n")).Replace('    // @@VOICE_UPDATE@@', ($update -join "`n")).Replace('    // @@VOICE_PHRASES@@', ($phrases -join "`n"))
[IO.File]::WriteAllText("$Out\VoiceGuidance.swift", $shim, $utf8)
Write-Output "extracted: tracker $($tracker.Count), texts $($texts.Count), gate $($gate.Count), voice $($state.Count + $reset.Count + $update.Count + $phrases.Count) lines"
