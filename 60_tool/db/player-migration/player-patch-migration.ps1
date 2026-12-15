#requires -Version 7.0
[CmdletBinding()]
param(
    [ValidateSet('Preview','Commit')][string]$Phase='Preview',
    [string]$ConfigPath,
    [string]$RunDirectory,
    [switch]$AdmissionClosed
)
$ErrorActionPreference='Stop'
Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot '../../deploy/maintenance/Distribution.ps1')
. (Join-Path $PSScriptRoot '../../deploy/maintenance/SkillTreeMigration.ps1')
$runLock=$null
$maintenanceDiagnosticFile=$null
$gateContext=$null
try {
    if (!$AdmissionClosed) { throw 'Keep players offline and admission closed, then specify -AdmissionClosed. The target servers must remain running and ready.' }
    if (!$RunDirectory) { throw '-RunDirectory is required. Reuse the same directory for Preview, Commit, and retries.' }
    if (!$ConfigPath) {
        $ConfigPath=Join-Path $PSScriptRoot 'player-patch-migration.local.json'
        $legacyConfig=Join-Path $PSScriptRoot '../player-patch-migration/player-patch-migration.local.json'
        if (!(Test-Path -LiteralPath $ConfigPath -PathType Leaf) -and (Test-Path -LiteralPath $legacyConfig -PathType Leaf)) {
            $ConfigPath=$legacyConfig
        }
    }
    if (!(Test-Path -LiteralPath $ConfigPath -PathType Leaf)) { throw 'Create player-patch-migration.local.json from the example, or pass an existing deploy/maintenance or deploy/_shared config with -ConfigPath.' }
    $ConfigPath=(Resolve-Path -LiteralPath $ConfigPath).Path
    $config=Get-Content -Raw -Encoding UTF8 -LiteralPath $ConfigPath | ConvertFrom-Json -AsHashtable
    if ($config.ContainsKey('devWorkflow')) { $migration=$config.devWorkflow.migration }
    else {
        if (!$config.ContainsKey('schemaVersion') -or $config.schemaVersion -notin @(1, 2)) { throw 'Unsupported schemaVersion.' }
        $migration=$config.migration
    }
    $normalized=ConvertTo-SkillTreeMigrationConfig $migration
    if (!$normalized.Enabled) { throw 'Migration is disabled in this configuration.' }
    $RunDirectory=Get-MaintenanceAbsolutePath $RunDirectory
    $protectedRoots=@()
    if ($config.ContainsKey('servers')) {
        $protectedRoots+=@($config.servers | Where-Object enabled | ForEach-Object { Get-MaintenanceAbsolutePath $_.rootPath })
    }
    if ($config.ContainsKey('environments') -and $config['environments'] -is [Collections.IDictionary]) {
        foreach ($slot in @('dev','prod')) {
            if ($config.environments.ContainsKey($slot) -and $config.environments[$slot] -is [Collections.IDictionary] -and $config.environments[$slot]['rootPath']) {
                $protectedRoots+=Get-MaintenanceAbsolutePath ([string]$config.environments[$slot]['rootPath'])
            }
        }
    }
    foreach ($name in @('plugin','api','web','fileDatabase')) {
        if ($config.ContainsKey($name) -and $config[$name].enabled) {
            $protectedRoots+=Get-MaintenanceAbsolutePath $config[$name].deployPath
        }
    }
    if ($config.ContainsKey('fileDatabase')) { $protectedRoots+=Get-MaintenanceAbsolutePath $config.fileDatabase.sourcePath }
    foreach ($root in $protectedRoots) {
        if (Test-MaintenanceOverlap $RunDirectory $root) { throw 'Run directory overlaps server, source, or deployment data.' }
    }
    Import-Module (Join-Path $PSScriptRoot '../../dev/control-gate/Control.Gate.psm1') -Force
    $gateRunPath=Join-Path $RunDirectory ("control-gate-$Phase.json")
    $gateReleasedPath=Join-Path $RunDirectory ("control-gate-$Phase-released.json")
    $gateWorkflowId=''
    $gateReservationId=''
    $completedPhase=$false
    $phaseResultPath=Join-Path $RunDirectory 'skilltree-migration-result.json'
    if ((Get-ControlGateMode $config) -eq 'Managed' -and (Test-Path -LiteralPath $gateRunPath -PathType Leaf) -and
        !(Test-Path -LiteralPath $gateReleasedPath -PathType Leaf)) {
        $savedGate=Get-Content -Raw -Encoding UTF8 -LiteralPath $gateRunPath | ConvertFrom-Json
        $gateWorkflowId=[string]$savedGate.workflowId
        $gateReservationId=[string]$savedGate.reservationId
        if (Test-Path -LiteralPath $phaseResultPath -PathType Leaf) {
            $savedResult=Get-Content -Raw -Encoding UTF8 -LiteralPath $phaseResultPath | ConvertFrom-Json
            $completedPhase=$savedResult.RunDirectory -ceq $RunDirectory -and
                (($Phase -eq 'Preview' -and $savedResult.Status -ceq 'PREVIEW_COMPLETE') -or
                 ($Phase -eq 'Commit' -and $savedResult.Status -ceq 'APPLIED'))
        }
    }
    $gateContext=Enter-ControlGate -Configuration $config -Operation '17' -RuntimeServerIds @($normalized.ServerIds) `
        -AffectedPaths @() -RequiredState 'Running' -RunReference $RunDirectory -WorkflowId $gateWorkflowId `
        -ReservationId $gateReservationId -CompletedRun:$completedPhase `
        -InitialStep $(if ($gateWorkflowId) { 'Resume' } else { $Phase })
    New-Item -ItemType Directory -Path $RunDirectory -Force | Out-Null
    $runLock=[IO.File]::Open((Join-Path $RunDirectory 'run.lock'),'OpenOrCreate','ReadWrite','None')
    if ($gateContext.Mode -eq 'Managed') {
        $lease=Get-Content -Raw -Encoding UTF8 -LiteralPath $gateContext.LeaseFile | ConvertFrom-Json
        if (!(Test-Path -LiteralPath $gateRunPath) -or (Test-Path -LiteralPath $gateReleasedPath)) {
            @{schemaVersion=1;workflowId=$lease.workflowId;reservationId=$lease.reservationId} | ConvertTo-Json | Set-Content -Encoding UTF8 -LiteralPath $gateRunPath
            if (Test-Path -LiteralPath $gateReleasedPath) { Remove-Item -LiteralPath $gateReleasedPath -Force }
        } elseif ($savedGate.reservationId -cne $lease.reservationId) { throw 'The migration run belongs to another Control reservation.' }
    }
    $maintenanceDiagnosticFile=New-MaintenanceDiagnosticLog $RunDirectory 'PlayerPatchMigration'
    Write-MaintenanceDiagnostic 'player-migration.begin' @{phase=$Phase}
    $digest=(Get-FileHash -LiteralPath $ConfigPath -Algorithm SHA256).Hash
    $digestPath=Join-Path $RunDirectory 'config-digest.json'
    if ($completedPhase -and !(Test-Path -LiteralPath $digestPath -PathType Leaf)) {
        throw 'Completed migration phase has no configuration evidence; retain the Control reservation.'
    }
    if (Test-Path -LiteralPath $digestPath) {
        $saved=Get-Content -Raw -Encoding UTF8 -LiteralPath $digestPath | ConvertFrom-Json
        if ($saved.sha256 -cne $digest) { throw 'Configuration changed within this run. Restore the original configuration before retrying.' }
    } else { Write-MaintenanceJson @{sha256=$digest} $digestPath }
    $deploymentPath=Join-Path $RunDirectory 'deployment.json'
    if (Test-Path -LiteralPath $deploymentPath) {
        $deployment=Get-Content -Raw -Encoding UTF8 -LiteralPath $deploymentPath | ConvertFrom-Json
        if ($deployment.status -cne 'Deployed') { throw 'Distribution is incomplete or restored; migration is blocked.' }
    }
    if ($completedPhase) {
        $confirmed=Get-Content -Raw -Encoding UTF8 -LiteralPath $phaseResultPath | ConvertFrom-Json
        if ($confirmed.RunDirectory -cne $RunDirectory -or
            !(($Phase -eq 'Preview' -and $confirmed.Status -ceq 'PREVIEW_COMPLETE') -or
              ($Phase -eq 'Commit' -and $confirmed.Status -ceq 'APPLIED'))) {
            throw 'Completed migration phase changed during Control release recovery.'
        }
        Complete-ControlGate $gateContext $RunDirectory
        @{releasedAtUtc=[DateTimeOffset]::UtcNow.ToString('O')} | ConvertTo-Json | Set-Content -Encoding UTF8 -LiteralPath $gateReleasedPath
        $confirmed
        Write-Host "Control release confirmed for completed $Phase phase: $RunDirectory"
        exit 0
    }
    if ($Phase -eq 'Commit') {
        Assert-ControlGateStep $gateContext 'Commit'
        $markerPath=Join-Path $RunDirectory 'migration-commit-started.json'
        if (!(Test-Path -LiteralPath $markerPath)) { Write-MaintenanceJson @{startedAtUtc=[DateTime]::UtcNow.ToString('o')} $markerPath }
        Write-Host 'プレイヤーの一括更新を実行します。完了までログアウトと入場制限を維持してください。'
    } else {
        Assert-ControlGateStep $gateContext 'Preview'
        Write-Host 'プレイヤー一括更新の事前確認を行います。プレイヤーデータは書き換えません。'
    }
    $result=Invoke-SkillTreeMigration -Config $migration -RunDirectory $RunDirectory -Commit:($Phase -eq 'Commit')
    $result
    Write-Host "Run records: $RunDirectory"
    Write-MaintenanceDiagnostic 'player-migration.completed' @{phase=$Phase;status=$result.Status}
    if (($Phase -eq 'Preview' -and $result.Status -ceq 'PREVIEW_COMPLETE') -or ($Phase -eq 'Commit' -and $result.Status -ceq 'APPLIED')) {
        Complete-ControlGate $gateContext $RunDirectory
        if ($gateContext.Mode -eq 'Managed') { @{releasedAtUtc=[DateTimeOffset]::UtcNow.ToString('O')} | ConvertTo-Json | Set-Content -Encoding UTF8 -LiteralPath $gateReleasedPath }
    } else { throw 'Control gate retained: migration did not reach the expected phase result.' }
} catch {
    Write-MaintenanceDiagnostic 'player-migration.failed' -Failure $_
    Write-Error $_.Exception.Message -ErrorAction Continue
    exit 1
} finally {
    if ($runLock) { $runLock.Dispose() }
}
