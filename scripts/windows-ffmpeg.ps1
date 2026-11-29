# SPDX-License-Identifier: GPL-3.0-only
#
# Puts FFmpeg (ffplay, ffmpeg, ffprobe) into .tools/ffmpeg-win, where
# `:app-desktop:stageWindowsFfmpeg` picks it up for the installer — so a Windows copy plays
# without anything installed on the machine.
#
#   powershell -ExecutionPolicy Bypass -File scripts/windows-ffmpeg.ps1
#
# It is BtbN's stable win64 LGPL build: Valen decodes and re-wraps (-c copy), it never encodes,
# so the LGPL build is the whole of what it needs at half the GPL one's size. The shared variant
# keeps its libraries beside the executables in bin/, which is staged whole.
param(
    [string]$Out = (Join-Path $PSScriptRoot "..\.tools\ffmpeg-win")
)

$ErrorActionPreference = "Stop"

if (Test-Path (Join-Path $Out "ffplay.exe")) {
    Write-Host "FFmpeg already staged in $Out"
    exit 0
}

$asset = "ffmpeg-n8.1-latest-win64-lgpl-shared-8.1.zip"
$base = "https://github.com/FFmpeg-Builds/FFmpeg-Builds/releases/download/latest"
$zip = Join-Path $env:TEMP $asset

if (-not (Test-Path $zip)) {
    Write-Host "downloading $base/$asset"
    Invoke-WebRequest -Uri "$base/$asset" -OutFile $zip -UseBasicParsing
}

# The release's own checksums, checked before anything is unpacked.
$sums = Join-Path $env:TEMP "ffmpeg-checksums.sha256"
Invoke-WebRequest -Uri "$base/checksums.sha256" -OutFile $sums -UseBasicParsing
$line = Get-Content $sums | Where-Object { $_ -match [regex]::Escape($asset) } | Select-Object -First 1
if ($line) {
    $expected = ($line -split '\s+')[0].ToLower()
    $actual = (Get-FileHash $zip -Algorithm SHA256).Hash.ToLower()
    if ($actual -ne $expected) { throw "checksum mismatch for $asset" }
}

$extract = Join-Path $env:TEMP "ffmpeg-extract"
Expand-Archive -Path $zip -DestinationPath $extract -Force
$root = Get-ChildItem $extract -Directory | Select-Object -First 1
if (-not $root) { throw "the archive unpacked to nothing" }

Remove-Item -Recurse -Force $Out -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force $Out | Out-Null
# bin/ whole: the shared build's libraries sit beside its executables and are loaded from there.
Copy-Item (Join-Path $root.FullName "bin\*") $Out -Recurse -Force
$license = Join-Path $root.FullName "LICENSE.txt"
if (Test-Path $license) { Copy-Item $license $Out -Force }

foreach ($tool in @("ffplay.exe", "ffmpeg.exe", "ffprobe.exe")) {
    if (-not (Test-Path (Join-Path $Out $tool))) { throw "$tool did not land in $Out" }
}
$size = [math]::Round(((Get-ChildItem $Out -Recurse -File | Measure-Object -Property Length -Sum).Sum / 1MB), 1)
Write-Host "FFmpeg staged in $Out ($size MB)"