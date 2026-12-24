# Builds and runs the proof. Shows no window and makes no sound. Needs the internet (one search, one song).
#   powershell -ExecutionPolicy Bypass -File docs/desktop/rust/bridge-example/run.ps1
# Everything it makes goes into desktop/spikes/ (not in git). Ends with "RESULT failed=0".
$ErrorActionPreference = 'Stop'
$here = $PSScriptRoot
$desktop = (Resolve-Path (Join-Path $here '../../../../desktop')).Path
$jdk = 'C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot'
if (-not (Test-Path "$jdk\bin\jlink.exe")) { throw "JDK 21 not found at $jdk" }
$env:JAVA_HOME = $jdk
$spike = Join-Path $desktop 'spikes\bridge-example'
$out = Join-Path $spike 'out'
New-Item -ItemType Directory -Force $out | Out-Null

# 1. The Kotlin half: the existing logic without its window, as a throwaway module.
Copy-Item (Join-Path $here 'brain\*') $spike -Recurse -Force
Push-Location $desktop
try { & .\gradlew.bat :spikes:bridge-example:cp :app:fetchLibmpv --console=plain -q } finally { Pop-Location }
if ($LASTEXITCODE -ne 0) { throw 'The Kotlin half did not build.' }

# 2. A small Java without its window parts (37 MB).
$runtime = Join-Path $out 'java'
if (-not (Test-Path "$runtime\bin\server\jvm.dll")) {
    $modules = 'java.base,java.logging,java.management,java.naming,java.net.http,java.sql,java.xml,jdk.crypto.ec,jdk.unsupported,jdk.httpserver'
    & "$jdk\bin\jlink.exe" --add-modules $modules --strip-debug --no-man-pages --no-header-files --compress zip-9 --output $runtime
    if ($LASTEXITCODE -ne 0) { throw 'jlink failed.' }
}

# 3. The Rust half.
$env:CARGO_TARGET_DIR = Join-Path $out 'target'
Push-Location (Join-Path $here 'host')
try { & cargo build --release --quiet } finally { Pop-Location }
if ($LASTEXITCODE -ne 0) { throw 'The Rust half did not build.' }

& "$out\target\release\yuma-bridge-example.exe" $runtime "$spike\cp.txt" "$out\data" "$desktop\app\resources\windows-x64"
exit $LASTEXITCODE
