# Copies the ClockZone enum (pure geometry) out of iOS ClockPositionPicker.swift, unchanged.
param(
    [string]$Ios = 'D:\PROJECTS\govia-ios\GoVia',
    [Parameter(Mandatory = $true)][string]$Out
)
$ErrorActionPreference = 'Stop'
$utf8 = New-Object Text.UTF8Encoding($false)
$lines = [IO.File]::ReadAllLines("$Ios\ClockPositionPicker.swift", $utf8)
$s = [Array]::IndexOf($lines, 'enum ClockZone {')
$e = -1
for ($i = $s + 1; $i -lt $lines.Count; $i++) { if ($lines[$i].StartsWith('/// Draws the watch')) { $e = $i; break } }
if ($s -lt 0 -or $e -lt 0) { throw 'ClockZone not found' }
[IO.File]::WriteAllLines("$Out\ClockZone.swift", @('import Foundation', '') + $lines[($s - 3)..($e - 1)], $utf8)
Write-Output "extracted: ClockZone $($e - $s + 3) lines"
