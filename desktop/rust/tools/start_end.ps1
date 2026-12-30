# Step R7.4: each way the start can fail, a second start, and each way the program can end.
#
#   cargo build --release --features dev-tools -p yd-app     (and gradlew :brain:stage)
#   powershell -ExecutionPolicy Bypass -File tools\start_end.ps1 -Out <new folder without spaces>
#
# Everything runs on a desktop nobody sees, without sound or internet, with made-up songs. The
# error window is closed by a message; its "Open folder" button is not pressed, because File
# Explorer would open on the real screen. A full disk cannot be made up here (yd-app's own test
# covers which message it gets).
param(
    [Parameter(Mandatory)] [string] $Out,
    [string] $Exe = ''
)
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'unseen.ps1')
if (-not $Exe) { $Exe = Join-Path $PSScriptRoot '..\target\release\YumaRust.exe' }
$Exe = (Resolve-Path $Exe).Path
$brain = (Resolve-Path (Join-Path $PSScriptRoot '..\target\brain')).Path
$pretend = (Resolve-Path (Join-Path $PSScriptRoot '..\fixtures\pretend')).Path
New-Item -ItemType Directory -Force $Out | Out-Null
$Out = (Resolve-Path $Out).Path
$failed = New-Object Collections.Generic.List[string]
$started = New-Object Collections.Generic.List[object]

function Start-Yuma([string] $data, [string] $steps, [string] $brainFolder = $brain) {
    $arguments = "--data `"$data`" --brain `"$brainFolder`" --silent --even-unseen --pretend-web `"$pretend`""
    if ($steps) { $arguments += " --steps `"$steps`"" }
    $process = Start-Program $Exe $arguments
    $script:started.Add($process)
    $process
}

# The process is gone within 3 seconds of now, with this exit code.
function Test-Gone($process, [string] $what, [int] $code) {
    $timer = [Diagnostics.Stopwatch]::StartNew()
    if (-not $process.WaitForExit(3000)) {
        $script:failed.Add("$($what): still running after 3 s")
        $process.Kill()
        return
    }
    Write-Host ("     gone after {0:N2} s, exit code {1}" -f $timer.Elapsed.TotalSeconds, $process.ExitCode)
    if ($process.ExitCode -ne $code) { $script:failed.Add("$($what): exit code $($process.ExitCode), not $code") }
}

function Test-StartError([string] $what, [string] $data, [string] $brainFolder, [string] $code, [switch] $NoLog) {
    Write-Host "start: $what"
    $process = Start-Yuma $data '' $brainFolder
    $dialog = Wait-Window $process '#32770' 40
    if (-not $dialog) {
        $how = if ($process.HasExited) { "ended with code $($process.ExitCode) without saying why" } else { 'no error window' }
        $script:failed.Add("$($what): $how")
        if (-not $process.HasExited) { $process.Kill() }
        return
    }
    $null = [Unseen]::Post($dialog, 0x10, 0, 0) # WM_CLOSE
    Test-Gone $process $what 1
    if (-not $NoLog) {
        $line = Read-Log $data | Where-Object { $_ -like 'error window:*' } | Select-Object -Last 1
        Write-Host "     $line"
        if ($line -notmatch "^error window: ($code)$") { $script:failed.Add("$($what): log says '$line', not $code") }
    }
}

try {
    # --- The start goes wrong -------------------------------------------------------------------
    $empty = Join-Path $Out 'no-java'
    New-Item -ItemType Directory -Force $empty | Out-Null
    Test-StartError 'Java missing' (Join-Path $Out 'data-missing') $empty 'java-missing'

    # One copy of the brain, damaged in one place at a time.
    $copy = Join-Path $Out 'brain'
    Copy-Item $brain $copy -Recurse -Force
    $n = 0
    foreach ($damage in @(
            @{ file = 'java\bin\server\jvm.dll'; code = 'java-files' },
            @{ file = 'java\lib\modules'; code = 'java-files' },
            @{ file = 'lib\brain.jar'; code = 'java-files' },
            @{ file = 'java\lib\modules'; code = 'java-files'; half = $true })) {
        $file = Join-Path $copy $damage.file
        $item = Get-Item $file
        $item.IsReadOnly = $false
        Move-Item $file "$file.good" -Force
        # Not a program's first letters: Windows would show a box of its own for a half one.
        if ($damage.half) {
            # Cut off in the middle, as after a copy that did not finish.
            $bytes = [IO.File]::ReadAllBytes("$file.good")
            [Array]::Resize([ref] $bytes, [int] ($bytes.Length / 2))
            [IO.File]::WriteAllBytes($file, $bytes)
            $bytes = $null
        } else { [IO.File]::WriteAllText($file, ('damaged ' * 512)) }
        $n++
        Test-StartError "Java damaged ($($damage.file))" (Join-Path $Out "data-damaged$n") $copy $damage.code
        Move-Item "$file.good" $file -Force
    }

    # Java reads more options from this variable: a way to have it refuse to start, or crash.
    foreach ($case in @(
            @{ what = 'Java refuses to start'; options = '-XX:+NoSuchOption'; code = 'java' },
            @{ what = 'Java crashes while starting'; options = '-XX:MaxMetaspaceSize=12m -XX:+CrashOnOutOfMemoryError'; code = 'java-ended' })) {
        $env:JAVA_TOOL_OPTIONS = $case.options
        $n++
        try { Test-StartError $case.what (Join-Path $Out "data-damaged$n") $brain $case.code }
        finally { Remove-Item Env:JAVA_TOOL_OPTIONS }
    }

    $file = Join-Path $Out 'data-is-a-file'
    Set-Content $file 'x'
    Test-StartError 'data folder is a file' $file $brain 'cannot-write' -NoLog

    $locked = Join-Path $Out 'data-locked'
    New-Item -ItemType Directory -Force $locked | Out-Null
    # Everyone may not add files or folders here. Undone right after.
    & icacls $locked /deny '*S-1-1-0:(OI)(CI)(WD,AD)' | Out-Null
    try { Test-StartError 'data folder read-only' $locked $brain 'cannot-write' -NoLog }
    finally { & icacls $locked /remove:d '*S-1-1-0' | Out-Null }

    # --- A second start -------------------------------------------------------------------------
    Write-Host 'second start'
    $data = Join-Path $Out 'data'
    $first = Start-Yuma $data 'wait:6;close'
    if (-not $first.WaitForExit(90000)) { $first.Kill(); throw 'The first run did not close.' }
    & python (Join-Path $PSScriptRoot 'seed.py') $data 200 --files
    if ($LASTEXITCODE) { throw 'seed.py failed' }

    $one = Start-Yuma $data 'wait:90;close'
    $window1 = Wait-Window $one 'Yuma.Main' 30
    if (-not (Wait-Line $data ' ready$' 40)) { $failed.Add('second start: the first copy did not get ready') }
    $two = Start-Yuma $data 'wait:90;close'
    $window2 = Wait-Window $two 'Yuma.Main' 30
    if (-not (Wait-Line $data ' ready$' 40)) { $failed.Add('second start: the second copy did not get ready') }
    if ($window1 -and $window2) { Write-Host '     both windows are there, as with two starts of 1.5.0' }
    else { $failed.Add('second start: not two windows') }
    if (-not (Test-Path (Join-Path $data 'logs\window.log.1'))) { $failed.Add("second start: the first copy's log is gone") }
    foreach ($pair in @(@($two, $window2, 'second copy'), @($one, $window1, 'first copy'))) {
        if ($pair[1]) { $null = [Unseen]::Post($pair[1], 0x10, 0, 0) }
        Test-Gone $pair[0] "$($pair[2]) closed" 0
    }

    # --- Each way to end, with a song playing ---------------------------------------------------
    $play = 'wait:5;page:downloaded;wait:3;press:page:Play;wait:4;next;mark:ready'
    foreach ($way in 'the close button', 'Alt+F4', 'signing out of Windows', 'WM_CLOSE (taskbar, Task Manager)') {
        Write-Host "end: $way"
        $steps = if ($way -eq 'the close button') { "$play;close" } else { "$play;wait:60;close" }
        $process = Start-Yuma $data $steps
        $window = Wait-Window $process 'Yuma.Main' 30
        if (-not $window -or -not (Wait-Line $data 'step mark:ready ' 60)) {
            $failed.Add("$($way): the song did not play")
            $process.Kill()
            continue
        }
        # Sooner than the second after which the queue is saved anyway: the end has to save it.
        switch ($way) {
            'Alt+F4' { $null = [Unseen]::Post($window, 0x104, 0x73, 0x203E0001) } # WM_SYSKEYDOWN, F4, with Alt
            'signing out of Windows' {
                $answer = [Unseen]::Send($window, 0x11, 0, 0) # WM_QUERYENDSESSION
                if ($answer -ne 1) { $failed.Add("$($way): Windows was told no ($answer)") }
                $null = [Unseen]::Post($window, 0x16, 1, 0) # WM_ENDSESSION
            }
            'WM_CLOSE (taskbar, Task Manager)' { $null = [Unseen]::Post($window, 0x10, 0, 0) }
        }
        Test-Gone $process $way 0
        $saved = Get-Content (Join-Path $data 'queue.json') -Raw | ConvertFrom-Json
        $stopped = [bool] (Read-Log $data | Where-Object { $_ -match ' stopped$' })
        Write-Host "     saved queue: $($saved.tracks.Count) songs, at number $($saved.currentIndex); brain stopped: $stopped"
        if ($saved.currentIndex -ne 1) { $failed.Add("$($way): the last change of the queue was not saved") }
        if (-not $stopped) { $failed.Add("$($way): the brain did not say it stopped") }
    }
} finally {
    foreach ($process in $started) { if (-not $process.HasExited) { $process.Kill() } }
}
if ($failed.Count) { Write-Host "FAILED:`n  $($failed -join "`n  ")"; exit 1 }
Write-Host 'START AND END OK'
