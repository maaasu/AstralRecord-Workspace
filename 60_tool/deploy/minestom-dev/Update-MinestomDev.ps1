#requires -Version 7.2
[CmdletBinding(DefaultParameterSetName='Update')]
param(
    [Parameter(ParameterSetName='Build',Mandatory)][switch]$BuildOnly,
    [Parameter(ParameterSetName='Build')][Parameter(ParameterSetName='Update')][switch]$Offline,
    [Parameter(ParameterSetName='Update')][switch]$KeepStopped,
    [Parameter(ParameterSetName='Update')][switch]$SkipCompanionSync,
    [Parameter(ParameterSetName='Recover',Mandatory)][switch]$RecoverOnly
)
$ErrorActionPreference = 'Stop'
$arguments = @{} + $PSBoundParameters
$arguments.Remove('KeepStopped')
if ($PSCmdlet.ParameterSetName -eq 'Update' -and !$KeepStopped) { $arguments.StartIfStopped = $true }
& (Join-Path $PSScriptRoot 'Deploy-MinestomDev.ps1') @arguments
