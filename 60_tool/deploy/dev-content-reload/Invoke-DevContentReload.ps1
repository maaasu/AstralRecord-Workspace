#requires -Version 7.0
[CmdletBinding()]
param(
    [ValidateSet('all', 'skill', 'master', 'pack')]
    [string]$Scope = 'all',
    [string]$WorkspaceRoot = (Resolve-Path (Join-Path $PSScriptRoot '../../..')).Path,
    [string]$ServerRoot = 'C:\server\AstralRecord-Dev\10_Dev',
    [string]$DeployConfigPath = '',
    [switch]$SkipSeed,
    [switch]$Json
)

$ErrorActionPreference = 'Stop'
$totalWatch = [System.Diagnostics.Stopwatch]::StartNew()

function Resolve-DeployConfigPath {
    param([string]$Root, [string]$Explicit)
    if (-not [string]::IsNullOrWhiteSpace($Explicit)) {
        return (Resolve-Path -LiteralPath $Explicit).Path
    }
    foreach ($rel in @(
        '60_tool/deploy/_shared/deploy-dev.local.json'
    )) {
        $candidate = Join-Path $Root $rel
        if (Test-Path -LiteralPath $candidate -PathType Leaf) {
            return (Resolve-Path -LiteralPath $candidate).Path
        }
    }
    return ''
}

function Read-JsonFile {
    param([string]$Path)
    if ([string]::IsNullOrWhiteSpace($Path) -or -not (Test-Path -LiteralPath $Path -PathType Leaf)) {
        return $null
    }
    return (Get-Content -Raw -Encoding UTF8 -LiteralPath $Path | ConvertFrom-Json)
}

$workspace = (Resolve-Path -LiteralPath $WorkspaceRoot).Path
$server = [System.IO.Path]::GetFullPath($ServerRoot)
$configPath = Resolve-DeployConfigPath -Root $workspace -Explicit $DeployConfigPath
if (!$configPath) { throw '高速同期には deploy-dev.local.json が必要です。' }
. (Join-Path $PSScriptRoot '../_shared/ReleaseArtifacts.ps1')
if ($Scope -in @('all','skill','master')) { Assert-DevFilebaseIsolation -ConfigPath $configPath }
$deployConfig = Read-JsonFile -Path $configPath
$apiConfig = Read-JsonFile -Path (Join-Path $server 'config\api.json')
$packConfig = Read-JsonFile -Path (Join-Path $server 'config\resource-pack.json')

$doTs = $Scope -in @('all', 'skill')
$doMaster = $Scope -in @('all', 'skill', 'master')
$doPack = $Scope -in @('all', 'pack')

$nodeExe = if ($doTs -or $doPack) { (Get-Command node -ErrorAction Stop).Source } else { '' }

# 3 系統（TS ビルド / YAML 差分同期 / 差分オーバーレイ RP）を並列起動する。
$jobs = @{}

if ($doTs) {
    $jobs['ts'] = Start-ThreadJob -Name 'ts-build' -ArgumentList $workspace, $server, $nodeExe -ScriptBlock {
        param($ws, $srv, $node)
        $ErrorActionPreference = 'Stop'
        $PSNativeCommandUseErrorActionPreference = $false
        $sw = [System.Diagnostics.Stopwatch]::StartNew()
        $scriptsDir = Join-Path $ws '05_minestom\scripts'
        $buildScript = Join-Path $scriptsDir 'build.mjs'
        if (-not (Test-Path -LiteralPath $buildScript -PathType Leaf)) {
            throw "build.mjs が見つかりません: $buildScript"
        }
        $esbuildDir = Join-Path $scriptsDir 'node_modules\esbuild'
        $tsDir = Join-Path $scriptsDir 'node_modules\typescript'
        if (-not (Test-Path -LiteralPath $esbuildDir -PathType Container) -or -not (Test-Path -LiteralPath $tsDir -PathType Container)) {
            $npmCmd = Get-Command npm.cmd -CommandType Application -ErrorAction SilentlyContinue
            if (-not $npmCmd) { $npmCmd = Get-Command npm -CommandType Application -ErrorAction SilentlyContinue }
            if (-not $npmCmd) {
                throw "05_minestom/scripts の node_modules が未インストールですが npm が見つかりません。"
            }
            $npmOut = & $npmCmd.Source --prefix $scriptsDir ci --ignore-scripts 2>&1
            if ($LASTEXITCODE -ne 0) {
                throw "TypeScript 依存パッケージのインストールに失敗しました (npm ci): $($npmOut -join "`n")"
            }
        }
        $output = & $node $buildScript 2>&1
        if ($LASTEXITCODE -ne 0) {
            throw "TypeScript ビルドに失敗しました: $($output -join "`n")"
        }

        $srcDist = Join-Path $scriptsDir 'dist'
        $dstDist = Join-Path $srv 'scripts\dist'
        $srcBundles = Join-Path $srcDist 'bundles'
        $dstBundles = Join-Path $dstDist 'bundles'
        New-Item -ItemType Directory -Path $dstBundles -Force | Out-Null

        $copied = 0
        if (Test-Path -LiteralPath $srcBundles -PathType Container) {
            foreach ($file in Get-ChildItem -LiteralPath $srcBundles -File -Filter '*.js') {
                $target = Join-Path $dstBundles $file.Name
                if (-not (Test-Path -LiteralPath $target -PathType Leaf)) {
                    $tmp = "$target.$([Guid]::NewGuid().ToString('N')).tmp"
                    try {
                        Copy-Item -LiteralPath $file.FullName -Destination $tmp -Force
                        Move-Item -LiteralPath $tmp -Destination $target -Force
                    } finally {
                        if (Test-Path -LiteralPath $tmp -PathType Leaf) {
                            Remove-Item -LiteralPath $tmp -Force -ErrorAction SilentlyContinue
                        }
                    }
                    $copied++
                }
            }
        }
        $srcCurrent = Join-Path $srcDist 'current.json'
        $dstCurrent = Join-Path $dstDist 'current.json'
        $tmpCurrent = "$dstCurrent.$([Guid]::NewGuid().ToString('N')).tmp"
        try {
            Copy-Item -LiteralPath $srcCurrent -Destination $tmpCurrent -Force
            Move-Item -LiteralPath $tmpCurrent -Destination $dstCurrent -Force
        } finally {
            if (Test-Path -LiteralPath $tmpCurrent -PathType Leaf) {
                Remove-Item -LiteralPath $tmpCurrent -Force -ErrorAction SilentlyContinue
            }
        }

        $sw.Stop()
        [pscustomobject]@{
            ok      = $true
            ms      = [int]$sw.ElapsedMilliseconds
            copied  = $copied
            summary = ($output | Where-Object { $_ } | Select-Object -Last 1)
        }
    }
}

if ($doMaster) {
    $filebaseDst = if ($deployConfig -and $deployConfig.fileDatabase -and $deployConfig.fileDatabase.deployPath) {
        [string]$deployConfig.fileDatabase.deployPath
    } else { '' }
    $apiBase = if ($apiConfig -and $apiConfig.api_base) { [string]$apiConfig.api_base } else { '' }
    $apiKey = if ($apiConfig -and $apiConfig.api_key) { [string]$apiConfig.api_key } else { '' }
    $runSeed = -not $SkipSeed

    $jobs['master'] = Start-ThreadJob -Name 'master-sync' -ArgumentList $workspace, $filebaseDst, $apiBase, $apiKey, $runSeed -ScriptBlock {
        param($ws, $dstRoot, $baseUrl, $key, $shouldSeed)
        $ErrorActionPreference = 'Stop'
        $sw = [System.Diagnostics.Stopwatch]::StartNew()
        $srcRoot = Join-Path $ws '40_filebase'
        $categories = @(
            '30.features.skill',
            '40.features.mob',
            '41.features.mob.spawner',
            '65.features.dungeon',
            '70.shared.buff',
            '90.shared.progression_preset'
        )
        $copied = 0
        $deleted = 0
        $skipped = 0
        $synced = $false

        if (-not [string]::IsNullOrWhiteSpace($dstRoot) -and (Test-Path -LiteralPath $dstRoot -PathType Container)) {
            $synced = $true
            foreach ($cat in $categories) {
                $srcDir = Join-Path $srcRoot $cat
                $dstDir = Join-Path $dstRoot $cat
                if (-not (Test-Path -LiteralPath $srcDir -PathType Container)) { continue }
                New-Item -ItemType Directory -Path $dstDir -Force | Out-Null

                $srcFiles = @{}
                foreach ($f in Get-ChildItem -LiteralPath $srcDir -Recurse -File) {
                    $rel = [System.IO.Path]::GetRelativePath($srcDir, $f.FullName)
                    $srcFiles[$rel] = $f
                    $dstFile = Join-Path $dstDir $rel
                    $needCopy = $true
                    if (Test-Path -LiteralPath $dstFile -PathType Leaf) {
                        $existing = Get-Item -LiteralPath $dstFile
                        if ($existing.Length -eq $f.Length -and $existing.LastWriteTimeUtc -eq $f.LastWriteTimeUtc) {
                            $needCopy = $false
                            $skipped++
                        }
                    }
                    if ($needCopy) {
                        $parent = Split-Path -Parent $dstFile
                        if (-not (Test-Path -LiteralPath $parent -PathType Container)) {
                            New-Item -ItemType Directory -Path $parent -Force | Out-Null
                        }
                        Copy-Item -LiteralPath $f.FullName -Destination $dstFile -Force
                        $copied++
                    }
                }
                foreach ($existing in Get-ChildItem -LiteralPath $dstDir -Recurse -File -Filter '*.yml') {
                    $rel = [System.IO.Path]::GetRelativePath($dstDir, $existing.FullName)
                    if (-not $srcFiles.ContainsKey($rel)) {
                        Remove-Item -LiteralPath $existing.FullName -Force
                        $deleted++
                    }
                }
            }
        }

        $seedStatus = 'SKIPPED'
        $seedUpserted = 0
        if ($shouldSeed -and -not [string]::IsNullOrWhiteSpace($baseUrl) -and -not [string]::IsNullOrWhiteSpace($key)) {
            $seedUrl = ($baseUrl.TrimEnd('/')) + '/master-data/seed?mode=diff&sources=skill,mob,mob_spawner,dungeon,buff'
            $headers = @{ 'X-Api-Key' = $key }
            $resp = Invoke-RestMethod -Method Post -Uri $seedUrl -Headers $headers -TimeoutSec 20
            $seedStatus = [string]$resp.status
            if ($resp.PSObject.Properties['upsertedCount']) {
                $seedUpserted = [int]$resp.upsertedCount
            }
            if ($seedStatus -ne 'SUCCEEDED') {
                throw "Dev API マスターシードが失敗しました: status=$seedStatus error=$($resp.errorMessage)"
            }
        }

        $sw.Stop()
        [pscustomobject]@{
            ok           = $true
            ms           = [int]$sw.ElapsedMilliseconds
            synced       = $synced
            copied       = $copied
            deleted      = $deleted
            skipped      = $skipped
            seedStatus   = $seedStatus
            seedUpserted = $seedUpserted
        }
    }
}

if ($doPack) {
    $publishDir = if ($deployConfig -and $deployConfig.api -and $deployConfig.api.resourcePackSharedDeployPath) {
        [string]$deployConfig.api.resourcePackSharedDeployPath
    } else { '' }
    $baseManifest = if ($deployConfig -and $deployConfig.api -and $deployConfig.api.resourcePackManifestFileName) {
        [string]$deployConfig.api.resourcePackManifestFileName
    } else { 'manifest-dev.json' }
    $publicBase = if ($packConfig -and $packConfig.public_base) {
        ([string]$packConfig.public_base).TrimEnd('/') + '/resource-packs/java'
    } else { '' }
    $manifestOut = Join-Path $server 'resourcepack\pack-manifest.json'

    $jobs['pack'] = Start-ThreadJob -Name 'pack-overlay' -ArgumentList $workspace, $nodeExe, $publishDir, $baseManifest, $publicBase, $manifestOut -ScriptBlock {
        param($ws, $node, $pubDir, $baseMf, $pubBase, $mfOut)
        $ErrorActionPreference = 'Stop'
        $sw = [System.Diagnostics.Stopwatch]::StartNew()
        $overlayScript = Join-Path $ws '50_resourcepack\scripts\watch-overlay.mjs'
        if (-not (Test-Path -LiteralPath $overlayScript -PathType Leaf)) {
            throw "watch-overlay.mjs が見つかりません: $overlayScript"
        }
        if ([string]::IsNullOrWhiteSpace($pubBase)) {
            throw "config/resource-pack.json に public_base が設定されていないため、ワンショット配信 URL を解決できません。"
        }
        if ([string]::IsNullOrWhiteSpace($pubDir) -or -not (Test-Path -LiteralPath $pubDir -PathType Container)) {
            throw "リソースパック公開共有先（api.resourcePackSharedDeployPath）が未設定または到達不可です: $pubDir"
        }
        $cliArgs = @($overlayScript, '--once', '--diff-only', '--manifest', $mfOut, '--base-manifest', $baseMf, '--public-base', $pubBase, '--publish-dir', $pubDir)
        $output = & $node @cliArgs 2>&1
        if ($LASTEXITCODE -ne 0) {
            throw "差分オーバーレイパックの生成に失敗しました: $($output -join "`n")"
        }
        $sw.Stop()
        [pscustomobject]@{
            ok      = $true
            ms      = [int]$sw.ElapsedMilliseconds
            summary = ($output | Where-Object { $_ } | Select-Object -Last 1)
        }
    }
}

$results = [ordered]@{}
$errors = @()

if ($jobs.Count -gt 0) {
    $null = Wait-Job -Job @($jobs.Values)
    foreach ($key in $jobs.Keys) {
        $job = $jobs[$key]
        try {
            $results[$key] = Receive-Job -Job $job -ErrorAction Stop
        } catch {
            $msg = $_.Exception.Message
            $results[$key] = [pscustomobject]@{ ok = $false; error = $msg }
            $errors += "${key}: ${msg}"
        } finally {
            Remove-Job -Job $job -Force -ErrorAction SilentlyContinue
        }
    }
}

$totalWatch.Stop()
$report = [ordered]@{
    ok      = ($errors.Count -eq 0)
    scope   = $Scope
    totalMs = [int]$totalWatch.ElapsedMilliseconds
    steps   = $results
    errors  = $errors
}

if ($Json) {
    $report | ConvertTo-Json -Depth 6 -Compress
} else {
    Write-Host ("[dev-content-reload] scope={0} total={1}ms ok={2}" -f $Scope, $report.totalMs, $report.ok)
    foreach ($key in $results.Keys) {
        $step = $results[$key]
        if ($step.ok) {
            Write-Host ("  - {0}: OK ({1}ms)" -f $key, $step.ms)
        } else {
            Write-Error ("  - {0}: FAILED ({1})" -f $key, $step.error)
        }
    }
}

if ($errors.Count -gt 0) {
    exit 1
}
