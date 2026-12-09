param(
    [string]$Version = ""
)

$ErrorActionPreference = "Stop"
$env:JAVA_HOME = "D:\AndroidTools\jdk-17.0.21.1+2"
$env:ANDROID_HOME = "D:\AndroidTools\sdk"
$env:GRADLE_USER_HOME = "D:\AndroidTools\gradle-cache"

$projectRoot = Split-Path -Parent $PSScriptRoot
Set-Location $projectRoot

& "D:\AndroidTools\gradle-8.9\bin\gradle.bat" testDebugUnitTest assembleDebug --no-daemon --console=plain
if ($LASTEXITCODE -ne 0) {
    exit $LASTEXITCODE
}

if ([string]::IsNullOrWhiteSpace($Version)) {
    $gradleFile = Get-Content (Join-Path $projectRoot "app\build.gradle.kts") -Raw
    if ($gradleFile -match 'versionName\s*=\s*"([^"]+)"') {
        $Version = $Matches[1]
    }
}

if (-not [string]::IsNullOrWhiteSpace($Version)) {
    $Version = $Version.TrimStart('v', 'V')
    $srcApk = Join-Path $projectRoot "app\build\outputs\apk\debug\app-debug.apk"
    $dstApk = Join-Path $projectRoot ("release\smart-ledger-v{0}-debug.apk" -f $Version)
    Copy-Item -Force $srcApk $dstApk
    $info = Get-Item $dstApk
    Write-Output ("APK_READY={0} ({1} bytes)" -f $info.FullName, $info.Length)
}
