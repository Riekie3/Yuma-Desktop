# Records the classes the packaged Yuma Desktop loads at start (task 8.2, quick-start file).
#
#   ./gradlew :app:cdsClassList      (builds the app folder first, then runs this)
#
# Runs the app twice with its own data folder under -Work: once to finish the first-run setup,
# then with the window shown for 8 s while Java writes the list. The list holds class names only,
# so it fits any install folder; the app turns it into its archive on the user's PC.
param(
    [Parameter(Mandatory)] [string] $AppDir,
    [Parameter(Mandatory)] [string] $List,
    [Parameter(Mandatory)] [string] $Work
)
$ErrorActionPreference = 'Stop'
$exe = (Resolve-Path (Join-Path $AppDir 'Yuma Desktop.exe')).Path
if (Test-Path $Work) { Remove-Item -Recurse -Force $Work }
New-Item -ItemType Directory -Force $Work | Out-Null
$data = Join-Path $Work 'data'
$raw = Join-Path $Work 'classes.lst'

function Invoke-App([string] $options) {
    # Quoted: Java reads quotes in JAVA_TOOL_OPTIONS, and the folders may have spaces.
    $env:JAVA_TOOL_OPTIONS = "`"-Dyuma.dataDir=$data`" $options"
    try { $process = Start-Process $exe -PassThru } finally { Remove-Item Env:JAVA_TOOL_OPTIONS }
    if (-not $process.WaitForExit(180000)) { $process.Kill(); throw "The app did not close ($options)." }
}

Invoke-App '-Dyuma.smokeData=finishsetup'
Invoke-App "-Dyuma.smokeTest=8 `"-XX:DumpLoadedClassList=$raw`""
if (-not (Test-Path $raw)) { throw 'Java wrote no class list.' }

# Classes Java makes while running (proxies) cannot be read from a list; leave them out.
$lines = Get-Content $raw | Where-Object { $_ -notmatch '^(jdk/proxy\d+/|com/sun/proxy/)' }
New-Item -ItemType Directory -Force (Split-Path $List) | Out-Null
[IO.File]::WriteAllLines($List, [string[]] $lines)
"Wrote $($lines.Count) lines to $List"
