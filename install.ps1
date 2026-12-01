param([string]$Device)

$ErrorActionPreference = 'Stop'
$adb = Join-Path $PSScriptRoot '.tools\android-sdk\platform-tools\adb.exe'
$apk = Join-Path $PSScriptRoot 'dist\Blund.apk'
if (-not (Test-Path -LiteralPath $adb)) { throw 'Android platform-tools are missing.' }
if (-not (Test-Path -LiteralPath $apk)) { throw 'Build the APK first with .\build.ps1.' }

if (-not $Device) {
    $devices = @(& $adb devices | ForEach-Object {
        if ($_ -match '^([^\s]+)\s+device$') { $Matches[1] }
    })
    if ($devices.Count -eq 0) { throw 'Connect your phone, enable USB debugging, and approve the debugging prompt on the phone.' }
    if ($devices.Count -gt 1) { throw 'Multiple devices are connected. Run .\install.ps1 -Device SERIAL for the intended phone.' }
    $Device = $devices[0]
}

& $adb -s $Device install -r $apk
if ($LASTEXITCODE -ne 0) { throw 'APK installation failed.' }
& $adb -s $Device shell am start -n 'dev.kalle.bedtime/.MainActivity'
if ($LASTEXITCODE -ne 0) { throw 'Installed, but could not launch the app.' }
