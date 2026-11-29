# Done check of task 2.6: the keyboard media keys control Yuma Desktop while it is minimised,
# and Windows shows the song (title, artist, cover).
#
# 1. Start the app so it plays silently and minimises itself, with a throw-away data folder:
#      .\gradlew.bat :app:run "-PsmokePlay=Adele Hello" "-PdataDir=$env:TEMP\yuma-check" -PsmokeTest=90
# 2. While it runs, in Windows PowerShell 5.1:
#      powershell -File desktop\checks\media-keys.ps1
#
# The script presses real media keys. It stops first if another app is playing, so it never
# pauses someone's music. Song details are read only for the app being checked.
param(
    [string]$App = "java.exe",
    [int]$WaitSeconds = 90
)
$ErrorActionPreference = "Stop"
Add-Type -AssemblyName System.Runtime.WindowsRuntime
Add-Type -Namespace YumaCheck -Name Keys -MemberDefinition '[DllImport("user32.dll")] public static extern void keybd_event(byte vk, byte scan, uint flags, System.UIntPtr extra);'
$asTask = [System.WindowsRuntimeSystemExtensions].GetMethods() | Where-Object {
    $_.Name -eq 'AsTask' -and $_.GetParameters().Count -eq 1 -and $_.GetParameters()[0].ParameterType.Name -eq 'IAsyncOperation`1'
} | Select-Object -First 1
$null = [Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager, Windows.Media.Control, ContentType = WindowsRuntime]
$null = [Windows.Storage.Streams.RandomAccessStreamReference, Windows.Storage.Streams, ContentType = WindowsRuntime]

function Await($operation, [Type]$type) {
    $task = $asTask.MakeGenericMethod($type).Invoke($null, @($operation))
    $null = $task.Wait(15000)
    $task.Result
}
$manager = Await ([Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager]::RequestAsync()) ([Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager])

function Find-Session { $manager.GetSessions() | Where-Object { $_.SourceAppUserModelId -eq $App } | Select-Object -First 1 }
function Read-Song($session) {
    $p = Await ($session.TryGetMediaPropertiesAsync()) ([Windows.Media.Control.GlobalSystemMediaTransportControlsSessionMediaProperties])
    [pscustomobject]@{ Title = $p.Title; Artist = $p.Artist; Status = "$($session.GetPlaybackInfo().PlaybackStatus)"; Thumbnail = $p.Thumbnail }
}
function Read-CoverBytes($thumbnail) {
    if ($null -eq $thumbnail) { return 0 }
    $stream = Await ($thumbnail.OpenReadAsync()) ([Windows.Storage.Streams.IRandomAccessStreamWithContentType])
    if ($null -eq $stream) { return 0 }
    # PowerShell can't see WinRT interface properties directly; read them through the interface type.
    [Windows.Storage.Streams.IRandomAccessStream].GetProperty('Size').GetValue($stream)
}
function Press($vk) {
    [YumaCheck.Keys]::keybd_event([byte]$vk, 0, 1, [UIntPtr]::Zero) # extended key down
    [YumaCheck.Keys]::keybd_event([byte]$vk, 0, 3, [UIntPtr]::Zero) # extended key up
}
function Wait-For($what, [scriptblock]$condition) {
    $end = (Get-Date).AddSeconds(10)
    while ((Get-Date) -lt $end) {
        $song = Read-Song (Find-Session)
        if (& $condition $song) { Write-Host "PASS  $what ('$($song.Title)', $($song.Status))"; return $song }
        Start-Sleep -Milliseconds 300
    }
    $song = Read-Song (Find-Session)
    Write-Host "FAIL  $what (now '$($song.Title)', $($song.Status))"
    $script:failed = $true
    $song
}

$session = $null
$end = (Get-Date).AddSeconds($WaitSeconds)
while (-not $session -and (Get-Date) -lt $end) { $session = Find-Session; if (-not $session) { Start-Sleep 1 } }
if (-not $session) { "FAIL  no media session from $App (is the app running and playing?)"; exit 1 }

$others = $manager.GetSessions() | Where-Object { $_.SourceAppUserModelId -ne $App -and "$($_.GetPlaybackInfo().PlaybackStatus)" -eq "Playing" }
if ($others) { "STOP  another app is playing ($($others.SourceAppUserModelId -join ', ')); pause it and run again."; exit 2 }
$current = $manager.GetCurrentSession()
if ($current.SourceAppUserModelId -ne $App) { "STOP  Windows sends the keys to $($current.SourceAppUserModelId), not $App."; exit 2 }

$failed = $false
$song = Wait-For "Windows shows the playing song" { param($s) $s.Status -eq "Playing" -and $s.Title }
"      title '$($song.Title)', artist '$($song.Artist)'"
$bytes = Read-CoverBytes $song.Thumbnail
if ($bytes -gt 1000) { "PASS  cover loads ($bytes bytes)" } else { "FAIL  cover did not load ($bytes bytes)"; $failed = $true }

$first = $song.Title
Press 0xB3; $null = Wait-For "Play/Pause key pauses" { param($s) $s.Status -eq "Paused" }
Press 0xB3; $null = Wait-For "Play/Pause key plays again" { param($s) $s.Status -eq "Playing" }
Press 0xB0; $next = Wait-For "Next key goes to the next song" { param($s) $s.Title -and $s.Title -ne $first -and $s.Status -eq "Playing" }
Press 0xB1; $null = Wait-For "Previous key goes back" { param($s) $s.Title -eq $first }
if ($failed) { "RESULT: FAILED"; exit 1 } else { "RESULT: all passed" }
