#requires -Version 7.0
[CmdletBinding()]
param(
    [string]$ConfigPath,
    [switch]$BuildOnly,
    [switch]$Plan
)

$ErrorActionPreference = 'Stop'
$shared = Join-Path $PSScriptRoot '../_shared'
if (!$ConfigPath) {
    $local = Join-Path $shared 'deploy-debug.local.json'
    $legacy = Join-Path $PSScriptRoot '../_shared/deploy-debug.local.json'
    $ConfigPath = if (Test-Path -LiteralPath $local -PathType Leaf) { $local }
        elseif (Test-Path -LiteralPath $legacy -PathType Leaf) { $legacy }
        else { Join-Path $shared 'deploy-debug.config.json' }
}

& (Join-Path $shared 'deploy-debug.ps1') -ConfigPath $ConfigPath -WebOnly -WebBuildOnly:$BuildOnly -WebPlan:$Plan
