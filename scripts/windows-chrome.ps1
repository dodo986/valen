# SPDX-License-Identifier: GPL-3.0-only
#
# Puts the Chrome runtime Valen plays Spotify through into .tools/chrome-win, where
# `:app-desktop:stageWindowsBrowser` picks it up for the installer.
#
#   powershell -ExecutionPolicy Bypass -File scripts/windows-chrome.ps1
#   powershell -ExecutionPolicy Bypass -File scripts/windows-chrome.ps1 -Install   # if Chrome is missing
#
# It is Google Chrome, not Chromium: the Web Player's streams are DRM-protected, and Chrome is the
# build that carries the Widevine module. It is copied from an installed Chrome, because that is
# the only form Google ships it in that can be laid out as files (their MSI installs through its
# own setup program rather than extracting a folder). Without it the package still works, using
# the machine's own Chrome or Edge — which every Windows 10 and 11 machine has.
param(
    [string]$Out = (Join-Path $PSScriptRoot "..\.tools\chrome-win"),
    [switch]$Install
)

$ErrorActionPreference = "Stop"

function Find-ChromeApplication {
    $roots = @(
        (Join-Path $env:ProgramFiles "Google\Chrome\Application"),
        (Join-Path ${env:ProgramFiles(x86)} "Google\Chrome\Application"),
        (Join-Path $env:LOCALAPPDATA "Google\Chrome\Application")
    ) | Where-Object { $_ -and (Test-Path (Join-Path $_ "chrome.exe")) }
    return $roots | Select-Object -First 1
}

$application = Find-ChromeApplication
if (-not $application -and $Install) {
    Write-Host "Chrome is not installed; installing it with winget"
    winget install --id Google.Chrome --silent --accept-package-agreements --accept-source-agreements
    $application = Find-ChromeApplication
}
if (-not $application) {
    throw "Chrome is not installed. Run this with -Install, or package without a bundled browser."
}

Write-Host "copying Chrome from $application"
Remove-Item -Recurse -Force $Out -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force $Out | Out-Null
# robocopy, not Copy-Item: a running Chrome keeps its files mapped and a plain copy trips over them.
$copied = Start-Process robocopy.exe -ArgumentList "`"$application`"", "`"$Out`"", "/E", "/NFL", "/NDL", "/NJH", "/NJS" `
    -Wait -PassThru -NoNewWindow
if ($copied.ExitCode -ge 8) { throw "robocopy exited $($copied.ExitCode)" }

$exe = Join-Path $Out "chrome.exe"
if (-not (Test-Path $exe)) { throw "chrome.exe did not land in $Out" }

# Valen announces an ordinary Chrome user agent, and needs the engine's own number to build one.
$version = (Get-ChildItem -Path $Out -Directory |
    Where-Object { $_.Name -match '^\d+\.\d+\.\d+\.\d+$' } |
    Sort-Object { [version]$_.Name } -Descending |
    Select-Object -First 1).Name
if ($version) { Set-Content -Path (Join-Path $Out "chrome-version.txt") -Value $version -NoNewline -Encoding ascii }

# The installer's own artifacts are not the runtime: chrome_proxy.exe exists to make shortcuts,
# SetupMetrics and the visual-elements manifest belong to the install, not the playback engine.
Remove-Item (Join-Path $Out "chrome_proxy.exe") -Force -ErrorAction SilentlyContinue
Remove-Item (Join-Path $Out "chrome.VisualElementsManifest.xml") -Force -ErrorAction SilentlyContinue
Remove-Item (Join-Path $Out "SetupMetrics") -Recurse -Force -ErrorAction SilentlyContinue

# Chrome's first-run reads this beside the executable: no desktop, quick-launch or taskbar
# shortcut is ever created for the engine Valen carries (see stageWindowsBrowser, which writes
# the same file into the packaged copy).
$prefs = @'
{
  "distribution": {
    "skip_first_run_ui": true,
    "create_all_shortcuts": false,
    "do_not_create_desktop_shortcut": true,
    "do_not_create_quick_launch_shortcut": true,
    "do_not_create_taskbar_shortcut": true,
    "do_not_launch_chrome": true,
    "make_chrome_default": false,
    "make_chrome_default_for_user": false
  }
}
'@
Set-Content -Path (Join-Path $Out "initial_preferences") -Value $prefs -Encoding ascii

$size = [math]::Round(((Get-ChildItem $Out -Recurse -File | Measure-Object -Property Length -Sum).Sum / 1MB), 1)
Write-Host "Chrome $version staged in $Out ($size MB)"