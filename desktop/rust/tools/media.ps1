# Step R7.3: what Windows' media overlay is told, read back through Windows.
#
#   cargo build --release --features dev-tools -p yd-app     (and gradlew :brain:stage)
#   powershell -ExecutionPolicy Bypass -File tools\media.ps1 -Out <new folder without spaces>
#
# Made-up downloaded songs, no internet, no sound, a window nobody sees. No key is pressed. For
# about half a minute Windows knows the program as one that plays music, so a media key pressed
# then may go to it. Only its own entry is read: it runs under a name of its own.
param(
    [Parameter(Mandatory)] [string] $Out,
    [string] $Exe = ''
)
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'unseen.ps1')
if (-not $Exe) { $Exe = Join-Path $PSScriptRoot '..\target\release\YumaRust.exe' }
$Exe = (Resolve-Path $Exe).Path
$brain = (Resolve-Path (Join-Path $PSScriptRoot '..\target\brain')).Path
New-Item -ItemType Directory -Force $Out | Out-Null
$Out = (Resolve-Path $Out).Path
$data = Join-Path $Out 'data'
$name = 'YumaMediaCheck.exe'
$copy = Join-Path $Out $name
Copy-Item $Exe $copy -Force
$pretend = (Resolve-Path (Join-Path $PSScriptRoot '..\fixtures\pretend')).Path
$common = "--data `"$data`" --brain `"$brain`" --silent --even-unseen --pretend-web `"$pretend`""

$first = Start-Program $copy "$common --steps `"wait:6;close`""
if (-not $first.WaitForExit(90000)) { $first.Kill(); throw 'The first run did not close.' }
& python (Join-Path $PSScriptRoot 'seed.py') $data 200 --files --covers
if ($LASTEXITCODE) { throw 'seed.py failed' }

Add-Type -AssemblyName System.Runtime.WindowsRuntime
$null = [Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager, Windows.Media.Control, ContentType = WindowsRuntime]
$null = [Windows.Storage.Streams.IRandomAccessStreamWithContentType, Windows.Storage.Streams, ContentType = WindowsRuntime]
$null = [Windows.Storage.Streams.IRandomAccessStream, Windows.Storage.Streams, ContentType = WindowsRuntime]
$asTask = [System.WindowsRuntimeSystemExtensions].GetMethods() | Where-Object {
    $_.Name -eq 'AsTask' -and $_.GetParameters().Count -eq 1 -and $_.GetParameters()[0].ParameterType.Name -eq 'IAsyncOperation`1'
} | Select-Object -First 1
function Wait-For($operation, [type] $kind) {
    $task = $asTask.MakeGenericMethod($kind).Invoke($null, @($operation))
    if (-not $task.Wait(15000)) { throw "Windows did not answer: $($kind.Name)" }
    $task.Result
}
$manager = Wait-For ([Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager]::RequestAsync()) `
    ([Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager])

# What Windows says about the program's own entry; every other entry is left alone.
function Read-Overlay {
    $session = $manager.GetSessions() | Where-Object { $_.SourceAppUserModelId -eq $name } | Select-Object -First 1
    if (-not $session) { return $null }
    $told = Wait-For ($session.TryGetMediaPropertiesAsync()) ([Windows.Media.Control.GlobalSystemMediaTransportControlsSessionMediaProperties])
    $state = $session.GetPlaybackInfo()
    $picture = 0
    if ($told.Thumbnail) {
        try {
            $stream = Wait-For ($told.Thumbnail.OpenReadAsync()) ([Windows.Storage.Streams.IRandomAccessStreamWithContentType])
            $picture = [long] [Windows.Storage.Streams.IRandomAccessStream].GetProperty('Size').GetValue($stream)
        } catch { $picture = -1 }
    }
    [pscustomobject]@{
        Title    = $told.Title
        Artist   = $told.Artist
        Status   = [string] $state.PlaybackStatus
        Next     = $state.Controls.IsNextEnabled
        Previous = $state.Controls.IsPreviousEnabled
        Picture  = $picture
    }
}

$steps = 'wait:5;page:downloaded;wait:3;press:page:Play;wait:5;state;mark:playing;wait:8;press:bar:Pause;wait:3;mark:paused;wait:6;' +
    'press:bar:Next;wait:5;mark:next;wait:8;state;close'
# Not on the hidden desktop of the other checks: Windows lists no media entry for a window there.
# Started hidden instead, which Windows applies to the program's first window: it is never seen.
$process = Start-Process -FilePath $copy -ArgumentList "$common --media --steps `"$steps`"" -WindowStyle Hidden -PassThru
$null = $process.Handle
$failed = @()
$seen = @{}
try {
    foreach ($mark in 'playing', 'paused', 'next') {
        if (-not (Wait-Line $data "step mark:$mark " 60)) { throw "The run did not reach '$mark'." }
        $process.Refresh()
        if ($process.MainWindowHandle -ne [IntPtr]::Zero) { throw 'The window can be seen: stopping.' }
        Start-Sleep -Milliseconds 700
        $now = Read-Overlay
        if (-not $now) { $failed += "$($mark): Windows has no entry of the program"; continue }
        $seen[$mark] = $now
        Write-Host ("{0,-8} title '{1}' artist '{2}' status {3} next {4} previous {5} picture {6} bytes" -f `
                $mark, $now.Title, $now.Artist, $now.Status, $now.Next, $now.Previous, $now.Picture)
        if (-not $now.Title) { $failed += "$($mark): no title" }
        if (-not $now.Artist) { $failed += "$($mark): no artist" }
        if ($now.Picture -le 0) { $failed += "$($mark): no cover" }
    }
    $ending = [Diagnostics.Stopwatch]::StartNew()
    if (-not (Wait-Line $data 'step close ' 60)) { throw 'The run did not reach its end.' }
    $ending.Restart()
    if (-not $process.WaitForExit(20000)) { $failed += 'the program did not end' }
    else { Write-Host ("ended {0:N2} s after 'close' with code {1}" -f $ending.Elapsed.TotalSeconds, $process.ExitCode) }
} finally {
    if (-not $process.HasExited) { $process.Kill() }
}
if ($seen['playing'] -and $seen['playing'].Status -ne 'Playing') { $failed += "playing: status $($seen['playing'].Status)" }
if ($seen['paused'] -and $seen['paused'].Status -ne 'Paused') { $failed += "paused: status $($seen['paused'].Status)" }
if ($seen['playing'] -and $seen['next'] -and $seen['playing'].Title -eq $seen['next'].Title) { $failed += 'next: the title did not change' }
Start-Sleep -Seconds 1
if (Read-Overlay) { $failed += 'the entry is still there after the program ended' }
Read-Log $data | Where-Object { $_ -match 'stopped|did not' }
Select-String -Path (Join-Path $data 'logs\yuma.log') -Pattern '\[media\]' | Select-Object -Last 8 | ForEach-Object { $_.Line }
Remove-Item $copy -ErrorAction SilentlyContinue
if ($failed) { Write-Host "FAILED: $($failed -join '; ')"; exit 1 }
Write-Host 'MEDIA OK'
