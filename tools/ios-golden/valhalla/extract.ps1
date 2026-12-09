# Copies the request builder and the answer parser (all static funcs) out of iOS ValhallaRouter.swift, unchanged,
# into `enum ValhallaParse` (the engine part needs the Valhalla C++ library and is left out).
param(
    [string]$Ios = 'D:\PROJECTS\govia-ios\GoVia',
    [Parameter(Mandatory = $true)][string]$Out
)
$ErrorActionPreference = 'Stop'
$utf8 = New-Object Text.UTF8Encoding($false)
$lines = [IO.File]::ReadAllLines("$Ios\ValhallaRouter.swift", $utf8)
$s = [Array]::IndexOf($lines, '    // MARK: - Request Builder')
$e = [Array]::LastIndexOf($lines, '}')
if ($s -lt 0 -or $e -le $s) { throw 'ValhallaRouter parts not found' }
$body = @('import Foundation', '', 'enum ValhallaParse {') + $lines[$s..($e - 1)] + @('}')
[IO.File]::WriteAllLines("$Out\ValhallaParse.swift", $body, $utf8)
Write-Output "extracted: $($e - $s) lines"
