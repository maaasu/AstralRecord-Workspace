#requires -Version 7.0
$ErrorActionPreference='Stop'
Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot '../UpdateWorkflow.ps1')
. (Join-Path $PSScriptRoot '../DeploymentSelection.ps1')
. (Join-Path $PSScriptRoot '../WorkflowRunRoot.ps1')
$fixture=Join-Path ([IO.Path]::GetTempPath()) ('ar-selection-'+[guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $fixture | Out-Null
Start-Transcript -LiteralPath (Join-Path $fixture 'verification.log') | Out-Null
$previousProgramData=$env:ProgramData
function Assert($Value,[string]$Message) { if(!$Value){throw "ASSERT: $Message"} }
function Reject([scriptblock]$Action,[string]$Pattern) { $failed=$false; try { & $Action | Out-Null } catch { $failed=$_.Exception.Message -match $Pattern }; Assert $failed "Expected rejection: $Pattern" }
function Put([string]$Path,[string]$Value) {New-Item -ItemType Directory -Path ([IO.Path]::GetDirectoryName($Path)) -Force | Out-Null; [IO.File]::WriteAllText($Path,$Value)}
function New-Run([string]$Name) {$p=Join-Path $fixture $Name; New-Item -ItemType Directory -Path $p | Out-Null; return $p}
function Entry([string[]]$Arguments,[bool]$Success=$true,[string]$Pattern,[string]$ScriptPath=(Join-Path $PSScriptRoot '../maintenance.ps1'),[switch]$PassThru) {
    $output = & (Get-Process -Id $PID).Path -NoProfile -File $ScriptPath @Arguments 2>&1 | Out-String
    Write-Host $output
    Assert (($LASTEXITCODE -eq 0) -eq $Success) 'entry exit code'
    if ($Pattern) { Assert ($output -match $Pattern) "Expected entry message: $Pattern" }
    if ($PassThru) { return $output }
}
try {
    $env:ProgramData=Join-Path $fixture 'program-data'
    New-Item -ItemType Directory -Path $env:ProgramData | Out-Null
    $choiceRun=New-Run 'choices'; $script:answers=[Collections.Generic.Queue[string]]::new()
    foreach($answer in @('invalid','2','1')){$script:answers.Enqueue($answer)}
    $choice=Resolve-MaintenanceDeploymentSelection $choiceRun -PromptForNewRun -PromptAction {$script:answers.Dequeue()}
    Assert ($choice.worldCopy -eq 'Skip' -and $choice.networkPlugins -eq 'Include' -and !$script:answers.Count) 'two independent prompts, invalid input retried'
    $again=Resolve-MaintenanceDeploymentSelection $choiceRun -PromptForNewRun -PromptAction {throw 'must not prompt on resume'}
    Assert ($again.worldCopy -eq 'Skip') 'resume preserves selection'
    Reject {Resolve-MaintenanceDeploymentSelection $choiceRun -WorldCopy Include} 'cannot change'
    $legacy=New-Run 'legacy'; Write-MaintenanceJson @{status='Deploying'} "$legacy/workflow-state.json"
    $old=Resolve-MaintenanceDeploymentSelection $legacy -PromptForNewRun -PromptAction {throw 'legacy must not prompt'}
    Assert ($old.worldCopy -eq 'Include' -and $old.networkPlugins -eq 'Include') 'legacy keeps original scope'
    $digestOnly=New-Run 'legacy-digest-only'; Write-MaintenanceJson @{sha256=('a'*64)} "$digestOnly/config-digest.json"
    Reject {Resolve-MaintenanceDeploymentSelection $digestOnly -WorldCopy Skip -NetworkPlugins Include} 'cannot change'
    Assert (!(Test-Path -LiteralPath "$digestOnly/deployment-selection.json")) 'legacy rejection does not change scope'
    $oldExplicit=Resolve-MaintenanceDeploymentSelection $digestOnly
    Assert ($oldExplicit.worldCopy -eq 'Include' -and $oldExplicit.networkPlugins -eq 'Include') 'digest-only legacy run keeps original scope'
    $lower=Resolve-MaintenanceDeploymentSelection (New-Run 'lowercase') -WorldCopy skip -NetworkPlugins include
    Assert ($lower.worldCopy -ceq 'Skip' -and $lower.networkPlugins -ceq 'Include') 'canonical options'
    $source=Join-Path $fixture 'source'; $target=Join-Path $fixture 'target'; $network=Join-Path $fixture 'network'; $lobby=Join-Path $fixture 'lobby'
    Put "$source/plugins/AstralRecord.jar" 'new-plugin'; Put "$source/world/level.dat" 'new-world'
    Put "$network/AstralRecordLobby.jar" 'new-lobby'
    New-Item -ItemType Directory -Path "$target/plugins","$lobby/plugins" -Force | Out-Null
    $config=@{schemaVersion=1;servers=@(@{id='source';rootPath=$source;enabled=$true},@{id='target';rootPath=$target;enabled=$true})
        distributions=@(@{enabled=$true;kind='Jar';source='source';relativePath='plugins/AstralRecord.jar';targets=@('target')},@{enabled=$true;kind='World';source='source';relativePath='world';targets=@('target')})
        networkPlugins=@{sourceDirectory=$network;destinations=@(@{artifact='AstralRecordLobby.jar';deployDirectory="$lobby/plugins"})};migration=@{enabled=$false;scope='AllCandidates'}}
    $path=Join-Path $fixture 'config.json'; Write-MaintenanceJson $config $path
    foreach($world in @('Include','Skip')) { foreach($net in @('Include','Skip')) {
        Put "$target/plugins/AstralRecord.jar" 'old-plugin'; Put "$target/world/level.dat" 'old-world'; Put "$lobby/plugins/AstralRecordLobby.jar" 'old-lobby'
        $run=New-Run "$world-$net"
        Entry @('-Phase','Deploy','-ConfigPath',$path,'-RunDirectory',$run,'-ServersStopped','-WorldCopy',$world,'-NetworkPlugins',$net)
        $j=Get-Content -Raw -Encoding UTF8 -LiteralPath "$run/deployment.json" | ConvertFrom-Json
        Assert ($j.status -eq 'Deployed' -and $j.operations.Count -eq (1+[int]($world -eq 'Include')+[int]($net -eq 'Include'))) 'selected operations only'
        Assert ([IO.File]::ReadAllText("$target/world/level.dat") -eq $(if($world -eq 'Include'){'new-world'}else{'old-world'})) 'world choice applied by child entry'
        Assert ([IO.File]::ReadAllText("$lobby/plugins/AstralRecordLobby.jar") -eq $(if($net -eq 'Include'){'new-lobby'}else{'old-lobby'})) 'network choice applied'
        Entry @('-Phase','Restore','-ConfigPath',$path,'-RunDirectory',$run,'-ServersStopped')
        Assert ([IO.File]::ReadAllText("$target/world/level.dat") -eq 'old-world' -and [IO.File]::ReadAllText("$lobby/plugins/AstralRecordLobby.jar") -eq 'old-lobby') 'restore uses actual journal'
    }}
    $selected=Get-MaintenanceSelectedConfig $config 'Skip' 'Skip'
    Assert ($config.distributions[1].enabled -and $config.ContainsKey('networkPlugins')) 'original config not mutated'
    $selected.distributions[1].relativePath='absent-world'
    Assert (@(Get-MaintenancePlan $selected).Count -eq 1) 'skipped world need not exist'
    Reject {Assert-MaintenanceNetworkRunBoundary $config "$network/runs"} 'overlaps'
    Reject {Assert-MaintenanceNetworkRunBoundary $config "$lobby/runs"} 'overlaps'

    $other = New-Run 'other-server'
    $otherLobby = New-Run 'other-lobby'
    $config.servers += @{id='other';rootPath=$other;enabled=$true}, @{id='disabled';enabled=$false}
    $config.distributions[0].targets = @('target','disabled','other')
    $config.distributions += @{enabled=$true;kind='Placement';source='source';relativePath='plugins/AstralRecord/npc_locations.yml';targets=@('target')}
    $config.networkPlugins.destinations += @{artifact='AstralRecordLobby.jar';deployDirectory="$otherLobby/plugins"}
    Put "$otherLobby/plugins/AstralRecordLobby.jar" 'old-other-lobby'
    Put "$other/plugins/AstralRecord.jar" 'old-other-plugin'
    Write-MaintenanceJson $config $path
    $digest = (Get-FileHash -LiteralPath $path).Hash
    $bomPath = Join-Path $fixture 'legacy-utf16.json'
    Get-Content -Raw -LiteralPath $path -Encoding UTF8 | Set-Content -LiteralPath $bomPath -Encoding unicode
    $bomRead = Read-MaintenanceConfiguration $bomPath
    Assert ($bomRead.config.schemaVersion -eq 1 -and $bomRead.digest -ceq (Get-FileHash -LiteralPath $bomPath).Hash) 'BOM encoded config and its raw digest remain supported'
    $options = @(Get-MaintenanceDistributionOptions $config)
    Assert (($options.id -join ',') -ceq 'd1-t1,d1-t3,d2-t1,d3-t1,n1,n2') 'catalog includes reachable choices without checking artifacts'
    Assert (((Select-MaintenanceDistributionScope $config { '1' }) -join ',') -ceq 'n1,n2') 'one menu choice selects network destinations'
    Assert (((Select-MaintenanceDistributionScope $config { '' }) -join ',') -ceq ($options.id -join ',')) 'Enter selects all destinations'
    $script:answers.Enqueue('invalid'); $script:answers.Enqueue('3'); $script:answers.Enqueue('2,6')
    Assert (((Select-MaintenanceDistributionScope $config { $script:answers.Dequeue() }) -join ',') -ceq 'd1-t3,n2') 'scope menu opens numbered selection'
    Reject { Select-MaintenanceDistributionScope $config { '0' } } '中止'
    $planOutput = Entry @('-Phase','Plan','-ConfigPath',$path,'-NetworkOnly') -PassThru
    Assert ($planOutput -match 'Distribution targets: 2' -and $planOutput -notmatch 'AstralRecord\.jar|npc_locations|level\.dat') 'network plan excludes ordinary artifacts'
    foreach ($conflict in @(@('-WorldCopy','Ask'),@('-NetworkPlugins','Include'),@('-DistributionSelection','n1'))) {
        Entry (@('-Phase','Plan','-ConfigPath',$path,'-NetworkOnly') + $conflict) $false '併用できません' | Out-Null
    }
    $noNetwork = $config.Clone(); $noNetwork.networkPlugins = @{destinations=@(@{artifact='AstralRecordLobby.jar';deployDirectory=''})}
    $noNetworkPath = Join-Path $fixture 'no-network.json'; Write-MaintenanceJson $noNetwork $noNetworkPath
    Entry @('-Phase','Plan','-ConfigPath',$noNetworkPath,'-NetworkOnly') $false 'ネットワークの配布先が設定されていません' | Out-Null
    Entry @('-ConfigPath',$noNetworkPath,'-NetworkOnly','-ServersStopped','-AdmissionClosed') $false 'ネットワークの配布先が設定されていません' | Out-Null
    $script:answers.Enqueue('2,2'); $script:answers.Enqueue('2,6')
    Assert ((@(Select-MaintenanceDistributionDetails $config {$script:answers.Dequeue()}) -join ',') -ceq 'd1-t3,n2') 'numbered menu retries duplicate numbers and selects two destinations'
    Reject { Select-MaintenanceDistributionDetails $config { '0' } } '中止'
    Entry @('-Phase','Plan','-ConfigPath',$path,'-ListDistributionOptions')
    $detailArgs = @('-ConfigPath',$path,'-DistributionSelection','n2,d1-t3','-DistributionConfigurationDigest',$digest)
    Entry (@('-Phase','Plan') + $detailArgs)
    foreach ($invalid in @('', 'd1-t2', 'd9-t1', 'n1,n1')) {
        Entry @('-Phase','Plan','-ConfigPath',$path,'-DistributionSelection',$invalid) $false
    }
    Entry (@('-Phase','Plan','-NetworkPlugins','Skip') + $detailArgs) $false
    Entry @('-Phase','Plan','-ConfigPath',$path,'-DistributionSelection','n2','-DistributionConfigurationDigest',('0'*64)) $false
    $failedRun = New-Run 'missing-source'
    $phaseDeploy = @('-Phase','Deploy','-ConfigPath',$path,'-RunDirectory',$failedRun,'-ServersStopped')
    Entry ($phaseDeploy + @('-DistributionSelection','d1-t3')) $false
    Entry ($phaseDeploy + @('-DistributionSelection','d3-t1','-DistributionConfigurationDigest',$digest)) $false
    Assert (!(Test-Path -LiteralPath "$failedRun/deployment-selection.json")) 'a failed preflight does not freeze the run selection'
    $detailRun = New-Run 'detailed-deploy'
    Entry (@('-Phase','Deploy','-RunDirectory',$detailRun,'-ServersStopped') + $detailArgs)
    $detailJournal = Get-Content -Raw -Encoding UTF8 -LiteralPath "$detailRun/deployment.json" | ConvertFrom-Json
    Assert ($detailJournal.operations.Count -eq 2) 'only two detailed operations reach the journal'
    Assert ([IO.File]::ReadAllText("$target/plugins/AstralRecord.jar") -eq 'old-plugin' -and [IO.File]::ReadAllText("$other/plugins/AstralRecord.jar") -eq 'new-plugin') 'same artifact is distributed only to the selected server'
    Assert ([IO.File]::ReadAllText("$lobby/plugins/AstralRecordLobby.jar") -eq 'old-lobby' -and [IO.File]::ReadAllText("$otherLobby/plugins/AstralRecordLobby.jar") -eq 'new-lobby') 'same network JAR is distributed only to the selected destination'
    $detail = Resolve-MaintenanceDeploymentSelection $detailRun -Config $config -ConfigurationDigest $digest -PromptForNewRun -PromptAction {throw 'must not prompt on resume'}
    $same = Resolve-MaintenanceDeploymentSelection $detailRun -Config $config -ConfigurationDigest $digest -DistributionIds @('n2','d1-t3')
    Assert (($detail.distributionIds -join ',') -ceq 'd1-t3,n2' -and (Get-MaintenanceSelectionFingerprint $detail) -ceq (Get-MaintenanceSelectionFingerprint $same)) 'v2 resumes with the same fingerprint regardless of input order'
    Reject { Resolve-MaintenanceDeploymentSelection $detailRun -Config $config -ConfigurationDigest $digest -DistributionIds @('n1') } 'cannot change'
    $childArgs = @('-Phase','Deploy','-ConfigPath',$path,'-RunDirectory',$detailRun,'-ServersStopped','-DistributionConfigurationDigest',$digest,'-ExpectedSelectionFingerprint',('0'*64))
    Entry $childArgs $false
    Entry (@('-Phase','Restore','-RunDirectory',$detailRun,'-ServersStopped') + $detailArgs) $false
    Entry @('-Phase','Restore','-ConfigPath',$path,'-RunDirectory',$detailRun,'-ServersStopped')
    Assert ([IO.File]::ReadAllText("$other/plugins/AstralRecord.jar") -eq 'old-other-plugin' -and [IO.File]::ReadAllText("$otherLobby/plugins/AstralRecordLobby.jar") -eq 'old-other-lobby') 'detailed restore uses the journal'

    # Run the real entry, workflow and child process with isolated fixtures and a fake transport.
    $fixtureTools=Join-Path $fixture 'tools'
    New-Item -ItemType Directory -Path "$fixtureTools/16-maintenance","$fixtureTools/control-gate" | Out-Null
    foreach ($name in @('maintenance.ps1','Distribution.ps1','DeploymentSelection.ps1','Diagnostics.ps1','WorkflowRunRoot.ps1','WorkflowRecovery.ps1','SkillTreeMigration.ps1','UpdateWorkflow.ps1')) {
        Copy-Item -LiteralPath (Join-Path $PSScriptRoot "../$name") -Destination "$fixtureTools/16-maintenance"
    }
    foreach ($name in @('Control.Gate.psm1','Control.DevLifecycle.ps1')) {
        Copy-Item -LiteralPath (Join-Path $PSScriptRoot "../../control-gate/$name") -Destination "$fixtureTools/control-gate"
    }
    Add-Content -LiteralPath "$fixtureTools/16-maintenance/UpdateWorkflow.ps1" -Encoding UTF8 -Value @'

function Invoke-UpdateWorkflowHttp {
    param($Method,$Uri,$Headers,$Body,$ApiBaseUrl,[switch]$AllowPrivateApiInsecureTls,[datetime]$StartupPollDeadlineUtc)
    if ($env:MOCK_SEL_BASELINE_500 -eq '1' -and $StartupPollDeadlineUtc -eq [DateTime]::MinValue) { return @{StatusCode=500;Body=$null} }
    if ($StartupPollDeadlineUtc -gt [DateTime]::MinValue) { return @{StatusCode=401;Body=$null} }
    if ($Method -ne 'GET') { throw 'Unexpected fixture request.' }
    return @{StatusCode=404;Body=$null}
}
'@
    $env:SELECTION_TEST_API='test-api'; $env:SELECTION_TEST_MIGRATION='test-migration'
    $networkRunRoot=New-Run 'network-workflow'
    $config['workflow']=@{runRoot=$networkRunRoot;startupTimeoutSeconds=1;pollIntervalSeconds=1;seedMasterData=$true}
    $config.migration=@{enabled=$false;baseUrl='http://127.0.0.1:1';serverIds=@('test');apiKeyEnvironmentVariable='SELECTION_TEST_API';migrationKeyEnvironmentVariable='SELECTION_TEST_MIGRATION'}
    $networkPath=Join-Path $fixture 'network-config.json'; Write-MaintenanceJson $config $networkPath
    $networkArgs=@('-ConfigPath',$networkPath,'-ServersStopped','-AdmissionClosed')
    $fixtureEntry="$fixtureTools/16-maintenance/maintenance.ps1"
    [IO.File]::Delete("$source/plugins/AstralRecord.jar")
    $missingJarPlan = Entry @('-Phase','Plan','-ConfigPath',$networkPath,'-NetworkOnly') -PassThru
    Assert ($missingJarPlan -match 'Distribution targets: 2' -and $missingJarPlan -match 'startup readiness and patch publication are skipped') 'network plan succeeds with ordinary JAR missing'
    $networkDoneOutput = Entry ($networkArgs + '-NetworkOnly') $true '配布を完了しました' $fixtureEntry -PassThru
    Assert ($networkDoneOutput -match 'APPLIED') 'network-only workflow deploys and completes without channel startup wait or patch publication'
    $networkActive = Get-Content -Raw -Encoding UTF8 -LiteralPath "$networkRunRoot/active-run.json" | ConvertFrom-Json
    Assert ($networkActive.status -ceq 'Completed') 'network-only workflow marks active run Completed immediately'
    $networkRun = Join-Path $networkRunRoot $networkActive.relativeRunDirectory
    $networkDigest=(Get-FileHash -LiteralPath $networkPath).Hash
    $record = Get-MaintenanceDeploymentSelectionRecord $networkRun -ConfigurationDigest $networkDigest
    Assert (($record.distributionIds -join ',') -ceq 'n1,n2') 'network-only IDs frozen in workflow record and accepted by child'
    $journal=Get-Content -Raw -Encoding UTF8 -LiteralPath "$networkRun/deployment.json" | ConvertFrom-Json
    Assert ($journal.status -eq 'Deployed' -and $journal.operations.Count -eq 2 -and
        !@($journal.operations | Where-Object { [IO.Path]::GetFileName($_.destination) -ne 'AstralRecordLobby.jar' }).Count) 'only network operations reach workflow journal'
    Assert ([IO.File]::ReadAllText("$target/plugins/AstralRecord.jar") -eq 'old-plugin' -and [IO.File]::ReadAllText("$lobby/plugins/AstralRecordLobby.jar") -eq 'new-lobby') 'workflow only replaces network JARs'
    Entry @('-Phase','Restore','-ConfigPath',$networkPath,'-RunDirectory',$networkRun,'-ServersStopped')
    Assert ([IO.File]::ReadAllText("$lobby/plugins/AstralRecordLobby.jar") -eq 'old-lobby') 'network-only workflow is restorable from its journal'

    # Mixed/ordinary selection still waits for channel startup and preserves resume/selection-guard checks.
    Put "$source/plugins/AstralRecord.jar" 'new-plugin'
    Put "$lobby/plugins/AstralRecordLobby.jar" 'old-lobby'
    Put "$otherLobby/plugins/AstralRecordLobby.jar" 'old-other-lobby'
    $mixedRunRoot=New-Run 'mixed-workflow'
    $config['workflow']=@{runRoot=$mixedRunRoot;startupTimeoutSeconds=1;pollIntervalSeconds=1;seedMasterData=$false}
    $config.migration=@{enabled=$true;baseUrl='http://127.0.0.1:1';serverIds=@('test');apiKeyEnvironmentVariable='SELECTION_TEST_API';migrationKeyEnvironmentVariable='SELECTION_TEST_MIGRATION'}
    $mixedPath=Join-Path $fixture 'mixed-config.json'; Write-MaintenanceJson $config $mixedPath
    $mixedDigest=(Get-FileHash -LiteralPath $mixedPath).Hash
    $mixedArgs=@('-ConfigPath',$mixedPath,'-ServersStopped','-AdmissionClosed')
    Entry ($mixedArgs + @('-DistributionSelection','d1-t1,n2','-DistributionConfigurationDigest',$mixedDigest)) $false 'runtime API did not accept' $fixtureEntry
    $mixedRun=(Get-PendingUpdateRun $mixedRunRoot).Directory
    $resumeOutput=Entry ($mixedArgs + @('-DistributionSelection','d1-t1,n2','-DistributionConfigurationDigest',$mixedDigest)) $false 'runtime API did not accept' $fixtureEntry -PassThru
    Assert ($resumeOutput -match 'Resuming update' -and $resumeOutput -notmatch 'CAPTURE|PREPARE|APPLIED') 'automatic resume keeps selection and does not redeploy'
    $selectionPath=Join-Path $mixedRun 'deployment-selection.json'
    $savedBytes=[IO.File]::ReadAllBytes($selectionPath)
    Write-MaintenanceJson @{schemaVersion=2;worldCopy='Include';networkPlugins='Include';configurationDigest=$mixedDigest;distributionIds=@('d1-t1','n1')} $selectionPath
    Entry ($mixedArgs + @('-DistributionSelection','d1-t1,n2','-DistributionConfigurationDigest',$mixedDigest)) $false 'selections cannot change' $fixtureEntry | Out-Null
    [IO.File]::Delete($selectionPath)
    Entry ($mixedArgs + '-NetworkOnly') $false 'selections cannot change' $fixtureEntry | Out-Null
    Assert (!(Test-Path -LiteralPath $selectionPath)) 'legacy run is rejected before recovery or a new record'
    [IO.File]::WriteAllBytes($selectionPath,$savedBytes)
    Entry @('-Phase','Restore','-ConfigPath',$mixedPath,'-RunDirectory',$mixedRun,'-ServersStopped')
    Assert ([IO.File]::ReadAllText("$target/plugins/AstralRecord.jar") -eq 'old-plugin' -and [IO.File]::ReadAllText("$otherLobby/plugins/AstralRecordLobby.jar") -eq 'old-other-lobby') 'mixed workflow is restorable from its journal'

    # Managed Control gate scopes server/path reservations to the selected targets and skips Publish for network-only runs.
    $priorLocalAppData = $env:LOCALAPPDATA
    $priorGateProgramData = $env:ProgramData
    try {
        $gateTemp = New-Run 'managed-gate'
        $env:ProgramData = $gateTemp; $env:LOCALAPPDATA = $gateTemp
        $markerRoot = Join-Path $gateTemp 'AstralRecordControl'; New-Item -ItemType Directory -Path $markerRoot | Out-Null
        @{schemaVersion=1;toolRoot=$fixtureTools;hashes=@{}} | ConvertTo-Json -Depth 4 | Set-Content -Encoding UTF8 -LiteralPath (Join-Path $markerRoot 'managed-operations.enabled')
        $envId=[Guid]::NewGuid().ToString('D'); $hostId=[Guid]::NewGuid().ToString('D'); $rootId=[Guid]::NewGuid().ToString('D')
        $srcSrvId=[Guid]::NewGuid().ToString('D'); $tgtSrvId=[Guid]::NewGuid().ToString('D'); $othSrvId=[Guid]::NewGuid().ToString('D')
        $migSrvId=[Guid]::NewGuid().ToString('D'); $lobby1SrvId=[Guid]::NewGuid().ToString('D'); $lobby2SrvId=[Guid]::NewGuid().ToString('D')
        $mockGateCli = Join-Path $gateTemp 'mock-cli.ps1'
        @'
$ErrorActionPreference='Stop'
$command=($args[0..1] -join ' ')
Add-Content -Encoding UTF8 -LiteralPath $env:MOCK_SEL_GATE_LOG -Value ($args -join '|')
$leaseFile=$args[[array]::IndexOf($args,'--lease-file')+1]
if ($command -eq 'gate acquire') {
    $req=Get-Content -Raw -Encoding UTF8 -LiteralPath $args[[array]::IndexOf($args,'--request-file')+1] | ConvertFrom-Json
    Copy-Item -LiteralPath $args[[array]::IndexOf($args,'--request-file')+1] -Destination (Join-Path (Split-Path $env:MOCK_SEL_GATE_LOG) 'last-acquire.json') -Force
    $keys=@($req.resourceKeys | ForEach-Object { $_.Trim().ToLowerInvariant() } | Sort-Object -CaseSensitive)
    $lease=@{workflowId=$req.workflowId;reservationId=[Guid]::NewGuid().ToString('D');resourceKeys=$keys;fences=@(@{hostId=$env:MOCK_SEL_HOST;fence=1});status='Prepared';adapterId=$req.adapterId;runReference=$req.runReference}
    $central=Join-Path (Split-Path $env:MOCK_SEL_GATE_LOG) ("central-$($lease.reservationId).json")
    $lease | ConvertTo-Json -Depth 8 | Set-Content -Encoding UTF8 -LiteralPath $leaseFile
    $lease | ConvertTo-Json -Depth 8 | Set-Content -Encoding UTF8 -LiteralPath $central
    $lease | ConvertTo-Json -Depth 8
} elseif ($command -eq 'gate validate') {
    Write-Output 'Gate validated.'
} elseif ($command -in @('gate inspect','gate release')) {
    $lease=Get-Content -Raw -Encoding UTF8 -LiteralPath $leaseFile | ConvertFrom-Json
    $central=Join-Path (Split-Path $env:MOCK_SEL_GATE_LOG) ("central-$($lease.reservationId).json")
    $current=Get-Content -Raw -Encoding UTF8 -LiteralPath $central | ConvertFrom-Json
    if ($command -eq 'gate release') {
        $current.status='Released'; $current | ConvertTo-Json -Depth 8 | Set-Content -Encoding UTF8 -LiteralPath $central
        $lease.status='Released'; $lease | ConvertTo-Json -Depth 8 | Set-Content -Encoding UTF8 -LiteralPath $leaseFile
        Write-Output 'Gate released.'
    } else { $current | ConvertTo-Json -Depth 8 }
}
$global:LASTEXITCODE=0
'@ | Set-Content -Encoding UTF8 -LiteralPath $mockGateCli
        $env:MOCK_SEL_GATE_LOG = Join-Path $gateTemp 'commands.log'
        $env:MOCK_SEL_HOST = $hostId
        $gateRunRoot = New-Run 'managed-network-runs'
        $managedConfig = @{
            schemaVersion=1
            workflow=@{runRoot=$gateRunRoot;startupTimeoutSeconds=1;pollIntervalSeconds=1;seedMasterData=$true}
            servers=@(@{id='source';rootPath=$source;enabled=$true},@{id='target';rootPath=$target;enabled=$true},@{id='other';rootPath=$other;enabled=$true})
            distributions=@(@{enabled=$true;kind='Jar';source='source';relativePath='plugins/AstralRecord.jar';targets=@('target','other')})
            networkPlugins=@{sourceDirectory=$network;destinations=@(@{artifact='AstralRecordLobby.jar';deployDirectory="$lobby/plugins"},@{artifact='AstralRecordLobby.jar';deployDirectory="$otherLobby/plugins"})}
            migration=@{enabled=$true;baseUrl='http://127.0.0.1:1';serverIds=@('test');apiKeyEnvironmentVariable='SELECTION_TEST_API';migrationKeyEnvironmentVariable='SELECTION_TEST_MIGRATION'}
            controlGate=@{
                mode='Managed';cliPath=$mockGateCli;serverUrl='https://control.example.test';environmentId=$envId
                bindings=@{
                    servers=@(
                        @{runtimeServerId='source';serverId=$srcSrvId},@{runtimeServerId='target';serverId=$tgtSrvId},
                        @{runtimeServerId='other';serverId=$othSrvId},@{runtimeServerId='test';serverId=$migSrvId},
                        @{runtimeServerId='Lobby1';serverId=$lobby1SrvId},@{runtimeServerId='Lobby2';serverId=$lobby2SrvId}
                    )
                    paths=@(
                        @{path=$network;accessRoot=$fixture;hostId=$hostId;managedRootId=$rootId;relativePath='network'},
                        @{path="$lobby/plugins";accessRoot=$fixture;hostId=$hostId;managedRootId=$rootId;relativePath='lobby/plugins';runtimeServerId='Lobby1'},
                        @{path="$otherLobby/plugins";accessRoot=$fixture;hostId=$hostId;managedRootId=$rootId;relativePath='other-lobby/plugins';runtimeServerId='Lobby2'}
                    )
                }
            }
        }
        $managedPath = Join-Path $gateTemp 'managed-config.json'; Write-MaintenanceJson $managedConfig $managedPath
        $managedDigest = (Get-FileHash -LiteralPath $managedPath).Hash
        Put "$lobby/plugins/AstralRecordLobby.jar" 'old-lobby'
        Put "$otherLobby/plugins/AstralRecordLobby.jar" 'old-other-lobby'
        [IO.File]::Delete("$source/plugins/AstralRecord.jar")
        Entry @('-ConfigPath',$managedPath,'-ServersStopped','-AdmissionClosed','-DistributionSelection','n1','-DistributionConfigurationDigest',$managedDigest) $true '配布を完了しました' $fixtureEntry
        $acquired = Get-Content -Raw -Encoding UTF8 -LiteralPath (Join-Path $gateTemp 'last-acquire.json') | ConvertFrom-Json
        Assert (@($acquired.serverConditions).Count -eq 1 -and $acquired.serverConditions[0].serverId -ceq $lobby1SrvId -and $acquired.serverConditions[0].requiredState -ceq 'Stopped') 'network-only selection must require only the selected network server stopped'
        Assert (@($acquired.resourceKeys | Where-Object { $_ -like 'server:*' }).Count -eq 1) 'unselected ordinary/migration/other network servers must not be reserved'
        $gateCommands = @(Get-Content -Encoding UTF8 -LiteralPath $env:MOCK_SEL_GATE_LOG)
        Assert (!@($gateCommands | Where-Object { $_ -match '\|Publish\||\|WaitForStartup\||\|Seed\|' }).Count -and @($gateCommands | Where-Object { $_ -like 'gate|release|*' }).Count -eq 1) 'network-only workflow must release Control gate without WaitForStartup or Publish'
        Assert ([IO.File]::ReadAllText("$lobby/plugins/AstralRecordLobby.jar") -eq 'new-lobby' -and [IO.File]::ReadAllText("$otherLobby/plugins/AstralRecordLobby.jar") -eq 'old-other-lobby') 'only selected network target updated under managed gate'

        # Ordinary selection without network items must not reserve Lobby1 or Lobby2.
        Put "$source/plugins/AstralRecord.jar" 'new-plugin'
        Remove-Item -LiteralPath $env:MOCK_SEL_GATE_LOG -Force
        $ordinaryRunRoot = New-Run 'managed-ordinary-runs'
        $managedConfig.workflow.runRoot = $ordinaryRunRoot
        $managedConfig.workflow.seedMasterData = $false
        Write-MaintenanceJson $managedConfig $managedPath
        $ordinaryDigest = (Get-FileHash -LiteralPath $managedPath).Hash
        Entry @('-ConfigPath',$managedPath,'-ServersStopped','-AdmissionClosed','-DistributionSelection','d1-t1','-DistributionConfigurationDigest',$ordinaryDigest) $false 'runtime API did not accept' $fixtureEntry
        $ordinaryAcquired = Get-Content -Raw -Encoding UTF8 -LiteralPath (Join-Path $gateTemp 'last-acquire.json') | ConvertFrom-Json
        $reservedServerIds = @($ordinaryAcquired.serverConditions | ForEach-Object { $_.serverId })
        Assert ($lobby1SrvId -cnotin $reservedServerIds -and $lobby2SrvId -cnotin $reservedServerIds -and $othSrvId -cnotin $reservedServerIds) 'ordinary-only selection must omit unselected network and target servers'
        Assert ($srcSrvId -cin $reservedServerIds -and $tgtSrvId -cin $reservedServerIds -and $migSrvId -cin $reservedServerIds) 'ordinary selection must still include source, selected target and migration servers'

        # AR-CODE-002: mismatched -DistributionSelection must be rejected before release recovery of a completed run.
        $pendingOrdinaryRun = (Get-PendingUpdateRun $ordinaryRunRoot).Directory
        Entry @('-ConfigPath',$managedPath,'-ServersStopped','-AdmissionClosed','-DistributionSelection','n1','-DistributionConfigurationDigest',$ordinaryDigest) $false 'selections cannot change' $fixtureEntry | Out-Null
        $completedGateRunRoot = New-Run 'managed-completed-release'
        $managedConfig.workflow.runRoot = $completedGateRunRoot
        Write-MaintenanceJson $managedConfig $managedPath
        $completedDigest = (Get-FileHash -LiteralPath $managedPath).Hash
        $completedRelative = 'run-20261210T000000Z-' + [Guid]::NewGuid().ToString('N')
        $completedRun = Join-Path $completedGateRunRoot $completedRelative
        New-Item -ItemType Directory -Path $completedRun -Force | Out-Null
        $cWfId=[Guid]::NewGuid().ToString('D'); $cResId=[Guid]::NewGuid().ToString('D')
        Write-MaintenanceJson @{schemaVersion=1;relativeRunDirectory=$completedRelative;status='Completed'} (Join-Path $completedGateRunRoot 'active-run.json')
        Write-MaintenanceJson @{schemaVersion=1;status='Completed'} (Join-Path $completedRun 'workflow-state.json')
        Write-MaintenanceJson @{schemaVersion=1;workflowId=$cWfId;reservationId=$cResId;adapterId='16'} (Join-Path $completedRun 'control-gate-run.json')
        Write-MaintenanceJson @{schemaVersion=2;worldCopy='Include';networkPlugins='Include';configurationDigest=$completedDigest.ToUpperInvariant();distributionIds=@('d1-t1')} (Join-Path $completedRun 'deployment-selection.json')
        $cLease = @{workflowId=$cWfId;reservationId=$cResId;adapterId='16';runReference=$completedRun;resourceKeys=@(('environment:'+$envId),('server:'+$srcSrvId),('server:'+$tgtSrvId),('server:'+$migSrvId));fences=@(@{hostId=$hostId;fence=1});status='Prepared'}
        $cLeaseDir = Join-Path $gateTemp 'AstralRecordControl/GateLeases'
        New-Item -ItemType Directory -Path $cLeaseDir -Force | Out-Null
        Write-MaintenanceJson $cLease (Join-Path $cLeaseDir "$cResId.json")
        $cLeaseCentral = $cLease.Clone(); $cLeaseCentral.status = 'Released'
        Write-MaintenanceJson $cLeaseCentral (Join-Path (Split-Path $env:MOCK_SEL_GATE_LOG) "central-$cResId.json")
        Remove-Item -LiteralPath $env:MOCK_SEL_GATE_LOG -Force
        Entry @('-ConfigPath',$managedPath,'-ServersStopped','-AdmissionClosed','-DistributionSelection','n1','-DistributionConfigurationDigest',$completedDigest) $false 'selections cannot change' $fixtureEntry | Out-Null
        Assert (!(Test-Path -LiteralPath (Join-Path $completedRun 'control-gate-released.json')) -and !(Test-Path -LiteralPath $env:MOCK_SEL_GATE_LOG)) 'mismatched -DistributionSelection must fail before Control release recovery'

        # AR-CODE-006: Managed mode must persist active-run.json before baseline API calls so failures retain and resume the reservation.
        $baselineFailRoot = New-Run 'managed-baseline-failure'
        $managedConfig.workflow.runRoot = $baselineFailRoot
        Write-MaintenanceJson $managedConfig $managedPath
        $baselineDigest = (Get-FileHash -LiteralPath $managedPath).Hash
        Remove-Item -LiteralPath $env:MOCK_SEL_GATE_LOG -Force -ErrorAction SilentlyContinue
        $env:MOCK_SEL_BASELINE_500 = '1'
        Entry @('-ConfigPath',$managedPath,'-ServersStopped','-AdmissionClosed','-DistributionSelection','d1-t1','-DistributionConfigurationDigest',$baselineDigest) $false 'runtime API did not accept' $fixtureEntry
        Remove-Item Env:MOCK_SEL_BASELINE_500 -ErrorAction SilentlyContinue
        Import-Module (Join-Path $fixtureTools 'control-gate/Control.Gate.psm1') -Force
        $baselineIdentity = Get-ControlGateResumeIdentity $baselineFailRoot
        Assert ($null -ne $baselineIdentity -and !$baselineIdentity.Completed) 'Managed baseline failure must preserve active-run.json with Control reservation identity'
        $acquireCountBefore = @((Get-Content -Encoding UTF8 -LiteralPath $env:MOCK_SEL_GATE_LOG) | Where-Object { $_ -like 'gate|acquire|*' }).Count
        Entry @('-ConfigPath',$managedPath,'-ServersStopped','-AdmissionClosed','-DistributionSelection','d1-t1','-DistributionConfigurationDigest',$baselineDigest) $false 'runtime API did not accept' $fixtureEntry
        $acquireCountAfter = @((Get-Content -Encoding UTF8 -LiteralPath $env:MOCK_SEL_GATE_LOG) | Where-Object { $_ -like 'gate|acquire|*' }).Count
        Assert ($acquireCountBefore -eq 1 -and $acquireCountAfter -eq 1) 'Retry after Managed baseline failure must resume the existing reservation without reacquiring'
    } finally {
        $env:ProgramData = $priorGateProgramData
        $env:LOCALAPPDATA = $priorLocalAppData
        Remove-Item Env:MOCK_SEL_GATE_LOG,Env:MOCK_SEL_HOST,Env:MOCK_SEL_BASELINE_500 -ErrorAction SilentlyContinue
    }

    # AR-CODE-001: legacy recovery switching between network-only and ordinary selections must recompute DeploymentOnly and server roots.
    $legacySwitchRoot = New-Run 'legacy-switch-workflow'
    $legacySwitchConfig = @{
        schemaVersion=1
        workflow=@{runRoot=$legacySwitchRoot;startupTimeoutSeconds=1;pollIntervalSeconds=1;seedMasterData=$false}
        servers=@(@{id='source';rootPath=$source;enabled=$true},@{id='target';rootPath=$target;enabled=$true})
        distributions=@(@{enabled=$true;kind='World';source='source';relativePath='world';targets=@('target')})
        networkPlugins=@{sourceDirectory=$network;destinations=@(@{artifact='AstralRecordLobby.jar';deployDirectory="$lobby/plugins"})}
        migration=@{enabled=$true;baseUrl='http://127.0.0.1:1';serverIds=@('test');apiKeyEnvironmentVariable='SELECTION_TEST_API';migrationKeyEnvironmentVariable='SELECTION_TEST_MIGRATION'}
    }
    $legacySwitchPath = Join-Path $fixture 'legacy-switch.json'; Write-MaintenanceJson $legacySwitchConfig $legacySwitchPath
    $legacySwitchDigest = (Get-FileHash -LiteralPath $legacySwitchPath).Hash
    $oldNetRel = 'run-20261210T010101Z-' + [Guid]::NewGuid().ToString('N')
    $oldNetRun = Join-Path $legacySwitchRoot $oldNetRel
    Put "$target/world/level.dat" 'old-world'
    Put "$lobby/plugins/AstralRecordLobby.jar" 'old-lobby'
    Entry @('-Phase','Deploy','-ConfigPath',$legacySwitchPath,'-RunDirectory',$oldNetRun,'-ServersStopped','-DistributionSelection','n1','-DistributionConfigurationDigest',$legacySwitchDigest)
    Entry @('-Phase','Restore','-ConfigPath',$legacySwitchPath,'-RunDirectory',$oldNetRun,'-ServersStopped')
    Write-MaintenanceJson @{schemaVersion=1;relativeRunDirectory=$oldNetRel;configurationFingerprint=('1'*64);status='Created'} (Join-Path $legacySwitchRoot 'active-run.json')
    Write-MaintenanceJson @{schemaVersion=1;configurationFingerprint=('1'*64);label='Channels';status='DeploymentFailed';deploymentOnly=$true;seedStatus='PENDING'} (Join-Path $oldNetRun 'workflow-state.json')
    Entry @('-ConfigPath',$legacySwitchPath,'-ServersStopped','-AdmissionClosed','-WorldCopy','Include','-NetworkPlugins','Include') $false 'runtime API did not accept' $fixtureEntry
    $switchedOrdRun = (Get-PendingUpdateRun $legacySwitchRoot).Directory
    Assert ($switchedOrdRun -cne $oldNetRun -and [IO.File]::ReadAllText("$target/world/level.dat") -eq 'new-world') 'switching from restored network-only run to ordinary selection must not inherit DeploymentOnly'
    Entry @('-Phase','Restore','-ConfigPath',$legacySwitchPath,'-RunDirectory',$switchedOrdRun,'-ServersStopped')

    # Conversely, switching from a restored ordinary run to network-only (WorldCopy Skip when only World ordinary distribution exists) must complete without API calls.
    $oldOrdRel = 'run-20261210T020202Z-' + [Guid]::NewGuid().ToString('N')
    $oldOrdRun = Join-Path $legacySwitchRoot $oldOrdRel
    Put "$lobby/plugins/AstralRecordLobby.jar" 'old-lobby'
    Entry @('-Phase','Deploy','-ConfigPath',$legacySwitchPath,'-RunDirectory',$oldOrdRun,'-ServersStopped','-WorldCopy','Include','-NetworkPlugins','Skip')
    Entry @('-Phase','Restore','-ConfigPath',$legacySwitchPath,'-RunDirectory',$oldOrdRun,'-ServersStopped')
    Write-MaintenanceJson @{schemaVersion=1;relativeRunDirectory=$oldOrdRel;configurationFingerprint=('2'*64);status='Created'} (Join-Path $legacySwitchRoot 'active-run.json')
    Write-MaintenanceJson @{schemaVersion=1;configurationFingerprint=('2'*64);label='Channels';status='DeploymentFailed';seedStatus='PENDING'} (Join-Path $oldOrdRun 'workflow-state.json')
    Entry @('-ConfigPath',$legacySwitchPath,'-ServersStopped','-AdmissionClosed','-WorldCopy','Skip','-NetworkPlugins','Include') $true '配布を完了しました' $fixtureEntry
    $switchedNetActive = Get-Content -Raw -Encoding UTF8 -LiteralPath "$legacySwitchRoot/active-run.json" | ConvertFrom-Json
    Assert ($switchedNetActive.status -ceq 'Completed' -and $switchedNetActive.relativeRunDirectory -cne $oldOrdRel -and [IO.File]::ReadAllText("$lobby/plugins/AstralRecordLobby.jar") -eq 'new-lobby') 'switching from restored ordinary run to network-only selection must complete via DeploymentOnly'

    # AR-CODE-004: Legacy config change must reach UpdateWorkflowRecovery (diagnostic for WaitingForStartup, archival + new run for Restored).
    $cfgChangeRoot = New-Run 'legacy-config-change'
    $cfgChangeConfig = $legacySwitchConfig.Clone()
    $cfgChangeConfig.workflow = @{runRoot=$cfgChangeRoot;startupTimeoutSeconds=1;pollIntervalSeconds=1;seedMasterData=$false}
    $cfgChangePath = Join-Path $fixture 'legacy-cfg-change.json'; Write-MaintenanceJson $cfgChangeConfig $cfgChangePath
    $cfgChangeDigest = (Get-FileHash -LiteralPath $cfgChangePath).Hash
    Put "$lobby/plugins/AstralRecordLobby.jar" 'old-lobby'
    Entry @('-ConfigPath',$cfgChangePath,'-ServersStopped','-AdmissionClosed','-WorldCopy','Include','-NetworkPlugins','Include') $false 'runtime API did not accept' $fixtureEntry
    $cfgWaitRun = (Get-PendingUpdateRun $cfgChangeRoot).Directory
    $cfgChangeConfig.workflow.pollIntervalSeconds = 2
    Write-MaintenanceJson $cfgChangeConfig $cfgChangePath
    Entry @('-ConfigPath',$cfgChangePath,'-ServersStopped','-AdmissionClosed','-NetworkOnly') $false '前回の状態: WaitingForStartup' $fixtureEntry
    $cfgChangeConfig.workflow.pollIntervalSeconds = 1
    Write-MaintenanceJson $cfgChangeConfig $cfgChangePath
    Entry @('-Phase','Restore','-ConfigPath',$cfgChangePath,'-RunDirectory',$cfgWaitRun,'-ServersStopped')
    $cfgChangeConfig.workflow.pollIntervalSeconds = 2
    Write-MaintenanceJson $cfgChangeConfig $cfgChangePath
    Put "$lobby/plugins/AstralRecordLobby.jar" 'old-lobby'
    Entry @('-ConfigPath',$cfgChangePath,'-ServersStopped','-AdmissionClosed','-NetworkOnly') $true '配布を完了しました' $fixtureEntry
    Assert ([IO.File]::ReadAllText("$lobby/plugins/AstralRecordLobby.jar") -eq 'new-lobby') 'Restored legacy run after config change must allow -NetworkOnly new run'

    # AR-CODE-005: Failed ResolveScopeAction after legacy archival must not leave an orphaned Created run blocking subsequent -NetworkOnly execution.
    $orphanRoot = New-Run 'legacy-no-orphan'
    $orphanConfig = $legacySwitchConfig.Clone()
    $orphanConfig.workflow = @{runRoot=$orphanRoot;startupTimeoutSeconds=1;pollIntervalSeconds=1;seedMasterData=$false}
    $orphanConfig.migration = @{enabled=$false}
    $orphanPath = Join-Path $fixture 'legacy-no-orphan.json'; Write-MaintenanceJson $orphanConfig $orphanPath
    $orphanDigest = (Get-FileHash -LiteralPath $orphanPath).Hash
    $oldOrphanRel = 'run-20261210T030303Z-' + [Guid]::NewGuid().ToString('N')
    $oldOrphanRun = Join-Path $orphanRoot $oldOrphanRel
    Put "$lobby/plugins/AstralRecordLobby.jar" 'old-lobby'
    Entry @('-Phase','Deploy','-ConfigPath',$orphanPath,'-RunDirectory',$oldOrphanRun,'-ServersStopped','-DistributionSelection','n1','-DistributionConfigurationDigest',$orphanDigest)
    Entry @('-Phase','Restore','-ConfigPath',$orphanPath,'-RunDirectory',$oldOrphanRun,'-ServersStopped')
    Write-MaintenanceJson @{schemaVersion=1;relativeRunDirectory=$oldOrphanRel;configurationFingerprint=('3'*64);status='Created'} (Join-Path $orphanRoot 'active-run.json')
    Write-MaintenanceJson @{schemaVersion=1;configurationFingerprint=('3'*64);label='Channels';status='DeploymentFailed';deploymentOnly=$true;seedStatus='PENDING'} (Join-Path $oldOrphanRun 'workflow-state.json')
    Entry @('-ConfigPath',$orphanPath,'-ServersStopped','-AdmissionClosed','-WorldCopy','Include','-NetworkPlugins','Include') $false 'enable patch publication' $fixtureEntry
    $orphanDirs = @(Get-ChildItem -LiteralPath $orphanRoot -Directory | Where-Object { $_.Name -cne $oldOrphanRel })
    Assert ($orphanDirs.Count -eq 0) 'Failed scope validation must clean up the unactivated run directory instead of orphaning a Created run'
    Put "$lobby/plugins/AstralRecordLobby.jar" 'old-lobby'
    Entry @('-ConfigPath',$orphanPath,'-ServersStopped','-AdmissionClosed','-NetworkOnly') $true '配布を完了しました' $fixtureEntry
    Assert ([IO.File]::ReadAllText("$lobby/plugins/AstralRecordLobby.jar") -eq 'new-lobby') 'Subsequent -NetworkOnly execution must succeed after failed ordinary scope switch'

    # The workflow fixes selections under its root lock before baseline/API/deploy and binds them to state.
    $env:SELECTION_TEST_API='test-api'; $env:SELECTION_TEST_MIGRATION='test-migration'
    $workflowRoot=New-Run 'workflow'; $script:apiCalls=0; $script:deployCalls=0
    $arguments=@{WorkflowConfig=@{runRoot=$workflowRoot;startupTimeoutSeconds=1;pollIntervalSeconds=1;seedMasterData=$false};
        MigrationConfig=@{enabled=$true;baseUrl='http://127.0.0.1:5010';apiKeyEnvironmentVariable='SELECTION_TEST_API';migrationKeyEnvironmentVariable='SELECTION_TEST_MIGRATION';serverIds=@('test');scope='AllCandidates';accountIds=@()};
        ConfigurationFingerprint=('a'*64);ServerRoots=@($source,$target);ServersStopped=$true;AdmissionClosed=$true;Label='Channels';
        HttpInvoker={param($Method,$Uri,$Headers,$Body) $script:apiCalls++; return @{StatusCode=404;Body=$null}};
        DeployAction={param($RunDirectory) $script:deployCalls++; throw 'intentional deployment failure'};
        PrepareRunAction={param($RunDirectory)
            $locked=$false; try {$h=[IO.File]::Open("$workflowRoot/workflow.lock",'Open','ReadWrite','None');$h.Dispose()} catch [IO.IOException] {$locked=$true}
            Assert $locked 'selection is under workflow lock'
            $picked=Resolve-MaintenanceDeploymentSelection $RunDirectory -WorldCopy Skip -NetworkPlugins Skip
            Get-SkillTreeMigrationSha256 ($picked.worldCopy+'|'+$picked.networkPlugins)
        }}
    Reject {Invoke-UpdateWorkflow @arguments} 'Deployment action failed'
    Assert ($script:apiCalls -eq 1 -and $script:deployCalls -eq 1) 'workflow ordering'
    $active=Get-Content -Raw -Encoding UTF8 -LiteralPath "$workflowRoot/active-run.json" | ConvertFrom-Json
    $savedRun=Join-Path $workflowRoot $active.relativeRunDirectory
    Write-MaintenanceJson @{schemaVersion=1;worldCopy='Include';networkPlugins='Skip'} "$savedRun/deployment-selection.json"
    # Supply completed-deployment evidence so resume reaches the selection guard;
    # an interrupted deployment without a journal correctly stops at recovery first.
    Write-MaintenanceJson @{version=1;status='Deployed';operations=@()} "$savedRun/deployment.json"
    $arguments.PrepareRunAction={param($RunDirectory) $picked=Resolve-MaintenanceDeploymentSelection $RunDirectory; Get-SkillTreeMigrationSha256 ($picked.worldCopy+'|'+$picked.networkPlugins)}
    Reject {Invoke-UpdateWorkflow @arguments} 'selections changed'
    Assert ($script:apiCalls -eq 1 -and $script:deployCalls -eq 1) 'changed persisted selection blocked before API/deploy'

    Write-Host "PASS: group and detailed choices, per-destination deployment, legacy/resume, fingerprints, restore and boundaries. Evidence: $fixture"
} finally {
    $env:ProgramData=$previousProgramData
    Remove-Item Env:SELECTION_TEST_API,Env:SELECTION_TEST_MIGRATION -ErrorAction SilentlyContinue
    Stop-Transcript | Out-Null
}
