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
$repo = (Get-Item -LiteralPath $PSScriptRoot).Parent.Parent.Parent.FullName
$project = Join-Path $repo '05_minestom'
$target = 'C:\server\AstralRecord-Dev\10_Dev'
if (!$BuildOnly -and $env:COMPUTERNAME -ine 'DEV-01') { throw 'Dev の配布・復旧は DEV-01 で実行してください。' }

$mutex = [Threading.Mutex]::new($false, 'Global\AstralRecord.Minestom.Dev.Deployment')
$owned = $false
try {
    try { $owned = $mutex.WaitOne(0) } catch [Threading.AbandonedMutexException] { $owned = $true }
    if (!$owned) { throw '別の Dev ビルド・配布が実行中です。' }
    if ($RecoverOnly) { Restore-MinestomDeployment -Target $target; return }
    if (!$BuildOnly) { Restore-MinestomDeployment -Target $target }
    Build-MinestomProject -Project $project -ToolsRoot (Join-Path $target 'tools') -Offline:$Offline
    if (!$BuildOnly -and !$SkipCompanionSync) {
        Assert-MinestomDevUnoccupied
        $null = Sync-DevCompanionArtifacts -Repo $repo -Target $target
    }
    if (!$BuildOnly) {
        $exported = Build-MinestomSkillTreeDefinition -Project $project -Repo $repo -ToolsRoot (Join-Path $target 'tools')
        $skillTreePlan = Get-MinestomSkillTreePlan -Target $target -Exported $exported
        if ($skillTreePlan.Action -eq 'Skip') { throw 'Dev の skilltree-runtime.json を初期設定してから配布してください。' }
        Write-Host $skillTreePlan.Reason
        Publish-MinestomDeployment -Project $project -Target $target -StartIfStopped:$StartIfStopped -SkillTreePlan $skillTreePlan
        . (Join-Path $PSScriptRoot '../_shared/ReleaseArtifacts.ps1')
        Save-MinestomRelease $project $target
    }
} finally {
    if ($owned) { $mutex.ReleaseMutex() }
    $mutex.Dispose()
}
