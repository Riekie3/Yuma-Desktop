# Yuma Desktop: unofficial desktop port of YumaPlayer.
# GPL-3.0 License | Contributors: see git history
#
# Phase 6 Done-when script: lists every preference key used in desktop/app's ui/settings/*.kt
# (plus ui/setup/*.kt and LyricsProviders.kt) and verifies each has a row in Rust's settings UI.

$ErrorActionPreference = 'Stop'

$root = Resolve-Path (Join-Path $PSScriptRoot '..\..\..')
$appKt = Join-Path $root 'desktop\app\src\main\kotlin\app\yumadesktop'
$rustSrc = Join-Path $root 'desktop\rust\crates\yd-app\src'

$keyMap = @{}
foreach ($declFile in @(
    (Join-Path $appKt 'settings\PreferenceKeys.kt'),
    (Join-Path $appKt 'player\AudioOptions.kt')
)) {
    $content = Get-Content $declFile -Raw
    foreach ($m in [regex]::Matches($content, 'val\s+(\w+)\s*=\s*\w+PreferencesKey\("([^"]+)"\)')) {
        $keyMap[$m.Groups[1].Value] = $m.Groups[2].Value
    }
}

$used = @{}
$scanFiles = @()
$scanFiles += Get-ChildItem (Join-Path $appKt 'ui\settings\*.kt')
$scanFiles += Get-ChildItem (Join-Path $appKt 'ui\setup\*.kt')
$scanFiles += Get-Item (Join-Path $appKt 'lyrics\LyricsProviders.kt')

foreach ($f in $scanFiles) {
    $text = Get-Content $f.FullName -Raw
    foreach ($k in $keyMap.Keys) {
        if ($text -match "\b$([regex]::Escape($k))\b") {
            if (-not $used.ContainsKey($k)) { $used[$k] = @() }
            $used[$k] += $f.Name
        }
    }
}

$rustFiles = @()
$rustFiles += Get-ChildItem (Join-Path $rustSrc 'settings\*.rs') | Where-Object { $_.Name -ne 'tests.rs' }
$rustFiles += Get-Item (Join-Path $rustSrc 'app.rs')

$rustMap = @{}
foreach ($f in $rustFiles) {
    $rustMap[$f.Name] = Get-Content $f.FullName -Raw
}

$missing = @()
foreach ($entry in ($used.GetEnumerator() | Sort-Object { $keyMap[$_.Key] })) {
    $ktKey = $entry.Key
    $wireKey = $keyMap[$ktKey]
    $foundIn = @()
    foreach ($rf in $rustMap.Keys) {
        if ($rustMap[$rf] -match "`"$([regex]::Escape($wireKey))`"") {
            $foundIn += $rf
        }
    }
    if ($foundIn.Count -eq 0) {
        Write-Host ("MISSING  {0,-34} ({1,-30}) from {2}" -f $ktKey, $wireKey, ($entry.Value -join ', '))
        $missing += $wireKey
    } else {
        Write-Host ("ok       {0,-34} ({1,-30}) -> {2}" -f $ktKey, $wireKey, ($foundIn -join ', '))
    }
}

Write-Host ""
Write-Host ("Checked {0} Kotlin settings keys, {1} missing." -f $used.Count, $missing.Count)
if ($missing.Count -gt 0) {
    exit 1
}
Write-Host "ALL SETTINGS KEYS COVERED"
