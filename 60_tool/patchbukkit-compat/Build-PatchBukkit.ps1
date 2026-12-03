#requires -Version 7.0
[CmdletBinding()]
param(
    [Parameter(Mandatory)][string]$BuildDirectory,
    [string]$PatchDirectory = (Join-Path $PSScriptRoot 'patches'),
    [string]$UpstreamCheckout,
    [string]$JavaHome = $env:JAVA_HOME,
    [switch]$PrepareOnly
)

$ErrorActionPreference = 'Stop'
& (Join-Path $PSScriptRoot 'Invoke-CompatBuild.ps1') -Mode Dll @PSBoundParameters
