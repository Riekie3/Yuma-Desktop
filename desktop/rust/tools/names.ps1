# Reads every name of the gallery and the shell through Windows UI Automation (step R3.5) and
# checks them against expected lists. Runs on a hidden desktop so nothing appears on the screen.
#
#   powershell -ExecutionPolicy Bypass -File desktop\rust\tools\names.ps1
param(
    [string] $Exe = ''
)
$ErrorActionPreference = 'Stop'
$rustDir = Split-Path $PSScriptRoot -Parent
if (-not $Exe) {
    Push-Location $rustDir
    & cargo build -p yd-app --quiet
    if ($LASTEXITCODE -ne 0) { Pop-Location; throw 'cargo build -p yd-app failed' }
    Pop-Location
    $Exe = Join-Path $rustDir 'target\debug\YumaRust.exe'
}
$Exe = (Resolve-Path $Exe).Path
$fixtures = Join-Path $rustDir 'fixtures'

$workerScript = Join-Path $env:TEMP ("yd-names-worker-" + [guid]::NewGuid().ToString('N') + '.ps1')
$resultFile = Join-Path $env:TEMP ("yd-names-out-" + [guid]::NewGuid().ToString('N') + '.txt')
$dataDir = Join-Path $env:TEMP ("yd-names-data-" + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Force $dataDir | Out-Null

# Runs inside the hidden desktop so AutomationElement sees the hidden window directly.
@'
param([string]$Exe, [string]$Fixtures, [string]$DataDir, [string]$OutFile)
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName UIAutomationClient, UIAutomationTypes

function Read-Window([string]$Mode, [string]$Title, [string]$ArgString) {
    $p = Start-Process $Exe -ArgumentList $ArgString -PassThru
    $null = $p.Handle
    try {
        $auto = [Windows.Automation.AutomationElement]
        $window = $null
        for ($i = 0; $i -lt 80; $i++) {
            if ($p.HasExited) { return @("ERROR|$Mode|process exited early with code $($p.ExitCode)") }
            $children = $auto::RootElement.FindAll([Windows.Automation.TreeScope]::Children, [Windows.Automation.Condition]::TrueCondition)
            foreach ($c in $children) {
                try {
                    if ($c.Current.ProcessId -eq $p.Id -and $c.Current.Name -eq $Title) { $window = $c; break }
                } catch {}
            }
            if ($window) { break }
            Start-Sleep -Milliseconds 100
        }
        if (-not $window) { return @("ERROR|$Mode|window '$Title' not found") }
        Start-Sleep -Milliseconds 1000
        $desc = $window.FindAll([Windows.Automation.TreeScope]::Descendants, [Windows.Automation.Condition]::TrueCondition)
        $lines = @()
        foreach ($el in $desc) {
            try {
                $ct = ($el.Current.ControlType.ProgrammaticName -replace '^ControlType\.', '')
                $name = $el.Current.Name
                $lines += "$Mode|$ct|$name"
            } catch {}
        }
        if ($Mode -eq 'shell') {
            $lib = $desc | Where-Object { try { $_.Current.Name -eq 'Library' } catch { $false } } | Select-Object -First 1
            if ($lib) {
                $lib.GetCurrentPattern([Windows.Automation.InvokePattern]::Pattern).Invoke()
                Start-Sleep -Milliseconds 500
                $after = $window.FindAll([Windows.Automation.TreeScope]::Descendants, [Windows.Automation.Condition]::TrueCondition)
                foreach ($el in $after) {
                    try {
                        $ct = ($el.Current.ControlType.ProgrammaticName -replace '^ControlType\.', '')
                        $name = $el.Current.Name
                        $lines += "shell-library|$ct|$name"
                    } catch {}
                }
            }
        }
        return $lines
    } finally {
        if (-not $p.HasExited) { Stop-Process -Id $p.Id -Force -ErrorAction SilentlyContinue }
        $p.WaitForExit(5000) | Out-Null
    }
}

try {
    $all = @()
    $all += Read-Window 'gallery' 'Yuma Desktop Gallery' '--gallery --software --even-unseen'
    $all += Read-Window 'shell' 'Yuma Desktop (Rust)' "--data `"$DataDir`" --fixtures `"$Fixtures`" --software --even-unseen"
    [IO.File]::WriteAllLines($OutFile, $all, [Text.Encoding]::UTF8)
} catch {
    [IO.File]::WriteAllLines($OutFile, @("ERROR|worker|$($_ | Out-String)"), [Text.Encoding]::UTF8)
}
'@ | Set-Content -Path $workerScript -Encoding UTF8

Add-Type @'
using System;
using System.Runtime.InteropServices;
public static class HiddenRunner {
    [DllImport("user32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
    static extern IntPtr CreateDesktopW(string name, IntPtr device, IntPtr mode, int flags, uint access, IntPtr attributes);
    [DllImport("user32.dll", SetLastError = true)]
    static extern bool CloseDesktop(IntPtr hDesktop);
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
    [DllImport("kernel32.dll")] static extern uint WaitForSingleObject(IntPtr h, uint ms);
    [DllImport("kernel32.dll")] static extern bool CloseHandle(IntPtr h);
    public static int RunOnHiddenDesktop(string desktopName, string cmdLine, uint timeoutMs) {
        IntPtr desk = CreateDesktopW(desktopName, IntPtr.Zero, IntPtr.Zero, 0, 0x10000000, IntPtr.Zero);
        if (desk == IntPtr.Zero) throw new Exception("CreateDesktopW failed: " + Marshal.GetLastWin32Error());
        try {
            var si = new StartupInfo();
            si.cb = Marshal.SizeOf(typeof(StartupInfo));
            si.desktop = desktopName;
            ProcessInfo pi;
            if (!CreateProcessW(null, cmdLine, IntPtr.Zero, IntPtr.Zero, false, 0x08000000, IntPtr.Zero, null, ref si, out pi))
                throw new Exception("CreateProcessW failed: " + Marshal.GetLastWin32Error());
            try {
                uint wait = WaitForSingleObject(pi.process, timeoutMs);
                if (wait != 0) throw new Exception("Hidden worker timed out");
                return pi.processId;
            } finally {
                CloseHandle(pi.process);
                CloseHandle(pi.thread);
            }
        } finally {
            CloseDesktop(desk);
        }
    }
}
'@

$cmd = "powershell.exe -NoProfile -ExecutionPolicy Bypass -File `"$workerScript`" -Exe `"$Exe`" -Fixtures `"$fixtures`" -DataDir `"$dataDir`" -OutFile `"$resultFile`""
$failed = 0
try {
    $null = [HiddenRunner]::RunOnHiddenDesktop("yd-names-$PID", $cmd, 60000)
    if (-not (Test-Path $resultFile)) { throw 'Worker produced no output file' }
    $raw = Get-Content -Path $resultFile -Encoding UTF8

    $errors = $raw | Where-Object { $_ -like 'ERROR|*' }
    foreach ($e in $errors) { Write-Host "FAIL: $e"; $failed++ }

    $gallery = @($raw | Where-Object { $_ -like 'gallery|*' })
    $shell = @($raw | Where-Object { $_ -like 'shell|*' })

    $interactiveTypes = @('Button', 'CheckBox', 'RadioButton', 'TabItem', 'MenuItem', 'Slider', 'Edit', 'ListItem')
    foreach ($label in @('gallery', 'shell')) {
        $rows = if ($label -eq 'gallery') { $gallery } else { $shell }
        $unnamed = @($rows | Where-Object {
            $parts = $_ -split '\|', 3
            ($interactiveTypes -contains $parts[1]) -and [string]::IsNullOrWhiteSpace($parts[2])
        })
        if ($unnamed.Count -gt 0) {
            Write-Host "FAIL: $label has $($unnamed.Count) unnamed clickable control(s): $($unnamed -join ', ')"
            $failed++
        } else {
            Write-Host "ok   ${label}: 0 unnamed clickable controls ($($rows.Count) total UIA nodes)"
        }
    }

    $expectedGallery = @(
        'Filled', 'Tonal', 'Outlined', 'Text', 'Disabled', 'Like', 'Play', 'Queue', 'Copy link',
        'Songs', 'Albums', 'Artists', 'Dynamic theme', 'Disable animations', 'Tagged playlist',
        'Auto download', 'High quality', 'Low quality', 'Dark', 'Light', 'System', 'English',
        'Blur strength', 'Volume', 'Disabled slider'
    )
    $galleryNames = @($gallery | ForEach-Object { ($_ -split '\|', 3)[2] })
    $missingGallery = @($expectedGallery | Where-Object { $galleryNames -notcontains $_ })
    if ($missingGallery.Count -gt 0) {
        Write-Host "FAIL: gallery missing names: $($missingGallery -join ', ')"
        $failed++
    } else {
        Write-Host "ok   gallery: all $($expectedGallery.Count) expected control names found via UI Automation"
    }

    $expectedShell = @(
        'Home', 'Search', 'Explore', 'Library', 'History', 'Stats', 'Settings',
        'Remove like', 'Dislike', 'Shuffle', 'Previous', 'Pause', 'Next', 'Repeat mode off', 'Queue', 'Volume', 'Seek',
        'Minimise', 'Maximise or restore', 'Close'
    )
    $shellNames = @($shell | ForEach-Object { ($_ -split '\|', 3)[2] })
    $missingShell = @($expectedShell | Where-Object { $shellNames -notcontains $_ })
    if ($missingShell.Count -gt 0) {
        Write-Host "FAIL: shell missing names: $($missingShell -join ', ')"
        Write-Host "     shell saw: $(($shellNames | Where-Object { $_ } | Sort-Object -Unique) -join ', ')"
        $failed++
    } else {
        Write-Host "ok   shell: all $($expectedShell.Count) expected control names found via UI Automation"
    }

    $shellLib = @($raw | Where-Object { $_ -like 'shell-library|*' })
    $shellLibNames = @($shellLib | ForEach-Object { ($_ -split '\|', 3)[2] })
    if (($shellLibNames -contains 'Back') -and ($shellLibNames -contains 'Songs')) {
        Write-Host "ok   shell-library: UIA Invoke on Library opened Library page with Back and Songs list ($($shellLib.Count) UIA nodes)"
    } else {
        Write-Host "FAIL: UIA Invoke on Library did not show Back and Songs list (saw: $(($shellLibNames | Sort-Object -Unique) -join ', '))"
        $failed++
    }
} finally {
    Remove-Item -Force $workerScript, $resultFile -ErrorAction SilentlyContinue
    Remove-Item -Recurse -Force $dataDir -ErrorAction SilentlyContinue
}

if ($failed -gt 0) {
    Write-Host "FAILED: $failed check(s)"
    exit 1
}
Write-Host 'ALL UIA NAMES OK'
exit 0
