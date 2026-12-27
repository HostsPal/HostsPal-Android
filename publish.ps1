# Builds dist\web\android\HostsPal-<version>.apk (signed) and latest.json for the in-app updater.
#
# Usage:  .\publish.ps1                       notes come from CHANGELOG.md
#         .\publish.ps1 -Notes "Fixes …"
#         .\publish.ps1 -Website <folder>     also copies both files to <folder>\download\android
#
# Raise versionCode in app\build.gradle.kts for every release. Upload the APK first, latest.json last.
param(
    [string]$Notes,
    [string]$Website
)
$ErrorActionPreference = 'Stop'
$root = $PSScriptRoot
if (-not (Test-Path (Join-Path $root 'keystore.properties'))) { throw 'keystore.properties is missing - the APK would not be signed.' }

$gradle = Get-Content (Join-Path $root 'app\build.gradle.kts') -Raw
$code = [int]([regex]::Match($gradle, 'versionCode\s*=\s*(\d+)').Groups[1].Value)
$name = [regex]::Match($gradle, 'versionName\s*=\s*"([^"]+)"').Groups[1].Value
if (-not $code -or -not $name) { throw 'versionCode/versionName not found in app\build.gradle.kts' }

if (-not $env:JAVA_HOME) {
    $jdk = Get-ChildItem "$env:USERPROFILE\.jdks" -Directory -Filter 'jdk-17*' -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($jdk) { $env:JAVA_HOME = $jdk.FullName }
}
& (Join-Path $root 'gradlew.bat') -p $root testWebDebugUnitTest assembleWebRelease --console=plain -q
if ($LASTEXITCODE -ne 0) { throw "Gradle failed (exit code $LASTEXITCODE)" }

if (-not $Notes) {
    $changelog = Join-Path $root 'CHANGELOG.md'
    if (Test-Path $changelog) {
        $m = [regex]::Match((Get-Content $changelog -Raw -Encoding UTF8), "(?ms)^## \[?$([regex]::Escape($name))\]?[^\n]*\n(.*?)(?=^## |\z)")
        if ($m.Success) { $Notes = (($m.Groups[1].Value -split "`n") | ForEach-Object { $_.Trim() -replace '^[-*]\s*', '' } | Where-Object { $_ }) -join ' ' }
    }
}

$out = Join-Path $root 'dist\web\android'
New-Item -ItemType Directory -Force $out | Out-Null
Get-ChildItem $out -Filter 'HostsPal-*.apk' | Remove-Item -Force
$apkName = "HostsPal-$name.apk"
$apk = Join-Path $out $apkName
Copy-Item (Join-Path $root 'app\build\outputs\apk\web\release\app-web-release.apk') $apk -Force
$sha = (Get-FileHash $apk -Algorithm SHA256).Hash.ToLowerInvariant()

$manifest = [ordered]@{
    version     = $name
    versionCode = $code
    url         = $apkName          # relative to latest.json
    sha256      = $sha
    notes       = [string]$Notes
    published   = (Get-Date).ToString('yyyy-MM-ddTHH:mm:sszzz')
}
# Without a BOM, or the app cannot read the file
[IO.File]::WriteAllText((Join-Path $out 'latest.json'), ($manifest | ConvertTo-Json), (New-Object Text.UTF8Encoding $false))
"HostsPal for Android $name (versionCode $code)"
"APK:     $apk"
"SHA-256: $sha"

if ($Website) {
    $target = Join-Path $Website 'download\android'
    New-Item -ItemType Directory -Force $target | Out-Null
    Get-ChildItem $target -Filter 'HostsPal-*.apk' | Remove-Item -Force
    Copy-Item $apk, (Join-Path $out 'latest.json') $target -Force
    "Copied to $target"
}
