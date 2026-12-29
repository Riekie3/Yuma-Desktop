# Runs the real program (real brain, real YouTube: one search, or -Files for made-up local Opus
# downloads without YouTube) and measures it (step R2.8 / F11).
#
#   cargo build --release --features dev-tools -p yd-app     (and gradlew :brain:stage)
#   powershell -ExecutionPolicy Bypass -File tools\measure.ps1 -Out <new folder without spaces> [-Files]
#
# The window is on a desktop nobody sees, silent. -Visible puts it on the screen instead: ask the
# owner first. Nothing else is stopped or read: only the process started here.
param(
    [Parameter(Mandatory)] [string] $Out,
    [string] $Exe = '',
    [int] $Hold = 60,
    [string] $Query = 'Kevin MacLeod',
    [int] $Songs = 5000,
    [string] $Only = '',
    [switch] $Files,
    [switch] $Words, # with -Files, on a new folder: lyrics with a time for every word
    [switch] $Visible
)
$ErrorActionPreference = 'Stop'
if (-not $Exe) { $Exe = Join-Path $PSScriptRoot '..\target\release\YumaRust.exe' }
$Exe = (Resolve-Path $Exe).Path
New-Item -ItemType Directory -Force $Out | Out-Null
$data = Join-Path (Resolve-Path $Out).Path 'data'
$log = Join-Path $data 'logs\window.log'

Add-Type @'
using System;
using System.Runtime.InteropServices;
public static class Unseen {
    [DllImport("user32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
    static extern IntPtr CreateDesktopW(string name, IntPtr device, IntPtr mode, int flags, uint access, IntPtr attributes);
    [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
    struct StartupInfo {
        public int cb; public string reserved; public string desktop; public string title;
        public int x, y, xSize, ySize, xChars, yChars, fill, flags;
        public short show, reserved2; public IntPtr reserved3, input, output, error;
    }
    [StructLayout(LayoutKind.Sequential)]
    struct ProcessInfo { public IntPtr process, thread; public int processId, threadId; }
    [DllImport("kernel32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
    static extern bool CreateProcessW(string app, string line, IntPtr pa, IntPtr ta, bool inherit, uint flags,
        IntPtr environment, string directory, ref StartupInfo start, out ProcessInfo info);
    public static int Start(string exe, string arguments, string desktop) {
        var start = new StartupInfo();
        start.cb = Marshal.SizeOf(typeof(StartupInfo));
        if (desktop != null) {
            if (CreateDesktopW(desktop, IntPtr.Zero, IntPtr.Zero, 0, 0x10000000, IntPtr.Zero) == IntPtr.Zero)
                throw new Exception("desktop: " + Marshal.GetLastWin32Error());
            start.desktop = desktop;
        }
        ProcessInfo info;
        if (!CreateProcessW(exe, "\"" + exe + "\" " + arguments, IntPtr.Zero, IntPtr.Zero, false, 0,
                IntPtr.Zero, null, ref start, out info))
            throw new Exception("start: " + Marshal.GetLastWin32Error());
        return info.processId;
    }
}
'@

function Start-Yuma([string] $steps) {
    Remove-Item $log -ErrorAction SilentlyContinue
    $arguments = "--data `"$data`" --silent --steps `"$steps`""
    $desktop = $null
    if (-not $Visible) { $arguments += ' --even-unseen'; $desktop = "yd-measure-$PID" }
    $process = Get-Process -Id ([Unseen]::Start($Exe, $arguments, $desktop))
    $null = $process.Handle
    $process
}

function Read-Log {
    if (-not (Test-Path $log)) { return @() }
    $stream = New-Object IO.FileStream($log, 'Open', 'Read', 'ReadWrite')
    $reader = New-Object IO.StreamReader($stream, [Text.Encoding]::UTF8)
    try { $reader.ReadToEnd() -split "`n" | Where-Object { $_ } } finally { $reader.Close() }
}

# A first run makes the database; then it gets made-up songs (and local Opus files with -Files).
if (-not (Test-Path (Join-Path $data 'db\song.db'))) {
    $first = Start-Yuma 'wait:5;close'
    if (-not $first.WaitForExit(90000)) { $first.Kill(); throw 'The first run did not close.' }
    $seedArgs = @((Join-Path $PSScriptRoot 'seed.py'), $data, $Songs)
    if ($Files) { $seedArgs += '--files' }
    if ($Words) { $seedArgs += '--words' }
    & python @seedArgs
    if ($LASTEXITCODE) { throw 'seed.py failed' }
}

$steps = @("wait:10", "mark:home", "wait:$Hold", "page:library", "wait:8", "mark:library", "wait:$Hold")
if ($Files) {
    $steps += @("page:downloaded", "wait:5", "press:page:Play", "wait:3", "page:home", "wait:8", "state",
        "mark:playing", "wait:$Hold")
} else {
    $steps += @("page:home", "search:$Query", "wait:20", "state", "mark:playing", "wait:$Hold")
}
$steps += @("press:bar:Pause", "wait:5", "state", "mark:paused", "wait:$Hold", "state",
    "press:bar:Play", "wait:3", "state", "seekto:0.5", "wait:3", "state", "press:bar:Like", "wait:2", "state",
    "press:Library", "wait:2", "press:Back", "wait:2")
$steps += 1..15 | ForEach-Object { 'press:bar:Next'; 'wait:3' }
$steps += @("wait:10", "state", "mark:skips", "wait:$Hold", "queue", "wait:3", "queue", "minimise", "wait:5",
    "mark:minimised", "wait:$Hold", "close")

if ($Only) { $steps = $Only -split ';' }
# From the start of the process until the window is shown: five starts, the middle value.
$times = 1..5 | ForEach-Object {
    $clock = [Diagnostics.Stopwatch]::StartNew()
    $start = Start-Yuma 'wait:2;close'
    while (-not (Read-Log | Where-Object { $_ -match ' shown' }) -and $clock.Elapsed.TotalSeconds -lt 30) { Start-Sleep -Milliseconds 20 }
    $clock.Elapsed.TotalSeconds
    if (-not $start.WaitForExit(60000)) { $start.Kill() }
}
if (-not $Only) { Write-Host ('window shown after {0:N2} s (all: {1})' -f ($times | Sort-Object)[2], (($times | ForEach-Object { '{0:N2}' -f $_ }) -join ', ')) }

$process = Start-Yuma ($steps -join ';')
$rows = @()
$seen = @{}
$cores = [Environment]::ProcessorCount
$deadline = (Get-Date).AddSeconds($Hold * 8 + 400)
while (-not $process.HasExited -and (Get-Date) -lt $deadline) {
    Start-Sleep -Milliseconds 500
    $line = Read-Log | Where-Object { $_ -match ' step mark:(\w+) frames' } | Select-Object -Last 1
    if (-not $line) { continue }
    $null = $line -match ' step mark:(\w+) frames (\d+)'
    $name = $Matches[1]; $frames = [int]$Matches[2]
    if ($seen[$name]) { continue }
    $seen[$name] = $true
    $process.Refresh()
    $cpu = $process.TotalProcessorTime.TotalSeconds
    $clock = [Diagnostics.Stopwatch]::StartNew()
    Start-Sleep -Seconds ($Hold - 3)
    $process.Refresh()
    $used = $process.TotalProcessorTime.TotalSeconds - $cpu
    $seconds = $clock.Elapsed.TotalSeconds
    $private = (Get-CimInstance Win32_PerfRawData_PerfProc_Process -Filter "IDProcess=$($process.Id)").WorkingSetPrivate
    $rows += [pscustomobject]@{
        State        = $name
        WorkingSetMB = [math]::Round($private / 1MB)
        PrivateMB    = [math]::Round($process.PrivateMemorySize64 / 1MB)
        CoreCpu      = '{0:N2} %' -f (100 * $used / $seconds)
        PcCpu        = '{0:N3} %' -f (100 * $used / $seconds / $cores)
        FramesAtMark = $frames
    }
    Write-Host ($rows[-1] | Format-Table -HideTableHeaders | Out-String).Trim()
}
$ended = $process.WaitForExit(20000)
if (-not $ended) { $process.Kill() }
# Frames drawn during each held state: from the mark to the step after its wait.
$lines = @(Read-Log | Where-Object { $_ -match ' step ' })
foreach ($row in $rows) {
    for ($i = 0; $i -lt $lines.Count - 2; $i++) {
        if ($lines[$i] -match " step mark:$($row.State) frames (\d+)") {
            $from = [int]$Matches[1]
            if ($lines[$i + 2] -match 'frames (\d+)') { $row | Add-Member FramesPerSecond ('{0:N1}' -f (([int]$Matches[1] - $from) / $Hold)) }
        }
    }
}
$rows | Format-Table -AutoSize | Out-String -Width 200 | Write-Host
Write-Host "closed by itself: $ended   exit code: $($process.ExitCode)"
Write-Host '--- log'
Read-Log
