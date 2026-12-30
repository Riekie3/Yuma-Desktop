# Step R7.5: what Windows says when it gets in the way, said to the running program as messages.
#
#   cargo build --release --features dev-tools -p yd-app     (and gradlew :brain:stage)
#   powershell -ExecutionPolicy Bypass -File tools\trouble.ps1 -Out <new folder without spaces>
#
# A made-up downloaded song plays, without sound or internet (that is also the offline case), in
# a window nobody sees. Nothing is changed in Windows: the program is only told that the PC woke
# from sleep, that the screens changed and that the colours of Windows changed.
param(
    [Parameter(Mandatory)] [string] $Out,
    [string] $Exe = '',
    [switch] $Software # draw without the graphics chip
)
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'unseen.ps1')
if (-not $Exe) { $Exe = Join-Path $PSScriptRoot '..\target\release\YumaRust.exe' }
$Exe = (Resolve-Path $Exe).Path
$brain = (Resolve-Path (Join-Path $PSScriptRoot '..\target\brain')).Path
$pretend = (Resolve-Path (Join-Path $PSScriptRoot '..\fixtures\pretend')).Path
New-Item -ItemType Directory -Force $Out | Out-Null
$Out = (Resolve-Path $Out).Path
$data = Join-Path $Out 'data'
$common = "--data `"$data`" --brain `"$brain`" --silent --even-unseen --pretend-web `"$pretend`""
if ($Software) { $common += ' --software' }

$first = Start-Program $Exe "$common --steps `"wait:6;close`""
if (-not $first.WaitForExit(90000)) { $first.Kill(); throw 'The first run did not close.' }
& python (Join-Path $PSScriptRoot 'seed.py') $data 200 --files
if ($LASTEXITCODE) { throw 'seed.py failed' }

$steps = 'wait:5;page:downloaded;wait:3;press:page:Play;wait:4;state;mark:ready;wait:12;state;mark:after;wait:3;close'
$process = Start-Program $Exe "$common --steps `"$steps`""
$failed = @()
try {
    $window = Wait-Window $process 'Yuma.Main' 30
    if (-not $window -or -not (Wait-Line $data 'step mark:ready ' 60)) { throw 'The song did not play.' }
    $null = [Unseen]::Post($window, 0x218, 0x12, 0)              # WM_POWERBROADCAST: woke from sleep
    $null = [Unseen]::Post($window, 0x7E, 32, 0x04380780)        # WM_DISPLAYCHANGE: 1920 x 1080
    $null = [Unseen]::Post($window, 0x1A, 0x43, 0)               # WM_SETTINGCHANGE: high contrast
    $null = [Unseen]::Post($window, 0x31A, 0, 0)                 # WM_THEMECHANGED
    if (-not (Wait-Line $data 'step mark:after ' 60)) { throw 'The program stopped answering.' }
    if (-not $process.WaitForExit(30000)) { $failed += 'the program did not end' }
    elseif ($process.ExitCode) { $failed += "exit code $($process.ExitCode)" }
} finally {
    if (-not $process.HasExited) { $process.Kill() }
}
$states = @(Read-Log $data | Where-Object { $_ -match ' state \w+ \d+/\d+ ms' })
$states | ForEach-Object { Write-Host "     $($_ -replace ' volume.*', '')" }
if ($states.Count -lt 2) { $failed += 'no two looks at the player' }
else {
    $places = $states | ForEach-Object { [int] ([regex]::Match($_, ' (\d+)/\d+ ms').Groups[1].Value) }
    if ($states[-1] -notmatch ' state playing ') { $failed += 'not playing afterwards' }
    if ($places[-1] -lt $places[-2] + 5000) { $failed += 'the song did not go on from where it was' }
}
if (-not (Read-Log $data | Where-Object { $_ -match ' resumed$' })) { $failed += 'the window did not hear of the wake' }
$told = @(Select-String -Path (Join-Path $data 'logs\yuma.log') -Pattern '\[resume\]')
$told | ForEach-Object { Write-Host "     $($_.Line)" }
if (-not $told) { $failed += 'the brain did not reconnect' }
if ($failed) { Write-Host "FAILED: $($failed -join '; ')"; exit 1 }
Write-Host 'TROUBLE OK'
