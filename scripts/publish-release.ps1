param(
    [string]$Version = "",
    [string]$CommitMessage = "",
    [string]$Repo = "yarmurasame/smart-ledger"
)

$ErrorActionPreference = "Stop"
$gitDir = "C:\Users\31674\AppData\Local\Microsoft\WinGet\Packages\Git.MinGit_Microsoft.Winget.Source_8wekyb3d8bbwe\cmd"
$env:PATH = "$gitDir;$env:PATH"
$git = Join-Path $gitDir "git.exe"
$gh = "C:\Program Files\GitHub CLI\gh.exe"

$projectRoot = Split-Path -Parent $PSScriptRoot
Set-Location $projectRoot

$versionJsonPath = Join-Path $projectRoot "release\version.json"
$meta = Get-Content $versionJsonPath -Raw -Encoding UTF8 | ConvertFrom-Json
if ([string]::IsNullOrWhiteSpace($Version)) {
    $Version = [string]$meta.versionName
}
$Version = $Version.TrimStart('v', 'V')
if ([string]::IsNullOrWhiteSpace($Version)) {
    throw "Version is empty in release\version.json"
}
if ([string]::IsNullOrWhiteSpace($CommitMessage)) {
    $CommitMessage = "release: publish v$Version"
}
$notes = [string]$meta.releaseNotes
if ([string]::IsNullOrWhiteSpace($notes)) {
    $notes = "星记账 v$Version 更新"
}

$apkPath = Join-Path $projectRoot ("release\smart-ledger-v{0}-debug.apk" -f $Version)
if (-not (Test-Path $apkPath)) {
    throw "APK not found: $apkPath"
}
$apkSha256 = (Get-FileHash -Algorithm SHA256 -Path $apkPath).Hash.ToLowerInvariant()
if ($notes -notmatch '(?i)sha-?256') {
    $notes = ($notes.TrimEnd() + "`n`nSHA256: " + $apkSha256)
}

& $git add app/src app/build.gradle.kts release/version.json scripts README.md
& $git diff --cached --quiet
if ($LASTEXITCODE -ne 0) {
    & $git commit -m $CommitMessage
    if ($LASTEXITCODE -ne 0) {
        exit $LASTEXITCODE
    }
}

& $git push origin main
if ($LASTEXITCODE -ne 0) {
    exit $LASTEXITCODE
}

& $gh release create ("v{0}" -f $Version) $apkPath --repo $Repo --target main --title ("星记账 v{0}" -f $Version) --notes $notes
if ($LASTEXITCODE -ne 0) {
    exit $LASTEXITCODE
}

$latest = Invoke-RestMethod ("https://api.github.com/repos/{0}/releases/latest" -f $Repo)
Write-Output ("LATEST_TAG={0}" -f $latest.tag_name)
Write-Output ("ASSET_URL={0}" -f $latest.assets[0].browser_download_url)
