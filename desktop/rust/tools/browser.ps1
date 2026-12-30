# Runs the real program with its sign-in window or token page, and watches its browser processes
# (steps R7.1 and R7.2).
#
#   cargo build --release --features dev-tools -p yd-app     (and gradlew :brain:stage)
#   powershell -ExecutionPolicy Bypass -File tools\browser.ps1 -Out <new folder without spaces> -Pretend
#   powershell -ExecutionPolicy Bypass -File tools\browser.ps1 -Out <new folder> -Steps 'wait:8;potoken:<a song>;wait:60;close'
#
# -Pretend: the sign-in window shows the made-up pages of fixtures\pretend and nothing is asked of
# the internet. Without it the program talks to YouTube: ask it for little.
# The window is on a desktop nobody sees, silent. The data folder is <Out>\data, never the
# installed app's. Only the processes of the program started here are looked at.
param(
    [Parameter(Mandatory)] [string] $Out,
    [string] $Exe = '',
    # With -Pretend the script also presses Cancel in the third window and closes the fourth; the
    # fifth is still open when the program is closed.
    [string] $Steps = 'wait:8;page:settings;wait:1;signin:youtube;wait:16;signin:spotify;wait:12;signin:youtube;wait:7;signin:youtube;wait:7;signin:youtube;wait:4;close',
    [switch] $Pretend
)
$ErrorActionPreference = 'Stop'
if (-not $Exe) { $Exe = Join-Path $PSScriptRoot '..\target\release\YumaRust.exe' }
$Exe = (Resolve-Path $Exe).Path
New-Item -ItemType Directory -Force $Out | Out-Null
$Out = (Resolve-Path $Out).Path
$data = Join-Path $Out 'data'
$log = Join-Path $data 'logs\window.log'

Add-Type -ReferencedAssemblies System.Drawing @'
using System;
using System.Drawing;
using System.Runtime.InteropServices;
using System.Text;
using System.Threading;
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
    [StructLayout(LayoutKind.Sequential)]
    struct Area { public int left, top, right, bottom; }
    delegate bool Visit(IntPtr window, IntPtr state);
    [DllImport("user32.dll")] static extern bool EnumDesktopWindows(IntPtr desktop, Visit visit, IntPtr state);
    [DllImport("user32.dll")] static extern bool SetThreadDesktop(IntPtr desktop);
    [DllImport("user32.dll")] static extern IntPtr SetThreadDpiAwarenessContext(IntPtr context);
    [DllImport("user32.dll", CharSet = CharSet.Unicode)] static extern int GetClassNameW(IntPtr window, StringBuilder name, int max);
    [DllImport("user32.dll")] static extern bool IsWindowVisible(IntPtr window);
    [DllImport("user32.dll")] static extern bool GetWindowRect(IntPtr window, out Area area);
    [DllImport("user32.dll")] static extern bool PrintWindow(IntPtr window, IntPtr dc, uint flags);
    [DllImport("user32.dll")] static extern uint GetWindowThreadProcessId(IntPtr window, out int process);
    [DllImport("user32.dll", CharSet = CharSet.Unicode)]
    static extern IntPtr FindWindowExW(IntPtr parent, IntPtr after, string name, string title);
    [DllImport("user32.dll")] static extern bool PostMessageW(IntPtr window, uint message, IntPtr wparam, IntPtr lparam);

    static IntPtr desktopHandle;

    public static int Start(string exe, string arguments, string desktop) {
        var start = new StartupInfo();
        start.cb = Marshal.SizeOf(typeof(StartupInfo));
        desktopHandle = CreateDesktopW(desktop, IntPtr.Zero, IntPtr.Zero, 0, 0x10000000, IntPtr.Zero);
        if (desktopHandle == IntPtr.Zero) throw new Exception("desktop: " + Marshal.GetLastWin32Error());
        start.desktop = desktop;
        ProcessInfo info;
        if (!CreateProcessW(exe, "\"" + exe + "\" " + arguments, IntPtr.Zero, IntPtr.Zero, false, 0,
                IntPtr.Zero, null, ref start, out info))
            throw new Exception("start: " + Marshal.GetLastWin32Error());
        return info.processId;
    }

    // Calls found with the program's browser window that is showing, if there is one.
    static void WithWindow(int process, Action<IntPtr> found) {
        var thread = new Thread(() => {
            if (!SetThreadDesktop(desktopHandle)) return;
            SetThreadDpiAwarenessContext(new IntPtr(-4)); // the window's real pixels, not scaled ones
            EnumDesktopWindows(desktopHandle, (window, state) => {
                int owner;
                GetWindowThreadProcessId(window, out owner);
                var name = new StringBuilder(64);
                GetClassNameW(window, name, 64);
                if (owner != process || name.ToString() != "Yuma.Browser" || !IsWindowVisible(window)) return true;
                found(window);
                return false;
            }, IntPtr.Zero);
        });
        thread.Start();
        thread.Join();
    }

    // Presses the window's Cancel button, or its close button.
    public static void Press(int process, bool cancel) {
        WithWindow(process, window => {
            if (cancel) PostMessageW(FindWindowExW(window, IntPtr.Zero, "Button", null), 0x00F5, IntPtr.Zero, IntPtr.Zero);
            else PostMessageW(window, 0x0010, IntPtr.Zero, IntPtr.Zero);
        });
    }

    public static bool Picture(int process, string file) {
        bool taken = false;
        WithWindow(process, window => {
                Area area;
                GetWindowRect(window, out area);
                using (var picture = new Bitmap(area.right - area.left, area.bottom - area.top))
                using (var drawing = Graphics.FromImage(picture)) {
                    IntPtr dc = drawing.GetHdc();
                    taken = PrintWindow(window, dc, 2);
                    drawing.ReleaseHdc(dc);
                    picture.Save(file);
                }
        });
        return taken;
    }
}
'@

function Read-Log {
    if (-not (Test-Path $log)) { return @() }
    $stream = New-Object IO.FileStream($log, 'Open', 'Read', 'ReadWrite')
    $reader = New-Object IO.StreamReader($stream, [Text.Encoding]::UTF8)
    try { $reader.ReadToEnd() -split "`n" | Where-Object { $_ } } finally { $reader.Close() }
}

# The browser processes of this run: those whose data folder is in this run's data folder.
function Get-Browsers {
    @(Get-CimInstance Win32_Process -Filter "Name='msedgewebview2.exe'" |
        Where-Object { $_.CommandLine -and $_.CommandLine.Contains((Join-Path $data 'webview2')) })
}

function Get-PrivateMB($ids) {
    if (-not $ids) { return 0 }
    $filter = ($ids | ForEach-Object { "IDProcess=$_" }) -join ' or '
    $sum = (Get-CimInstance Win32_PerfRawData_PerfProc_Process -Filter $filter | Measure-Object WorkingSetPrivate -Sum).Sum
    [math]::Round($sum / 1MB)
}

$arguments = "--data `"$data`" --silent --even-unseen --steps `"$Steps`""
if ($Pretend) {
    $pages = (Resolve-Path (Join-Path $PSScriptRoot '..\fixtures\pretend')).Path
    $arguments += " --pretend-web `"$pages`""
}
Remove-Item $log -ErrorAction SilentlyContinue
$process = Get-Process -Id ([Unseen]::Start($Exe, $arguments, "yd-browser-$PID"))
$null = $process.Handle

$rows = @()
$pictures = 0
$open = 0
$deadline = (Get-Date).AddSeconds(240)
while (-not $process.HasExited -and (Get-Date) -lt $deadline) {
    Start-Sleep -Milliseconds 600
    $browsers = Get-Browsers
    $step = (Read-Log | Where-Object { $_ -match ' step ' } | Select-Object -Last 1) -replace '^\d+ step (.*) frames \d+\s*$', '$1'
    $rows += [pscustomobject]@{
        Step      = $step
        ProgramMB = Get-PrivateMB @($process.Id)
        Browsers  = $browsers.Count
        BrowserMB = Get-PrivateMB @($browsers | ForEach-Object ProcessId)
    }
    # One picture of each sign-in window, a moment after it came.
    if ($browsers.Count) { $open++ } else { $open = 0 }
    if ($open -eq 3 -and $pictures -lt 4) {
        $file = Join-Path $Out "window$($pictures + 1).png"
        if ([Unseen]::Picture($process.Id, $file)) {
            $pictures++
            Write-Host "picture: $file"
            if ($Pretend -and $pictures -eq 3) { [Unseen]::Press($process.Id, $true); Write-Host 'pressed Cancel' }
            if ($Pretend -and $pictures -eq 4) { [Unseen]::Press($process.Id, $false); Write-Host 'closed the window' }
        }
    }
}
$ended = $process.WaitForExit(20000)
if (-not $ended) { $process.Kill() }
Start-Sleep -Seconds 3
$left = Get-Browsers

$rows | Format-Table -AutoSize | Out-String -Width 200 | Write-Host
Write-Host "closed by itself: $ended   exit code: $($process.ExitCode)"
Write-Host "browser processes of this run still there: $($left.Count)"
$folders = @(Get-ChildItem (Join-Path $data 'webview2') -ErrorAction SilentlyContinue)
Write-Host "browser data folders left: $($folders.Count)"
Write-Host '--- window log'
Read-Log
Write-Host '--- app log (sign-in, browser and token lines)'
Get-ChildItem (Join-Path $data 'logs') -Filter '*.log' | Where-Object Name -ne 'window.log' |
    ForEach-Object { Get-Content $_.FullName -Encoding utf8 } |
    Where-Object { $_ -match 'browser|account|potoken|tokencheck|stream|need|youtube|spotify|brain' }
