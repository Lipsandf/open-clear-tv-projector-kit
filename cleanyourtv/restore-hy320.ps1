param(
    [string]$TvHost = '10.10.0.33'
)
$ErrorActionPreference = 'Continue'
adb connect "${TvHost}:5555" | Out-Null

$pkgs = Get-Content -LiteralPath (Join-Path $PSScriptRoot 'hy320-custom-debloat.txt') |
    ForEach-Object { ($_ -replace '#.*$', '').Trim() } |
    Where-Object { $_ }

foreach ($pkg in $pkgs) {
    Write-Host "Re-enabling $pkg..."
    adb -s "${TvHost}:5555" shell "pm enable --user 0 $pkg"
}

Write-Host "Re-enabling stock launcher com.htc.htclauncherhighenglishd08..."
adb -s "${TvHost}:5555" shell "pm enable --user 0 com.htc.htclauncherhighenglishd08"
adb -s "${TvHost}:5555" shell "cmd package set-home-activity com.htc.htclauncherhighenglishd08/com.mao.launcher.activity.BarrelActivity"

Write-Host "Restoring default animation scales and cached_apps_freezer..."
adb -s "${TvHost}:5555" shell "settings put global window_animation_scale 1.0"
adb -s "${TvHost}:5555" shell "settings put global transition_animation_scale 1.0"
adb -s "${TvHost}:5555" shell "settings delete global animator_duration_scale"
adb -s "${TvHost}:5555" shell "settings delete global cached_apps_freezer"
Write-Host "Done! Reboot the projector if needed."
