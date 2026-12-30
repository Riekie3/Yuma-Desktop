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
    [string] $Brain = '', # another brain folder than target\brain, to compare two builds
    [string] $Libmpv = '', # another folder with libmpv-2.dll, to compare two libraries
    [int] $Hold = 60,
    [string] $Query = 'Kevin MacLeod',
    [int] $Songs = 5000,
    [string] $Only = '',
    [switch] $Files,
    [switch] $Words, # with -Files, on a new folder: lyrics with a time for every word
    [switch] $Threads, # also which threads used the processor and how often they woke, per state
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
    if ($Brain) { $arguments += " --brain `"$((Resolve-Path $Brain).Path)`"" }
    if ($Libmpv) { $arguments += " --libmpv `"$((Resolve-Path $Libmpv).Path)`"" }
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
Write-Host ('window shown after {0:N2} s (all: {1})' -f ($times | Sort-Object)[2], (($times | ForEach-Object { '{0:N2}' -f $_ }) -join ', '))

# Per thread: processor time used and how often it was woken (context switches), with its name.
if ($Threads) {
    Add-Type @'
using System;
using System.Runtime.InteropServices;
public static class ThreadNames {
    [DllImport("kernel32.dll")] static extern IntPtr OpenThread(uint access, bool inherit, int id);
    [DllImport("kernel32.dll")] static extern bool CloseHandle(IntPtr handle);
    [DllImport("kernel32.dll")] static extern int GetThreadDescription(IntPtr thread, out IntPtr name);
    [DllImport("kernel32.dll")] static extern IntPtr LocalFree(IntPtr memory);
    [DllImport("ntdll.dll")] static extern int NtQueryInformationThread(IntPtr thread, int kind, out IntPtr value, int size, IntPtr used);
    // The address the thread's own code began at: tells whose thread one without a name is.
    public static long StartOf(int id) {
        IntPtr thread = OpenThread(0x0040, false, id), start = IntPtr.Zero;
        if (thread == IntPtr.Zero) return 0;
        if (NtQueryInformationThread(thread, 9, out start, IntPtr.Size, IntPtr.Zero) != 0) start = IntPtr.Zero;
        CloseHandle(thread);
        return start.ToInt64();
    }
    public static string Of(int id) {
        IntPtr thread = OpenThread(0x0800, false, id), text;
        if (thread == IntPtr.Zero) return "";
        string name = "";
        if (GetThreadDescription(thread, out text) >= 0) { name = Marshal.PtrToStringUni(text); LocalFree(text); }
        CloseHandle(thread);
        return name;
    }
}
'@
}
function Get-Threads([int] $id) {
    $all = @{}
    foreach ($t in Get-CimInstance Win32_PerfRawData_PerfProc_Thread -Filter "IDProcess=$id") {
        $all[[int]$t.IDThread] = @{ Switches = [uint64]$t.ContextSwitchesPersec; Cpu = [uint64]$t.PercentProcessorTime }
    }
    $all
}
function Write-Threads($state, $before, $after, $seconds) {
    $running = Get-Process -Id $process.Id
    $modules = @($running.Modules)
    # The process's first thread is the window's.
    $first = ($running.Threads | Sort-Object StartTime | Select-Object -First 1).Id
    $list = foreach ($id in $after.Keys) {
        $address = [ThreadNames]::StartOf($id)
        $module = $modules | Where-Object { $address -ge $_.BaseAddress.ToInt64() -and $address -lt $_.BaseAddress.ToInt64() + $_.ModuleMemorySize } | Select-Object -First 1
        $from = if ($before[$id]) { $before[$id] } else { @{ Switches = 0; Cpu = 0 } }
        [pscustomobject]@{
            Thread    = $id
            Name      = [ThreadNames]::Of($id)
            Code      = if ($id -eq $first) { 'first thread (window)' } else { $module.ModuleName }
            CoreCpu   = [math]::Round(100 * ($after[$id].Cpu - $from.Cpu) / 1e7 / $seconds, 3)
            WakesPerS = [math]::Round(($after[$id].Switches - $from.Switches) / $seconds, 1)
        }
    }
    $total = ($list | Measure-Object WakesPerS -Sum).Sum
    Write-Host "--- threads in '$state': $($list.Count), woken $([math]::Round($total)) times a second in all"
    $list | Sort-Object CoreCpu, WakesPerS -Descending | Select-Object -First 16 | Format-Table -AutoSize |
        Out-String -Width 200 | Write-Host
}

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
    $before = if ($Threads) { Get-Threads $process.Id }
    $clock = [Diagnostics.Stopwatch]::StartNew()
    # Reading the threads takes some seconds; the program must still run when they are read again.
    Start-Sleep -Seconds ($Hold - $(if ($Threads) { 15 } else { 3 }))
    $process.Refresh()
    $used = $process.TotalProcessorTime.TotalSeconds - $cpu
    $seconds = $clock.Elapsed.TotalSeconds
    if ($Threads) { Write-Threads $name $before (Get-Threads $process.Id) $seconds }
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
