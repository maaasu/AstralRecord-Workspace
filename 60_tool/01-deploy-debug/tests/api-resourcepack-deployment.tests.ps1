#requires -Version 7.0
[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
$toolRoot = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$workspace = Split-Path -Parent $toolRoot
$entry = Join-Path $toolRoot '05-deploy-api-resourcepack/Deploy-ApiResourcePack.ps1'
$backend = Join-Path $toolRoot '01-deploy-debug/deploy-debug.ps1'
$gateModule = Join-Path $toolRoot 'control-gate/Control.Gate.psm1'
$oldProgramData = $env:ProgramData
$oldLease = $env:ASTRALRECORD_CONTROL_GATE_LEASE
$fixture = Join-Path ([IO.Path]::GetTempPath()) "ar-api-resourcepack-$([Guid]::NewGuid().ToString('N'))"

function Assert($Condition, [string]$Message) {
    if (!$Condition) { throw $Message }
}

function Assert-Throws([scriptblock]$Action, [string]$Expected) {
    try { & $Action }
    catch {
        Assert ($_.Exception.Message -like "*$Expected*") "Unexpected error: $($_.Exception.Message)"
        return
    }
    throw "Expected error: $Expected"
}

try {
    $null = New-Item -ItemType Directory -Path $fixture
    $configPath = Join-Path $fixture 'deploy.json'
    $target = Join-Path $fixture 'api'
    $config = Get-Content -LiteralPath (Join-Path $toolRoot '01-deploy-debug/deploy-debug.config.json') -Raw -Encoding UTF8 | ConvertFrom-Json
    $config.api.deployPath = $target
    $config.api.buildOutputPath = Join-Path $fixture 'publish'
    $config | ConvertTo-Json -Depth 12 | Set-Content -LiteralPath $configPath -Encoding UTF8
    $planOutput = @(& $entry -Plan -ConfigPath $configPath)
    Assert ($planOutput.Count -eq 1) 'Plan must return just one object.'
    $plan = $planOutput[0]
    Assert ($plan.ConfigPath -eq $configPath -and $plan.DeployPath -eq $target) 'Plan must use the explicit configuration.'
    Assert ($plan.ProjectPath.StartsWith($workspace) -and $plan.AffectedRuntimeServerIds.Count -eq 0) 'Plan must build the current worktree and keep server lifecycle out of scope.'
    Assert ($plan.ResourcePackPaths.Count -eq 2 -and (Test-Path -LiteralPath $plan.ResourcePackPaths[0] -PathType Container) -and (Test-Path -LiteralPath $plan.ResourcePackPaths[1] -PathType Leaf)) 'Plan must include both pack build inputs.'
    Assert (@($plan.ScriptFiles | Where-Object { !(Test-Path -LiteralPath $_ -PathType Leaf) }).Count -eq 0) 'Plan must include the actual deployment scripts.'
    Assert (!(Test-Path -LiteralPath $target) -and !(Test-Path -LiteralPath $plan.BuildOutputPath)) 'Plan must not create output or deployment directories.'
    Assert-Throws { & $backend -ApiResourcePackOnly -ReleaseManagementOnly -ConfigPath $configPath } '併用できません'

    $config.api.buildOutputPath = Join-Path $target 'publish'
    $config | ConvertTo-Json -Depth 12 | Set-Content -LiteralPath $configPath -Encoding UTF8
    Assert-Throws { & $entry -Plan -ConfigPath $configPath } '別のディレクトリ'

    $env:ProgramData = Join-Path $fixture 'program-data'
    $env:ASTRALRECORD_CONTROL_GATE_LEASE = $null
    $markerRoot = Join-Path $env:ProgramData 'AstralRecordControl'
    $null = New-Item -ItemType Directory -Path $markerRoot
    @{schemaVersion=1; toolRoot=$toolRoot} | ConvertTo-Json |
        Set-Content -LiteralPath (Join-Path $markerRoot 'managed-operations.enabled') -Encoding UTF8
    $cli = Join-Path $fixture 'control.exe'
    $null = New-Item -ItemType File -Path $cli
    $gateSettings = @{
        controlGate = @{
            mode = 'Managed'
            cliPath = $cli
            serverUrl = 'https://control.example.test'
            environmentId = [Guid]::NewGuid().ToString('D')
            bindings = @{ paths = @(@{
                path = $target
                accessRoot = $fixture
                hostId = [Guid]::NewGuid().ToString('D')
                managedRootId = [Guid]::NewGuid().ToString('D')
                relativePath = 'api'
            }) }
        }
    }
    $module = Import-Module $gateModule -Force -PassThru
    $runRef = Join-Path $fixture 'run'
    $leaseFile = Join-Path $fixture 'lease.json'
    $requestLog = Join-Path $fixture 'request.json'
    & $module {
        param($LeaseFile, $RequestLog)
        $script:FixtureLease = $LeaseFile
        $script:FixtureRequest = $RequestLog
        function script:New-ControlGateLeasePath { $script:FixtureLease }
        function script:Invoke-ControlGateCli([string]$Cli, [string[]]$Arguments) {
            if ($Arguments[1] -cne 'acquire') { throw 'The caller must perform directory-only validation after acquisition.' }
            Copy-Item -LiteralPath $Arguments[3] -Destination $script:FixtureRequest
            $request = Get-Content -Raw -LiteralPath $Arguments[3] | ConvertFrom-Json
            @{workflowId=$request.workflowId; reservationId=[Guid]::NewGuid().ToString('D')} | ConvertTo-Json |
                Set-Content -LiteralPath $script:FixtureLease -Encoding UTF8
        }
    } $leaseFile $requestLog
    Assert-Throws { Enter-ControlGate $gateSettings '01' @() @($target) 'Stopped' -RunReference $runRef } 'requires every affected runtime server'
    Assert-Throws { Enter-ControlGate $gateSettings '03' @() @($target) 'Stopped' -DirectoriesOnly } 'requires an initial 01 Deploy'
    Assert-Throws { Enter-ControlGate $gateSettings '01' @('Dev') @($target) 'Stopped' -DirectoriesOnly } 'requires an initial 01 Deploy'
    $lease = Enter-ControlGate $gateSettings '01' @() @($target) 'Stopped' -RunReference $runRef -DirectoriesOnly
    $request = Get-Content -Raw -LiteralPath $requestLog | ConvertFrom-Json
    Assert ($lease.Owner -and $request.adapterId -ceq '01' -and $request.serverConditions.Count -eq 0) 'Directory-only mode must acquire an owned lease with no server state requirement.'
    Assert ($request.resourceKeys.Count -eq 2 -and $request.resourceKeys[0].StartsWith('directory:') -and $request.resourceKeys[1].StartsWith('environment:')) 'Lease must cover the API directory and its environment.'
    Remove-Module $module

    $syntax = [System.Management.Automation.Language.Parser]::ParseFile($backend, [ref]$null, [ref]$null)
    foreach ($name in @('Invoke-ApiResourcePackDeployment', 'Deploy-WebArtifact', 'Enter-ApiDeploymentLock', 'Enter-DotNetDeploymentLock',
            'Invoke-RobocopyMirror', 'Backup-DeployTarget', 'Assert-ApiResourcePackMigrationTarget', 'Read-JsonFile')) {
        $definition = $syntax.Find({ param($node) $node -is [System.Management.Automation.Language.FunctionDefinitionAst] -and $node.Name -ceq $name }, $true)
        . ([scriptblock]::Create($definition.Extent.Text))
    }
    $null = New-Item -ItemType Directory -Path $target
    $script:steps = [Collections.Generic.List[string]]::new()
    $script:failHistory = $false
    $script:failGate = $false
    $script:failCopy = $false
    $script:failRestore = $false
    $script:apiDeploymentLockName = '.astralrecord-api-deploy.lock'
    function Write-Step { }
    function Test-CommandExists { $true }
    function Assert-PathExists { }
    function Assert-SkillTreeMigrationKeyReady { }

    $lockHandle = Enter-ApiDeploymentLock $target
    $buildHandle = Enter-ApiDeploymentLock $plan.BuildOutputPath -BuildOutput
    try {
        Assert-Throws { Enter-ApiDeploymentLock $target } '排他ロックを取得できません'
        Assert-Throws { Enter-ApiDeploymentLock $plan.BuildOutputPath -BuildOutput } '排他ロックを取得できません'
        $apiFixtureFile = Join-Path $target 'old-build.dll'
        Set-Content -LiteralPath $apiFixtureFile -Value 'old'
        Backup-DeployTarget -Component $config.api -AdditionalExcludedFiles @($script:apiDeploymentLockName)
        $backup = Join-Path $target $config.api.backup.folderName
        Assert ((Test-Path -LiteralPath (Join-Path $backup 'old-build.dll')) -and
            !(Test-Path -LiteralPath (Join-Path $backup $script:apiDeploymentLockName))) 'API backup must skip its held lock.'
        Set-Content -LiteralPath (Join-Path $plan.BuildOutputPath 'new-build.dll') -Value 'new'
        $PSNativeCommandUseErrorActionPreference = $true
        $copy = @{ Destination=$target; ExcludeDirectories=@($backup); ExcludeFiles=@($script:apiDeploymentLockName) }
        Invoke-RobocopyMirror -Source $plan.BuildOutputPath @copy
        Assert ($LASTEXITCODE -eq 0 -and (Test-Path -LiteralPath (Join-Path $target 'new-build.dll'))) 'Robocopy success with modified files must return 0 to the editor.'
        Invoke-RobocopyMirror -Source $backup @copy
        Assert ($LASTEXITCODE -eq 0 -and (Test-Path -LiteralPath $apiFixtureFile) -and
            !(Test-Path -LiteralPath (Join-Path $target 'new-build.dll'))) 'Restore must mirror the old payload without touching the held lock.'
    }
    finally { $buildHandle.Dispose(); $lockHandle.Dispose() }

    $apiSettingsPath = Join-Path $target 'appsettings.json'
    Set-Content -LiteralPath $apiSettingsPath -Value '{}'
    foreach ($name in @('databaseMigrations', 'historyDatabaseMigrations', 'managementDatabaseMigrations')) {
        $config.$name.configPath = Join-Path $fixture "$name.json"
        @{sourceApiAppsettingsPath='api/appsettings.json'} | ConvertTo-Json |
            Set-Content -LiteralPath $config.$name.configPath -Encoding UTF8
        Assert-ApiResourcePackMigrationTarget $name $config.$name.configPath $apiSettingsPath
    }
    $badMigration = Join-Path $fixture 'wrong-db-target.json'
    @{sourceApiAppsettingsPath='elsewhere/appsettings.json'} | ConvertTo-Json |
        Set-Content -LiteralPath $badMigration -Encoding UTF8
    Assert-Throws { Assert-ApiResourcePackMigrationTarget 'databaseMigrations' $badMigration $apiSettingsPath } 'API 配布先の appsettings.json と一致しません'
    @{sourceApiAppsettingsPath=$apiSettingsPath; connectionStringName='History'; connectionStrings=@{History='SENSITIVE_FIXTURE'}} | ConvertTo-Json |
        Set-Content -LiteralPath $badMigration -Encoding UTF8
    Assert-Throws { Assert-ApiResourcePackMigrationTarget 'historyDatabaseMigrations' $badMigration $apiSettingsPath } '上書きできません'
    @{sourceApiAppsettingsPath=$apiSettingsPath; connectionStrings=@{Management='SENSITIVE_FIXTURE'}} | ConvertTo-Json |
        Set-Content -LiteralPath $badMigration -Encoding UTF8
    Assert-Throws { Assert-ApiResourcePackMigrationTarget 'managementDatabaseMigrations' $badMigration $apiSettingsPath } '上書きできません'

    function Get-ControlGateMode { 'Managed' }
    function New-ControlGateRunReference { $runRef }
    function Enter-ControlGate { $script:steps.Add('acquire'); @{ ReservationId='fixture'; LeaseFile=$leaseFile } }
    function Assert-ControlGateStep {
        $script:steps.Add('validate')
        if ($script:failGate) { throw 'fixture gate failed' }
    }
    function Complete-ControlGate($Context, $Run, $Outcome) { $script:steps.Add("release:$Outcome") }
    function Publish-DotNetProject { $script:steps.Add('build-api') }
    function Publish-ResourcePacks { $script:steps.Add('build-packs') }
    function Invoke-DatabaseMigrations { $script:steps.Add('migration-game') }
    function Invoke-HistoryDatabaseMigrations {
        $script:steps.Add('migration-history')
        if ($script:failHistory) { throw 'fixture history migration failed' }
    }
    function Invoke-ManagementDatabaseMigrations { $script:steps.Add('migration-management') }
    function Backup-DeployTarget($Component, $AdditionalExcludedFiles) {
        Assert ($script:apiDeploymentLockName -cin $AdditionalExcludedFiles) 'Only the API backup must exclude the deployment lock.'
        $script:steps.Add('backup')
    }
    function Enter-AppOffline($Component, $Name) {
        $script:steps.Add('offline')
        $path = Join-Path $Component.deployPath 'app_offline.htm'
        $null = New-Item -ItemType File -Path $path
        return $path
    }
    function Exit-AppOffline($Path) { $script:steps.Add('online'); Remove-Item -LiteralPath $Path }
    function Invoke-RobocopyMirror($Source, $Destination, $ExcludeDirectories, $ExcludeFiles) {
        Assert ($Destination -eq $target -and 'app_offline.htm' -cin $ExcludeFiles -and
            $script:apiDeploymentLockName -cin $ExcludeFiles -and 'excluded-fixture.txt' -cin $ExcludeFiles) 'API copy and restore must skip the offline marker, lock and backup exclusions.'
        if ($Source -eq (Join-Path $target $config.api.backup.folderName)) {
            $script:steps.Add('restore')
            if ($script:failRestore) { throw 'fixture restore failed' }
            return
        }
        $script:steps.Add('copy')
        if ($script:failCopy) { throw 'fixture copy failed' }
    }

    $config.api.buildOutputPath = $plan.BuildOutputPath
    $config.api.backup.excludeFilePatterns += 'excluded-fixture.txt'
    Invoke-ApiResourcePackDeployment $config $gateSettings $plan
    Assert (($script:steps -join ',') -ceq 'acquire,validate,build-api,build-packs,validate,migration-game,migration-history,migration-management,validate,backup,offline,copy,online,release:Succeeded') 'Deployment work must be ordered within the Control lease.'
    $script:steps.Clear()
    $script:failGate = $true
    Assert-Throws { Invoke-ApiResourcePackDeployment $config $gateSettings $plan } 'fixture gate failed'
    Assert (($script:steps -join ',') -ceq 'acquire,validate,release:Failed') 'The failed initial validation must release the lease.'
    $script:steps.Clear()
    $script:failGate = $false
    $script:failHistory = $true
    Assert-Throws { Invoke-ApiResourcePackDeployment $config $gateSettings $plan } 'fixture history migration failed'
    Assert ('offline' -cnotin $script:steps -and $script:steps[-1] -ceq 'release:Failed') 'A migration error must precede downtime and release the lease.'
    $script:steps.Clear()
    $script:failHistory = $false
    $script:failCopy = $true
    Assert-Throws { Invoke-ApiResourcePackDeployment $config $gateSettings $plan } 'fixture copy failed'
    Assert (($script:steps[-4..-1] -join ',') -ceq 'copy,restore,online,release:Failed') 'A partial copy must restore while offline and report failure.'
    $script:steps.Clear()
    $script:failRestore = $true
    Assert-Throws { Invoke-ApiResourcePackDeployment $config $gateSettings $plan 3>$null } 'fixture copy failed'
    Assert ((Test-Path -LiteralPath (Join-Path $target 'app_offline.htm')) -and $script:steps[-1] -ceq 'restore') 'If restoration fails the API must remain offline and reserved for recovery.'
    Assert-Throws { Enter-ApiDeploymentLock $target } '既に停止しています'
    Write-Host 'PASS: API deployment planning, directory-only gate, migration ordering and copy recovery.'
}
finally {
    $env:ProgramData = $oldProgramData
    $env:ASTRALRECORD_CONTROL_GATE_LEASE = $oldLease
    if (Test-Path -LiteralPath $fixture) {
        $resolved = (Resolve-Path -LiteralPath $fixture).Path
        if ($resolved -ceq $fixture -and (Split-Path -Leaf $resolved) -cmatch '^ar-api-resourcepack-[a-f0-9]{32}$') {
            Remove-Item -LiteralPath $resolved -Recurse -Force
        }
    }
}
