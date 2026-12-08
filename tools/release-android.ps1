<#
Publishes an Android update on GitHub Releases. Installed apps find it on
their next start (at most every 6 hours) or in Settings > Updates.

Before running it:
  1. Raise versionCode and versionName in android/app/build.gradle.kts
     (the app only offers a versionName newer than its own).
  2. Sign in to GitHub once on this computer:  gh auth login

Usage (from the project folder):
  .\tools\release-android.ps1 -Notes "Casting: mega and videa, faster start"
  .\tools\release-android.ps1 -NotesFile notes.md
  .\tools\release-android.ps1 -Notes "..." -Draft     # check the release on GitHub before publishing

The APK must be signed with the release key in android/keystore.properties,
or phones refuse the update; the script stops if that file is missing.
#>
param(
    [string]$Notes = "",
    [string]$NotesFile = "",
    [switch]$Draft
)
# Native tools (gh, gradle) write normal messages to stderr, which Windows PowerShell 5.1
# turns into errors under "Stop"; each one is checked by its exit code instead.
$ErrorActionPreference = "Continue"
$root = Split-Path -Parent $PSScriptRoot
$android = Join-Path $root "android"

if (-not (Test-Path (Join-Path $android "keystore.properties"))) {
    throw "android/keystore.properties is missing: the APK would not be signed with the release key (see README)."
}
if (-not (Get-Command gh -ErrorAction SilentlyContinue)) { throw "GitHub CLI (gh) is not installed: winget install GitHub.cli" }
gh auth status | Out-Null
if ($LASTEXITCODE -ne 0) { throw "Not signed in to GitHub: run gh auth login" }

$gradle = Get-Content (Join-Path $android "app/build.gradle.kts") -Raw
$version = [regex]::Match($gradle, 'versionName\s*=\s*"([^"]+)"').Groups[1].Value
if (-not $version) { throw "versionName not found in android/app/build.gradle.kts" }
$tag = "android-v$version"

gh release view $tag *> $null
if ($LASTEXITCODE -eq 0) { throw "Release $tag already exists: raise versionName first." }

Write-Host "Building Anime Orbit $version (release)..."
& (Join-Path $android "gradlew.bat") -p $android ":app:testDebugUnitTest" ":app:assembleRelease"
if ($LASTEXITCODE -ne 0) { throw "Build or tests failed" }

$built = Join-Path $android "app/build/outputs/apk/release/app-release.apk"
$outDir = Join-Path $root "output/release"
New-Item -ItemType Directory -Force $outDir -ErrorAction Stop | Out-Null
$apk = Join-Path $outDir "anime-orbit-$version.apk"
Copy-Item $built $apk -Force -ErrorAction Stop

$arguments = @("release", "create", $tag, $apk, "--title", "Anime Orbit $version (Android)")
if ($NotesFile) { $arguments += @("--notes-file", $NotesFile) }
elseif ($Notes) { $arguments += @("--notes", $Notes) }
else { $arguments += @("--notes", "Anime Orbit $version") }
if ($Draft) { $arguments += "--draft" }

Write-Host "Publishing $tag on GitHub..."
gh @arguments
if ($LASTEXITCODE -ne 0) { throw "gh release create failed" }
Write-Host "Done: phones will offer $version (copy kept in $apk)."
