<#
.SYNOPSIS
    Build, test or run the RWX desktop app (Windows PowerShell / pwsh).

.DESCRIPTION
    Thin wrapper around the Gradle wrapper for common desktop tasks.
    Requires JDK 25 (set JAVA_HOME or put java on PATH).

.PARAMETER Target
    dist    Package the current-platform distribution (default).
            Gradle task: :desktop:packageDistributionForCurrentOS
    jar     Package the single-file uber JAR for the current OS.
            Gradle task: :desktop:packageUberJarForCurrentOS
    compile Compile desktop sources only.
            Gradle task: :desktop:classes
    test    Run desktop tests.
            Gradle task: :desktop:test
    run     Launch the desktop app from source.
            Gradle task: :desktop:run

.PARAMETER Clean
    Clean the desktop build directory before building.

.PARAMETER Version
    Override the project version (passed as -Pversion=<value>).

.PARAMETER NoDaemon
    Run Gradle without the daemon (same as CI).

.EXAMPLE
    .\scripts\build-desktop.ps1
.EXAMPLE
    .\scripts\build-desktop.ps1 -Target jar
.EXAMPLE
    .\scripts\build-desktop.ps1 -Target compile -Clean
#>
[CmdletBinding()]
param(
    [ValidateSet('dist', 'jar', 'compile', 'test', 'run')]
    [string]$Target = 'dist',

    [switch]$Clean,

    [string]$Version,

    [switch]$NoDaemon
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

# --- Run Gradle ------------------------------------------------------------
$taskByTarget = @{
    'dist'    = ':desktop:packageDistributionForCurrentOS'
    'jar'     = ':desktop:packageUberJarForCurrentOS'
    'compile' = ':desktop:classes'
    'test'    = ':desktop:test'
    'run'     = ':desktop:run'
}

$gradleArgs = @()
if ($NoDaemon) { $gradleArgs += '--no-daemon' }
if ($Version) { $gradleArgs += "-Pversion=$Version" }
$gradleArgs += '--console=plain'
if ($Clean) { $gradleArgs += ':desktop:clean' }
$gradleArgs += $taskByTarget[$Target]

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
    throw "Desktop build failed (Gradle exit code $code)."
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

if ($Target -eq 'jar') {
    $jarDir = Join-Path $root 'desktop\build\compose\jars'
    if (Test-Path -LiteralPath $jarDir) {
        $jar = Get-ChildItem -LiteralPath $jarDir -Filter '*.jar' -File |
            Sort-Object LastWriteTime -Descending | Select-Object -First 1
        if ($jar) {
            Write-Host ("Artifact: {0} ({1:N1} MB)" -f $jar.FullName, ($jar.Length / 1MB)) -ForegroundColor Green
            Copy-ReleaseArtifact $jar.FullName
        }
    }
} elseif ($Target -eq 'dist') {
    $binDir = Join-Path $root 'desktop\build\compose\binaries'
    Write-Host "Artifacts directory: $binDir" -ForegroundColor Green
    if (Test-Path -LiteralPath $binDir) {
        $installers = Get-ChildItem -LiteralPath $binDir -Recurse -File -ErrorAction SilentlyContinue |
            Where-Object {
                $_.Extension -in '.exe', '.msi', '.dmg', '.deb', '.rpm', '.AppImage' -and
                $_.FullName -notmatch '\\main\\app\\'
            }
        foreach ($f in $installers) {
            Write-Host ("Artifact: {0} ({1:N1} MB)" -f $f.FullName, ($f.Length / 1MB)) -ForegroundColor Green
            Copy-ReleaseArtifact $f.FullName
        }
    }
}
Write-Host "Desktop task '$Target' finished." -ForegroundColor Green
