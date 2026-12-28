<#
.SYNOPSIS
    Build the RWX Android APK (Windows PowerShell / pwsh).

.DESCRIPTION
    Requires JDK 25 and an Android SDK (platform android-37 or newer).
    The SDK is located from -AndroidSdk, ANDROID_HOME, ANDROID_SDK_ROOT,
    local.properties (sdk.dir), or the default SDK location
    (%LOCALAPPDATA%\Android\Sdk on Windows).

.PARAMETER Target
    release (default) or debug.

.PARAMETER Clean
    Clean the Android build directory first (:android:clean).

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
    .\scripts\build-android.ps1
.EXAMPLE
    .\scripts\build-android.ps1 -Target debug
.EXAMPLE
    $env:KEYSTORE_FILE = 'C:\keys\rwx.p12'; $env:KEYSTORE_PASSWORD = '...'
    $env:KEY_ALIAS = 'rwx'; $env:KEY_PASSWORD = '...'
    .\scripts\build-android.ps1
#>
[CmdletBinding()]
param(
    [ValidateSet('release', 'debug')]
    [string]$Target = 'release',

    [switch]$Clean,

    [string]$Version,

    [switch]$NoDaemon,

    [string]$AndroidSdk,

    [string]$KeystoreFile,

    [string]$KeystorePassword,

    [string]$KeyAlias,

    [string]$KeyPassword
)

$root = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$gradlew = Join-Path $root 'gradlew.bat'
if (-not (Test-Path -LiteralPath $gradlew)) {
    throw "gradlew.bat not found at $gradlew"
}

# --- JDK check -------------------------------------------------------------
$java = $null
if ($env:JAVA_HOME) {
    $candidate = Join-Path $env:JAVA_HOME 'bin\java.exe'
    if (Test-Path -LiteralPath $candidate) { $java = $candidate }
}
if (-not $java) {
    $cmd = Get-Command java -ErrorAction SilentlyContinue
    if ($cmd) { $java = $cmd.Source }
}
if (-not $java) {
    throw "Java 25 not found. Install JDK 25 and set JAVA_HOME, or add java to PATH."
}
$javaVersionOutput = (& $java -version 2>&1 | Out-String)
if ($javaVersionOutput -match 'version "(\d+)') {
    $javaMajor = [int]$Matches[1]
} else {
    throw "Could not determine the Java version reported by $java."
}
if ($javaMajor -ne 25) {
    throw "Java 25 is required, but $java reports Java $javaMajor. Point JAVA_HOME to a JDK 25 installation."
}
Write-Host "Java: $javaMajor ($java)"

# --- Android SDK -----------------------------------------------------------
function Test-AndroidSdk([string]$Path) {
    if (-not $Path) { return $false }
    return (Test-Path -LiteralPath $Path) -and (Test-Path -LiteralPath (Join-Path $Path 'platforms'))
}

$sdk = $null
if ($AndroidSdk) {
    if (-not (Test-AndroidSdk $AndroidSdk)) {
        throw "Android SDK not found at '$AndroidSdk' (expected a directory containing 'platforms')."
    }
    $sdk = (Resolve-Path -LiteralPath $AndroidSdk).Path
} elseif (Test-AndroidSdk $env:ANDROID_HOME) {
    $sdk = $env:ANDROID_HOME
} elseif (Test-AndroidSdk $env:ANDROID_SDK_ROOT) {
    $sdk = $env:ANDROID_SDK_ROOT
} else {
    $localProps = Join-Path $root 'local.properties'
    if (Test-Path -LiteralPath $localProps) {
        foreach ($line in Get-Content -LiteralPath $localProps) {
            if ($line -match '^\s*sdk\.dir\s*=\s*(.+?)\s*$') {
                $candidate = [regex]::Replace($Matches[1], '\\(.)', '$1')
                if (Test-AndroidSdk $candidate) { $sdk = $candidate; break }
            }
        }
    }
    if (-not $sdk) {
        $defaults = @()
        if ($env:LOCALAPPDATA) { $defaults += (Join-Path $env:LOCALAPPDATA 'Android\Sdk') }
        if ($HOME) {
            $defaults += (Join-Path $HOME 'Library/Android/sdk')
            $defaults += (Join-Path $HOME 'Android/Sdk')
        }
        foreach ($candidate in $defaults) {
            if (Test-AndroidSdk $candidate) { $sdk = $candidate; break }
        }
    }
}
if (-not $sdk) {
    throw "Android SDK not found. Set ANDROID_HOME (or ANDROID_SDK_ROOT), add sdk.dir to local.properties, or pass -AndroidSdk <path>."
}
$env:ANDROID_HOME = $sdk
Write-Host "Android SDK: $sdk"

# --- Release signing -------------------------------------------------------
if ($Target -eq 'release') {
    $ksFile = $KeystoreFile
    if (-not $ksFile) { $ksFile = $env:KEYSTORE_FILE }
    $ksPass = $KeystorePassword
    if (-not $ksPass) { $ksPass = $env:KEYSTORE_PASSWORD }
    $alias = $KeyAlias
    if (-not $alias) { $alias = $env:KEY_ALIAS }
    $keyPass = $KeyPassword
    if (-not $keyPass) { $keyPass = $env:KEY_PASSWORD }

    if ($ksFile -or $ksPass -or $alias -or $keyPass) {
        $missing = @()
        if (-not $ksFile) { $missing += 'KEYSTORE_FILE' }
        if (-not $ksPass) { $missing += 'KEYSTORE_PASSWORD' }
        if (-not $alias) { $missing += 'KEY_ALIAS' }
        if (-not $keyPass) { $missing += 'KEY_PASSWORD' }
        if ($missing.Count -gt 0) {
            throw ("Incomplete release signing configuration; missing: " + ($missing -join ', '))
        }
        if (-not (Test-Path -LiteralPath $ksFile)) {
            throw "Keystore file not found: $ksFile"
        }
        $env:KEYSTORE_FILE = $ksFile
        $env:KEYSTORE_PASSWORD = $ksPass
        $env:KEY_ALIAS = $alias
        $env:KEY_PASSWORD = $keyPass
        Write-Host "Release signing: enabled (alias: $alias)"
    } else {
        Write-Host "Release signing: not configured (release APK will be unsigned)."
    }
}

# --- Run Gradle ------------------------------------------------------------
$task = if ($Target -eq 'debug') { ':android:assembleDebug' } else { ':android:assembleRelease' }

$gradleArgs = @()
if ($NoDaemon) { $gradleArgs += '--no-daemon' }
if ($Version) { $gradleArgs += "-Pversion=$Version" }
$gradleArgs += '--console=plain'
if ($Clean) { $gradleArgs += ':android:clean' }
$gradleArgs += $task

Write-Host ""
Write-Host "==> Running: gradlew.bat $($gradleArgs -join ' ')" -ForegroundColor Cyan
Push-Location -LiteralPath $root
try {
    & $gradlew @gradleArgs
    $code = $LASTEXITCODE
} finally {
    Pop-Location
}
if ($code -ne 0) {
    throw "Android build failed (Gradle exit code $code)."
}

# --- Report / copy artifacts ----------------------------------------------
$releasesDir = Join-Path $root 'releases'

function Copy-ReleaseArtifact([string]$SourcePath) {
    if (-not (Test-Path -LiteralPath $SourcePath)) { return }
    if (-not (Test-Path -LiteralPath $releasesDir)) {
        New-Item -ItemType Directory -Path $releasesDir -Force | Out-Null
    }
    $dest = Join-Path $releasesDir (Split-Path -Leaf $SourcePath)
    Copy-Item -LiteralPath $SourcePath -Destination $dest -Force
    Write-Host ("Copied to releases: {0}" -f $dest) -ForegroundColor Cyan
}

$apkDir = Join-Path $root (Join-Path 'android\build\outputs\apk' $Target)
if (Test-Path -LiteralPath $apkDir) {
    $apks = Get-ChildItem -LiteralPath $apkDir -Filter '*.apk' -File | Sort-Object Name
    foreach ($apk in $apks) {
        $note = ''
        if ($apk.Name -match 'unsigned') { $note = ' [unsigned]' }
        Write-Host ("Artifact: {0} ({1:N1} MB){2}" -f $apk.FullName, ($apk.Length / 1MB), $note) -ForegroundColor Green
        Copy-ReleaseArtifact $apk.FullName
    }
} else {
    Write-Host "No APK directory found at $apkDir" -ForegroundColor Yellow
}
Write-Host "Android task '$Target' finished." -ForegroundColor Green
