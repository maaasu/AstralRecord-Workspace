#requires -Version 7.0
[CmdletBinding()]
param(
    [ValidateSet('Workflow','Plan','Deploy','Restore')]
    [string]$Phase = 'Workflow',
    [string]$ConfigPath,
    [string]$MinestomReleaseId,
    [string]$FilebaseReleaseId,
    [string]$WorldReleaseId,
    [string]$RunDirectory,
    [ValidateSet('Auto','Restart','Restore')][string]$Recovery = 'Auto',
    [switch]$RecoveryChecked,
    [switch]$ServersStopped,
    [switch]$AdmissionClosed,
    [switch]$ListDistributionOptions,
    [string]$DistributionSelection,
    [ValidatePattern('^[a-fA-F0-9]{64}$')][string]$DistributionConfigurationDigest,
    [ValidatePattern('^[a-f0-9]{64}$')][string]$ExpectedSelectionFingerprint,
    [ValidateSet('Config','Enable','Disable')][string]$SeedMasterData = 'Config',
    [ValidateSet('Full','DeployOnly')][string]$WorkflowMode = 'Full'
)
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'Distribution.ps1')
. (Join-Path $PSScriptRoot '../_shared/ReleaseArtifacts.ps1')
. (Join-Path $PSScriptRoot 'SkillTreeMigration.ps1')
. (Join-Path $PSScriptRoot 'WorldPlacementSync.ps1')
. (Join-Path $PSScriptRoot 'DeploymentSelection.ps1')
. (Join-Path $PSScriptRoot 'WorkflowRunRoot.ps1')

$locks = [Collections.Generic.List[IDisposable]]::new()
$maintenanceDiagnosticFile = $null
$gateContext = $null
try {
    if (($Recovery -ne 'Auto' -or $RecoveryChecked) -and $Phase -ne 'Workflow') {
        throw '-Recoveryは通常Workflow専用です。詳細操作は-Phase Restoreを使用してください。'
    }
    $hasDetail = $PSBoundParameters.ContainsKey('DistributionSelection')
    if ($ListDistributionOptions -and ($Phase -ne 'Plan' -or $hasDetail)) {
        throw '-ListDistributionOptions requires -Phase Plan without selection arguments.'
    }
    if (($hasDetail -or $DistributionConfigurationDigest -or $ExpectedSelectionFingerprint -or
        $PSBoundParameters.ContainsKey('SeedMasterData') -or $PSBoundParameters.ContainsKey('WorkflowMode')) -and $Phase -eq 'Restore') {
        throw 'Distribution selection and workflow options are supported only for Workflow, Plan and Deploy.'
    }
    if (($DistributionConfigurationDigest -and !$hasDetail -and !$ExpectedSelectionFingerprint) -or
        ($ExpectedSelectionFingerprint -and ($Phase -ne 'Deploy' -or !$DistributionConfigurationDigest -or $hasDetail))) {
        throw 'Invalid detailed distribution selection arguments.'
    }
    if ($hasDetail -and $Phase -ne 'Plan' -and !$DistributionConfigurationDigest) {
        throw '詳細IDで実行するには、候補一覧のSHA-256を -DistributionConfigurationDigest に指定してください。'
    }

    if (!$ConfigPath) {
        $ConfigPath = Join-Path $PSScriptRoot 'maintenance.local.json'
    }
    if (!(Test-Path -LiteralPath $ConfigPath -PathType Leaf)) {
        throw 'Create maintenance.local.json from maintenance.example.json and configure Dev/Prod paths first.'
    }
    $ConfigPath = (Resolve-Path -LiteralPath $ConfigPath).Path
    $read = Read-MaintenanceConfiguration $ConfigPath
    $config = $read.config
    $configDigest = $read.digest
    $config.Remove('releaseRuntime')
    $config.Remove('releaseFilebase')
    $config.Remove('releaseWorld')
    Assert-MaintenanceV2Configuration $config

    if ($ListDistributionOptions) {
        foreach ($option in @(Get-MaintenanceDistributionOptions $config)) {
            Write-Host "$($option.id)  [$($option.kind)]  $($option.label)  ($($option.source) → $($option.destination))"
        }
        Write-Host "配布設定の SHA-256: $configDigest"
        exit 0
    }
    if ($DistributionConfigurationDigest -and $DistributionConfigurationDigest -ine $configDigest) {
        throw '配布設定が変更されました。候補を取得し直してください。'
    }

    $distributionIds = $null
    if ($hasDetail) {
        if ([string]::IsNullOrWhiteSpace($DistributionSelection)) { throw '配布対象を1件以上選択してください。' }
        $distributionIds = @(ConvertTo-MaintenanceDistributionIds @($DistributionSelection.Split(',').Trim()))
        $null = Get-MaintenanceSelectedConfig $config -DistributionIds $distributionIds
    }

    if (!$config.ContainsKey('migration') -or $null -eq $config['migration'] -or $config['migration']['enabled'] -isnot [bool]) {
        throw 'migration.enabled must be boolean.'
    }
    $normalizedMigration = $null
    if ($config['migration']['enabled']) {
        $normalizedMigration = ConvertTo-SkillTreeRuntimeConfig $config['migration']
    }

    $effectiveWorkflow = $null
    if ($Phase -eq 'Workflow') {
        $effectiveWorkflow = Get-MaintenanceEffectiveWorkflowConfig $config -SeedMasterData $SeedMasterData
        $configuredRunRoot = $effectiveWorkflow['runRoot']
        $effectiveWorkflow['runRoot'] = Resolve-MaintenanceWorkflowRunRoot `
            -ToolRoot (Split-Path -Parent (Split-Path -Parent $PSScriptRoot)) `
            -ConfigPath $ConfigPath `
            -ConfiguredRunRoot $configuredRunRoot
    }

    $seedExplicit = $PSBoundParameters.ContainsKey('SeedMasterData')
    $workflowModeExplicit = $PSBoundParameters.ContainsKey('WorkflowMode')
    $gateScope = $null
    $selectedConfigForGate = $null
    $effectiveWorkflowMode = $WorkflowMode
    $effectiveSeedMode = if ($WorkflowMode -ceq 'DeployOnly') { 'Config' } else { $SeedMasterData }
    if ($Phase -ne 'Plan') {
        Import-Module (Join-Path $PSScriptRoot '../../dev/control-gate/Control.Gate.psm1') -Force
        $gateMode = Get-ControlGateMode $config
        $resume = $null
        if ($Phase -eq 'Workflow' -and $gateMode -eq 'Managed') {
            $gateRunRoot = $effectiveWorkflow['runRoot']
            $resume = Get-ControlGateResumeIdentity $gateRunRoot
        }
        $promptForScope = $Phase -eq 'Workflow' -and !$hasDetail -and ![Console]::IsInputRedirected
        $pendingRun = if ($Phase -eq 'Workflow' -and !$resume) { Get-PendingUpdateRun $effectiveWorkflow['runRoot'] }
        $skipPendingPrecheck = ($gateMode -eq 'Legacy' -and $null -ne $pendingRun)

        $existingRunDirectory = if ($resume) { $resume.RunReference } elseif ($pendingRun) { $pendingRun.Directory } else { '' }
        $savedPendingSelection = $null
        if ($existingRunDirectory) {
            try { $savedPendingSelection = Get-MaintenanceDeploymentSelectionRecord $existingRunDirectory -ConfigurationDigest $configDigest }
            catch { $savedPendingSelection = $null }
            if ($savedPendingSelection) {
                if (!$workflowModeExplicit) { $effectiveWorkflowMode = $savedPendingSelection.workflowMode }
                if (!$seedExplicit) { $effectiveSeedMode = $savedPendingSelection.seedMasterData }
                if ($effectiveWorkflowMode -ceq 'DeployOnly') { $effectiveSeedMode = 'Config' }
            }
        }

        if ($hasDetail -and $resume) {
            $savedSelection = Get-MaintenanceDeploymentSelectionRecord $resume.RunReference -ConfigurationDigest $configDigest
            Assert-MaintenanceSelectionMatches $distributionIds $effectiveSeedMode $effectiveWorkflowMode $savedSelection
        }
        if ($Phase -eq 'Workflow' -and !$resume -and !$pendingRun) {
            if ($promptForScope) { $distributionIds = @(Select-MaintenanceDistributionScope $config) }
        }

        if ($skipPendingPrecheck) {
            $gatePaths = @()
            $gateServerIds = @()
        } else {
            $gateSelectionRun = if ($resume) { $resume.RunReference } elseif ($Phase -in @('Deploy','Restore')) { $RunDirectory } else { '' }
            $gateDigest = if (($resume -and $resume.Completed) -or $Phase -eq 'Restore') { '' } else { $configDigest }
            $resolvedGateSelection = Get-MaintenanceRunSelectedConfig -Config $config -RunDirectory $gateSelectionRun -DistributionIds $distributionIds -ConfigurationDigest $gateDigest
            $selectedConfigForGate = $resolvedGateSelection.SelectedConfig
            if ($resolvedGateSelection.Saved) {
                if (!$workflowModeExplicit) { $effectiveWorkflowMode = $resolvedGateSelection.Saved.workflowMode }
                if (!$seedExplicit) { $effectiveSeedMode = $resolvedGateSelection.Saved.seedMasterData }
                if ($effectiveWorkflowMode -ceq 'DeployOnly') { $effectiveSeedMode = 'Config' }
            }
            if ($Phase -ne 'Restore' -and !($resume -and $resume.Completed)) {
                $seed = (Get-MaintenanceEffectiveWorkflowConfig $config -SeedMasterData $effectiveSeedMode).seedMasterData
                Set-MaintenanceReleaseSources -Config $selectedConfigForGate -MinestomReleaseId $MinestomReleaseId -FilebaseReleaseId $FilebaseReleaseId -WorldReleaseId $WorldReleaseId -IncludeFilebase:($effectiveWorkflowMode -eq 'Full' -and $seed)
                foreach ($sourceKey in @('releaseRuntime','releaseFilebase','releaseWorld')) {
                    if ($selectedConfigForGate[$sourceKey]) { $config[$sourceKey] = $selectedConfigForGate[$sourceKey] }
                }
                $null = Get-MaintenanceNonemptyPlan $selectedConfigForGate
            }
            $migrationIdsForGate = if ($config['migration']['enabled']) { @($normalizedMigration.ServerIds) } else { @() }
            $gateScope = Get-MaintenanceControlGateScope -Config $config -SelectedConfig $selectedConfigForGate `
                -MigrationServerIds $migrationIdsForGate -MigrationEnabled:([bool]$config['migration']['enabled']) `
                -GateMode $gateMode -WorkflowMode $effectiveWorkflowMode
            if ($Phase -eq 'Workflow' -and !$gateScope.DeploymentOnly -and !$config['migration']['enabled']) {
                throw 'Prod 起動待機・パッチ公開を行うには migration.enabled を true に設定してください（配布のみ行う場合は WorkflowMode に DeployOnly を選択してください）。'
            }
            $gatePaths = $gateScope.AffectedPaths
            $gateServerIds = $gateScope.RuntimeServerIds
        }

        $journalRoot = if ($Phase -eq 'Restore') { $RunDirectory } elseif ($resume -and $resume.Completed) { $resume.RunReference } else { '' }
        if ($journalRoot -and (Test-Path -LiteralPath (Join-Path $journalRoot 'deployment.json'))) {
            $restoreRecord = Read-ReleaseConfig (Join-Path $journalRoot 'deployment.json')
            $gatePaths = @($gatePaths) + @($restoreRecord.operations | Where-Object kind -eq 'Filebase' | ForEach-Object { $_.destination })
        }
        $resumeReference = if ($resume) { $resume.RunReference } elseif ($Phase -eq 'Workflow' -and $gateMode -eq 'Managed') { New-ControlGateRunReference $gateRunRoot } else { $RunDirectory }
        $resumeWorkflowId = if ($resume) { $resume.WorkflowId } else { '' }
        $gateContext = Enter-ControlGate -Configuration $config -Operation '16' -RuntimeServerIds $gateServerIds `
            -AffectedPaths $gatePaths -RequiredState 'Stopped' -RunReference $resumeReference -WorkflowId $resumeWorkflowId `
            -ReservationId $(if ($resume) { $resume.ReservationId } else { '' }) -CompletedRun:([bool]($resume -and $resume.Completed)) `
            -InitialStep $(if ($resume) { 'Resume' } elseif ($Phase -eq 'Restore') { 'Restore' } else { 'Deploy' })
        if ($resume -and $resume.Completed) {
            $confirmed = Get-ControlGateResumeIdentity $gateRunRoot
            if (!$confirmed -or !$confirmed.Completed -or $confirmed.WorkflowId -cne $resume.WorkflowId -or
                $confirmed.ReservationId -cne $resume.ReservationId -or $confirmed.RunReference -cne $resume.RunReference) {
                throw 'Completed Control run changed during release recovery.'
            }
            Complete-ControlGate $gateContext $resume.RunReference
            Write-Host "Control release confirmed for completed run: $($resume.RunReference)"
            exit 0
        }
    }

    if ($Phase -eq 'Workflow') {
        . (Join-Path $PSScriptRoot 'UpdateWorkflow.ps1')
        if ($RunDirectory) { throw 'Workflow manages its own run directory. Use explicit phases only for advanced recovery.' }
        $effectiveWorkflow = Get-MaintenanceEffectiveWorkflowConfig $config -SeedMasterData $effectiveSeedMode
        $effectiveWorkflow['runRoot'] = Resolve-MaintenanceWorkflowRunRoot `
            -ToolRoot (Split-Path -Parent (Split-Path -Parent $PSScriptRoot)) `
            -ConfigPath $ConfigPath `
            -ConfiguredRunRoot $effectiveWorkflow['runRoot']

        $roots = if ($skipPendingPrecheck) { @() } else { @($gateScope.ServerRoots) }
        $releaseSuffix = if ($MinestomReleaseId -or $FilebaseReleaseId) { "|$MinestomReleaseId|$FilebaseReleaseId" } else { '' }
        if ($WorldReleaseId) { $releaseSuffix += "|World=$WorldReleaseId" }
        $fingerprint = Get-SkillTreeMigrationSha256 ("$configDigest|ProdMaintenance|$($effectiveWorkflow.seedMasterData)|$effectiveWorkflowMode$releaseSuffix")
        $entryScript = $PSCommandPath
        $pwsh = (Get-Process -Id $PID).Path
        $selection = @{ choices = $null }

        $prepareRunAction = {
            param($RunDirectory)
            $selectionLock = [IO.File]::Open((Join-Path $RunDirectory 'run.lock'), 'OpenOrCreate', 'ReadWrite', 'None')
            try {
                $selection.choices = Resolve-MaintenanceDeploymentSelection -RunDirectory $RunDirectory `
                    -ConfigurationDigest $configDigest -Config $config -DistributionIds $distributionIds `
                    -SeedMasterData $effectiveSeedMode -WorkflowMode $effectiveWorkflowMode `
                    -PromptForScope:$promptForScope -ValidatePlan
                Get-MaintenanceSelectionFingerprint $selection.choices
            } finally { $selectionLock.Dispose() }
        }
        $deployAction = {
            param($RunDirectory)
            Assert-ControlGateStep $gateContext 'Deploy'
            Write-MaintenanceDiagnostic 'child.launch' @{phase='Deploy'}
            $details = @(
                '-DistributionConfigurationDigest', $configDigest,
                '-ExpectedSelectionFingerprint', (Get-MaintenanceSelectionFingerprint $selection.choices),
                '-SeedMasterData', $selection.choices.seedMasterData,
                '-WorkflowMode', $selection.choices.workflowMode
            )
            if ($MinestomReleaseId) { $details += @('-MinestomReleaseId',$MinestomReleaseId) }
            if ($WorldReleaseId) { $details += @('-WorldReleaseId',$WorldReleaseId) }
            if ($FilebaseReleaseId) { $details += @('-FilebaseReleaseId',$FilebaseReleaseId) }
            & $pwsh -NoProfile -File $entryScript -Phase Deploy -ConfigPath $ConfigPath -RunDirectory $RunDirectory -ServersStopped @details 2>&1 |
                Tee-Object -FilePath (Join-Path $RunDirectory 'distribution.log') -Append | Out-Host
            Write-MaintenanceDiagnostic 'child.exit' @{exitCode=$LASTEXITCODE}
            if ($LASTEXITCODE -ne 0) {
                throw "Distribution failed. Keep servers stopped and inspect $RunDirectory. Use Restore before retrying an incomplete deployment."
            }
        }
        $restoreAction = {
            param($RunDirectory)
            Assert-ControlGateStep $gateContext 'Restore'
            & $pwsh -NoProfile -File $entryScript -Phase Restore -ConfigPath $ConfigPath -RunDirectory $RunDirectory -ServersStopped 2>&1 |
                Tee-Object -FilePath (Join-Path $RunDirectory 'recovery-restore.log') -Append | Out-Host
            if ($LASTEXITCODE -ne 0) {
                throw "ファイル復旧に失敗しました。停止を維持し $RunDirectory の記録を確認してください。"
            }
        }

        $workflowParams = @{
            WorkflowConfig = $effectiveWorkflow
            MigrationConfig = $config['migration']
            ConfigurationFingerprint = $fingerprint
            ServerRoots = $roots
            DeployAction = $deployAction
            PrepareRunAction = $prepareRunAction
            ServersStopped = $ServersStopped
            AdmissionClosed = $AdmissionClosed
            Label = 'Channels'
            RestoreAction = $restoreAction
            Recovery = $Recovery
            RecoveryChecked = $RecoveryChecked
            GateContext = $gateContext
            PreferredRunDirectory = $resumeReference
        }
        if ($gateScope -and $gateScope.DeploymentOnly) { $workflowParams.DeploymentOnly = $true }
        if ($pendingRun -and !$resume) {
            $migrationIdsForResolve = if ($config['migration']['enabled']) { @($normalizedMigration.ServerIds) } else { @() }
            $workflowParams.ResolveScopeAction = {
                param($RunDirectory)
                $resolvedSelected = Get-MaintenanceSelectedConfig $config -DistributionIds $selection.choices.distributionIds
                $resolvedScope = Get-MaintenanceControlGateScope -Config $config -SelectedConfig $resolvedSelected `
                    -MigrationServerIds $migrationIdsForResolve -MigrationEnabled:([bool]$config['migration']['enabled']) `
                    -GateMode $gateMode -WorkflowMode $selection.choices.workflowMode
                if (!$resolvedScope.DeploymentOnly -and !$config['migration']['enabled']) {
                    throw 'Prod 起動待機・パッチ公開を行うには migration.enabled を true に設定してください。'
                }
                return @{ DeploymentOnly = $resolvedScope.DeploymentOnly; ServerRoots = $resolvedScope.ServerRoots }
            }
        }
        $workflowResult = Invoke-UpdateWorkflow @workflowParams
        if ($workflowResult.Status -cne 'COMPLETED') { throw 'Control gate retained: workflow did not reach completion.' }
        if ($MinestomReleaseId) { Write-ReleaseDeployment Minestom $MinestomReleaseId }
        if ($WorldReleaseId) { Write-ReleaseDeployment World $WorldReleaseId }
        if ($FilebaseReleaseId) { Write-ReleaseDeployment Filebase $FilebaseReleaseId }
        Complete-ControlGate $gateContext $workflowResult.RunDirectory
        exit 0
    }

    if ($Phase -eq 'Plan') {
        $selectedConfig = Get-MaintenanceSelectedConfig $config -DistributionIds $distributionIds
        $planWorkflow = Get-MaintenanceEffectiveWorkflowConfig $config -SeedMasterData $effectiveSeedMode
        Set-MaintenanceReleaseSources -Config $selectedConfig -MinestomReleaseId $MinestomReleaseId -FilebaseReleaseId $FilebaseReleaseId -WorldReleaseId $WorldReleaseId -IncludeFilebase:($effectiveWorkflowMode -eq 'Full' -and $planWorkflow.seedMasterData)
        $plan = @(Get-MaintenancePlan $selectedConfig)
        $hasSync = Test-MaintenanceHasWorldPlacementSync $selectedConfig
        Write-Host "Workflow mode: $WorkflowMode; Seed master data: $($planWorkflow.seedMasterData) (plan only)"
        foreach ($op in $plan) {
            Write-Host "[$($op.kind)] $($op.label): $($op.source) -> $($op.destination)"
        }
        if ($hasSync) {
            $sync = ConvertTo-MaintenanceWorldPlacementSyncConfig $selectedConfig['worldPlacementSync']
            Write-Host "配置 DB の確認版 revision Dev $($selectedConfig.releaseWorld.placementRevision) / Prod $($selectedConfig.releaseWorld.placementChannelRevision)"
            Write-Host "[PlacementSync] WorldPlacementDevDB -> WorldPlacementDB ($($sync.BaseUrl)/api/world-placements/sync)"
        }
        Write-Host "Distribution targets: $($plan.Count) file/dir(s), WorldPlacementSync: $hasSync"
        if ($WorkflowMode -ceq 'DeployOnly') {
            Write-Host 'DeployOnly mode: Prod startup readiness check and patch publication are skipped.'
        } elseif ($config['migration']['enabled']) {
            Write-Host "API endpoint: $($normalizedMigration.BaseUrl) (ServerIds: $($normalizedMigration.ServerIds -join ', '))"
            Write-Host "Private-IP-only TLS verification bypass: $($normalizedMigration.AllowPrivateApiInsecureTls)"
        } else {
            Write-Host 'WARNING: migration.enabled is false; Full workflow requires migration.enabled = true.'
        }
        Write-Host 'Plan only. No API calls, server writes, stop/start, or admission changes.'
        exit 0
    }

    if ($Phase -in @('Deploy','Restore') -and !$ServersStopped) {
        throw 'Stop affected Dev/Prod servers and automatic writers first, then specify -ServersStopped.'
    }
    if (!$RunDirectory) { throw '-RunDirectory is required; reuse it for deployment recovery.' }
    $RunDirectory = Get-MaintenanceAbsolutePath $RunDirectory
    $envs = Get-MaintenanceEnvironments $config -RequireExistingDirectories
    foreach ($root in @($envs.Dev.RootPath, $envs.Prod.RootPath)) {
        if (Test-MaintenanceOverlap $RunDirectory $root) { throw 'Run directory overlaps a Dev/Prod server root.' }
    }
    if ($Phase -eq 'Restore' -and !(Test-Path -LiteralPath $RunDirectory -PathType Container)) {
        throw 'Restore requires an existing run.'
    }
    New-Item -ItemType Directory -Path $RunDirectory -Force | Out-Null
    $locks.Add([IO.File]::Open((Join-Path $RunDirectory 'run.lock'), 'OpenOrCreate', 'ReadWrite', 'None'))
    $maintenanceDiagnosticFile = New-MaintenanceDiagnosticLog $RunDirectory 'Entry'
    Write-MaintenanceDiagnostic 'entry.begin' @{phase=$Phase; powershell=$PSVersionTable.PSVersion.ToString()}
    $configRecordPath = Join-Path $RunDirectory 'config-digest.json'
    if (Test-Path -LiteralPath $configRecordPath) {
        $record = Get-Content -Raw -Encoding utf8 -LiteralPath $configRecordPath | ConvertFrom-Json
        if ($record.sha256 -ne $configDigest) {
            throw 'Configuration changed within this run. Restore the original configuration before retrying.'
        }
    }

    $selectedConfig = $config
    $hasSync = $false
    if ($Phase -eq 'Deploy') {
        $choices = Resolve-MaintenanceDeploymentSelection -RunDirectory $RunDirectory `
            -ConfigurationDigest $configDigest -Config $config -DistributionIds $distributionIds `
            -SeedMasterData $effectiveSeedMode -WorkflowMode $effectiveWorkflowMode `
            -ExpectedFingerprint $ExpectedSelectionFingerprint -ValidatePlan
        $selectedConfig = Get-MaintenanceSelectedConfig $config -DistributionIds $choices.distributionIds
        $plan = @(Get-MaintenanceNonemptyPlan $selectedConfig)
        $hasSync = Test-MaintenanceHasWorldPlacementSync $selectedConfig
    }
    if (!(Test-Path -LiteralPath $configRecordPath)) {
        Write-MaintenanceJson @{ sha256 = $configDigest } $configRecordPath
    }

    if ($Phase -in @('Deploy','Restore')) {
        $roots = if ($Phase -eq 'Deploy') {
            $deployScope = Get-MaintenanceControlGateScope -Config $config -SelectedConfig $selectedConfig -MigrationEnabled:$false -GateMode 'Legacy'
            @($deployScope.ServerRoots)
            if ($config['releaseFilebase']) { [IO.Path]::GetDirectoryName($config.releaseFilebase.destination) }
        } else {
            $journal = Get-Content -Raw -Encoding utf8 -LiteralPath (Join-Path $RunDirectory 'deployment.json') | ConvertFrom-Json -AsHashtable
            $restoredRoots = @($journal.operations | ForEach-Object { Get-MaintenanceAbsolutePath $_.root })
            if ($restoredRoots.Count -gt 0) { $restoredRoots } else { @($envs.Prod.RootPath) }
        }
        foreach ($root in @($roots | Sort-Object -Unique)) {
            $locks.Add((Enter-MaintenanceServerLock $root))
            Write-MaintenanceDiagnostic 'server.lock.acquired' @{root=$root}
        }
    }

    switch ($Phase) {
        Deploy {
            Assert-ControlGateStep $gateContext 'Deploy'
            Invoke-MaintenanceDeploy $selectedConfig $RunDirectory -AllowEmptyFiles:$hasSync
            if ($hasSync) {
                $null = Invoke-MaintenanceWorldPlacementSync $selectedConfig['worldPlacementSync'] $RunDirectory -ExpectedPlacement $selectedConfig.releaseWorld -WorldReleaseId $WorldReleaseId
            }
            Write-Host 'Dev -> Prod distribution complete. Keep admission closed until startup verification and patch publication finish.'
        }
        Restore {
            Assert-ControlGateStep $gateContext 'Restore'
            Restore-MaintenanceDeployment $RunDirectory
            Write-Host 'Files restored. Backups and displaced artifacts were retained. Check server state before opening admission.'
        }
    }
    Write-Host "Run records: $RunDirectory"
    Write-MaintenanceDiagnostic 'entry.completed' @{phase=$Phase}
    Complete-ControlGate $gateContext $RunDirectory
} catch {
    Write-MaintenanceDiagnostic 'entry.failed' -Failure $_
    Write-Error $_.Exception.Message -ErrorAction Continue
    exit 1
} finally {
    Write-MaintenanceDiagnostic 'entry.finally' @{phase=$Phase}
    foreach ($lock in $locks) { $lock.Dispose() }
}
