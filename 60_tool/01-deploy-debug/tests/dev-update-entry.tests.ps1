#requires -Version 7.0
$ErrorActionPreference='Stop'
Set-StrictMode -Version Latest
$fixture=Join-Path ([IO.Path]::GetTempPath()) ('ar-update-entry-' + [guid]::NewGuid().ToString('N'))
$priorProgramData=$env:ProgramData; $priorLocalAppData=$env:LOCALAPPDATA
New-Item -ItemType Directory -Path $fixture | Out-Null
Start-Transcript -LiteralPath (Join-Path $fixture 'verification.log') | Out-Null
function Assert($Condition,$Message) { if (!$Condition) { throw $Message } }
function Write-TestFile($Path,$Content) { New-Item -ItemType Directory -Path ([IO.Path]::GetDirectoryName($Path)) -Force | Out-Null; [IO.File]::WriteAllText($Path,$Content) }
try {
    # Do not let an installed Control marker on the test PC affect legacy fixtures.
    $env:ProgramData=Join-Path $fixture 'programdata'
    New-Item -ItemType Directory -Path $env:ProgramData -Force | Out-Null
    $toolsRoot=[IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../..'))
    foreach ($relative in @('01-deploy-debug/dev-update.ps1','01-deploy-debug/PluginTestSelection.ps1','01-deploy-debug/DevRunRoot.ps1','16-maintenance/maintenance.ps1','16-maintenance/Distribution.ps1','16-maintenance/Diagnostics.ps1','16-maintenance/DeploymentSelection.ps1','16-maintenance/SkillTreeMigration.ps1','16-maintenance/WorkflowRunRoot.ps1','control-gate/Control.Gate.psm1','control-gate/Control.DevLifecycle.ps1')) {
        $destination=Join-Path $fixture $relative
        New-Item -ItemType Directory -Path ([IO.Path]::GetDirectoryName($destination)) -Force | Out-Null
        Copy-Item -LiteralPath (Join-Path $toolsRoot $relative) -Destination $destination
    }
    # Isolate external build and workflow transport. Test real entry routing and real file distribution.
    Write-TestFile (Join-Path $fixture '01-deploy-debug/deploy-debug.ps1') @'
param([string]$ConfigPath,[switch]$PluginOnly,[switch]$MasterDataOnly,[switch]$ReleaseManagementOnly,[switch]$PreflightOnly,[string]$TestMode,[string]$Tests,[string]$WorkflowRunDirectory,[string]$WorkflowFingerprint)
. (Join-Path $PSScriptRoot 'PluginTestSelection.ps1')
if ($WorkflowFingerprint) {
    $selection=Resolve-PluginTestSelection -TestMode $TestMode -Tests $Tests -PluginOnly:$PluginOnly
    $mode=if ($PluginOnly) { 'PluginOnly' } elseif ($MasterDataOnly) { 'MasterDataOnly' } else { 'Full' }
    if ((Get-DevDeploymentFingerprint -ConfigPath $ConfigPath -Mode $mode -TestSelection $selection) -cne $WorkflowFingerprint) { throw 'Entry/backend test fingerprints differ.' }
}
@{pluginOnly=[bool]$PluginOnly;masterDataOnly=[bool]$MasterDataOnly;release=[bool]$ReleaseManagementOnly;preflight=[bool]$PreflightOnly;testMode=$TestMode;tests=$Tests;fingerprint=$WorkflowFingerprint;powerShellMajor=$PSVersionTable.PSVersion.Major} | ConvertTo-Json | Set-Content -LiteralPath (Join-Path (Split-Path $ConfigPath) 'backend-result.json')
'@
    Write-TestFile (Join-Path $fixture '16-maintenance/UpdateWorkflow.ps1') @'
function Invoke-UpdateWorkflow($WorkflowConfig,$MigrationConfig,$ConfigurationFingerprint,$ServerRoots,$DeployAction,[switch]$ServersStopped,[switch]$AdmissionClosed,$Label,$Recovery,[switch]$RecoveryChecked,$PrepareRunAction,$RestoreAction,[switch]$ServerAlreadyRunning,[switch]$AutomaticWritersStopped,[switch]$AllowSameSessionPublication,$GateContext,$PreferredRunDirectory) {
    $run=Join-Path $WorkflowConfig.runRoot ([guid]::NewGuid().ToString('N'))
    New-Item -ItemType Directory -Path $run -Force | Out-Null
    @{label=$Label;servers=$MigrationConfig.serverIds;seed=$WorkflowConfig.seedMasterData;roots=$ServerRoots} | ConvertTo-Json -Depth 8 | Set-Content -LiteralPath (Join-Path $WorkflowConfig.runRoot 'entry-result.json')
    if ($PrepareRunAction) { $null=& $PrepareRunAction $run }
    & $DeployAction $run
    if (!(Test-Path -LiteralPath (Join-Path $run 'deploy-action-success.json')) -and !(Test-Path -LiteralPath (Join-Path $run 'deployment.json'))) { throw 'Deployment completion was not journaled.' }
    [pscustomobject]@{Status='COMPLETED';RunDirectory=$run}
}
'@
    $dev=Join-Path $fixture 'dev'; $channel=Join-Path $fixture 'channel'
    Write-TestFile "$dev/plugins/AstralRecord.jar" 'new jar'
    Write-TestFile "$channel/plugins/AstralRecord.jar" 'old jar'
    Write-TestFile "$fixture/source/config.yml" 'fixture'
    $migration=@{enabled=$true;baseUrl='http://127.0.0.1:1';apiKeyEnvironmentVariable='TEST_API';migrationKeyEnvironmentVariable='TEST_MIG';serverIds=@('dev')}
    $config=@{devWorkflow=@{runRoot="$fixture/dev-runs";startupTimeoutSeconds=10;pollIntervalSeconds=1;seedMasterData=$true;migration=$migration};plugin=@{enabled=$true;deployPath="$dev/plugins"};fileDatabase=@{enabled=$true;sourcePath="$fixture/source";deployPath="$fixture/filebase"};api=@{enabled=$false};web=@{enabled=$false}}
    $configPath=Join-Path $fixture 'dev.json'
    $config | ConvertTo-Json -Depth 12 | Set-Content -LiteralPath $configPath
    $entry=Join-Path $fixture '01-deploy-debug/dev-update.ps1'
    & pwsh -NoProfile -File $entry -ConfigPath $configPath -Plan
    Assert ($LASTEXITCODE -eq 0 -and !(Test-Path "$fixture/backend-result.json")) 'Plan must not run backend.'
    $modern = Get-Content -Raw -Encoding UTF8 -LiteralPath $configPath | ConvertFrom-Json -AsHashtable
    $pumpkin = Join-Path $fixture '10_Dev'
    $patchPlugins = Join-Path $pumpkin 'plugins/data/patchbukkit/patchbukkit-plugins'
    $modern.plugin.projectPath = Join-Path $fixture 'modern-plugin'
    Write-TestFile "$($modern.plugin.projectPath)/src/main/resources/plugin.yml" "api-version: '26.3'"
    Write-TestFile "$pumpkin/plugins/data/patchbukkit/patchbukkit.config.toml" "[paper]`nversion = '26.3'"
    New-Item -ItemType Directory -Path $patchPlugins -Force | Out-Null
    $modern.plugin.deployPath = $patchPlugins
    $modernFile = Join-Path $fixture 'modern.json'
    $modern | ConvertTo-Json -Depth 12 | Set-Content -LiteralPath $modernFile
    $reply = @(& pwsh -NoProfile -File $entry -ConfigPath $modernFile -PluginOnly -Plan 2>&1)
    Assert ($LASTEXITCODE -eq 0 -and "$reply".Contains($patchPlugins)) 'Plan lost the PatchBukkit JAR destination.'
    $modern.devWorkflow.runRoot = Join-Path $pumpkin 'runs'
    $modern | ConvertTo-Json -Depth 12 | Set-Content -LiteralPath $modernFile
    $reply = @(& pwsh -NoProfile -File $entry -ConfigPath $modernFile -Plan 2>&1)
    Assert ($LASTEXITCODE -ne 0 -and "$reply".Contains('overlaps')) 'Nested plugin directory failed to protect the full server root.'
    $modern.plugin.deployPath = "$dev/plugins"
    Write-TestFile "$dev/version_history.json" '{"currentVersion":"1.21.11-2560 (MC: 1.21.11)"}'
    $modern | ConvertTo-Json -Depth 12 | Set-Content -LiteralPath $modernFile
    $reply = @(& pwsh -NoProfile -File $entry -ConfigPath $modernFile -ServersStopped -AdmissionClosed 2>&1)
    Assert ($LASTEXITCODE -ne 0 -and "$reply".Contains('1.21.11') -and !(Test-Path "$fixture/backend-result.json")) 'Old Dev must be rejected before its lifecycle or build starts.'
    $folders = @{Full='01-deploy-debug';PluginOnly='02-deploy-debug-plugin-only';MasterDataOnly='03-master-data-reload'}
    foreach ($mode in @('Full','PluginOnly','MasterDataOnly')) {
        $arguments=@('-NoProfile','-File',$entry,'-ConfigPath',$configPath,'-ServersStopped','-AdmissionClosed')
        if ($mode -ne 'Full') { $arguments+='-'+$mode }
        & pwsh @arguments
        Assert ($LASTEXITCODE -eq 0) "Dev routing failed: $mode"
        $result=Get-Content -Raw -Encoding UTF8 -LiteralPath "$fixture/backend-result.json" | ConvertFrom-Json
        Assert ($result.powerShellMajor -ge 7) 'Deployment backend must run on PowerShell 7.'
        Assert ($result.pluginOnly -eq ($mode -eq 'PluginOnly') -and $result.masterDataOnly -eq ($mode -eq 'MasterDataOnly')) 'Wrong backend flags.'
        $expectedTestMode=if ($mode -eq 'PluginOnly') { 'Skip' } elseif ($mode -eq 'Full') { 'All' } else { '' }
        Assert ($result.testMode -ceq $expectedTestMode) 'Default test mode changed.'
        $workflow=Get-Content -Raw -LiteralPath "$fixture/dev-runs/$($folders[$mode])/entry-result.json" | ConvertFrom-Json
        Assert ($workflow.servers[0] -eq 'dev' -and $workflow.label -eq 'Dev') 'Dev target server changed.'
        Assert ($workflow.seed -eq ($mode -ne 'PluginOnly')) 'Wrong seed selection.'
    }
    $defaultConfigPath=Join-Path $fixture 'dev-default.json'
    $defaultConfig=Get-Content -Raw -LiteralPath $configPath | ConvertFrom-Json -AsHashtable
    $defaultConfig.devWorkflow.runRoot=''
    $defaultConfig | ConvertTo-Json -Depth 12 | Set-Content -LiteralPath $defaultConfigPath
    foreach ($mode in $folders.Keys) {
        $arguments=@('-NoProfile','-File',$entry,'-ConfigPath',$defaultConfigPath,'-ServersStopped','-AdmissionClosed')
        if ($mode -ne 'Full') { $arguments+='-'+$mode }
        & pwsh @arguments
        Assert ($LASTEXITCODE -eq 0 -and (Test-Path -LiteralPath "$fixture/$($folders[$mode])/runs/entry-result.json")) "Default records must use the $mode BAT folder."
    }
    $otherRoot=Join-Path $fixture '02-deploy-debug-plugin-only/runs'
    $relative='run-20261018T103000Z-'+[Guid]::NewGuid().ToString('N')
    New-Item -ItemType Directory -Path (Join-Path $otherRoot $relative) | Out-Null
    $activePath=Join-Path $otherRoot 'active-run.json'
    @{relativeRunDirectory=$relative;status='Created'} | ConvertTo-Json | Set-Content -LiteralPath $activePath
    & pwsh -NoProfile -File $entry -ConfigPath $defaultConfigPath -Plan
    Assert ($LASTEXITCODE -ne 0) 'Another numbered Dev run must be recovered before starting a new update.'
    Remove-Item -LiteralPath $activePath
    foreach ($case in @(
        @{Flags=@('-TestMode','Skip');Mode='Skip';Tests=''},
        @{Flags=@('-PluginOnly','-TestMode','All');Mode='All';Tests=''},
        @{Flags=@('-TestMode','Selected','-Tests','ClassRepositoryTest, SkillPermissionServiceTest');Mode='Selected';Tests='ClassRepositoryTest,SkillPermissionServiceTest'},
        @{Flags=@('-PluginOnly','-TestMode','Selected','-Tests','*RepositoryTest');Mode='Selected';Tests='*RepositoryTest'}
    )) {
        & pwsh -NoProfile -File $entry -ConfigPath $configPath -ServersStopped -AdmissionClosed @($case.Flags)
        Assert ($LASTEXITCODE -eq 0) 'Explicit test mode routing failed.'
        $result=Get-Content -Raw -Encoding UTF8 -LiteralPath "$fixture/backend-result.json" | ConvertFrom-Json
        Assert ($result.testMode -ceq $case.Mode -and $result.tests -ceq $case.Tests) 'Test selection was not forwarded correctly.'
    }
    $planOutput=@(& pwsh -NoProfile -File $entry -ConfigPath $configPath -Plan -TestMode Selected -Tests '*RepositoryTest')
    Assert ($LASTEXITCODE -eq 0 -and ($planOutput -join "`n") -match 'Selected tests: \*RepositoryTest') 'Plan must describe selected tests.'
    foreach ($flags in @(
        @('-TestMode','Selected'), @('-Tests','ClassRepositoryTest'),
        @('-TestMode','All','-Tests',''), @('-TestMode','Skip','-Tests',''),
        @('-TestMode','Skip','-Tests','ClassRepositoryTest'), @('-TestMode','Selected','-Tests','ClassRepositoryTest,'),
        @('-MasterDataOnly','-TestMode','All'), @('-ReleaseManagementOnly','-TestMode','All'),
        @('-PreflightOnly','-TestMode','Skip')
    )) {
        Remove-Item -LiteralPath "$fixture/backend-result.json" -ErrorAction SilentlyContinue
        & pwsh -NoProfile -File $entry -ConfigPath $configPath -Plan @flags
        Assert ($LASTEXITCODE -ne 0 -and !(Test-Path "$fixture/backend-result.json")) 'Invalid test selection must fail before backend execution.'
    }
    $config.plugin.enabled=$false
    $config | ConvertTo-Json -Depth 12 | Set-Content -LiteralPath $configPath
    & pwsh -NoProfile -File $entry -ConfigPath $configPath -Plan -TestMode All
    Assert ($LASTEXITCODE -ne 0) 'Explicit tests with disabled Plugin must be rejected.'
    $config.plugin.enabled=$true
    $config.devWorkflow.migration.scope='AllCandidates'
    $config | ConvertTo-Json -Depth 12 | Set-Content -LiteralPath $configPath
    & pwsh -NoProfile -File $entry -ConfigPath $configPath -Plan
    Assert ($LASTEXITCODE -eq 0) 'Legacy scope must not enable bulk migration or block patch publication.'
    & pwsh -NoProfile -File $entry -ConfigPath $configPath -ReleaseManagementOnly -PreflightOnly
    Assert ($LASTEXITCODE -eq 0) 'Release preflight must bypass Dev workflow.'
    $result=Get-Content -Raw -LiteralPath "$fixture/backend-result.json" | ConvertFrom-Json
    Assert ($result.release -and $result.preflight) 'Release flags were lost.'
    Assert ($result.powerShellMajor -ge 7) 'Release backend must run on PowerShell 7.'
    $channelConfig=@{schemaVersion=1;workflow=@{runRoot="$fixture/channel-runs";startupTimeoutSeconds=10;pollIntervalSeconds=1;seedMasterData=$true};migration=$migration;servers=@(@{id='dev';enabled=$true;rootPath=$dev},@{id='channel';enabled=$true;rootPath=$channel});distributions=@(@{enabled=$true;kind='Jar';source='dev';relativePath='plugins/AstralRecord.jar';targets=@('channel')})}
    $channelPath=Join-Path $fixture 'channel.json'
    $channelConfig | ConvertTo-Json -Depth 12 | Set-Content -LiteralPath $channelPath
    & pwsh -NoProfile -File "$fixture/16-maintenance/maintenance.ps1" -ConfigPath $channelPath -ServersStopped -AdmissionClosed -WorldCopy Skip -NetworkPlugins Skip
    Assert ($LASTEXITCODE -eq 0) 'Default maintenance phase must execute workflow.'
    Assert ((Get-Content -Raw -LiteralPath "$channel/plugins/AstralRecord.jar") -eq 'new jar') 'Workflow did not run real distribution.'
    # A completed workflow must recover a committed Control release before any new deployment.
    foreach ($relative in @('17-player-patch-migration/player-patch-migration.ps1','03-master-data-reload/legacy/master-data-reload.ps1')) {
        $destination=Join-Path $fixture $relative
        New-Item -ItemType Directory -Path ([IO.Path]::GetDirectoryName($destination)) -Force | Out-Null
        Copy-Item -LiteralPath (Join-Path $toolsRoot $relative) -Destination $destination
    }
    $markerRoot=Join-Path $fixture 'AstralRecordControl'; New-Item -ItemType Directory -Path $markerRoot | Out-Null
    $entryFiles=@('control-gate\Control.Gate.psm1','01-deploy-debug\dev-update.ps1','01-deploy-debug\deploy-debug.ps1','01-deploy-debug\DevRunRoot.ps1',
        '16-maintenance\maintenance.ps1','16-maintenance\UpdateWorkflow.ps1','16-maintenance\WorkflowRunRoot.ps1','17-player-patch-migration\player-patch-migration.ps1',
        '03-master-data-reload\legacy\master-data-reload.ps1')
    $hashes=@{}; foreach ($file in $entryFiles) { $hashes[$file]=(Get-FileHash -LiteralPath (Join-Path $fixture $file) -Algorithm SHA256).Hash }
    @{schemaVersion=1;toolRoot=$fixture;hashes=$hashes} | ConvertTo-Json -Depth 6 | Set-Content -Encoding UTF8 -LiteralPath (Join-Path $markerRoot 'managed-operations.enabled')
    $env:ProgramData=$fixture; $env:LOCALAPPDATA=$fixture
    $env:MOCK_GATE_LOG=Join-Path $fixture 'release-recovery-commands.log'
    $mockCli=Join-Path $fixture 'mock-gate.ps1'
    @'
$command=($args[0..1] -join ' ')
Add-Content -Encoding UTF8 -LiteralPath $env:MOCK_GATE_LOG -Value ($args -join '|')
if ($command -ne 'gate inspect') { $global:LASTEXITCODE=1; return }
$leaseFile=$args[[array]::IndexOf($args,'--lease-file')+1]
Get-Content -Raw -Encoding UTF8 -LiteralPath ($leaseFile+'.central')
$global:LASTEXITCODE=0
'@ | Set-Content -Encoding UTF8 -LiteralPath $mockCli
    $environmentId=[Guid]::NewGuid().ToString('D'); $hostId=[Guid]::NewGuid().ToString('D')
    $devServerId=[Guid]::NewGuid().ToString('D'); $channelServerId=[Guid]::NewGuid().ToString('D')
    $config.controlGate=@{mode='Managed';cliPath=$mockCli;serverUrl='https://control.example.test';environmentId=$environmentId;bindings=@{
        servers=@(@{runtimeServerId='dev';serverId=$devServerId})
        paths=@(
            @{path="$dev/plugins";accessRoot=$fixture;hostId=$hostId;managedRootId=[Guid]::NewGuid().ToString('D');relativePath='dev/plugins'},
            @{path="$fixture/filebase";accessRoot=$fixture;hostId=$hostId;managedRootId=[Guid]::NewGuid().ToString('D');relativePath='filebase'},
            @{path="$fixture/source";accessRoot=$fixture;hostId=$hostId;managedRootId=[Guid]::NewGuid().ToString('D');relativePath='source'}
        )
    }}
    $config | ConvertTo-Json -Depth 12 | Set-Content -Encoding UTF8 -LiteralPath $configPath
    function Write-CompletedGateRun($RunRoot,$Adapter,$Keys,$Name) {
        $relative='run-20261018T103000Z-'+[Guid]::NewGuid().ToString('N')
        $runPath=Join-Path $RunRoot $relative
        New-Item -ItemType Directory -Path $runPath -Force | Out-Null
        $workflowId=[Guid]::NewGuid().ToString('D'); $reservationId=[Guid]::NewGuid().ToString('D')
        @{schemaVersion=1;relativeRunDirectory=$relative;status='Completed'} | ConvertTo-Json | Set-Content -Encoding UTF8 -LiteralPath (Join-Path $RunRoot 'active-run.json')
        @{schemaVersion=1;status='Completed'} | ConvertTo-Json | Set-Content -Encoding UTF8 -LiteralPath (Join-Path $runPath 'workflow-state.json')
        @{schemaVersion=1;workflowId=$workflowId;reservationId=$reservationId;adapterId=$Adapter} | ConvertTo-Json | Set-Content -Encoding UTF8 -LiteralPath (Join-Path $runPath 'control-gate-run.json')
        $leaseRoot=Join-Path $env:LOCALAPPDATA 'AstralRecordControl/GateLeases'; New-Item -ItemType Directory -Path $leaseRoot -Force | Out-Null
        $leaseFile=Join-Path $leaseRoot ($Name+'.json')
        $lease=@{workflowId=$workflowId;reservationId=$reservationId;adapterId=$Adapter;runReference=$runPath;resourceKeys=$Keys;fences=@(@{hostId=$hostId;fence=1});status='Prepared'}
        $lease | ConvertTo-Json -Depth 8 | Set-Content -Encoding UTF8 -LiteralPath $leaseFile
        $lease.status='Released'; $lease | ConvertTo-Json -Depth 8 | Set-Content -Encoding UTF8 -LiteralPath ($leaseFile+'.central')
        return $runPath
    }
    $devKeys=@(('environment:'+$environmentId),('server:'+$devServerId))
    foreach ($binding in $config.controlGate.bindings.paths) { $devKeys+=('directory:'+$binding.hostId+':'+$binding.managedRootId+':'+$binding.relativePath) }
    Remove-Item -LiteralPath "$fixture/backend-result.json" -ErrorAction SilentlyContinue
    function Assert-ManagedRestartNeedsUnfinishedRun {
        $count=if (Test-Path -LiteralPath $env:MOCK_GATE_LOG) { @(Get-Content -Encoding UTF8 -LiteralPath $env:MOCK_GATE_LOG).Count } else { 0 }
        $reply=@(& pwsh -NoProfile -File $entry -ConfigPath $configPath -Recovery Restart -RecoveryChecked -ServersStopped -AdmissionClosed 2>&1)
        Assert ($LASTEXITCODE -ne 0 -and ($reply -join "`n") -match '予約の残っている未完了の実行が必要') 'Managed Restart must reject a missing or completed run explicitly.'
        $after=if (Test-Path -LiteralPath $env:MOCK_GATE_LOG) { @(Get-Content -Encoding UTF8 -LiteralPath $env:MOCK_GATE_LOG).Count } else { 0 }
        Assert ($after -eq $count -and !(Test-Path "$fixture/backend-result.json")) 'Managed Restart without an incomplete run must not contact Control or run deployment.'
    }
    Assert-ManagedRestartNeedsUnfinishedRun
    $devRun=Write-CompletedGateRun "$fixture/dev-runs" '01' $devKeys 'dev'
    Assert-ManagedRestartNeedsUnfinishedRun
    & pwsh -NoProfile -File $entry -ConfigPath $configPath -ServersStopped -AdmissionClosed
    Assert ($LASTEXITCODE -eq 0 -and (Test-Path -LiteralPath (Join-Path $devRun 'control-gate-released.json'))) '01 completed release was not recovered.'
    Assert (!(Test-Path "$fixture/backend-result.json")) '01 legacy release recovery launched deployment.'
    Assert-ManagedRestartNeedsUnfinishedRun
    $channelConfig.controlGate=@{mode='Managed';cliPath=$mockCli;serverUrl='https://control.example.test';environmentId=$environmentId;bindings=@{
        servers=@(@{runtimeServerId='dev';serverId=$devServerId},@{runtimeServerId='channel';serverId=$channelServerId})
    }}
    $channelConfig | ConvertTo-Json -Depth 12 | Set-Content -Encoding UTF8 -LiteralPath $channelPath
    $channelRun=Write-CompletedGateRun "$fixture/channel-runs" '16' @(
        ('environment:'+$environmentId),('server:'+$devServerId),('server:'+$channelServerId)) 'channel'
    Remove-Item -LiteralPath "$fixture/channel-runs/entry-result.json" -ErrorAction SilentlyContinue
    & pwsh -NoProfile -File "$fixture/16-maintenance/maintenance.ps1" -ConfigPath $channelPath -ServersStopped -AdmissionClosed -WorldCopy Skip -NetworkPlugins Skip
    Assert ($LASTEXITCODE -eq 0 -and (Test-Path -LiteralPath (Join-Path $channelRun 'control-gate-released.json'))) '16 completed release was not recovered.'
    Assert (!(Test-Path "$fixture/channel-runs/entry-result.json")) '16 release recovery launched workflow.'
    Assert (@(Get-Content -Encoding UTF8 -LiteralPath $env:MOCK_GATE_LOG | Where-Object { $_ -like 'gate|acquire|*' }).Count -eq 0) 'Completed recovery must not acquire new reservations.'
    Write-Host "PASS: Dev/test modes, selection validation, cross-process fingerprints, startup routing without account settings, channel workflow, release preflight. Evidence: $fixture"
} finally {
    $env:ProgramData=$priorProgramData; $env:LOCALAPPDATA=$priorLocalAppData
    Remove-Item Env:MOCK_GATE_LOG -ErrorAction SilentlyContinue
    Stop-Transcript | Out-Null
}
