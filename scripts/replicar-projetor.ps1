param(
    [Parameter(Mandatory = $true)]
    [string]$TvHost,
    [string]$DeviceName = '',
    [string]$PrivateDnsHost = '',
    [switch]$InstallLauncher,
    [switch]$InstallLibremote,
    [switch]$InstallLocalDrop,
    [switch]$ApplyDebloat,
    [switch]$ApplyOptimizations,
    [switch]$EnableAdGuardDns,
    [switch]$AllHy320Defaults
)

$ErrorActionPreference = 'Stop'
$target = if ($TvHost -match ':\d+$') { $TvHost } else { "${TvHost}:5555" }
$root = Split-Path $PSScriptRoot -Parent
$safeHost = ($TvHost -replace '[:\\/\s]', '_')
$backupDir = Join-Path $root "cleanyourtv\backup-$safeHost"

if ($AllHy320Defaults) {
    $InstallLauncher = $true
    $InstallLibremote = $true
    $InstallLocalDrop = $true
    $ApplyDebloat = $true
    $ApplyOptimizations = $true
}

function Find-Apk([string[]]$Patterns) {
    $searchDirs = @(
        (Join-Path $root 'releases'),
        $root
    )
    foreach ($dir in $searchDirs) {
        if (-not (Test-Path $dir)) { continue }
        foreach ($pat in $Patterns) {
            $match = Get-ChildItem -Path $dir -Filter $pat -File -ErrorAction SilentlyContinue |
                Sort-Object LastWriteTime -Descending |
                Select-Object -First 1
            if ($match) { return $match.FullName }
        }
    }
    return $null
}

Write-Host "=== 1. Conectando e salvando backup completo de $target ==="
adb connect $target | Out-Host
New-Item -ItemType Directory -Force $backupDir | Out-Null
adb -s $target shell "pm list packages -f" | Set-Content (Join-Path $backupDir "packages.txt")
adb -s $target shell "pm list packages -d" | Set-Content (Join-Path $backupDir "packages-disabled.txt")
adb -s $target shell "getprop" | Set-Content (Join-Path $backupDir "getprop.txt")
adb -s $target shell "settings list global; settings list system; settings list secure" | Set-Content (Join-Path $backupDir "settings.txt")

$hasGoogleRemote = [bool](adb -s $target shell "pm path com.google.android.tv.remote.service")
Write-Host "Dispositivo possui Google TV Remote nativo: $hasGoogleRemote"

if ($InstallLauncher) {
    $launcherApk = Find-Apk @('cleanyourtv-hy320-launcher.apk', 'CleanYourTV-*.apk')
    if (-not $launcherApk) { throw "CleanYourTV APK nao encontrado em releases/ ou raiz. Rode scripts\build-releases.ps1 primeiro." }
    Write-Host "=== Instalando CleanYourTV ($launcherApk) ==="
    adb -s $target install -r -d $launcherApk | Out-Host
    adb -s $target shell "cmd package set-home-activity com.gathin.tvhome/.MainActivity" | Out-Host
    if (adb -s $target shell "pm path com.htc.htclauncherhighenglishd08") {
        adb -s $target shell "pm disable-user --user 0 com.htc.htclauncherhighenglishd08" | Out-Host
    }
}

if ($InstallLibremote) {
    $rxApk = Find-Apk @('libremote-receiver-*.apk', 'LibremoteReceiver-*.apk')
    if (-not $rxApk) { throw "Libremote Receiver APK nao encontrado em releases/ ou raiz." }
    Write-Host "=== Instalando Libremote Receiver ($rxApk) ==="
    adb -s $target install -r -d $rxApk | Out-Host
    adb -s $target shell "appops set app.libremotereceiver SYSTEM_ALERT_WINDOW allow; pm grant app.libremotereceiver android.permission.POST_NOTIFICATIONS" | Out-Host
    if (-not $hasGoogleRemote) {
        adb -s $target shell "settings put secure enabled_accessibility_services app.libremotereceiver/app.libremotereceiver.RemoteAccessibilityService; settings put secure accessibility_enabled 1; ime enable app.libremotereceiver/.RemoteInputMethodService; ime set app.libremotereceiver/.RemoteInputMethodService" | Out-Host
        if (adb -s $target shell "pm path com.mbox.accessibility") {
            Write-Host "Desativando com.mbox.accessibility (conflito de Acessibilidade com Netflix)..."
            adb -s $target shell "pm disable-user --user 0 com.mbox.accessibility" | Out-Host
        }
    }
}

if ($InstallLocalDrop) {
    $ldApk = Find-Apk @('localdrop-*.apk', 'LocalDrop-*.apk')
    if (-not $ldApk) { throw "LocalDrop APK nao encontrado em releases/ ou raiz." }
    Write-Host "=== Instalando LocalDrop ($ldApk) ==="
    adb -s $target install -r -d $ldApk | Out-Host
    adb -s $target shell "appops set com.felipe.localdrop SYSTEM_ALERT_WINDOW allow; pm grant com.felipe.localdrop android.permission.POST_NOTIFICATIONS" | Out-Host
}

if ($ApplyDebloat) {
    Write-Host "=== Aplicando debloat seguro (cleanyourtv/hy320-custom-debloat.txt) ==="
    $debloatFile = Join-Path $root "cleanyourtv\hy320-custom-debloat.txt"
    $pkgs = Get-Content -LiteralPath $debloatFile |
        ForEach-Object { ($_ -replace '#.*$', '').Trim() } |
        Where-Object { $_ }
    foreach ($pkg in $pkgs) {
        if (adb -s $target shell "pm path $pkg") {
            adb -s $target shell "pm disable-user --user 0 $pkg" | Out-Host
        }
    }
}

if ($DeviceName) {
    Write-Host "=== Definindo nome do dispositivo: $DeviceName ==="
    adb -s $target shell "settings put global device_name '$DeviceName'"
}

if ($ApplyOptimizations) {
    Write-Host "=== Otimizando animacoes (0.5x) e freezer ==="
    adb -s $target shell "settings put global window_animation_scale 0.5; settings put global transition_animation_scale 0.5; settings put global animator_duration_scale 0.5; settings put global cached_apps_freezer enabled"
}

if ($EnableAdGuardDns -or $PrivateDnsHost) {
    $dns = if ($PrivateDnsHost) { $PrivateDnsHost } else { 'dns.adguard-dns.com' }
    Write-Host "=== Ativando Private DNS: $dns ==="
    adb -s $target shell "settings put global private_dns_mode hostname; settings put global private_dns_specifier '$dns'"
}

if ($InstallLocalDrop) {
    adb -s $target shell "am start -n com.felipe.localdrop/.ui.MainActivity" | Out-Null
}
if ($InstallLibremote) {
    adb -s $target shell "am start -n app.libremotereceiver/.ReceiveActivity" | Out-Null
}
adb -s $target shell "input keyevent 3" | Out-Null

Write-Host "=== Verificacao final ==="
adb -s $target shell "settings get global device_name; settings get global private_dns_mode; settings get global window_animation_scale; settings get global cached_apps_freezer; pidof app.libremotereceiver; pidof com.felipe.localdrop" | Out-Host
