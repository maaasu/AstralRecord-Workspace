#requires -Version 7.2
[CmdletBinding(DefaultParameterSetName='Deploy')]
param(
    [Parameter(ParameterSetName='Build')][switch]$BuildOnly,
    [Parameter(ParameterSetName='Build')][Parameter(ParameterSetName='Deploy')][switch]$Offline,
    [Parameter(ParameterSetName='Deploy')][switch]$StartIfStopped,
    [Parameter(ParameterSetName='Deploy')][switch]$SkipCompanionSync,
    [Parameter(Mandatory,ParameterSetName='Recover')][switch]$RecoverOnly
)
$ErrorActionPreference = 'Stop'
Import-Module (Join-Path $PSScriptRoot 'MinestomDeployment.psm1') -Force
$repo = (Get-Item -LiteralPath $PSScriptRoot).Parent.Parent.FullName
$project = Join-Path $repo '05_minestom'
$target = 'C:\server\AstralRecord-Dev\99_Dev'
if (!$BuildOnly -and $env:COMPUTERNAME -ine 'DEV-01') { throw 'Dev2 の配布・復旧は DEV-01 で実行してください。' }

$mutex = [Threading.Mutex]::new($false, 'Global\AstralRecord.Minestom.Dev2.Deployment')
$owned = $false
try {
    try { $owned = $mutex.WaitOne(0) } catch [Threading.AbandonedMutexException] { $owned = $true }
    if (!$owned) { throw '別の Dev2 ビルド・配布が実行中です。' }
    if ($RecoverOnly) { Restore-MinestomDeployment -Target $target; return }
    if (!$BuildOnly) { Restore-MinestomDeployment -Target $target }
    Build-MinestomProject -Project $project -ToolsRoot (Join-Path $target 'tools') -Offline:$Offline
    if (!$BuildOnly -and !$SkipCompanionSync) {
        Assert-MinestomDev2Unoccupied
        $null = Sync-Dev2CompanionArtifacts -Repo $repo -Target $target
    }
    if (!$BuildOnly) { Publish-MinestomDeployment -Project $project -Target $target -StartIfStopped:$StartIfStopped }
} finally {
    if ($owned) { $mutex.ReleaseMutex() }
    $mutex.Dispose()
}
