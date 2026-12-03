#requires -Version 7.0
[CmdletBinding()]
param(
    [Parameter(Mandatory)][string]$BuildDirectory,
    [string]$PatchDirectory = (Join-Path $PSScriptRoot 'patches'),
    [string]$UpstreamCheckout,
    [string]$HostCheckout,
    [string]$HostPatchDirectory = (Join-Path $PSScriptRoot 'builtin/pumpkin'),
    [string]$BridgeWorkspacePatchDirectory = (Join-Path $PSScriptRoot 'builtin/patchbukkit'),
    [string]$JavaHome = $env:JAVA_HOME,
    [switch]$PrepareOnly
)

$ErrorActionPreference = 'Stop'
& (Join-Path $PSScriptRoot 'Invoke-CompatBuild.ps1') -Mode Builtin @PSBoundParameters
