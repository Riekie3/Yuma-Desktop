# Makes the program folder and the installer (step R8.5), from a clean checkout:
#
#   powershell -NoProfile -ExecutionPolicy Bypass -File desktop\rust\tools\package.ps1
#
# Needs JDK 21 (JAVA_HOME), Rust, Inno Setup 6, and the sound-only libmpv in -Libmpv
# (`gradlew :brain:fetchSmallLibmpv` puts it in desktop\rust\target\libmpv). Nothing is installed
# and nothing is downloaded by this script itself (Gradle and Cargo fetch their libraries).
#
# Result: target\package\folder (runs from anywhere) and target\package\*-windows-x64.exe.
param(
    [string] $Libmpv = '',
    [string] $Iscc = (Join-Path $env:LOCALAPPDATA 'Programs\Inno Setup 6\ISCC.exe')
)
$ErrorActionPreference = 'Stop'
$rust = Split-Path $PSScriptRoot -Parent
$desktop = Split-Path $rust -Parent
$target = Join-Path $rust 'target'
if (-not $Libmpv) { $Libmpv = Join-Path $target 'libmpv' }
$package = Join-Path $target 'package'
$folder = Join-Path $package 'folder'

foreach ($needed in 'libmpv-2.dll', 'licenses', 'SOURCES.txt', 'SHA256SUMS.txt') {
    if (-not (Test-Path (Join-Path $Libmpv $needed))) {
        throw "Missing $needed in $Libmpv. In desktop\ run: .\gradlew.bat :brain:fetchSmallLibmpv"
    }
}
$listed = Get-Content (Join-Path $Libmpv 'SHA256SUMS.txt') | Where-Object { $_ -match 'libmpv-2\.dll' } | Select-Object -First 1
$actual = (Get-FileHash -Algorithm SHA256 (Join-Path $Libmpv 'libmpv-2.dll')).Hash
if (-not $listed -or ($listed -split '\s+')[0] -ne $actual) { throw 'libmpv-2.dll does not match SHA256SUMS.txt.' }
if (-not (Test-Path $Iscc)) { throw "Inno Setup 6 is not at $Iscc (-Iscc <path to ISCC.exe>)." }

Push-Location $desktop
try {
    & .\gradlew.bat --no-daemon -q :brain:stage
    if ($LASTEXITCODE) { throw 'The brain did not build.' }
} finally { Pop-Location }
Push-Location $rust
try {
    # Never the test options. The final names only together with the installer's own switch, so
    # that a final installer cannot pack a preview program, or the other way round.
    $switch = Select-String -Path (Join-Path $rust 'installer\YumaDesktop.iss') -Pattern '^#define Final ([01])\s*$'
    if (@($switch).Count -ne 1) { throw 'No single "#define Final 0" or "1" in installer\YumaDesktop.iss.' }
    $features = if ($switch.Matches[0].Groups[1].Value -eq '1') { @('--features', 'final-identity') } else { @() }
    & cargo build --release -p yd-app @features
    if ($LASTEXITCODE) { throw 'The program did not build.' }
} finally { Pop-Location }

# Only this script's own output folder is emptied.
if (Test-Path $package) { Remove-Item -Recurse -Force $package }
New-Item -ItemType Directory -Force $folder | Out-Null
Copy-Item (Join-Path $target 'release\YumaRust.exe') $folder
Copy-Item -Recurse (Join-Path $target 'brain') (Join-Path $folder 'brain')
Copy-Item -Recurse $Libmpv (Join-Path $folder 'libmpv')
# The program needs the Visual C++ runtime, which Windows does not have by itself; Java brings it.
foreach ($dll in 'vcruntime140.dll', 'vcruntime140_1.dll') {
    Copy-Item (Join-Path $folder "brain\java\bin\$dll") $folder
}
Copy-Item (Join-Path $desktop '..\LICENSE') (Join-Path $folder 'LICENSE.txt')

& $Iscc /Q (Join-Path $rust 'installer\YumaDesktop.iss')
if ($LASTEXITCODE) { throw 'Inno Setup failed.' }

$files = Get-ChildItem -Recurse -File $folder
$unpacked = ($files | Measure-Object Length -Sum).Sum
$setup = Get-ChildItem $package -Filter '*.exe' | Select-Object -First 1
Write-Host ('unpacked:  {0:N0} bytes ({1:N1} MB, {2} files)' -f $unpacked, ($unpacked / 1e6), $files.Count)
foreach ($part in 'brain\lib', 'brain\java', 'libmpv') {
    $bytes = (Get-ChildItem -Recurse -File (Join-Path $folder $part) | Measure-Object Length -Sum).Sum
    Write-Host ('  {0}: {1:N0} bytes' -f $part, $bytes)
}
Write-Host ('installer: {0:N0} bytes ({1:N1} MB) {2}' -f $setup.Length, ($setup.Length / 1e6), $setup.FullName)
