# Puts the old picture (left) beside the new one (right) in shots\<name>.png. Shows no window.
#   powershell -ExecutionPolicy Bypass -File desktop\rust\tools\compare.ps1                   every picture of the list
#   powershell -ExecutionPolicy Bypass -File desktop\rust\tools\compare.ps1 -Only home-fake,album-fake
# The list is tools\shots.csv; the old pictures are in shots\old\ (not in git, see README.md).
param([string[]]$Only)

$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Drawing
$rustDir = Split-Path $PSScriptRoot -Parent
$shots = Join-Path $rustDir 'shots'
New-Item -ItemType Directory -Force "$shots\new", "$shots\data" | Out-Null

$list = Import-Csv (Join-Path $PSScriptRoot 'shots.csv')
if ($Only) {
    $names = $Only -split ',' # with -File, "a,b" arrives as one text
    $unknown = $names | Where-Object { $list.name -notcontains $_ }
    if ($unknown) { Write-Host "Not in shots.csv: $($unknown -join ', ')"; exit 1 }
    $list = $list | Where-Object { $names -contains $_.name }
}

Push-Location $rustDir
& cargo build --workspace --quiet
$built = $LASTEXITCODE
Pop-Location
if ($built -ne 0) { Write-Host 'FAILED: cargo build'; exit 1 }
$program = Join-Path $rustDir 'target\debug\YumaRust.exe'

$failed = 0
foreach ($shot in $list) {
    $name = $shot.name
    $old = "$shots\old\$name.png"
    $new = "$shots\new\$name.png"
    $both = "$shots\$name.png"
    Remove-Item $new, $both -ErrorAction SilentlyContinue # never show a picture of an earlier build
    if (-not (Test-Path $old)) { Write-Host "${name}: no old picture"; $failed++; continue }

    $arguments = "--data `"$shots\data`" --fixtures `"$rustDir\fixtures`" --size $($shot.size) --scale 1" +
        " --theme $($shot.theme) --language $($shot.language) --shot `"$name=$new`""
    $run = Start-Process $program -ArgumentList $arguments -NoNewWindow -PassThru
    $null = $run.Handle # without this, Windows PowerShell loses the exit code
    if (-not $run.WaitForExit(60000)) { Stop-Process -Id $run.Id; Write-Host "${name}: FAILED, no end after 60 s"; $failed++; continue }
    if ($run.ExitCode -ne 0) { Write-Host "${name}: FAILED, exit code $($run.ExitCode)"; $failed++; continue }
    if (-not (Test-Path $new)) { Write-Host "${name}: not yet"; continue }

    $left = [System.Drawing.Image]::FromFile($old)
    $right = [System.Drawing.Image]::FromFile($new)
    $gap = 16
    $sheet = New-Object System.Drawing.Bitmap ($left.Width + $gap + $right.Width), ([Math]::Max($left.Height, $right.Height))
    $paint = [System.Drawing.Graphics]::FromImage($sheet)
    $paint.Clear([System.Drawing.Color]::Magenta) # a colour the app never uses, to tell the two apart
    $paint.DrawImage($left, 0, 0, $left.Width, $left.Height)
    $paint.DrawImage($right, $left.Width + $gap, 0, $right.Width, $right.Height)
    $sheet.Save($both, [System.Drawing.Imaging.ImageFormat]::Png)
    $paint.Dispose(); $sheet.Dispose(); $left.Dispose(); $right.Dispose()
    Write-Host "${name}: shots\$name.png"
}
if ($failed) { Write-Host "FAILED: $failed picture(s)"; exit 1 }
exit 0
