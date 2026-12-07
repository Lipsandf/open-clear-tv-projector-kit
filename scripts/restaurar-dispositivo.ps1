param(
    [Parameter(Mandatory = $true)]
    [string]$TvHost,
    [switch]$RestoreDefaultsOnly,
    [switch]$DisableWifiAdb
)

$ErrorActionPreference = 'Continue'
$target = if ($TvHost -match ':\d+$') { $TvHost } else { "${TvHost}:5555" }
$root = Split-Path $PSScriptRoot -Parent
$safeHost = ($TvHost -replace '[:\\/\s]', '_')
$backupDir = Join-Path $root "cleanyourtv\backup-$safeHost"

adb connect $target | Out-Null

if (-not $RestoreDefaultsOnly -and (Test-Path (Join-Path $backupDir 'packages-disabled.txt'))) {
    Write-Host "Restoring package enable/disable state from $backupDir..."
    $wasDisabled = Get-Content (Join-Path $backupDir 'packages-disabled.txt') |
        ForEach-Object { ($_ -replace '^package:', '').Trim() } |
        Where-Object { $_ }
    $nowDisabled = adb -s $target shell "pm list packages -d" |
        ForEach-Object { ($_ -replace '^package:', '').Trim() } |
        Where-Object { $_ }

    foreach ($pkg in $nowDisabled) {
        if ($wasDisabled -notcontains $pkg) {
            Write-Host "Re-enabling package disabled after backup: $pkg"
            adb -s $target shell "pm enable --user 0 $pkg" | Out-Null
        }
    }
} else {
    Write-Host "No backup packages-disabled.txt found (or -RestoreDefaultsOnly set); re-enabling HY320 custom list..."
    $debloatFile = Join-Path $root 'cleanyourtv\hy320-custom-debloat.txt'
    if (Test-Path $debloatFile) {
        $pkgs = Get-Content -LiteralPath $debloatFile |
            ForEach-Object { ($_ -replace '#.*$', '').Trim() } |
            Where-Object { $_ }
        foreach ($pkg in $pkgs) {
            adb -s $target shell "pm enable --user 0 $pkg" | Out-Null
        }
    }
}

$stockHy320 = adb -s $target shell "pm path com.htc.htclauncherhighenglishd08"
if ($stockHy320 -match 'package:') {
    Write-Host "Re-enabling stock HY320 launcher..."
    adb -s $target shell "pm enable --user 0 com.htc.htclauncherhighenglishd08" | Out-Null
    adb -s $target shell "cmd package set-home-activity com.htc.htclauncherhighenglishd08/com.mao.launcher.activity.BarrelActivity" | Out-Null
} else {
    Write-Host "Clearing CleanYourTV preferred Home activity (if set)..."
    adb -s $target shell "pm clear-package-preferred-activities com.gathin.tvhome" | Out-Null
}

$settingsBackup = Join-Path $backupDir 'settings.txt'
if (-not $RestoreDefaultsOnly -and (Test-Path $settingsBackup)) {
    Write-Host "Restoring Private DNS, animations, and freezer from settings.txt..."
    $raw = Get-Content $settingsBackup -Raw
    $restoreKeys = @(
        'private_dns_mode',
        'private_dns_specifier',
        'window_animation_scale',
        'transition_animation_scale',
        'animator_duration_scale',
        'cached_apps_freezer'
    )
    foreach ($key in $restoreKeys) {
        $m = [regex]::Match($raw, "(?m)^$key=(.*)$")
        if ($m.Success -and $m.Groups[1].Value.Trim() -ne 'null') {
            $val = $m.Groups[1].Value.Trim()
            adb -s $target shell "settings put global $key '$val'" | Out-Null
        } else {
            adb -s $target shell "settings delete global $key" | Out-Null
        }
    }
} else {
    Write-Host "Restoring standard Android animation, freezer, and DNS defaults..."
    adb -s $target shell "settings put global window_animation_scale 1.0" | Out-Null
    adb -s $target shell "settings put global transition_animation_scale 1.0" | Out-Null
    adb -s $target shell "settings delete global animator_duration_scale" | Out-Null
    adb -s $target shell "settings delete global cached_apps_freezer" | Out-Null
    adb -s $target shell "settings delete global private_dns_mode" | Out-Null
    adb -s $target shell "settings delete global private_dns_specifier" | Out-Null
}

if ($DisableWifiAdb) {
    Write-Host "Disabling Wireless ADB debugging on $target..."
    adb -s $target shell "settings put global adb_wifi_enabled 0" | Out-Null
    adb -s $target shell "setprop service.adb.tcp.port -1" | Out-Null
    adb disconnect $target | Out-Null
}

Write-Host "Restore finished on $target. Reboot the device if launcher icons take a moment to reappear." -ForegroundColor Green
