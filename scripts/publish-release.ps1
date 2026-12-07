param(
    [Parameter(Mandatory = $true)]
    [string]$Tag,
    [string]$Title = "Open Clear TV & Projector Kit $Tag",
    [string]$Notes = "",
    [switch]$SkipBuild
)

$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$releasesDir = Join-Path $root 'releases'

function Resolve-Gh {
    $cmd = Get-Command gh -ErrorAction SilentlyContinue
    if ($cmd) { return $cmd.Source }
    $candidates = @(
        (Join-Path $env:ProgramFiles 'GitHub CLI\gh.exe'),
        (Join-Path $env:LOCALAPPDATA 'Programs\GitHub CLI\gh.exe')
    )
    foreach ($c in $candidates) {
        if (Test-Path $c) { return $c }
    }
    throw "GitHub CLI (gh) nao encontrado. Instale com: winget install --id GitHub.cli -e"
}

$gh = Resolve-Gh

function Invoke-GhCheck([string[]]$GhArgs) {
    $prev = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        & $gh @GhArgs 2>$null | Out-Null
        return ($LASTEXITCODE -eq 0)
    } finally {
        $ErrorActionPreference = $prev
    }
}

if (-not (Invoke-GhCheck @('auth', 'status'))) {
    Write-Host "Voce precisa autorizar o GitHub CLI uma unica vez (login via navegador)..." -ForegroundColor Yellow
    & $gh auth login -h github.com -p https -w
    if ($LASTEXITCODE -ne 0) { throw "Falha no login do GitHub CLI." }
}

if (-not $SkipBuild) {
    & (Join-Path $PSScriptRoot 'build-releases.ps1')
    if ($LASTEXITCODE -ne 0) { throw "Falha no build dos APKs." }
}

$apks = Get-ChildItem $releasesDir -Filter '*.apk' -File | Sort-Object Name
if (-not $apks -or $apks.Count -eq 0) {
    throw "Nenhum APK encontrado em $releasesDir"
}

Push-Location $root
try {
    $existingTag = git tag -l $Tag
    if (-not $existingTag) {
        git tag $Tag
        if ($LASTEXITCODE -ne 0) { throw "Falha ao criar tag $Tag." }
    }

    git push origin main
    if ($LASTEXITCODE -ne 0) { throw "Falha ao dar push da branch main." }

    git push origin $Tag
    if ($LASTEXITCODE -ne 0) { throw "Falha ao dar push da tag $Tag." }

    if ([string]::IsNullOrWhiteSpace($Notes)) {
        $list = ($apks | ForEach-Object { "- ``$($_.Name)``" }) -join "`n"
        $Notes = "APKs assinados desta versao:`n$list"
    }

    $apkPaths = $apks | ForEach-Object { $_.FullName }
    if (Invoke-GhCheck @('release', 'view', $Tag)) {
        Write-Host "Release $Tag ja existe; atualizando anexos..." -ForegroundColor Cyan
        & $gh release upload $Tag @apkPaths --clobber
    } else {
        Write-Host "Criando GitHub Release $Tag e anexando $($apks.Count) APKs..." -ForegroundColor Cyan
        & $gh release create $Tag @apkPaths --title $Title --notes $Notes --latest
    }
    if ($LASTEXITCODE -ne 0) { throw "Falha ao publicar release no GitHub." }

    Write-Host "Release $Tag publicada com sucesso!" -ForegroundColor Green
} finally {
    Pop-Location
}
