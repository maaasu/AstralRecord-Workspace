#requires -Version 7.2
[CmdletBinding()]
param(
    [string]$TargetPath = '\\MC-01\mc-01\10_Prod',
    [string]$ToolsRoot = 'C:\server\AstralRecord-Dev\10_Dev\tools',
    [string]$ProdHost = 'MC-01',
    [int]$ProdPort = 25575,
    [string]$MinestomReleaseId,
    [switch]$BuildOnly,
    [switch]$Offline,
    [switch]$Force
)

$ErrorActionPreference = 'Stop'
Import-Module (Join-Path $PSScriptRoot 'MinestomDeployment.psm1') -Force

$repo = (Get-Item -LiteralPath $PSScriptRoot).Parent.Parent.Parent.FullName
$project = Join-Path $repo '05_minestom'

if ($BuildOnly) {
    Build-MinestomProject -Project $project -ToolsRoot $ToolsRoot -Offline:$Offline
    Write-Host '[prod] BuildOnly 指定のため配置をスキップしました。'
    return
}

# 本番直接配布も、同じ確認済み成果物・停止確認・バックアップを使用する。
. (Join-Path $PSScriptRoot '../maintenance/Distribution.ps1')
. (Join-Path $PSScriptRoot '../maintenance/SkillTreeMigration.ps1')
. (Join-Path $PSScriptRoot '../maintenance/WorldPlacementSync.ps1')
. (Join-Path $PSScriptRoot '../maintenance/DeploymentSelection.ps1')
. (Join-Path $PSScriptRoot '../_shared/ReleaseArtifacts.ps1')
$null = Resolve-ConfirmedRelease Minestom $MinestomReleaseId
$configPath = Join-Path $PSScriptRoot '../maintenance/maintenance.local.json'
$read = Read-MaintenanceConfiguration $configPath
if ($Force -or [IO.Path]::GetFullPath($TargetPath) -ine $read.config.environments.prod.rootPath) {
    throw '停止確認の省略やメンテナンス配布先以外への直接配布はできません。'
}
$ids = @(Get-MaintenanceDistributionOptions $read.config | Where-Object { $_.kind -in @('Runtime','Scripts') } | ForEach-Object { $_.id })
if (!$ids.Count) { throw 'メンテナンス配布設定に有効な Runtime / Scripts がありません。' }
& (Join-Path $PSScriptRoot '../maintenance/maintenance.ps1') -WorkflowMode DeployOnly -ConfigPath $configPath -DistributionSelection ($ids -join ',') -DistributionConfigurationDigest $read.digest -MinestomReleaseId $MinestomReleaseId
if ($LASTEXITCODE) { throw '確認済み版の配布が完了しませんでした。' }
