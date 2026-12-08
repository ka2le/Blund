param([switch]$SkipChecks)

$ErrorActionPreference = 'Stop'
$projectRoot = $PSScriptRoot
$jdkRoot = Join-Path $projectRoot '.tools\jdk'
$localJdk = Get-ChildItem -LiteralPath $jdkRoot -Directory -ErrorAction SilentlyContinue |
    Where-Object { Test-Path -LiteralPath (Join-Path $_.FullName 'bin\javac.exe') } |
    Select-Object -First 1
if ($localJdk) { $env:JAVA_HOME = $localJdk.FullName }
if (-not $env:JAVA_HOME) { throw 'Configure a JDK 21 installation in JAVA_HOME first.' }
$env:GRADLE_USER_HOME = Join-Path $projectRoot '.tools\gradle-home'
$env:ANDROID_USER_HOME = Join-Path $projectRoot '.tools\android-user'
New-Item -ItemType Directory -Force -Path (Join-Path $projectRoot '.signing'), $env:ANDROID_USER_HOME | Out-Null
$signingKey = Join-Path $projectRoot '.signing\debug.keystore'
if (-not (Test-Path -LiteralPath $signingKey)) {
    & (Join-Path $env:JAVA_HOME 'bin\keytool.exe') -genkeypair -keystore $signingKey `
        -storepass android -alias androiddebugkey -keypass android -keyalg RSA -keysize 2048 `
        -validity 10000 -dname 'CN=Bedtime Development'
    if ($LASTEXITCODE -ne 0) { throw 'Could not create the development signing key.' }
}

Push-Location -LiteralPath $projectRoot
try {
    $tasks = @(if ($SkipChecks) { 'assembleRelease' } else { 'testDebugUnitTest'; 'lintDebug'; 'assembleRelease' })
    & (Join-Path $projectRoot 'gradlew.bat') @tasks --console=plain
    if ($LASTEXITCODE -ne 0) { throw "Android build failed (exit $LASTEXITCODE)." }
    $outputDir = Join-Path $projectRoot 'dist'
    New-Item -ItemType Directory -Force -Path $outputDir | Out-Null
    $builtApk = Join-Path $projectRoot 'app\build\outputs\apk\release\app-release.apk'
    Copy-Item -LiteralPath $builtApk -Destination (Join-Path $outputDir 'Blund.apk')
    # Keep the original download path current for existing shortcuts.
    Copy-Item -LiteralPath $builtApk -Destination (Join-Path $outputDir 'BedtimePlayer.apk')
    Write-Output "APK: $(Join-Path $outputDir 'Blund.apk')"
} finally { Pop-Location }
