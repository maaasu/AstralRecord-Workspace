#requires -Version 7.0
$ErrorActionPreference = 'Stop'

. (Join-Path $PSScriptRoot '../DevWorldMapRefresh.ps1')

function Assert-WorldMapEvents([string]$Expected) {
    $actual = $events -join ','
    if ($actual -cne $Expected) { throw "Expected [$Expected], got [$actual]." }
}

function Enter-ControlGate($Configuration, $Operation, $RuntimeServerIds, $AffectedPaths, $RequiredState, $RunReference, $InitialStep, $DevLifecycleServerId) {
    if ($Operation -cne '02' -or ($RuntimeServerIds -join ',') -cne 'Dev' -or
        ($AffectedPaths -join ',') -cne 'test-plugins' -or $RequiredState -cne 'Stopped' -or $InitialStep -cne 'StopForDeploy') {
        throw 'Map refresh must reserve only the Dev lifecycle before stopping.'
    }
    $events.Add('reserve')
    return @{ Mode='Managed'; Owner=$true }
}

function Write-MaintenanceJson($Value, $Path) {
    $events.Add('journal')
    if ($fail -ceq 'journal') { throw 'Could not write the Control journal.' }
}

function Assert-ControlGateStep($Gate, [string]$Step) {
    $events.Add($Step)
    if ($fail -cin @('Stop', 'StopPersistent') -and $Step -ceq 'Deploy') { throw 'Dev is not confirmed stopped.' }
}

function Invoke-ControlDevLifecycle($Context, $Settings, $RunDirectory, [string]$Kind) {
    $events.Add($Kind)
    $journal = Join-Path $RunDirectory ("control-dev-{0}.json" -f $Kind.ToLowerInvariant())
    $firstAttempt = !(Test-Path -LiteralPath $journal)
    if ($fail -ceq "${Kind}Transient" -and !$firstAttempt) {
        $firstRecord = Get-Content -Raw -Encoding UTF8 -LiteralPath $journal | ConvertFrom-Json -AsHashtable
        if ($firstRecord['operationId'] -cne 'existing-operation') { throw 'Lost operation identity between attempts.' }
    }
    $status = if ($fail -ceq $Kind) { 'Failed' }
        elseif ($fail -ceq "${Kind}Persistent" -or ($fail -ceq "${Kind}Transient" -and $firstAttempt)) { 'Running' }
        else { 'Succeeded' }
    @{ status=$status; operationId='existing-operation' } | ConvertTo-Json | Set-Content -Encoding UTF8 -LiteralPath $journal
    if ($fail -ceq $Kind) { throw "Dev $Kind failed." }
    if ($status -ceq 'Running') { throw "Dev $Kind response was interrupted." }
}

function Start-Sleep([int]$Seconds) {}

function Invoke-DevWorldMapPython($Settings, [string]$Command, [string]$Snapshot, [string[]]$Arguments) {
    $events.Add($Command)
    if ($fail -ceq $Command) { throw "Map $Command failed." }
}

function Wait-DevWorldMapRuntime($Settings, [DateTimeOffset]$RequestedAt) {
    $events.Add('ready')
    if ($fail -ceq 'ready') { throw 'The newly started Dev runtime did not become ready.' }
}

function Complete-ControlGate($Gate, [string]$RunDirectory, [string]$Outcome) { $events.Add("release-$Outcome") }

function Assert-CopyScenario([string]$FailureStage, [string]$ExpectedEvents, [string]$ExpectedError) {
    $fail = $FailureStage
    $events = [Collections.Generic.List[string]]::new()
    $plan = @{
        Deployment=@{}; Lifecycle=@{ServerId=[guid]::NewGuid().ToString();PollIntervalSeconds=1}; DevRoot='test-dev'
        SourceWorld='test-world'; PluginRoot='test-plugins'; ScannerJar='test-scanner'
    }
    $runDirectory = [IO.Directory]::CreateTempSubdirectory('astral-world-map-refresh-')
    $failure = ''
    try { Copy-DevWorldMapSource $plan $runDirectory.FullName 'test-snapshot' *> $null }
    catch { $failure = $_.Exception.Message }
    finally {
        foreach ($kind in @('stop', 'start')) {
            [IO.File]::Delete((Join-Path $runDirectory.FullName "control-dev-$kind.json"))
        }
        $runDirectory.Delete()
    }
    Assert-WorldMapEvents $ExpectedEvents
    if ([string]$failure -cne $ExpectedError) { throw "Expected error [$ExpectedError], got [$failure]." }
}

Assert-CopyScenario '' 'reserve,journal,Stop,Deploy,capture,WaitForStartup,Start,Publish,ready,release-Succeeded' ''
Assert-CopyScenario 'journal' 'reserve,journal,release-Failed' 'Could not write the Control journal.'
Assert-CopyScenario 'capture' 'reserve,journal,Stop,Deploy,capture,WaitForStartup,Start,Publish,ready,release-Failed' 'Map capture failed.'
Assert-CopyScenario 'Stop' 'reserve,journal,Stop,Deploy' 'Dev is not confirmed stopped.'
Assert-CopyScenario 'Start' 'reserve,journal,Stop,Deploy,capture,WaitForStartup,Start' 'Dev Start failed.'
Assert-CopyScenario 'StopTransient' 'reserve,journal,Stop,Stop,Deploy,capture,WaitForStartup,Start,Publish,ready,release-Succeeded' ''
Assert-CopyScenario 'StartTransient' 'reserve,journal,Stop,Deploy,capture,WaitForStartup,Start,Start,Publish,ready,release-Succeeded' ''
Assert-CopyScenario 'StopPersistent' 'reserve,journal,Stop,Stop,Deploy' 'Dev is not confirmed stopped.'
Assert-CopyScenario 'ready' 'reserve,journal,Stop,Deploy,capture,WaitForStartup,Start,Publish,ready,release-Failed' 'The newly started Dev runtime did not become ready.'

function Protect-JobText([string]$Text) { return $Text }

$events = [Collections.Generic.List[string]]::new()
$plan = Get-DevWorldMapRefreshPlan (Split-Path -Parent (Split-Path -Parent (Split-Path -Parent $PSScriptRoot))) @{options=@{worldId='../world'}}
if ($plan.Details.canRun -or $plan.Details.warnings.Count -ne 1 -or
    $plan.Details.confirmations[0].id -cne 'restartDev') { throw 'An invalid world must not produce an executable plan.' }
Assert-WorldMapEvents ''

Write-Output '地図更新のコピー、復旧、再起動確認、無効な対象の検査が成功しました。'
