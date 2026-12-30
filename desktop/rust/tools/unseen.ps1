# For checks, dot-sourced: starts programs on a desktop nobody sees and talks to their windows there.
# Nothing appears on the screen, and only processes started here are ever looked at or ended.

Add-Type @'
using System;
using System.Collections.Generic;
using System.Runtime.InteropServices;
using System.Text;
using System.Threading;

public static class Unseen {
    [DllImport("user32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
    static extern IntPtr CreateDesktopW(string name, IntPtr device, IntPtr mode, int flags, uint access, IntPtr attributes);
    [DllImport("user32.dll", SetLastError = true)] static extern bool SetThreadDesktop(IntPtr desktop);
    delegate bool EachWindow(IntPtr window, IntPtr extra);
    [DllImport("user32.dll")] static extern bool EnumDesktopWindows(IntPtr desktop, EachWindow each, IntPtr extra);
    [DllImport("user32.dll")] static extern uint GetWindowThreadProcessId(IntPtr window, out int process);
    [DllImport("user32.dll")] static extern bool IsWindowVisible(IntPtr window);
    [DllImport("user32.dll", CharSet = CharSet.Unicode)] static extern int GetClassNameW(IntPtr window, StringBuilder name, int length);
    [DllImport("user32.dll", CharSet = CharSet.Unicode)] static extern int GetWindowTextW(IntPtr window, StringBuilder text, int length);
    [DllImport("user32.dll")] static extern bool PostMessageW(IntPtr window, uint message, IntPtr w, IntPtr l);
    [DllImport("user32.dll")] static extern IntPtr SendMessageTimeoutW(IntPtr window, uint message, IntPtr w, IntPtr l, uint flags, uint ms, out IntPtr result);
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

    static IntPtr desktop = IntPtr.Zero;
    static string name;

    static void Open() {
        if (desktop != IntPtr.Zero) return;
        name = "yd-check-" + System.Diagnostics.Process.GetCurrentProcess().Id;
        desktop = CreateDesktopW(name, IntPtr.Zero, IntPtr.Zero, 0, 0x10000000, IntPtr.Zero);
        if (desktop == IntPtr.Zero) throw new Exception("desktop: " + Marshal.GetLastWin32Error());
    }

    public static int Start(string exe, string arguments) {
        Open();
        var start = new StartupInfo();
        start.cb = Marshal.SizeOf(typeof(StartupInfo));
        start.desktop = name;
        ProcessInfo info;
        if (!CreateProcessW(exe, "\"" + exe + "\" " + arguments, IntPtr.Zero, IntPtr.Zero, false, 0,
                IntPtr.Zero, null, ref start, out info))
            throw new Exception("start: " + Marshal.GetLastWin32Error());
        return info.processId;
    }

    // Messages only reach a window from a thread on its own desktop.
    static T There<T>(Func<T> work) {
        T result = default(T);
        Exception failed = null;
        var thread = new Thread(() => {
            try {
                if (!SetThreadDesktop(desktop)) throw new Exception("move: " + Marshal.GetLastWin32Error());
                result = work();
            } catch (Exception e) { failed = e; }
        });
        thread.Start();
        thread.Join();
        if (failed != null) throw failed;
        return result;
    }

    // The visible windows of a process: "handle|class|title".
    public static string[] Windows(int process) {
        Open();
        return There(() => {
            var found = new List<string>();
            EnumDesktopWindows(desktop, (window, extra) => {
                int owner;
                GetWindowThreadProcessId(window, out owner);
                if (owner == process && IsWindowVisible(window)) {
                    var kind = new StringBuilder(256);
                    var title = new StringBuilder(256);
                    GetClassNameW(window, kind, 256);
                    GetWindowTextW(window, title, 256);
                    found.Add(window.ToInt64() + "|" + kind + "|" + title);
                }
                return true;
            }, IntPtr.Zero);
            return found.ToArray();
        });
    }

    public static bool Post(long window, uint message, long w, long l) {
        return There(() => PostMessageW(new IntPtr(window), message, new IntPtr(w), new IntPtr(l)));
    }

    // Waits for the answer, as Windows does; -1 when none came.
    public static long Send(long window, uint message, long w, long l) {
        return There(() => {
            IntPtr result;
            var sent = SendMessageTimeoutW(new IntPtr(window), message, new IntPtr(w), new IntPtr(l), 0, 10000, out result);
            return sent == IntPtr.Zero ? -1L : result.ToInt64();
        });
    }
}
'@

# The lines of the window's log, also while the program is writing it.
function Read-Log([string] $data) {
    $log = Join-Path $data 'logs\window.log'
    if (-not (Test-Path $log)) { return @() }
    $stream = New-Object IO.FileStream($log, 'Open', 'Read', 'ReadWrite, Delete')
    $reader = New-Object IO.StreamReader($stream, [Text.Encoding]::UTF8)
    try { $reader.ReadToEnd() -split "`r?`n" | Where-Object { $_ } } finally { $reader.Close() }
}

function Wait-Line([string] $data, [string] $pattern, [int] $seconds = 60) {
    $end = (Get-Date).AddSeconds($seconds)
    while ((Get-Date) -lt $end) {
        if (Read-Log $data | Where-Object { $_ -match $pattern }) { return $true }
        Start-Sleep -Milliseconds 100
    }
    $false
}

# Starts the program on the unseen desktop and returns its process.
function Start-Program([string] $exe, [string] $arguments) {
    $process = Get-Process -Id ([Unseen]::Start($exe, $arguments))
    $null = $process.Handle # without this the exit code is lost
    $process
}

# The first visible window of the process with this class, waited for. Returns its handle or $null.
function Wait-Window($process, [string] $class, [int] $seconds = 30) {
    $end = (Get-Date).AddSeconds($seconds)
    while ((Get-Date) -lt $end -and -not $process.HasExited) {
        foreach ($line in [Unseen]::Windows($process.Id)) {
            $parts = $line.Split('|')
            if ($parts[1] -eq $class) { return [long] $parts[0] }
        }
        Start-Sleep -Milliseconds 100
    }
    $null
}
