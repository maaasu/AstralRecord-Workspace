#requires -Version 7.2
[CmdletBinding(DefaultParameterSetName='Update')]
param(
    [Parameter(ParameterSetName='Build',Mandatory)][switch]$BuildOnly,
    [Parameter(ParameterSetName='Build')][Parameter(ParameterSetName='Update')][switch]$Offline,
    [Parameter(ParameterSetName='Recover',Mandatory)][switch]$RecoverOnly
)
$ErrorActionPreference = 'Stop'
$arguments = @{} + $PSBoundParameters
if ($PSCmdlet.ParameterSetName -eq 'Update') { $arguments.StartIfStopped = $true }
& (Join-Path $PSScriptRoot '../19-minestom-dev2-deploy/Deploy-MinestomDev2.ps1') @arguments
