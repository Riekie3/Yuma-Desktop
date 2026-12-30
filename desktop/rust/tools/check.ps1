# All checks of the Rust rebuild. Shows no window. Ends with ALL GREEN, or says what failed.
#   powershell -ExecutionPolicy Bypass -File desktop\rust\tools\check.ps1          both halves, at the same time
#   powershell -ExecutionPolicy Bypass -File desktop\rust\tools\check.ps1 -Rust    the Rust half only
param([switch]$Rust)

# Not 'Stop': in Windows PowerShell 5.1 that turns harmless progress text of cargo into an error.
$ErrorActionPreference = 'Continue'
$rustDir = Split-Path $PSScriptRoot -Parent
$desktop = Split-Path $rustDir -Parent
$logs = Join-Path $rustDir 'target\check'
New-Item -ItemType Directory -Force $logs | Out-Null

# The Kotlin half runs beside the Rust half, writing into a log.
$gradle = $null
if (-not $Rust) {
    if (-not $env:JAVA_HOME) {
        $jdk = Get-ChildItem 'C:\Program Files\Eclipse Adoptium\jdk-21*' -Directory -ErrorAction SilentlyContinue |
            Select-Object -Last 1
        if (-not $jdk) { Write-Host 'FAILED: set JAVA_HOME to a JDK 21'; exit 1 }
        $env:JAVA_HOME = $jdk.FullName
    }
    $nothing = Join-Path $logs 'no-input.txt'
    Set-Content $nothing '' # Gradle must never wait for the keyboard
    $gradle = Start-Process cmd.exe -ArgumentList '/d /c .\gradlew.bat :brain:test :brain:stage :brain:shrunkTest --console=plain' `
        -WorkingDirectory $desktop -NoNewWindow -PassThru -RedirectStandardInput $nothing `
        -RedirectStandardOutput "$logs\gradle.log" -RedirectStandardError "$logs\gradle-errors.log"
    $null = $gradle.Handle # without this, Windows PowerShell loses the exit code
}

$failed = $null
$rustTests = 0
Push-Location $rustDir
foreach ($step in 'fmt --all --check', 'clippy --workspace --all-targets -- -D warnings', 'test --workspace') {
    Write-Host "== cargo $step"
    $arguments = $step.Split(' ')
    & cargo @arguments | ForEach-Object {
        Write-Host $_
        if ($_ -match 'test result: \w+\. (\d+) passed') { $rustTests += [int]$Matches[1] }
    }
    if ($LASTEXITCODE -ne 0) { $failed = "cargo $step"; break }
}
Pop-Location

if ($gradle) {
    if (-not $failed) { Write-Host '== gradlew :brain:test :brain:stage :brain:shrunkTest' }
    $gradle.WaitForExit()
    if ($gradle.ExitCode -ne 0 -and -not $failed) {
        Get-Content "$logs\gradle.log", "$logs\gradle-errors.log" |
            Where-Object { $_ -notmatch '^w:' } | Select-Object -Last 40 | ForEach-Object { Write-Host $_ }
        $failed = "gradlew :brain:test :brain:stage :brain:shrunkTest (whole log: $logs\gradle.log)"
    }
}

# Both halves together: they need the Java half that Gradle has just laid out.
if ($gradle -and -not $failed) {
    Push-Location $rustDir
    Write-Host '== bridge: the messages again (the Kotlin test may just have changed them), then the scenarios'
    & cargo test -q -p yd-bridge --test wire | ForEach-Object { Write-Host $_ }
    if ($LASTEXITCODE -ne 0) {
        $failed = 'cargo test -p yd-bridge --test wire'
    } else {
        $scenarios = $false
        & cargo run -q -p yd-bridge --example scenarios | ForEach-Object {
            Write-Host $_
            if ($_ -eq 'RESULT failed=0') { $scenarios = $true }
        }
        if ($LASTEXITCODE -ne 0 -or -not $scenarios) { $failed = 'the bridge scenarios' }
    }
    if (-not $failed) {
        $parts = $false
        & cargo run -q -p yd-bridge --example parts | ForEach-Object {
            Write-Host $_
            if ($_ -eq 'RESULT failed=0') { $parts = $true }
        }
        if ($LASTEXITCODE -ne 0 -or -not $parts) { $failed = 'the scenarios of the library, services and pictures' }
    }
    Pop-Location
}

if ($failed) { Write-Host "FAILED: $failed"; exit 1 }

$counts = "Rust tests: $rustTests"
if (-not $Rust) {
    $kotlinTests = 0
    foreach ($file in Get-ChildItem "$desktop\brain\build\test-results\test\*.xml") {
        $suite = ([xml](Get-Content $file -Raw -Encoding UTF8)).testsuite
        $kotlinTests += [int]$suite.tests - [int]$suite.skipped
    }
    if ($kotlinTests -eq 0) { Write-Host 'FAILED: no Kotlin test ran'; exit 1 }
    $counts += ", Kotlin tests: $kotlinTests"
}
Write-Host "ALL GREEN ($counts)"
exit 0
