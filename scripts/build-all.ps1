<#
.SYNOPSIS
    Build desktop and Android artifacts in one go (Windows PowerShell / pwsh).

.DESCRIPTION
    Runs build-desktop.ps1 and build-android.ps1 and reports which parts failed.
    Either part can be skipped with -Desktop skip or -Android skip.

.PARAMETER Desktop
    Desktop target: dist, jar (default), compile, test, or skip.

.PARAMETER Android
    Android target: release (default), debug, or skip.

.PARAMETER Clean
    Clean each build directory before building.

.PARAMETER Version
    Override the project version (passed as -Pversion=<value>).

.PARAMETER NoDaemon
    Run Gradle without the daemon (same as CI).

.PARAMETER AndroidSdk
    Explicit Android SDK directory.

.PARAMETER KeystoreFile
    Release keystore file (defaults to $env:KEYSTORE_FILE).

.PARAMETER KeystorePassword
    Release keystore password (defaults to $env:KEYSTORE_PASSWORD).

.PARAMETER KeyAlias
    Release key alias (defaults to $env:KEY_ALIAS).

.PARAMETER KeyPassword
    Release key password (defaults to $env:KEY_PASSWORD).

.EXAMPLE
    .\scripts\build-all.ps1
.EXAMPLE
    .\scripts\build-all.ps1 -Desktop dist -Android skip
.EXAMPLE
    .\scripts\build-all.ps1 -Desktop skip -Android debug
#>
[CmdletBinding()]
param(
    [ValidateSet('dist', 'jar', 'compile', 'test', 'skip')]
    [string]$Desktop = 'jar',

    [ValidateSet('release', 'debug', 'skip')]
    [string]$Android = 'release',

    [switch]$Clean,

    [string]$Version,

    [switch]$NoDaemon,

    [string]$AndroidSdk,

    [string]$KeystoreFile,

    [string]$KeystorePassword,

    [string]$KeyAlias,

    [string]$KeyPassword
)

$failed = @()

if ($Desktop -ne 'skip') {
    Write-Host ""
    Write-Host "########## Desktop: $Desktop ##########" -ForegroundColor Cyan
    try {
        $desktopArgs = @{ Target = $Desktop; Clean = $Clean; NoDaemon = $NoDaemon }
        if ($Version) { $desktopArgs.Version = $Version }
        & (Join-Path $PSScriptRoot 'build-desktop.ps1') @desktopArgs
    } catch {
        Write-Host "Desktop build FAILED: $_" -ForegroundColor Red
        $failed += 'desktop'
    }
}

if ($Android -ne 'skip') {
    Write-Host ""
    Write-Host "########## Android: $Android ##########" -ForegroundColor Cyan
    try {
        $androidArgs = @{ Target = $Android; Clean = $Clean; NoDaemon = $NoDaemon }
        if ($Version) { $androidArgs.Version = $Version }
        if ($AndroidSdk) { $androidArgs.AndroidSdk = $AndroidSdk }
        if ($KeystoreFile) { $androidArgs.KeystoreFile = $KeystoreFile }
        if ($KeystorePassword) { $androidArgs.KeystorePassword = $KeystorePassword }
        if ($KeyAlias) { $androidArgs.KeyAlias = $KeyAlias }
        if ($KeyPassword) { $androidArgs.KeyPassword = $KeyPassword }
        & (Join-Path $PSScriptRoot 'build-android.ps1') @androidArgs
    } catch {
        Write-Host "Android build FAILED: $_" -ForegroundColor Red
        $failed += 'android'
    }
}

if ($failed.Count -gt 0) {
    throw ("Build failed for: " + ($failed -join ', '))
}
Write-Host ""
Write-Host "All requested builds finished." -ForegroundColor Green
$releasesDir = Join-Path (Resolve-Path (Join-Path $PSScriptRoot '..')).Path 'releases'
if (Test-Path -LiteralPath $releasesDir) {
    Write-Host "Releases directory: $releasesDir" -ForegroundColor Green
}
