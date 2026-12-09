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
    $sha256 = (Get-FileHash -Algorithm SHA256 -Path $dstApk).Hash.ToLowerInvariant()
    $versionJsonPath = Join-Path $projectRoot "release\version.json"
    if (Test-Path $versionJsonPath) {
        $meta = Get-Content $versionJsonPath -Raw -Encoding UTF8 | ConvertFrom-Json
        if ([string]$meta.versionName -eq $Version) {
            if ($null -eq $meta.PSObject.Properties["sha256"]) {
                $meta | Add-Member -NotePropertyName "sha256" -NotePropertyValue $sha256
            } else {
                $meta.sha256 = $sha256
            }
            $jsonOut = $meta | ConvertTo-Json -Depth 5
            [System.IO.File]::WriteAllText($versionJsonPath, $jsonOut + "`n", (New-Object System.Text.UTF8Encoding($false)))
        }
    }
    Write-Output ("APK_READY={0} ({1} bytes)" -f $info.FullName, $info.Length)
    Write-Output ("APK_SHA256={0}" -f $sha256)
}
