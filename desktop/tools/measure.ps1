# Measures a packaged Yuma Desktop: startup time, memory and CPU (tasks 2.14, 5.16, 8.6).
#
#   ./gradlew :app:createReleaseDistributable
#   powershell -ExecutionPolicy Bypass -File tools/measure.ps1 -Mode startup -Out <new folder>
#   powershell -ExecutionPolicy Bypass -File tools/measure.ps1 -Mode states  -Out <new folder>
#
# "startup" opens and closes the app -Runs times. "states" walks it through idle, search,
# playing, minimised and paused (about 12 minutes, silent; see PerfRun.kt). Both use their own
# data folder under -Out.
# "downloads" is the offline download check of task 9.9 (PerfDownloads.kt): three starts on one
# data folder, closing the app and then crashing it in the middle of a 50-song queue. -Diag <JDK folder> also saves jcmd reports (threads, Java memory and
# its native-memory breakdown) at the start and end of each state.
param(
    [ValidateSet('startup', 'states', 'downloads')] [string] $Mode = 'startup',
    [string] $AppDir = '',
    [Parameter(Mandatory)] [string] $Out,
    [int] $Runs = 7,
    [string] $Query = 'Coldplay',
    [int] $HoldSeconds = 60,
    [string] $JavaOptions = '',
    [string] $Diag = ''
)
# A JavaOptions value starting with '-' is read as a parameter name by `-File`, so this one is built in.
if ($Diag) { $JavaOptions = "$JavaOptions -XX:NativeMemoryTracking=summary" }
$ErrorActionPreference = 'Stop'
# Windows PowerShell 5.1 has no $PSScriptRoot while it reads the parameters.
# The release build (task 8.2) is what ships: `./gradlew :app:createReleaseDistributable`.
if (-not $AppDir) { $AppDir = Join-Path $PSScriptRoot '../app/build/compose/binaries/main-release/app/Yuma Desktop' }
$exe = (Resolve-Path (Join-Path $AppDir 'Yuma Desktop.exe')).Path
New-Item -ItemType Directory -Force $Out | Out-Null
$Out = (Resolve-Path $Out).Path
$data = Join-Path $Out 'data'
if ("$data" -match '\s') { throw '-Out must be a path without spaces (it goes into JAVA_TOOL_OPTIONS).' }

function Get-LogLines {
    Get-ChildItem (Join-Path $data 'logs') -Filter *.log -ErrorAction SilentlyContinue |
        Sort-Object LastWriteTime |
        ForEach-Object {
            # The app holds the file open, so read it shared.
            $stream = New-Object IO.FileStream($_.FullName, 'Open', 'Read', 'ReadWrite')
            $reader = New-Object IO.StreamReader($stream, [Text.Encoding]::UTF8)
            try { $reader.ReadToEnd() -split "`r?`n" } finally { $reader.Close() }
        }
}

function Get-Time([string] $line) {
    [datetime]::ParseExact($line.Substring(0, 23), 'yyyy-MM-dd HH:mm:ss.fff', [Globalization.CultureInfo]::InvariantCulture)
}

function Start-App([string] $options) {
    $env:JAVA_TOOL_OPTIONS = "-Dyuma.dataDir=$data $options $JavaOptions"
    try { $process = Start-Process $exe -PassThru } finally { Remove-Item Env:JAVA_TOOL_OPTIONS }
    $null = $process.Handle # keeps StartTime readable after it closes
    $process
}

if ($Mode -eq 'startup') {
    # One run that is not counted: it ends the first-run setup, so the runs show the start page.
    $app = Start-App '-Dyuma.smokeData=finishsetup'
    if (-not $app.WaitForExit(120000)) { $app.Kill(); throw 'The warm-up run did not close.' }
    $results = foreach ($run in 1..$Runs) {
        $app = Start-App '-Dyuma.smokeTest=3'
        if (-not $app.WaitForExit(90000)) { $app.Kill(); throw "Run $run did not close." }
        $ready = Get-LogLines | Where-Object { $_ -match "ready after (\d+) ms" } | Select-Object -Last 1
        $null = $ready -match "ready after (\d+) ms"
        $inside = [int] $Matches[1]
        # The line is written 300 ms after the first frame.
        $total = [int] ((Get-Time $ready) - $app.StartTime).TotalMilliseconds - 300
        [pscustomobject]@{ Run = $run; StartToFirstFrameMs = $total; BeforeMainMs = $total - $inside; MainToFirstFrameMs = $inside }
        Start-Sleep -Seconds 2
    }
    $results | Format-Table -AutoSize | Out-String
    $results | Export-Csv (Join-Path $Out 'startup.csv') -NoTypeInformation
    foreach ($column in 'StartToFirstFrameMs', 'BeforeMainMs', 'MainToFirstFrameMs') {
        $sorted = @($results.$column | Sort-Object)
        "{0}: median {1}, min {2}, max {3}" -f $column, $sorted[[int] [math]::Floor($sorted.Count / 2)], $sorted[0], $sorted[-1]
    }
    return
}

$cores = [Environment]::ProcessorCount
$samples = New-Object Collections.Generic.List[object]
$starts = @("-Dyuma.perfRun=$Query -Dyuma.perfSeconds=$HoldSeconds")
$every = 2
if ($Mode -eq 'downloads') {
    $starts = 'begin', 'crash', 'finish' | ForEach-Object { "-Dyuma.perfDownloads=$_ -Dyuma.perfOut=$Out" }
    $every = 1
}
foreach ($options in $starts) {
$app = Start-App $options
$seen = @(Get-LogLines | Where-Object { $_ -match 'Perf: \S+ (begin|end)' }).Count
$deadline = (Get-Date).AddSeconds(7 * ($HoldSeconds + 20) + 300)
while (-not $app.HasExited) {
    if ((Get-Date) -gt $deadline) { $app.Kill(); throw 'The run took too long.' }
    # The launcher and, if it starts one, its child process of the same name.
    $ids = @($app.Id) + @(Get-CimInstance Win32_Process -Filter "ParentProcessId=$($app.Id) AND Name='Yuma Desktop.exe'" | ForEach-Object ProcessId)
    $private = 0L; $working = 0L; $commit = 0L; $cpu = 0.0; $main = 0; $largest = -1L
    foreach ($id in $ids) {
        $counter = Get-CimInstance Win32_PerfRawData_PerfProc_Process -Filter "IDProcess=$id"
        $one = Get-Process -Id $id -ErrorAction SilentlyContinue
        if (-not $counter -or -not $one) { continue }
        $private += [long] $counter.WorkingSetPrivate; $working += [long] $counter.WorkingSet
        $commit += [long] $counter.PrivateBytes; $cpu += $one.TotalProcessorTime.TotalSeconds
        if ([long] $counter.WorkingSet -gt $largest) { $largest = [long] $counter.WorkingSet; $main = $id }
    }
    if ($private -gt 0) {
        $samples.Add([pscustomobject]@{ Time = Get-Date; PrivateWsMB = $private / 1MB; WorkingSetMB = $working / 1MB; CommitMB = $commit / 1MB; CpuSeconds = $cpu; Processes = $ids.Count })
    }
    if ($Diag -and $main) {
        $all = @(Get-LogLines)
        $marks = @($all | Where-Object { $_ -match 'Perf: \S+ (begin|end)' })
        # jcmd waits forever for an app that is closing, so it is left alone after the last state.
        if ($all -match 'Perf: done') { $seen = $marks.Count }
        for (; $seen -lt $marks.Count; $seen++) {
            $null = $marks[$seen] -match 'Perf: (\S+) (begin|end)'
            $name = "$($Matches[1])-$($Matches[2])"
            foreach ($command in 'Thread.print', 'VM.native_memory', 'GC.heap_info') {
                $ErrorActionPreference = 'Continue'
                & "$Diag/bin/jcmd.exe" $main $command | Out-File (Join-Path $Out "$name-$command.txt") -Encoding utf8
                $ErrorActionPreference = 'Stop'
            }
        }
    }
    Start-Sleep -Seconds $every
}
"Run '$options' ended with code $($app.ExitCode)."
}
$samples | Export-Csv (Join-Path $Out 'samples.csv') -NoTypeInformation

$lines = @(Get-LogLines)
$table = foreach ($begin in ($lines | Where-Object { $_ -match 'Perf: (\S+) begin' })) {
    $null = $begin -match 'Perf: (\S+) begin'
    $name = $Matches[1]
    $end = $lines | Where-Object { $_ -match "Perf: $name end" } | Select-Object -First 1
    if (-not $end) { continue }
    $from = Get-Time $begin; $to = Get-Time $end
    $inside = @($samples | Where-Object { $_.Time -ge $from -and $_.Time -le $to })
    if ($inside.Count -lt 2) { continue }
    $span = ($inside[-1].Time - $inside[0].Time).TotalSeconds
    $oneCore = ($inside[-1].CpuSeconds - $inside[0].CpuSeconds) / $span * 100
    $ram = $inside | Measure-Object PrivateWsMB -Average -Maximum
    [pscustomobject]@{
        State = $name
        Seconds = [int] $span
        PrivateWsAvgMB = [int] $ram.Average
        PrivateWsMaxMB = [int] $ram.Maximum
        WorkingSetMaxMB = [int] ($inside | Measure-Object WorkingSetMB -Maximum).Maximum
        CommitMaxMB = [int] ($inside | Measure-Object CommitMB -Maximum).Maximum
        CpuOfOneCorePct = [math]::Round($oneCore, 2)
        CpuOfPcPct = [math]::Round($oneCore / $cores, 2)
        PlayerAtEnd = ($end -replace '.*end ?\(?', '' -replace '\)$', '')
    }
}
$table | Export-Csv (Join-Path $Out 'states.csv') -NoTypeInformation
$table | Format-Table -AutoSize | Out-String -Width 200
"Logical processors: $cores. Most processes seen: $(($samples | Measure-Object Processes -Maximum).Maximum)."
$lines | Where-Object { $_ -match 'WARN|ERROR|Perf: (done|check|clos|stopp)|Perf: \S+ playback|Perf: downloading-\d end|Scroll |songs waiting|continuing from|Tidied' } | ForEach-Object { $_.Substring(0, [math]::Min(200, $_.Length)) }
