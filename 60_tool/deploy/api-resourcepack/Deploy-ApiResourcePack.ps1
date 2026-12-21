#requires -Version 7.0
[CmdletBinding()]
param(
    [string]$ConfigPath,
    [ValidateSet('prod', 'dev')]
    [string]$Environment = 'prod',
    [string]$ReleaseId,
    [switch]$Plan,
    [switch]$ResourcePackOnly
)

$ErrorActionPreference = 'Stop'
$shared = Join-Path $PSScriptRoot '../_shared'
if (!$ConfigPath) {
    if ($Environment -eq 'dev') {
        $devLocal = Join-Path $shared 'deploy-dev.local.json'
        if (!(Test-Path -LiteralPath $devLocal -PathType Leaf)) {
            throw "Dev API 配布設定が見つかりません: $devLocal"
        }
        $ConfigPath = $devLocal
    } else {
        $local = Join-Path $shared 'deploy-debug.local.json'
        $legacy = Join-Path $PSScriptRoot '../_shared/deploy-debug.local.json'
        $ConfigPath = if (Test-Path -LiteralPath $local -PathType Leaf) { $local }
            elseif (Test-Path -LiteralPath $legacy -PathType Leaf) { $legacy }
            else { Join-Path $shared 'deploy-debug.config.json' }
    }
}

& (Join-Path $shared 'deploy-debug.ps1') -ConfigPath $ConfigPath -ApiResourcePackOnly -ApiEnvironment $Environment -ReleaseId $ReleaseId -ApiResourcePackPlan:$Plan -ResourcePackOnly:$ResourcePackOnly -AllowOptionalMigrations:($Environment -eq 'dev' -or $ResourcePackOnly)
