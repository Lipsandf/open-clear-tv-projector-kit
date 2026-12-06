param(
    [switch]$SkipTests
)

$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$outDir = Join-Path $root 'releases'
New-Item -ItemType Directory -Force $outDir | Out-Null

# Read exact versionName literals from Gradle configs
$phoneGradle = Get-Content (Join-Path $root 'libremote-android-tv\app\build.gradle.kts') -Raw
$rxGradle = Get-Content (Join-Path $root 'libremote-android-tv\tv\build.gradle.kts') -Raw
$ldGradle = Get-Content (Join-Path $root 'localdrop\app\build.gradle.kts') -Raw

$phoneVer = ([regex]::Match($phoneGradle, 'versionName\s*=\s*"([^"]+)"')).Groups[1].Value
$rxVer = ([regex]::Match($rxGradle, 'versionName\s*=\s*"([^"]+)"')).Groups[1].Value
$ldVer = ([regex]::Match($ldGradle, 'versionName\s*=\s*"([^"]+)"')).Groups[1].Value

Write-Host "Building releases: libremote-$phoneVer.apk, libremote-receiver-$rxVer.apk, localdrop-$ldVer.apk"

Push-Location (Join-Path $root 'libremote-android-tv')
try {
    if (-not $SkipTests) {
        .\gradlew.bat :app:testStandardDebugUnitTest :protocol:test --no-daemon
        if ($LASTEXITCODE -ne 0) { throw "Libremote unit tests failed." }
    }
    .\gradlew.bat :app:assembleStandardRelease :tv:assembleRelease --no-daemon
    if ($LASTEXITCODE -ne 0) { throw "Libremote build failed." }

    Copy-Item "app\build\outputs\apk\standard\release\app-standard-release.apk" (Join-Path $outDir "libremote-$phoneVer.apk") -Force
    Copy-Item "tv\build\outputs\apk\release\tv-release.apk" (Join-Path $outDir "libremote-receiver-$rxVer.apk") -Force
} finally {
    Pop-Location
}

Push-Location (Join-Path $root 'localdrop')
try {
    .\gradlew.bat :app:assembleRelease --no-daemon
    if ($LASTEXITCODE -ne 0) { throw "LocalDrop build failed." }
    Copy-Item "app\build\outputs\apk\release\app-release.apk" (Join-Path $outDir "localdrop-$ldVer.apk") -Force
} finally {
    Pop-Location
}

Push-Location (Join-Path $root 'cleanyourtv\launcher')
try {
    .\gradlew.bat assembleRelease --no-daemon
    if ($LASTEXITCODE -ne 0) { throw "CleanYourTV build failed." }
    Copy-Item "app\build\outputs\apk\release\app-release.apk" (Join-Path $outDir "cleanyourtv-hy320-launcher.apk") -Force
} finally {
    Pop-Location
}

Write-Host "=== Release APKs ready in $outDir ==="
Get-ChildItem $outDir -Filter "*.apk" | Select-Object Name, Length
